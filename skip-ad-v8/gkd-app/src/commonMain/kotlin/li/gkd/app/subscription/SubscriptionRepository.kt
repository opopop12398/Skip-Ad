package li.gkd.app.subscription

import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import li.gkd.app.logging.LogUtils
import li.gkd.app.logging.logText
import li.gkd.app.network.NetworkClients
import li.gkd.app.network.isNetworkRequestAllowed
import li.gkd.app.network.logNetworkFailure
import li.gkd.app.record.EngineEventLogWriter
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.state.Loadable
import li.gkd.app.state.MutexState
import li.gkd.app.storage.appStorage
import li.gkd.db.Db
import li.gkd.db.SubsItem
import li.gkd.db.SubscriptionConfigStore
import li.gkd.db.SubscriptionIds
import li.songe.codeorigin.CallSite
import li.songe.json5.Json5ParseException
import li.songe.json5.decodeFromJson5String

object SubscriptionRepository {
    val files by lazy { FileSubscriptionFiles(appStorage().subscription) }

    private val updateMutex = MutexState()

    val snapshotFlow: StateFlow<Loadable<SubscriptionSnapshot>>
        field = MutableStateFlow<Loadable<SubscriptionSnapshot>>(Loadable.Loading)
    val refreshing: StateFlow<Boolean>
        field = MutableStateFlow(false)

    val updating
        get() = updateMutex.state

    val isBusy: Boolean
        get() = updating.value

    suspend fun existingUpdateUrls(): Set<String> =
        Db.subsItemDao.queryAll().mapNotNullTo(mutableSetOf()) { it.updateUrl }

