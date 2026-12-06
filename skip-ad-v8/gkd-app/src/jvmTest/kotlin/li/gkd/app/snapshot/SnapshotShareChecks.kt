package li.gkd.app.snapshot

import androidx.lifecycle.ViewModelStore
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import li.gkd.app.platform.PlatformResult
import li.gkd.app.storage.AppStorageLayout
import li.gkd.app.storage.FileSource
import li.gkd.app.ui.snapshot.SnapshotPlatformActions
import li.gkd.app.ui.snapshot.SnapshotViewModel
import li.gkd.db.Db
import li.gkd.db.Snapshot

/** Uses the integration test's real application lifetime and isolated snapshot storage. */
suspend fun assertSnapshotSharing(layout: AppStorageLayout) =
    withContext(Dispatchers.Main) {
        val targets = (2L..4L).map { Snapshot(it, "share.test", null, 1, 1, false) }
        // v2.1.15 确定性夹具：高熵 PNG（~0.7MB，压缩后仍高熵）——每次归档制备的
        // withContext(IO) 跳转都是数十毫秒级真实 IO，确保分享协程必然在制备中途
        // 挂起（见下方取消场景的确定性论证；原 1×1 像素夹具下 IO 微秒级完成，
        // Main.immediate 未分发内联级联可整体跑完分享，是竞态载体）。
        val noiseImage =
            java.awt.image.BufferedImage(512, 512, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val noiseRandom = java.util.Random(0x5EED)
        noiseImage.setRGB(
            0,
            0,
            512,
            512,
            IntArray(512 * 512) { noiseRandom.nextInt() },
            0,
            512,
        )
        val noisePng =
            java.io.ByteArrayOutputStream().also {
                javax.imageio.ImageIO.write(noiseImage, "png", it)
            }.toByteArray()
        targets.forEach { snapshot ->
            Db.snapshotDao.insert(snapshot)
            layout.snapshot.resolve("${snapshot.id}").apply {
                mkdirs()
                resolve("${snapshot.id}.json").writeText("{\"id\":${snapshot.id}}")
                resolve("${snapshot.id}.png").writeBytes(noisePng)
            }
        }
        val cacheBefore = layout.sharedCache.listFiles().orEmpty().toSet()
        try {
            // Multiple same-named archives remain distinct, readable, and retained after handoff.
            val shared = mutableListOf<File>()
            withShareViewModel { vm ->
                vm.shareSnapshots(
                    targets,
                    SharePlatform { files ->
                        assertEquals(targets.size, vm.shareProgress.value?.completed)
                        assertEquals(1, files.map { it.name }.distinct().size)
                        files.zip(targets).forEach { (file, snapshot) ->
                            ZipFile(file).use { zip ->
                                assertEquals(
                                    "{\"id\":${snapshot.id}}",
                                    zip.getInputStream(zip.getEntry("${snapshot.id}.json"))
                                        .reader()
                                        .readText(),
                                )
                                assertTrue(zip.getEntry("${snapshot.id}.png") != null)
                            }
                        }
                        shared.addAll(files)
                        PlatformResult.Success(Unit)
                    },
                )
                awaitShare(vm)
            }
            assertEquals(3, shared.size)
            assertTrue(shared.all { it.isFile })
            shared.forEach { SnapshotStore.deleteArchive(it) }

            // A launch failure or unsupported platform must release every prepared ZIP.
            for (failLaunch in listOf(false, true)) {
                withShareViewModel { vm ->
                    vm.shareSnapshots(
                        targets,
                        SharePlatform {
                            if (failLaunch) throw IOException("share chooser failed")
                            PlatformResult.Unsupported
                        },
                    )
                    awaitShare(vm)
                }
                assertEquals(cacheBefore, layout.sharedCache.listFiles().orEmpty().toSet())
            }

            // A later incomplete snapshot aborts the whole batch, including earlier complete
            // archives.
            val missing = targets.last()
            val image = layout.snapshot.resolve("${missing.id}/${missing.id}.png")
            val bytes = image.readBytes()
            image.delete()
            try {
                withShareViewModel { vm ->
                    vm.shareSnapshots(
                        targets,
                        SharePlatform { throw AssertionError("Must not share a partial batch") },
                    )
                    awaitShare(vm)
                }
                assertEquals(cacheBefore, layout.sharedCache.listFiles().orEmpty().toSet())
            } finally {
                image.writeBytes(bytes)
            }

            // Both explicit cancellation and navigation-entry disposal clean already prepared
            // files without ever invoking the platform.
            for (dispose in listOf(false, true)) {
                val owner = ViewModelStore()
                val vm = SnapshotViewModel().also { owner.put("snapshot", it) }
                var launched = false
                try {
                    // v2.1.15 竞态终局根治（v2.1.14 环境性说明的分享竞态）：高熵夹具
                    // 保证首个归档制备在 withContext(IO) 上真实挂起——微秒级的
                    // Main.immediate 未分发事件循环必然空转退出，首个 shareSnapshots
                    // 调用返回时分享仍处于制备中，随后在 EDT 上同步取消/销毁是纯
                    // 单线程因果序，不存在任何 CPU 竞态。原「取消协程抢在移交前」
                    // 形态在 2 核沙箱下被并行饥饿系统性击败（EDT 内联级联 + IO 工人
                    // 占满双核：platform 仍被调用假红，或取消协程错过 StateFlow 窗口
                    // 后 cancel.join 永久挂起）。
                    vm.shareSnapshots(
                        targets,
                        SharePlatform {
                            launched = true
                            PlatformResult.Success(Unit)
                        },
                    )
                    if (dispose) owner.clear() else vm.cancelShare()
                    awaitShare(vm)
                    assertFalse(launched)
                    assertEquals(cacheBefore, layout.sharedCache.listFiles().orEmpty().toSet())
                } finally {
                    owner.clear()
                }
            }

            // A repeated request cannot start a second preparation while the first is active.
            // v2.1.15 确定性重构：首个分享钉在移交点（平台 awaitCancellation 挂起），
            // progress 必然非空——二次请求被守卫拒绝不再依赖 EDT 调度时序（原形态下
            // 首个分享可整体完成于两次调用之间，守卫合法放行触发 "Duplicate share"，
            // 且取消协程错过窗口后 cancel.join 永久挂起）。
            run {
                val owner = ViewModelStore()
                val vm = SnapshotViewModel().also { owner.put("snapshot", it) }
                try {
                    vm.shareSnapshots(targets, SharePlatform { awaitCancellation() })
                    vm.shareSnapshots(
                        targets,
                        SharePlatform { throw AssertionError("Duplicate share") },
                    )
                    vm.cancelShare()
                    awaitShare(vm)
                    assertEquals(cacheBefore, layout.sharedCache.listFiles().orEmpty().toSet())
                } finally {
                    owner.clear()
                }
            }
        } finally {
            targets.forEach { SnapshotStore.delete(it) }
        }
    }

private suspend fun awaitShare(vm: SnapshotViewModel) {
    withTimeout(10_000) { vm.shareProgress.first { it == null } }
}

private suspend fun withShareViewModel(block: suspend (SnapshotViewModel) -> Unit) {
    val owner = ViewModelStore()
    try {
        block(SnapshotViewModel().also { owner.put("snapshot", it) })
    } finally {
        owner.clear()
    }
}

private class SharePlatform(
    private val onShare: suspend (List<File>) -> PlatformResult<Unit>,
) : SnapshotPlatformActions {
    override suspend fun share(files: List<File>) = onShare(files)

    override suspend fun ensureSavePermission(): Boolean = error("Sharing needs no save permission")

    override suspend fun save(file: File): PlatformResult<Boolean> = error("Not saving")

    override suspend fun pickImage(): FileSource? = error("Not picking")
}
