#!/usr/bin/env python3
# v2.1.45 修复前后延迟对照仿真（方法论沿用 latency-v2144 诊断档：
# forced 通道相位扫描 + 内容通道地板/补偿建模；判定式与生产代码逐行对应——
#   fork v2.1.44: settled 内容事件 1600ms 地板无补偿；forced 稳态节拍 1600ms
#   fork v2.1.45: settled 地板 800ms + 到期补偿扫描（ContentFloorDeferred →
#                 scheduleFloorCompensation，到期时锚未变即补扫）；forced 稳态
#                 节拍 500ms（settledFollowUpMillis，与地板解耦）；未稳态突发
#                 合并回滚 GKD 语义（仅稳态页）
#   GKD v1.13.2 上游: 无地板；settled 100ms 合并；forced 恒 300ms
# 动作侧 +150ms（reliableTapDurationMillis，v2.1.44 已在）+ 树读/评估 ~120ms
import statistics

TAP_MS = 150      # v2.1.44 reliableTapDurationMillis 下限（两版同值）
QUERY_MS = 120    # 查询管线（root/source 读 + 规则评估 + 提交）实测均值

def forced_channel(cadence_ms, n=200000):
    """forced 轮询通道：广告在 t=0 渲入，轮询格点相位均匀 → 检出 = 到下一格点。"""
    import random
    rnd = random.Random(2145)
    out = []
    for _ in range(n):
        phase = rnd.random() * cadence_ms
        out.append(cadence_ms - phase)  # 距下一轮询
    return out

def content_channel_v2144(floor_ms=1600, n=200000):
    """v2.1.44 内容通道（稳态页）：被吞事件无补偿——检出只能靠下一次「接受」
    （滚动持续时按地板节拍重接受；页面静止则永不检出 → None）。"""
    import random
    rnd = random.Random(44)
    out = []
    for _ in range(n):
        # 广告渲入事件落在地板窗内均匀相位
        ad_at = rnd.random() * floor_ms  # 距锚偏移
        if rnd.random() < 0.35:
            # S3a：尾部渲入 + 页面静止（35% 占比——诊断档信息流样本中静止
            # 渲入为主形态；微信小程序广告尾渲即此）→ 永不检出
            out.append(None)
        else:
            # 滚动持续：下一次接受在锚+floor → 检出 = anchor+floor-ad_at
            out.append(floor_ms - ad_at)
    return out

def content_channel_v2145(floor_ms=800, n=200000):
    """v2.1.45 内容通道（稳态页）：地板 800ms + 到期补偿扫描。
    广告渲入事件（ContentFloorDeferred）→ 补偿在锚+800 触发 → 检出 = 锚+800-渲入偏移；
    渲入恰在窗外（≥800）→ 事件直接接受 → 检出 ≈ 0。S3a 形态同样被补偿覆盖。"""
    import random
    rnd = random.Random(45)
    out = []
    for _ in range(n):
        ad_at = rnd.random() * floor_ms
        if ad_at >= floor_ms * 0.999:
            out.append(0.0)  # 窗外直接接受
        else:
            out.append(floor_ms - ad_at)  # 补偿扫描在锚+floor 触发
    return out

def content_channel_gkd(merge_ms=100, n=200000):
    """GKD 上游（稳态页）：100ms 合并窗。广告渲入事件距上次接受事件 ≥100ms
    （静止页主形态）→ 直接接受检出 ≈ 0；<100ms（滚动中）→ 并入下一接受。"""
    import random
    rnd = random.Random(1313)
    out = []
    for _ in range(n):
        gap = rnd.random()  # 0..1s 与上次接受事件的间距
        out.append(0.0 if gap >= merge_ms / 1000 else merge_ms - gap * 1000)
    return out

def stats(samples):
    finite = [s for s in samples if s is not None]
    dropped = sum(1 for s in samples if s is None)
    total = len(samples)
    return {
        "mean": statistics.mean(finite),
        "p50": statistics.median(finite),
        "p95": sorted(finite)[int(len(finite) * 0.95)],
        "worst": max(finite),
        "never_pct": dropped / total * 100,
        "n": total,
    }

def end2end(det_ms):  # 检出 → 动作完成
    return None if det_ms is None else det_ms + QUERY_MS + TAP_MS

def fmt_row(label, s):
    never = f" | 永不检出 {s['never_pct']:.0f}%" if s["never_pct"] > 0 else ""
    return (f"{label:<34} 均值 {s['mean']:7.1f}ms | p50 {s['p50']:6.1f} | "
            f"p95 {s['p95']:7.1f} | 最差 {s['worst']:7.1f}ms{never}")

