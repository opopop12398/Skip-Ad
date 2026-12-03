package li.gkd.app.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * v2.1.1 在途共享器回归（用户指令「优化提速版本更新后的版本弹窗」——
 * 启动预热与 JS 首问共享同一次清单检查）：
 *
 * 1. 在途共享：预热发起后未完成期间，后续 start 加入同一 Deferred——拉取块只执行一次；
 * 2. 完成即出清：成功完成后再次 start 全新执行（手动检查/重试永远新鲜）；
 * 3. 失败出清 + 如实重抛：预热失败不残留毒 deferred，下次全新发起；
 * 4. @tag 相加速通道：ghfast/gh-proxy 代理 raw @tag URL 进入首相候选
 *    （大陆 jsDelivr 污染时首见横幅不再等整相超时）。
 */
class InFlightShareTest {
    private fun scope() = CoroutineScope(Dispatchers.Default + SupervisorJob())

    @Test
    fun inFlightIsSharedWhileRunning() = runBlocking {
        val share = InFlightShare<String>()
        val sc = scope()
        var runs = 0
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val first = share.start(sc) {
            runs++
            gate.await() // 挂起直到测试放行——在途窗口
            "result-1"
        }
        val second = share.start(sc) {
            runs++
            "result-2" // 若被误执行会返回不同值
        }
        val third = share.start(sc) { "result-3" }
        delay(50) // 三次 start 全部进入在途窗口
        gate.complete(Unit)
        assertEquals("result-1", first.await())
        assertEquals("result-1", second.await(), "在途共享：第二个调用拿到第一个的结果")
        assertEquals("result-1", third.await(), "在途共享：第三个调用同样共享")
        assertEquals(1, runs, "拉取块只执行一次: $runs")
    }

    @Test
    fun completedShareStartsFreshRun() = runBlocking {
        val share = InFlightShare<String>()
        val sc = scope()
        var runs = 0
        val r1 = share.start(sc) { runs++; "first" }
        assertEquals("first", r1.await())
        delay(50) // invokeOnCompletion 出清窗口
        val r2 = share.start(sc) { runs++; "second" }
        assertEquals("second", r2.await(), "完成后不共享旧结果——全新发起")
        assertEquals(2, runs)
    }

    @Test
    fun failedShareClearsAndNextRunIsFresh() = runBlocking {
        val share = InFlightShare<String>()
        val sc = scope()
        var runs = 0
        val r1 = share.start(sc) { runs++; throw IllegalStateException("offline") }
        assertFailsWith<IllegalStateException> { r1.await() }
        delay(50) // 失败出清窗口
        val r2 = share.start(sc) { runs++; "recovered" }
        assertEquals("recovered", r2.await(), "失败不残留毒 deferred——下次全新发起")
        assertEquals(2, runs)
    }

    @Test
    fun concurrentStartsJoinSingleFlight() = runBlocking {
        val share = InFlightShare<Int>()
        val sc = scope()
        var runs = 0
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        sc.launch { share.start(sc) { runs++; gate.await(); 42 }.await() }
        delay(20)
        val joiners = (0 until 8).map { sc.async { share.start(sc) { runs++; 42 }.await() } }
        delay(30)
        gate.complete(Unit)
        joiners.forEach { assertEquals(42, it.await()) }
        assertEquals(1, runs, "8 个并发加入者共享同一次在途拉取: $runs")
    }

    /** @tag 相加速通道：代理 raw @tag URL 形态与 jsDelivr @tag 并列进首相。 */
    @Test
    fun tagFastLaneUrlsAreWellFormed() {
        val proxiedGhfast = AppLinks.stableUpdateTagUrlProxied(AppLinks.UpdateTagProbeHostGhfast, "v2.1.1")
        val proxiedGhProxy = AppLinks.stableUpdateTagUrlProxied(AppLinks.UpdateTagProbeHostGhProxy, "v2.1.1")
        assertEquals(
            "https://ghfast.top/https://raw.githubusercontent.com/xiaobaiba999/Skip-Ad/v2.1.1/update/latest.json",
            proxiedGhfast,
        )
        assertEquals(
            "https://gh-proxy.com/https://raw.githubusercontent.com/xiaobaiba999/Skip-Ad/v2.1.1/update/latest.json",
            proxiedGhProxy,
        )
        // 与既有 jsDelivr @tag 通道同清单路径（tag ref 不可变键语义一致）
        val jsdelivr = AppLinks.stableUpdateTagUrl(AppLinks.UpdateTagProbeHostGcore, "v2.1.1")
        assertTrue(jsdelivr.endsWith("/xiaobaiba999/Skip-Ad@v2.1.1/update/latest.json"), jsdelivr)
        assertTrue(proxiedGhfast.contains("/Skip-Ad/v2.1.1/update/latest.json"), "代理链同 tag ref")
    }
}
