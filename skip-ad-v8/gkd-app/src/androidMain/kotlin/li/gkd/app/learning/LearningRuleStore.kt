package li.gkd.app.learning

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import li.gkd.db.SubscriptionIds
import li.gkd.db.SubscriptionConfigStore
import li.gkd.app.app
import li.gkd.app.logging.LogUtils
import li.gkd.app.settings.SettingsRepository
import li.gkd.app.record.EngineEventLogWriter
import li.gkd.app.state.Loadable
import li.gkd.app.subscription.SubscriptionEditResult
import li.gkd.app.subscription.SubscriptionRepository
import li.gkd.app.subscription.readableReason
import li.gkd.db.Db
import java.io.File

/**
 * 学习规则的持久层：规则的匹配与落点全部以 GKD 原生组形态存入本地订阅 #−2
 * （引擎统一调度，保存即生效）；学习元数据（身份/分类/备注/应用名）存侧车索引
 * `learning-rules.json`，按 (包名, 组 key) 关联。
 *
 * 对应参考实现 Store/GkdRuleDocument 的本机规则库职责：upsert / 编辑 / 删除 /
 * 读回全部经由 [GkdRuleDocument]（原生文档层），这里只负责「文档 ↔ 本地订阅」映射。
 */
internal object LearningRuleStore {
    private const val FILE = "learning-rules.json"
    private val lock = Any()
    private val mutex = Mutex()
    /** 规则变更序号（保存/编辑/删除后 +1，界面据此重新读取）。 */
    val revision = MutableStateFlow(0L)
    private val pretty = Json { ignoreUnknownKeys = true; prettyPrint = true }

    /** 侧车索引：pkg → (groupKey → `_learned` 元数据)。 */
    private fun metaFile(): File = File(app.noBackupFilesDir, FILE)

    private fun readMeta(): MutableMap<String, MutableMap<Int, JsonObject>> {
        val file = metaFile()
        if (!file.isFile) return mutableMapOf()
        return runCatching {
            val root = pretty.parseToJsonElement(file.readText()).jsonObject
            val result = mutableMapOf<String, MutableMap<Int, JsonObject>>()
            root["apps"]?.jsonObject?.forEach { (pkg, groups) ->
                result[pkg] = groups.jsonObject.entries.associateTo(mutableMapOf()) { (it.key.toIntOrNull() ?: -1) to it.value.jsonObject }
            }
            result
        }.getOrDefault(mutableMapOf())
    }

    private fun writeMeta(meta: Map<String, Map<Int, JsonObject>>) {
        val file = metaFile()
        val root = JsonObject(mapOf("apps" to JsonObject(meta.filter { it.value.isNotEmpty() }.mapValues { (_, groups) ->
            JsonObject(groups.entries.associate { it.key.toString() to it.value as kotlinx.serialization.json.JsonElement })
        })))
        val staged = File(file.parentFile, "$FILE.new")
        try {
            staged.writeText(pretty.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), root))
            java.nio.file.Files.move(staged.toPath(), file.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally {
            if (staged.isFile) staged.delete()
        }
    }

    private fun localSnapshot() =
        when (val state = SubscriptionRepository.snapshotFlow.value) {
            is Loadable.Ready -> state.value.subscriptions[SubscriptionIds.LOCAL]
            else -> null
        }

    private fun localOrThrow() = localSnapshot() ?: throw IllegalStateException("订阅库未就绪，请过几秒再试")

    /** 本地订阅里带学习元数据的组 → 原生文档（元数据以 `_learned` 挂回各规则对象）。 */
    private fun document(): JsonObject {
        val sub = localSnapshot() ?: return GkdRuleDocument.empty()
        val meta = synchronized(lock) { readMeta() }
        val apps = sub.apps.mapNotNull { app ->
            val learned = meta[app.id].orEmpty()
            val groups = app.groups.filter { it.key in learned }.map { group ->
                val obj = group.cacheJsonObject
                val rules = (obj["rules"] as? JsonArray).orEmpty().map { entry ->
                    val r = entry as? JsonObject ?: JsonObject(mapOf("matches" to entry))
                    JsonObject(r + ("_learned" to learned.getValue(group.key)))
                }
                JsonObject(obj + ("rules" to JsonArray(rules)))
            }
            if (groups.isEmpty()) null
            else JsonObject(mapOf("id" to JsonPrimitive(app.id), "groups" to JsonArray(groups)))
        }
        return JsonObject(GkdRuleDocument.empty() + ("apps" to JsonArray(apps)))
    }

    /** 读回全部学习规则（原生订阅快照 + 侧车索引）。 */
    fun loadRules(): List<LearnedRule> =
        synchronized(lock) { runCatching { GkdRuleDocument.load(document()).models }.getOrElse { emptyList() } }

    fun isLearnedGroup(pkg: String, groupKey: Int): Boolean =
        synchronized(lock) { readMeta()[pkg]?.containsKey(groupKey) == true }