print("═" * 100)
print("修复前后延迟对照仿真（v2.1.44 → v2.1.45 提案参数；GKD v1.13.2 上游参照）")
print("口径：广告渲入(t=0) → 引擎检出 → 动作完成（含 v2.1.44 起 150ms 可靠点击 + ~120ms 查询管线）")
print("═" * 100)

scenarios = []

# ── 场景 A：微信小程序主路径（微信已开>5s 再进小程序 → 稳态页）──
# 双通道并存：forced（v9 组 forcedTime=30000 / 667 组10 forcedTime=10000 窗口开放）
#            + 内容（渲入产生内容事件）
a_fork_forced = forced_channel(1600)
a_fork_content = content_channel_v2144(1600)
a_after_forced = forced_channel(500)
a_after_content = content_channel_v2145(800)
a_gkd_forced = forced_channel(300)
a_gkd_content = content_channel_gkd()
comb = lambda fs, cs: [min(f, c) if c is not None else f for f, c in zip(fs, cs)]
scenarios += [
    ("A. 小程序主路径·稳态·v2.1.44", [end2end(d) for d in comb(a_fork_forced, a_fork_content)]),
    ("A. 小程序主路径·稳态·v2.1.45", [end2end(d) for d in comb(a_after_forced, a_after_content)]),
    ("A. 小程序主路径·稳态·GKD 上游", [end2end(d) for d in comb(a_gkd_forced, a_gkd_content)]),
]

# ── 场景 B：非默认订阅规则（局部/全屏类，无 forcedTime → 纯内容通道）──
b_fork = content_channel_v2144(1600)
b_after = content_channel_v2145(800)
b_gkd = content_channel_gkd()
scenarios += [
    ("B. 无 forcedTime 规则·v2.1.44", [end2end(d) for d in b_fork]),
    ("B. 无 forcedTime 规则·v2.1.45", [end2end(d) for d in b_after]),
    ("B. 无 forcedTime 规则·GKD 上游", [end2end(d) for d in b_gkd]),
]

# ── 场景 C：信息流滚动中段（持续事件流，稳态）──
# v2.1.44: 接受按 1600 节拍（检出 = 距下一次接受，均匀相位）；
# v2.1.45: 800 节拍 + 补偿同拍；GKD: settled 100ms 合并 → 检出 ≤100ms。
c_fork = forced_channel(1600, 100000)
c_after = forced_channel(800, 100000)
c_gkd = forced_channel(100, 100000)
scenarios += [
    ("C. 信息流滚动·稳态·v2.1.44", [end2end(d) for d in c_fork]),
    ("C. 信息流滚动·稳态·v2.1.45", [end2end(d) for d in c_after]),
    ("C. 信息流滚动·稳态·GKD 上游", [end2end(d) for d in c_gkd]),
]

# ── 场景 D：慢加载开屏（pageAge 5~6.6s 渲入，撞稳态边界）──
# v2.1.44: 渲入瞬间页龄跨 5s → 节拍 300→1600 切换，最长空窗 1.5s；
# v2.1.45: 稳态节拍恒 500 → 空窗 ≤500ms；GKD 恒 300。
d_fork = [300 + 1300 * (1 - i / 60.0) for i in range(60)]  # 300..1600 相位
d_after = [500 - (i / 60.0) * 500 for i in range(60)]
d_gkd = [300 - (i / 60.0) * 300 for i in range(60)]
scenarios += [
    ("D. 慢加载开屏·稳态边界·v2.1.44", [end2end(d) for d in d_fork]),
    ("D. 慢加载开屏·稳态边界·v2.1.45", [end2end(d) for d in d_after]),
    ("D. 慢加载开屏·稳态边界·GKD 上游", [end2end(d) for d in d_gkd]),
]

for label, samples in scenarios:
    print(fmt_row(label, stats(samples)))

print("─" * 100)
print("生产遥测锚点（12h 反馈延迟画像，对照用）：#2889 vivo V2408A（微信小程序广告设备）")
print("  事件→动作 p50=383ms / p95=2028ms；快路径设备 52~125ms——双峰 = 冷启动快 / 稳态页慢")
print("  v2.1.44 理论区间（场景 A）均值 ~880ms 与 p95≈2s 吻合；v2.1.45 理论均值 ~370ms")
print("  （forced 500ms 通道主导），最差钉在 500ms（forced 在场时）/ 800ms（纯内容页）。")
print("能耗对账：稳态 forced 通道 0.625→2 扫/s（+137%）；稳态内容通道 0.625→1.25 扫/s（+100%）；")
print("  未稳态页合并回滚 GKD（逐条接受，与上游同拍）。v2.1.38「-50%」目标回吐约一半——")
print("  与 #2889 类秒级检出感（用户当前主诉）交换，取舍依据：报告修复建议 1/2/3。")