    suspend fun initialize(defaults: SubscriptionDefaults) =
        withContext(Dispatchers.IO) {
            updateMutex.withStateLock {
                snapshotFlow.value = Loadable.Loading
                try {
                    refreshRawSubscriptions(
                        items = Db.subsItemDao.queryAll(),
                        previous = SubscriptionSnapshot(),
                        creationDefaults = defaults,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    snapshotFlow.value = Loadable.Failure(e)
                    throw e
                }
            }
            ensureLocalSubscription(defaults.localName)
            ensureEmbeddedSubscriptions(defaults.embeddedContents)
            // v8.0.6：规则源就绪状态一行——空规则源时用户可在引擎日志里直接看到原因
            val enabledCount =
                runCatching {
                    Db.subsItemDao.queryAll().count { it.enable && SubscriptionIds.isRemote(it.id) }
                }.getOrDefault(0)
            EngineEventLogWriter.log(
                kind = "subscription_state",
                level = if (enabledCount > 0) 0 else 1,
                message =
                    if (enabledCount > 0) {
                        "🧩 规则源就绪：$enabledCount 个内嵌订阅已启用，规则引擎进入监听"
                    } else {
                        "⚠️ 规则源为空：无启用订阅（引擎不会执行任何规则——若长期如此请上传日志反馈）"
                    },
            )
        }

    private suspend fun ensureLocalSubscription(initialName: String) =
        withContext(Dispatchers.IO) {
            updateMutex.withStateLock {
                try {
                    val items = Db.subsItemDao.queryAll()
                    if (snapshotFlow.value !is Loadable.Ready) {
                        refreshRawSubscriptions(
                            items = items,
                            previous = SubscriptionSnapshot(),
                        )
                    }
                    if (items.any { it.id == SubscriptionIds.LOCAL }) {
                        // v2.1.3 修复：本地订阅恒启用。v2.1.1 起厂商官方补充规则
                        // 合入本地订阅（VendorSplashRules）、v2.1.3 起用户自定义规则
                        // 也以本地订阅为载体——但种子行默认 enable=false 且 H5 无任何
                        // 订阅管理入口可手动启用，官方补充规则实际从未生效（镜像
                        // 8.0.5 内嵌订阅同款「开箱即用」修复）。enable=false 只可能
                        // 来自初始默认值，一律拉回 true。
                        val existing = items.first { it.id == SubscriptionIds.LOCAL }
                        if (!existing.enable) {
                            Db.subsItemDao.updateEnable(SubscriptionIds.LOCAL, true)
                            EngineEventLogWriter.log(
                                kind = "subscription_local_enabled",
                                message =
                                    "🧩 本地订阅已自动启用（官方补充规则与自定义规则的载体——" +
                                        "修复 v2.1.1 起默认关闭从未生效的缺陷）",
                            )
                        }
                        return@withStateLock
                    }
                    val item =
                        SubsItem(
                            id = SubscriptionIds.LOCAL,
                            order = items.minByOrNull { it.order }?.order ?: 0,
                            enable = true,
                        )
                    if (files.readBytes(SubscriptionIds.LOCAL) != null) {
                        Db.subsItemDao.upsert(item)
                        refreshRawSubscriptions(listOf(item))
                    } else {
                        saveLocked(
                            subscription =
                                RawSubscription(
                                    id = SubscriptionIds.LOCAL,
                                    name = initialName,
                                    version = 0,
                                ),
                            newItem = item,
                            insertItem = true,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (snapshotFlow.value !is Loadable.Ready) {
                        snapshotFlow.value = Loadable.Failure(e)
                    }
                    throw e
                }
            }
        }

    /**
     * Creates missing bundled remote subscriptions from packaged content and repairs their
     * local files when the database row exists but the content file was lost. Existing remote
     * bytes always win, so this never downgrades a subscription that is already newer.
     */
    private suspend fun ensureEmbeddedSubscriptions(contents: Map<Long, String>) =
        withContext(Dispatchers.IO) {
            if (contents.isEmpty()) return@withContext
            updateMutex.withStateLock {
                try {
                    val items = Db.subsItemDao.queryAll()
                    var order = items.maxOfOrNull { it.order } ?: 0
                    // v8.1.8 择优收敛（用户指令：卫士最多保留两个订阅）：移除已淘汰种子。
                    // 仅当 updateUrl 精确命中本应用历史种子 URL 时移除（裁决为纯函数
                    // EmbeddedSubscriptions.shouldRemoveLegacySeed，含单测）；用户自定义
                    // URL 的同 id 行（自行改写/重加过）永不动。
                    EmbeddedSubscriptions.removedSeeds.forEach { removed ->
                        val existing = items.firstOrNull { it.id == removed.id } ?: return@forEach
                        if (!EmbeddedSubscriptions.shouldRemoveLegacySeed(removed, existing.updateUrl)) {
                            LogUtils.w("Embedded subscription ${removed.id} kept (custom updateUrl)")
                            /* v2.1.47（fb200 专项 · #2913 实锤）：漏网种子行可见化。
                             * 病灶：HONOR WKL-AN20（v2.1.42）引擎日志实证订阅 86/233
                             * 仍活跃参与评估（三订阅并行 + 86 更新失败
                             * SubscriptionUpdateUrlRequestFailed）——两源分别在
                             * v8.1.8/v2.1.14 进 removedSeeds，但移除仅当 updateUrl
                             * 精确命中 knownUpdateUrls（用户自定义 URL 永不动的
                             * 纪律）。该设备的 86/233 行 URL 不在已知清单（历史
                             * 更早版本的种子通道在灾难恢复后已无档案），旧实现
                             * 只有 LogUtils.w（反馈上传不可见）——漏网态对用户与
                             * 开发者都不可见，无法收敛。
                             * 修复（诊断前置，不破用户选择纪律）：保留决策不变，
                             * 但落一条引擎事件日志（每订阅每 24h 至多一条——
                             * EngineRateGate 防每启动刷屏，与 app_no_rules 同款），
                             * 带出 updateUrl 本体：下轮该设备反馈即可拿到确切 URL
                             * 补进 knownUpdateUrls 完成自动移除收敛；用户侧同一条
                             * 日志给出手动删除指引（该源已停更，保留徒增评估耗电）。 */
                            if (li.gkd.app.record.EngineRateGate.tryAcquire(
                                    "subs_removed_seed_kept:${removed.id}",
                                    24 * 60 * 60_000L,
                                )
                            ) {
                                runCatching {
                                    EngineEventLogWriter.log(
                                        kind = "subscription_removed_seed_kept",
                                        message =
                                            "ℹ️ 订阅 #${removed.id} 未随择优收敛自动移除（updateUrl 非历史种子通道）· 源：${existing.updateUrl ?: "无"}" +
                                                "——若是您手动添加的源请忽略；若不是，该源已停止维护且会增加扫描耗电，可在 功能 → 规则 → 订阅规则分类 中删除该订阅",
                                        level = 0,
                                    )
                                }
                            }
                            return@forEach
                        }
                        try {
                            SubscriptionPersistence.delete(longArrayOf(removed.id))
                            val snapshot = snapshotFlow.value.value
                            if (snapshot != null) {
                                snapshotFlow.value =
                                    Loadable.Ready(
                                        snapshot.copy(
                                            subscriptions = snapshot.subscriptions - removed.id,
                                            loadErrors = snapshot.loadErrors - removed.id,
                                            updateErrors = snapshot.updateErrors - removed.id,
                                        ),
                                    )
                            }
                            EngineEventLogWriter.log(
                                kind = "subscription_removed",
                                message =
                                    "🧹 已自动移除内嵌订阅 #${removed.id}（订阅择优收敛：该源约两个月未更新" +
                                        "且日志实证评估负载最高、跳过产出最低，v8.1.8 起卫士最多保留两个订阅源。" +
                                        "如仍需要可在订阅页手动重新添加）",
                            )
                            LogUtils.i("Embedded subscription removed: id=${removed.id}")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            LogUtils.e("Embedded subscription removal failed: ${removed.id}", e)
                        }
                    }
                    EmbeddedSubscriptions.seeds.forEach { seed ->
                        val content = contents[seed.id] ?: return@forEach
                        var existing = items.firstOrNull { it.id == seed.id }
                        // 2026-11-30 通道迁移（12 小时日志反馈专项）：存量种子行
                        // updateUrl 指向大陆不可达/间歇污染通道（pages.dev /
                        // cdn.jsdelivr）——订阅更新 SubscriptionUpdateUrlRequestFailed
                        // 跨 7+ 大陆设备复现。裁决为纯函数（EmbeddedSubscriptions
                        // .migratedUpdateUrl，含单测）：仅精确命中本应用历史种子
                        // URL 才迁移；用户自定义 updateUrl 的同 id 行永不动。
                        // 必须在下方「existing + 内容文件双在即提前返回」之前执行，
                        // 否则健康安装（本迁移的目标人群）永远走不到这里。
                        if (existing != null) {
                            val migratedUrl =
                                EmbeddedSubscriptions.migratedUpdateUrl(seed, existing.updateUrl)
                            if (migratedUrl != null) {
                                withContext(NonCancellable) {
                                    Db.subsItemDao.upsert(existing.copy(updateUrl = migratedUrl))
                                }
                                existing = existing.copy(updateUrl = migratedUrl)
                                EngineEventLogWriter.log(
                                    kind = "subscription_update_url_migrated",
                                    message =
                                        "🧭 内嵌订阅更新通道迁移（id=${seed.id}）：" +
                                            "历史通道在大陆部分运营商网络不可达（订阅更新失败多设备实测），" +
                                            "已切换至大陆可达通道——下次订阅更新生效",
                                )
                                LogUtils.w("Embedded subscription updateUrl migrated: id=${seed.id}")
                            }
                        }
                        if (existing != null && files.readBytes(seed.id) != null) return@forEach
                        val subscription =
                            try {
                                RawSubscriptionParser.parse(content)
                            } catch (e: Exception) {
                                LogUtils.e("Embedded subscription parse failed: ${seed.id}", e)
                                return@forEach
                            }
                        if (subscription.id != seed.id || !SubscriptionIds.isRemote(subscription.id)) {
                            LogUtils.w("Embedded subscription id mismatch: ${subscription.id}")
                            return@forEach
                        }
                        // 8.0.5 修复：内嵌订阅开箱即用。v8.0.5 WebView UI 没有任何订阅
                        // 开关入口，全新安装的种子行若保持默认 enable=false，规则引擎
                        // （RuleGroupSources.usedSubscriptions 过滤 item.enable）将拿到
                        // 零规则——使用报告与引擎日志全空（Redmi/一加全新安装实测症状）。
                        // 两路修复：
                        //  · 新种子行直接 enable=true（开箱即用，与 v8.0.5 发布说明一致）
                        //  · 既有种子行 enable=false 一律拉回 true：v8.0.5 无关闭入口，
                        //    关闭态只可能来自种子缺陷（8.0.4 时代用户显式关闭的会被
                        //    覆盖——8.x 产品语义即三内嵌订阅常开）
                        val item =
                            existing?.copy(enable = true)
                                ?: SubsItem(
                                    id = seed.id,
                                    updateUrl = seed.updateUrl,
                                    order = ++order,
                                    enable = true,
                                )
                        withContext(NonCancellable) {
                            saveLocked(subscription, item, insertItem = existing == null)
                        }
                        if (existing != null && !existing.enable) {
                            LogUtils.w("Embedded subscription re-enabled (8.0.5 fix): id=${seed.id}")
                        }
                        EngineEventLogWriter.log(
                            kind = if (existing == null) "subscription_seeded" else "subscription_reenabled",
                            message = "🧩 内嵌订阅" +
                                (if (existing == null) "已启用" else "自动启用（修复 8.0.5 全新安装订阅未启用的缺陷）") +
                                "：${subscription.name}（id=${seed.id} · ${subscription.apps.size} 款应用）",
                        )
                        LogUtils.i("Embedded subscription seeded: id=${seed.id}")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Seeding failures must not block startup; the update machinery can still
                    // fetch the subscriptions online afterwards.
                    LogUtils.e("Embedded subscription seeding failed", e)
                }
            }
        }

    suspend fun awaitSnapshot(): SubscriptionSnapshot {
        return when (val state = snapshotFlow.first { it !is Loadable.Loading }) {
            Loadable.Loading ->
                throw SubscriptionException(SubscriptionFailureReason.SubscriptionNotLoaded)
            is Loadable.Failure -> throw state.cause
            is Loadable.Ready -> state.value
        }
    }

    /**
     * v2.1.47（#2913 后续轮）：从活动快照中移除一个订阅（状态所有者方法）。
     *
     * snapshotFlow 经 backing-field 对外只读——外部（SubsCategoryControls
     * 用户删除入口）不可直接赋值。本方法与 ensureEmbeddedSubscriptions 内
     * removedSeeds 自动移除的快照同步完全同构（subscriptions/loadErrors/
     * updateErrors 三面同删）；调用方需自行完成持久化删除
     * （[SubscriptionPersistence.delete]）——本方法只管内存态。
     */
    fun removeFromSnapshot(subsId: Long) {
        val snapshot = (snapshotFlow.value as? Loadable.Ready)?.value ?: return
        snapshotFlow.value =
            Loadable.Ready(
                snapshot.copy(
                    subscriptions = snapshot.subscriptions - subsId,
                    loadErrors = snapshot.loadErrors - subsId,
                    updateErrors = snapshot.updateErrors - subsId,
                ),
            )
    }

    suspend fun captureBackup(): SubscriptionBackupSnapshot =
        withContext(Dispatchers.IO) {
            // Initialization needs this same lock; wait for it before acquiring the lock.
            awaitSnapshot()
            updateMutex.withStateLock {
                SubscriptionBackupSnapshot(
                    configuration = SubscriptionConfigStore.capture(),
                    subscriptions = awaitSnapshot().subscriptions.values.toList(),
                )
            }
        }

    /**
     * Keeps backup file changes and compensation exclusive with subscription updates. The block
     * owns the database transaction and uses SubscriptionPersistence directly.
     */
    suspend fun <T> withBackupTransaction(
        subscriptions: List<RawSubscription>,
        block: suspend (List<RawSubscription>) -> T,
    ): T =
        withContext(Dispatchers.IO) {
            updateMutex.withStateLock {
                val previous =
                    snapshotFlow.value.value ?: refreshRawSubscriptions(Db.subsItemDao.queryAll())
                val prepared = subscriptions.map { prepareSubscription(it, previous) }
                // Waiting for an in-flight refresh remains cancellable; an accepted restore
                // completes.
                withContext(NonCancellable) {
                    try {
                        val result = block(prepared)
                        refreshRawSubscriptions(
                            items = Db.subsItemDao.queryAll(),
                            previous = SubscriptionSnapshot(),
                        )
                        result
                    } catch (error: Throwable) {
                        // Compensation can itself fail: publish what is actually readable from
                        // disk.
                        runCatching {
                                refreshRawSubscriptions(
                                    items = Db.subsItemDao.queryAll(),
                                    previous = SubscriptionSnapshot(),
                                )
                            }
                            .exceptionOrNull()
                            ?.let(error::addSuppressed)
                        throw error
                    }
                }
            }
        }

    /** Returns false when enabling requires the user's power warning confirmation. */
    suspend fun requestEnabled(id: Long, enabled: Boolean, confirmed: Boolean = false): Boolean =
        updateMutex.withStateLock {
            val items = Db.subsItemDao.queryAll()
            val item =
                items.firstOrNull { it.id == id }
                    ?: throw SubscriptionException(
                        SubscriptionFailureReason.SubscriptionMissingId,
                        listOf(id.toString()),
                    )
            if (
                enabled &&
                    !confirmed &&
                    SettingsRepository.settings.value.subsPowerWarn &&
                    !item.isLocal
            ) {
                val subscriptions = snapshotFlow.value.value?.subscriptions.orEmpty()
                if (
                    items.any {
                        it.id != id &&
                            it.enable &&
                            !it.isLocal &&
                            subscriptions[it.id]?.hasRule != false
                    }
                ) {
                    return@withStateLock false
                }
            }
            Db.subsItemDao.updateEnable(id, enabled)
            true
        }

    suspend fun saveWithItem(
        subscription: RawSubscription,
        defaultItem: SubsItem,
    ) =
        withContext(Dispatchers.IO) {
            require(subscription.id == defaultItem.id) {
                throw SubscriptionException(
                    SubscriptionFailureReason.SubscriptionItemIdMismatch,
                    listOf(subscription.id.toString(), defaultItem.id.toString()),
                )
            }
            updateMutex.withStateLock {
                val currentItem = Db.subsItemDao.queryAll().find { it.id == subscription.id }
                saveLocked(
                    subscription = subscription,
                    newItem = currentItem ?: defaultItem,
                    insertItem = currentItem == null,
                )
            }
        }

    // Configuration commands share the subscription lock so an update cannot change
    // category membership between validating the displayed snapshot and writing.
    suspend fun <T> withSubscriptionSnapshot(
        expected: RawSubscription,
        action: suspend (RawSubscription) -> T,
    ): T = withSubscriptionSnapshots(listOf(expected)) { action(expected) }

    suspend fun <T> withSubscription(
        id: Long,
        action: suspend (RawSubscription) -> T,
    ): T = updateMutex.withStateLock { action(requireSubscription(id)) }

    suspend fun <T> withSubscriptionSnapshots(
        expected: Collection<RawSubscription>,
        action: suspend () -> T,
    ): T = updateMutex.withStateLock {
        expected.forEach { subscription ->
            val current =
                requireSnapshot(subscription.id).subscriptions[subscription.id]
                    ?: throw SubscriptionException(SubscriptionFailureReason.SubscriptionMissing)
            check(current == subscription) {
                throw SubscriptionException(SubscriptionFailureReason.SubscriptionContentConflict)
            }
        }
        action()
    }

    suspend fun saveCategory(
        expected: RawSubscription,
        categoryKey: Int?,
        name: String,
        description: String,
    ): SubscriptionEditResult<Boolean> =
        editSubscription(expected.id) { current ->
            if (current != expected) {
                SubscriptionEditResult.Rejected(
                    SubscriptionFailureReason.SubscriptionPreviewConflict,
                )
            } else {
                CategoryPolicy.previewEdit(current, categoryKey, name, description)
            }
        }

    suspend fun deleteCategory(expected: RawSubscription, categoryKey: Int): Boolean =
        deleteCategories(expected, setOf(categoryKey))

    suspend fun deleteCategories(expected: RawSubscription, categoryKeys: Set<Int>): Boolean =
        update(expected.id) { current ->
            require(current.isLocal) {
                throw SubscriptionException(
                    SubscriptionFailureReason.RemoteCategoryDeleteUnsupported,
                )
            }
            check(current == expected) {
                throw SubscriptionException(SubscriptionFailureReason.SubscriptionContentConflict)
            }
            current.edit {
                categoryKeys.forEach { categoryKey ->
                    check(removeCategory(categoryKey) != null) {
                        throw SubscriptionException(SubscriptionFailureReason.CategoryMissing)
                    }
                }
            }
        }

    suspend fun update(
        id: Long,
        transform: (RawSubscription) -> RawSubscription,
    ): Boolean =
        withContext(Dispatchers.IO) {
            var changed = false
            updateMutex.withStateLock {
                val current = requireSubscription(id)
                val next = transform(current)
                require(next.id == id) {
                    throw SubscriptionException(
                        SubscriptionFailureReason.SubscriptionIdImmutable,
                        listOf(id.toString(), next.id.toString()),
                    )
                }
                if (next == current) return@withStateLock
                saveLocked(next)
                changed = true
            }
            changed
        }

    suspend fun editSubscription(
        id: Long,
        transform: (RawSubscription) -> SubscriptionEditResult<RawSubscription>,
    ): SubscriptionEditResult<Boolean> =
        withContext(Dispatchers.IO) {
            updateMutex.withStateLock {
                val snapshot =
                    when (val state = snapshotFlow.value) {
                        Loadable.Loading ->
                            return@withStateLock SubscriptionEditResult.Rejected(
                                SubscriptionFailureReason.SubscriptionNotLoadedId,
                                listOf(id.toString()),
                            )
                        is Loadable.Failure -> throw state.cause
                        is Loadable.Ready -> state.value
                    }
                val current =
                    snapshot.subscriptions[id]
                        ?: run {
                            snapshot.loadErrors[id]?.let { throw it }
                            return@withStateLock SubscriptionEditResult.Rejected(
                                SubscriptionFailureReason.SubscriptionMissingId,
                                listOf(id.toString()),
                            )
                        }
                when (val result = transform(current)) {
                    is SubscriptionEditResult.Rejected -> result
                    is SubscriptionEditResult.Success -> {
                        val next = result.value
                        require(next.id == id)
                        val changed = next != current
                        if (changed) saveLocked(next)
                        SubscriptionEditResult.Success(changed)
                    }
                }
            }
        }

    suspend fun delete(vararg subscriptionIds: Long): SubscriptionResult =
        withContext(Dispatchers.IO) {
            if (subscriptionIds.isEmpty()) return@withContext SubscriptionResult.Success()
            var result: SubscriptionResult = SubscriptionResult.Busy
            updateMutex.withStateLock {
                val deletion =
                    try {
                        SubscriptionPersistence.delete(subscriptionIds)
                    } catch (e: SubscriptionPersistence.DeleteException) {
                        LogUtils.e("Subscription deletion failed", e)
                        result =
                            SubscriptionResult.Failure(
                                reason =
                                    when (e.stage) {
                                        SubscriptionPersistence.DeleteStage.File ->
                                            SubscriptionResult.FailureReason.DeleteFile

                                        SubscriptionPersistence.DeleteStage.Database ->
                                            SubscriptionResult.FailureReason.DeleteData
                                    },
                                cause = e,
                            )
                        return@withStateLock
                    }
                if (deletion.count == 0) {
                    result = SubscriptionResult.Success()
                    return@withStateLock
                }
                val snapshot = snapshotFlow.value.value
                if (snapshot != null) {
                    snapshotFlow.value =
                        Loadable.Ready(
                            snapshot.copy(
                                subscriptions = snapshot.subscriptions - deletion.ids,
                                loadErrors = snapshot.loadErrors - deletion.ids,
                                updateErrors = snapshot.updateErrors - deletion.ids,
                            ),
                        )
                }
                LogUtils.i("deleteSubscription", deletion.ids)
                result =
                    SubscriptionResult.Success(
                        kind = SubscriptionResult.SuccessKind.Deleted,
                        count = deletion.count,
                    )
            }
            result
        }

    suspend fun addOrModifyRemote(
        url: String,
        id: Long? = null,
        onStage: suspend (SubscriptionAddStage) -> Unit = {},
    ): SubscriptionResult =
        withContext(Dispatchers.IO) {
            var result: SubscriptionResult = SubscriptionResult.Busy
            val acquired = updateMutex.tryWithStateLock {
                val items = Db.subsItemDao.queryAll()
                if (items.any { it.updateUrl == url && it.id != id }) {
                    result =
                        SubscriptionResult.Failure(SubscriptionResult.FailureReason.DuplicateUrl)
                    return@tryWithStateLock
                }
                if (id != null) {
                    val item = items.first { it.id == id }
                    Db.subsItemDao.update(item.copy(updateUrl = url))
                    result = SubscriptionResult.Success(SubscriptionResult.SuccessKind.Modified)
                    return@tryWithStateLock
                }
                onStage(SubscriptionAddStage.Downloading)
                val subscription =
                    try {
                        fetchRemoteSubscription(
                            url,
                            "Subscription add failed",
                            onParsing = { onStage(SubscriptionAddStage.Parsing) },
                        ) {
                            RawSubscriptionParser.parse(it)
                        }
                    } catch (e: SubscriptionException) {
                        val reason =
                            when (e.reason) {
                                SubscriptionFailureReason.SubscriptionUpdateUrlRequestFailed ->
                                    SubscriptionResult.FailureReason.Download
                                SubscriptionFailureReason.TextParseFailed ->
                                    SubscriptionResult.FailureReason.Parse
                                else -> throw e
                            }
                        result = SubscriptionResult.Failure(reason = reason, cause = e.cause)
                        return@tryWithStateLock
                    }
                onStage(SubscriptionAddStage.Checking)
                if (items.any { it.id == subscription.id }) {
                    result =
                        SubscriptionResult.Failure(SubscriptionResult.FailureReason.AlreadyExists)
                    return@tryWithStateLock
                }
                if (!SubscriptionIds.isRemote(subscription.id)) {
                    result =
                        SubscriptionResult.Failure(
                            reason = SubscriptionResult.FailureReason.InvalidId,
                            detail = subscription.id.toString(),
                        )
                    return@tryWithStateLock
                }
                val newItem =
                    SubsItem(
                        id = subscription.id,
                        updateUrl = url,
                        order = if (items.isEmpty()) 1 else items.maxOf { it.order } + 1,
                    )
                onStage(SubscriptionAddStage.Saving)
                try {
                    withContext(NonCancellable) {
                        saveLocked(subscription, newItem, insertItem = true)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LogUtils.e("Subscription save failed", e)
                    result =
                        SubscriptionResult.Failure(
                            reason = SubscriptionResult.FailureReason.Save,
                            cause = e,
                        )
                    return@tryWithStateLock
                }
                result = SubscriptionResult.Success(SubscriptionResult.SuccessKind.Added)
            }
            if (!acquired) return@withContext SubscriptionResult.Busy
            result
        }

    suspend fun refresh(id: Long? = null): SubscriptionResult =
        withContext(Dispatchers.IO) {
            if (snapshotFlow.value is Loadable.Loading) {
                return@withContext SubscriptionResult.Busy
            }
            var result: SubscriptionResult = SubscriptionResult.Busy
            val acquired = updateMutex.tryWithStateLock {
                refreshing.value = true
                try {
                    val items =
                        try {
                            Db.subsItemDao.queryAll().filter { id == null || it.id == id }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (snapshotFlow.value !is Loadable.Ready) {
                                snapshotFlow.value = Loadable.Failure(e)
                            }
                            throw e
                        }
                    val currentSnapshot = snapshotFlow.value.value
                    val missingItems =
                        if (currentSnapshot == null) {
                            items
                        } else {
                            items.filter { item -> item.id !in currentSnapshot.subscriptions }
                        }
                    val snapshot =
                        refreshRawSubscriptions(
                            items = missingItems,
                            previous = currentSnapshot ?: SubscriptionSnapshot(),
                        )
                    val entries = items.map { item ->
                        UpdateEntry(item, snapshot.subscriptions[item.id])
                    }
                    if (entries.any { !it.subsItem.isLocal } && !isNetworkRequestAllowed()) {
                        result =
                            SubscriptionResult.Failure(
                                SubscriptionResult.FailureReason.NetworkUnavailable,
                            )
                        return@tryWithStateLock
                    }
                    LogUtils.i("开始检测更新")
                    var successCount = 0
                    entries
                        .filter { !it.subsItem.isLocal }
                        .forEach { entry ->
                            try {
                                val subscription = fetchUpdate(entry)
                                if (subscription != null) {
                                    saveLocked(subscription)
                                    successCount++
                                } else {
                                    clearUpdateError(entry.subsItem.id)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                setUpdateError(entry.subsItem.id, e)
                                // v8.0.8：订阅更新失败落库详细通道（诊断「规则为什么一直是旧版」），
                                // 只记异常摘要不记堆栈（堆栈过长且敏感）
                                // v2.1.47（fb200 专项 · #2913）：消息追加 updateUrl 本体——
                                // 漏网种子行（86/233 的历史通道 URL 不在 knownUpdateUrls）的
                                // 确切地址随反馈上传直接可见，下轮即可补全移除清单完成收敛。
                                // 订阅源 URL 为社区公开地址，非敏感信息。
                                runCatching {
                                    EngineEventLogWriter.log(
                                        kind = "subscription_update_failed",
                                        message = "⚠️ 订阅更新失败（id=${entry.subsItem.id}）：${(e.message ?: e.javaClass.simpleName).take(120)} · 源：${entry.subsItem.updateUrl ?: "无"}",
                                        level = 1,
                                    )
                                }
                                val operation =
                                    "Subscription update failed subsId=${entry.subsItem.id}"
                                val failure = e as? SubscriptionException
                                when (failure?.reason) {
                                    SubscriptionFailureReason.SubscriptionUpdateUrlRequestFailed,
                                    SubscriptionFailureReason.TextParseFailed -> Unit
                                    SubscriptionFailureReason.SubscriptionUpdatedIdMismatch ->
                                        LogUtils.w(
                                            "$operation: ${failure.reason} ${failure.arguments}",
                                        )
                                    else -> LogUtils.e(operation, e)
                                }
                            }
                        }
                    result =
                        SubscriptionResult.Success(
                            kind = SubscriptionResult.SuccessKind.Refreshed,
                            count = successCount,
                        )
                    LogUtils.i("结束检测更新")
                } finally {
                    refreshing.value = false
                }
            }
            if (!acquired) return@withContext SubscriptionResult.Busy
            result
        }

    private suspend fun saveLocked(
        subscription: RawSubscription,
        newItem: SubsItem? = null,
        insertItem: Boolean = false,
    ) {
        val id = subscription.id
        val snapshot =
            snapshotFlow.value.value
                ?: refreshRawSubscriptions(
                    items = Db.subsItemDao.queryAll(),
                    previous = SubscriptionSnapshot(),
                )
        val nextSubscription = prepareSubscription(subscription, snapshot)
        SubscriptionPersistence.save(nextSubscription, newItem, insertItem)
        snapshotFlow.value =
            Loadable.Ready(
                snapshot.copy(
                    subscriptions =
                        snapshot.subscriptions.toMutableMap().apply {
                            set(id, nextSubscription)
                        },
                    loadErrors = snapshot.loadErrors.toMutableMap().apply { remove(id) },
                    updateErrors = snapshot.updateErrors.toMutableMap().apply { remove(id) },
                ),
            )
        LogUtils.i("更新订阅文件:id=$id,name=${nextSubscription.name}")
    }

    private fun prepareSubscription(
        subscription: RawSubscription,
        snapshot: SubscriptionSnapshot,
    ): RawSubscription =
        if (
            SubscriptionIds.isLocal(subscription.id) &&
                snapshot.subscriptions[subscription.id]?.version == subscription.version
        ) {
            subscription.copy(
                version = subscription.version + 1,
                apps =
                    subscription.apps
                        .filterIfNotAll { it.groups.isNotEmpty() }
                        .distinctByIfAny { it.id },
            )
        } else {
            subscription
        }

    private fun load(id: Long): RawSubscription {
        return files.load(id)
    }

    private fun refreshRawSubscriptions(
        items: List<SubsItem>,
        previous: SubscriptionSnapshot = snapshotFlow.value.value ?: SubscriptionSnapshot(),
        creationDefaults: SubscriptionDefaults? = null,
    ): SubscriptionSnapshot {
        val subscriptions = previous.subscriptions.toMutableMap()
        val errors = previous.loadErrors.toMutableMap()
        items.forEach { item ->
            try {
                // Only initialization may create absent built-in files. Existing bytes, including
                // Android recovery files and user names, always take precedence over defaults.
                val initialName =
                    when (item.id) {
                        SubscriptionIds.LOCAL -> creationDefaults?.localName
                        SubscriptionIds.LOCAL_HTTP -> creationDefaults?.memoryName
                        else -> null
                    }
                if (initialName != null && files.readBytes(item.id) == null) {
                    files.write(RawSubscription(item.id, initialName, 0))
                }
                subscriptions[item.id] = load(item.id)
                errors.remove(item.id)
            } catch (e: Exception) {
                errors[item.id] = e
            }
        }
        val nextSnapshot =
            previous.copy(
                subscriptions = subscriptions,
                loadErrors = errors,
            )
        snapshotFlow.value = Loadable.Ready(nextSnapshot)
        return nextSnapshot
    }

    suspend fun dismissUpdateError(id: Long, error: Exception) {
        updateMutex.withStateLock {
            if (snapshotFlow.value.value?.updateErrors?.get(id) === error) {
                clearUpdateError(id)
            }
        }
    }

    private fun clearUpdateError(id: Long) {
        val snapshot = snapshotFlow.value.value ?: return
        if (id !in snapshot.updateErrors) return
        snapshotFlow.value =
            Loadable.Ready(
                snapshot.copy(
                    updateErrors = snapshot.updateErrors.toMutableMap().apply { remove(id) },
                ),
            )
    }

    private fun setUpdateError(id: Long, error: Exception) {
        val snapshot = snapshotFlow.value.value ?: return
        snapshotFlow.value =
            Loadable.Ready(
                snapshot.copy(
                    updateErrors = snapshot.updateErrors.toMutableMap().apply { set(id, error) },
                ),
            )
    }

    private fun requireSnapshot(id: Long): SubscriptionSnapshot {
        return when (val state = snapshotFlow.value) {
            Loadable.Loading ->
                throw SubscriptionException(
                    SubscriptionFailureReason.SubscriptionNotLoadedId,
                    listOf(id.toString()),
                )

            is Loadable.Failure -> throw state.cause
            is Loadable.Ready -> state.value
        }
    }

    private fun requireSubscription(id: Long): RawSubscription {
        val snapshot = requireSnapshot(id)
        return snapshot.subscriptions[id]
            ?: throw (snapshot.loadErrors[id]
                ?: SubscriptionException(
                    SubscriptionFailureReason.SubscriptionMissingId,
                    listOf(id.toString()),
                ))
    }

    private suspend fun fetchUpdate(entry: UpdateEntry): RawSubscription? {
        val item = entry.subsItem
        val current = entry.subscription
        val itemUpdateUrl = item.updateUrl ?: return null
        if (!SubscriptionIds.isRemote(item.id)) return null
        val checkUrl =
            current?.checkUpdateUrl?.let { check ->
                runCatching { URI(itemUpdateUrl).resolve(check).toString() }.getOrNull()
            }
        if (checkUrl != null) {
            val operation = "Subscription version check failed subsId=${item.id}"
            try {
                val version =
                    fetchRemoteSubscription(checkUrl, operation) {
                        SubscriptionJson.json.decodeFromJson5String<SubsVersion>(it)
                    }
                if (version.id == current.id && version.version <= current.version) return null
            } catch (e: CancellationException) {
                throw e
            } catch (_: SubscriptionException) {
                // A failed version check falls back to fetching the full subscription.
            } catch (e: Exception) {
                LogUtils.e(operation, e)
            }
        }
        /* v2.1.56（#3377 实锤·订阅自动同步可靠性）：主 URL 失败按镜像链回退
         *（EmbeddedSubscriptions.updateFallbackUrls 纯函数裁决——仅现行/历史
         * 种子 URL 享受，用户自定义 URL 永不替换）。版本探测（checkUrl）失败
         * 本就回退全量拉取——此处覆盖全量拉取本身的网络面。 */
        val subscription =
            try {
                fetchRemoteSubscription(itemUpdateUrl, "Subscription update failed subsId=${item.id}") {
                    RawSubscriptionParser.parse(it)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (primary: Exception) {
                val mirrors = EmbeddedSubscriptions.updateFallbackUrls(itemUpdateUrl)
                if (mirrors.isEmpty()) throw primary
                var last: Exception = primary
                for (mirror in mirrors) {
                    try {
                        val viaMirror =
                            fetchRemoteSubscription(mirror, "Subscription update mirror subsId=${item.id}") {
                                RawSubscriptionParser.parse(it)
                            }
                        LogUtils.w(
                            "订阅更新经镜像回退成功（id=${item.id}）：主通道失败，改用 ${mirror.substringBefore("@main")}",
                        )
                        EngineEventLogWriter.log(
                            kind = "subscription_update_mirror",
                            level = 0,
                            message = "🪞 订阅更新经镜像回退成功（id=${item.id}）——主通道不可达，已改用 jsDelivr 备用域自动同步",
                        )
                        return@fetchUpdate viaMirror
                    } catch (e: CancellationException) {
                        throw e
                    } catch (mirrorFail: Exception) {
                        last = mirrorFail
                    }
                }
                throw last
            }
        if (subscription.id != item.id) {
            throw SubscriptionException(
                SubscriptionFailureReason.SubscriptionUpdatedIdMismatch,
                listOf(subscription.id.toString(), item.id.toString()),
            )
        }
        if (current != null && subscription.version <= current.version) {
            LogUtils.i(
                "Subscription version did not advance: ${item.id}",
                "${current.version} -> ${subscription.version}",
            )
            return null
        }
        return subscription
    }
}

private data class UpdateEntry(val subsItem: SubsItem, val subscription: RawSubscription?)

private suspend fun <T> fetchRemoteSubscription(
    url: String,
    operation: String,
    onParsing: suspend () -> Unit = {},
    @CallSite loc: String = "",
    parse: (String) -> T,
): T {
    val text =
        try {
            NetworkClients.client.get(url) { expectSuccess = true }.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logNetworkFailure(operation, e, loc = loc)
            throw SubscriptionException(
                SubscriptionFailureReason.SubscriptionUpdateUrlRequestFailed,
                cause = e,
            )
        }
    onParsing()
    return try {
        parse(text)
    } catch (e: Exception) {
        val detail =
            when (e) {
                is SubscriptionParseException -> "path=${e.path} ${logText(e.detail)}"
                is Json5ParseException,
                is SerializationException -> "invalid response"
                else -> throw e
            }
        LogUtils.w("$operation: $detail", loc = loc)
        throw SubscriptionException(SubscriptionFailureReason.TextParseFailed, cause = e)
    }
}

@Serializable private data class SubsVersion(val id: Long, val version: Int)

private fun <T> List<T>.filterIfNotAll(predicate: (T) -> Boolean): List<T> =
    if (all(predicate)) this else filter(predicate)

private fun <T, K> List<T>.distinctByIfAny(selector: (T) -> K): List<T> =
    distinctBy(selector).let { if (it.size == size) this else it }

enum class SubscriptionAddStage {
    Downloading,
    Parsing,
    Checking,
    Saving,
}