    private suspend fun ensureLocalEnabled(): Boolean =
        try {
            val item = Db.subsItemDao.queryAll().firstOrNull { it.id == SubscriptionIds.LOCAL } ?: return false
            if (!item.enable) SubscriptionRepository.requestEnabled(SubscriptionIds.LOCAL, true)
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }

    /** 文档中该应用的全部学习组 → 原子替换本地订阅中该应用的全部学习组，并重写索引。 */
    private suspend fun applyDocument(next: JsonObject, pkg: String) {
        val appJson = next["apps"]?.jsonArray?.firstOrNull {
            it.jsonObject["id"]?.jsonPrimitive?.content == pkg
        }?.jsonObject
        val oldKeys: Set<Int> = synchronized(lock) { readMeta()[pkg].orEmpty().keys }
        val emptyAfterRemove = appJson == null && localGroupsCount(pkg) <= oldKeys.size
        val result = SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { sub ->
            sub.editResult {
                if (oldKeys.isNotEmpty()) removeAppGroups(pkg, removeAppIfEmpty = emptyAfterRemove) { it.key in oldKeys }
                if (appJson != null) mergeApp(li.gkd.app.subscription.RawSubscriptionParser.parseApp(appJson))
                else SubscriptionEditResult.Success(Unit)
            }
        }
        when (result) {
            is SubscriptionEditResult.Rejected -> throw IllegalStateException("保存被拒绝：${result.readableReason()}")
            is SubscriptionEditResult.Success<*> -> Unit
        }
        // 组 key 可能被编辑器归一化：以实际落库的组为准重写索引
        val saved = localOrThrow().getApp(pkg).groups
        val updated = mutableMapOf<Int, JsonObject>()
        val incoming = appJson?.get("groups")?.jsonArray.orEmpty()
        for (entry in incoming) {
            val group = entry.jsonObject
            val name = group["name"]?.jsonPrimitive?.contentOrNull ?: continue
            val target = saved.firstOrNull { it.name == name } ?: continue
            val metaList = (group["rules"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.get("_learned") as? JsonObject }
            if (metaList.size == 1) updated[target.key] = metaList.single()
        }
        synchronized(lock) {
            val meta = readMeta()
            if (updated.isEmpty()) meta.remove(pkg) else meta[pkg] = updated
            writeMeta(meta)
        }
        if (updated.isNotEmpty() && !ensureLocalEnabled()) throw IllegalStateException("本地订阅未初始化，请稍后重试")
    }

    private fun localGroupsCount(pkg: String): Int = localSnapshot()?.getApp(pkg)?.groups?.size ?: 0

    private fun appNameOf(pkg: String): String = runCatching {
        val context = li.gkd.app.app
        context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    /** 规则是否处于启用状态（订阅项 + 应用级 + 组开关 + 用户覆写 + 白名单，与引擎消费侧同一口径）。 */
    suspend fun isEnabled(rule: LearnedRule): Boolean {
        if (rule.pkg in SettingsRepository.blockMatchAppList.value) return false
        val snapshot = localSnapshot() ?: return false
        val group = snapshot.getApp(rule.pkg).groups.firstOrNull { it.key == rule.groupKey } ?: return false
        if (!group.valid) return false
        val config = runCatching { SubscriptionConfigStore.capture() }.getOrNull() ?: return false
        val local = config.subsItems.firstOrNull { it.id == SubscriptionIds.LOCAL } ?: return false
        if (!local.enable) return false
        if (config.appConfigs.any {
                it.subsId == SubscriptionIds.LOCAL && it.appId == rule.pkg && !it.enable
            }) return false
        val override = config.appGroupConfigs
            .firstOrNull { it.subsId == SubscriptionIds.LOCAL && it.appId == rule.pkg && it.groupKey == rule.groupKey }?.enable
        return override ?: group.enable ?: true
    }

    /**
     * 新增或替换一条学习规则（统一入口）：分配稳定组 key 与唯一组名 →
     * 原生文档 upsert（保留首次创建时间）→ 写入本地订阅并确保启用。
     */
    suspend fun upsert(input: LearnedRule): LearnedRule = withContext(Dispatchers.IO) {
        require(input.source == RuleSource.USER || input.source == RuleSource.LEARNED)
        mutex.withLock {
            val doc = document()
            val loaded = GkdRuleDocument.load(doc).models
            val sameId = loaded.firstOrNull { it.pkg == input.pkg && it.id == input.id && it.source == input.source }
            // 快照重拍同一目标：更新旧规则而不是叠出第二条（重复规则会并发点击/互相耗尽配额）。
            val sameTarget = if (sameId == null && input.source == RuleSource.LEARNED) {
                GkdRuleDocument.snapshotTargetKey(input)?.let { key ->
                    loaded.firstOrNull {
                        it.pkg == input.pkg && it.source == RuleSource.LEARNED &&
                            GkdRuleDocument.snapshotTargetKey(it) == key
                    }
                }
            } else null
            val existing = sameId ?: sameTarget
            val updatingTarget = existing != null && existing.id != input.id
            val groups = localOrThrow().getApp(input.pkg).groups
            val learned = loaded.filter { it.pkg == input.pkg }
            val key = existing?.groupKey ?: ((groups.maxOfOrNull { it.key } ?: 0) + 1)
            val taken = groups.map { it.name }.toMutableSet() + learned.map { it.groupName }
            val base = input.note.ifBlank { "快照规则" }
            var name = if (existing != null) existing.groupName else base
            if (existing == null) {
                var n = 2
                while (name in taken) { name = "$base $n"; n++ }
            }
            // 规则对象可能来自临时文档（选点页）：组定义一律以本库分配的 key / 唯一组名为准，
            // 规则本体载荷原样保留（表单编辑的全部原生字段不丢）。
            val groupJson = existing?.nativeGroupJson ?: kotlinx.serialization.json.JsonObject(
                mapOf("key" to JsonPrimitive(key), "name" to JsonPrimitive(name), "enable" to JsonPrimitive(true))
            ).toString()
            // 快照学习规则与手动规则共用同一套落库/校验链（v2.1.75 #3631）。
            val rule = input.copy(
                id = existing?.id ?: input.id,
                groupKey = existing?.groupKey ?: key, groupName = existing?.groupName ?: name,
                nativeGroupJson = groupJson, nativeGroupIndex = existing?.nativeGroupIndex ?: 0, nativeRuleIndex = existing?.nativeRuleIndex ?: 0,
                appName = input.appName.ifBlank { appNameOf(input.pkg) },
            )
            val next = GkdRuleDocument.upsertLocal(doc, rule, System.currentTimeMillis())
            applyDocument(next, input.pkg)
            val saved = GkdRuleDocument.load(document()).models.firstOrNull {
                it.pkg == rule.pkg && it.id == rule.id && it.source == rule.source
            } ?: throw IllegalStateException("规则已写入，但读回失败，请到自定义名单检查")
            if (existing == null || updatingTarget) {
                // v2.1.76：新增规则首次落库即生效——组 key 可能复用已删除旧规则的 key，
                // 或该应用曾批量关闭过本地订阅规则；历史禁用覆写若不清掉，引擎会把
                // 新快照规则静默过滤（界面/日志显示已保存，实际永不执行）。
                // 与参考实现「确认规则即授权」对齐：显式开启该应用在本订阅下的匹配；
                // 白名单（SettingsRepository.blockMatchAppList）仍独立，不在此解除。
                runCatching {
                    SubscriptionConfigStore.updateAppGroupConfig(SubscriptionIds.LOCAL, saved.pkg, saved.groupKey) {
                        it.copy(enable = null)
                    }
                    SubscriptionConfigStore.setAppEnabled(SubscriptionIds.LOCAL, saved.pkg, true)
                }.onFailure { LogUtils.w("learning_rule_override_cleanup_failed: ${it.message}") }
            }
            revision.value += 1
            EngineEventLogWriter.log(
                kind = "learned_rule_saved",
                message = "${if (saved.source == RuleSource.LEARNED) "🧠 快照学习规则已保存" else "🧠 自定义规则已保存（手动）"}：${saved.groupName}（${saved.pkg} · ${saved.skipType.ifBlank { "未分类" }} · 保险丝 ${saved.nativeActionCdMs ?: 1000}ms/${saved.nativeActionMaximum ?: "不限"}）——GKD 组直接入本地订阅，引擎统一调度",
            )
            saved
        }
    }

    /**
     * 手动创建自定义规则（v2.1.75 #3631/#3633）：不依赖快照采集，支持
     * 选择器 / 文案 / 控件 ID 或「强制坐标点击」屏幕百分比（0-100）。
     * 复用同一 GKD 原生校验链并立即生效。
     */
    suspend fun createManual(
        pkg: String,
        appName: String,
        edit: GkdRuleDocument.CustomEdit,
    ): LearnedRule {
        val rule = GkdRuleDocument.newManualRule(pkg, appName.ifBlank { appNameOf(pkg) }, edit, System.currentTimeMillis())
        return upsert(rule)
    }

    /** 编辑（[edit] = null 表示删除）一条本机规则；原生载荷冲突时拒绝。 */
    suspend fun changeCustom(original: LearnedRule, edit: GkdRuleDocument.CustomEdit?): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val doc = document()
            val next = GkdRuleDocument.changeCustom(doc, original, edit)
            applyDocument(next, original.pkg)
            if (edit == null) {
                // 删除后清掉该组的历史启停覆写，避免复用同一组 key 的新规则继承旧禁用态。
                runCatching {
                    SubscriptionConfigStore.updateAppGroupConfig(SubscriptionIds.LOCAL, original.pkg, original.groupKey) {
                        it.copy(enable = null)
                    }
                }.onFailure { LogUtils.w("learning_rule_override_cleanup_failed: ${it.message}") }
                LogUtils.i("learning_rule_deleted id=${original.id}")
            }
            revision.value += 1
            true
        }
    }

}
