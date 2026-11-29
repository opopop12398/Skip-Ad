# v8.1.x 引擎日志解析统计（issue-parse-v812）

- 生成时间：2026-11-29 · 数据源：GitHub issues #179 #189 #190 #191 #195 #196 #201 #202 #203 #206 #207 #208（v8.1.0/v8.1.1/v8.1.2 · 引擎同源，v8.1.1/v8.1.2 仅日志与下载链小修）
- 原始正文存档：body-*.md（body-<issue号>.md = issue 原文）

## 1. 未命中汇总（按评估轮数排序）

| # | App | 汇总条数 | 总评估轮 | 状态分布 | 涉及 issue |
|---|---|---|---|---|---|
| 1 | com.ss.android.ugc.aweme | 110 | 30816 | MatchTimeout×30257 / not_matched×292 | #179,#189,#190,#191,#195,#207 |
| 2 | com.phoenix.read | 56 | 21032 | MatchTimeout×21010 / not_matched×20 | #195,#208 |
| 3 | com.sdu.didi.psnger | 22 | 14782 | MatchTimeout×8813 / not_matched×1298 | #189 |
| 4 | app.mihon | 67 | 10937 | MatchTimeout×10588 / not_matched×40 / query_root_unavailable×6 | #206 |
| 5 | com.taobao.taobao | 32 | 7766 | MatchTimeout×4427 / not_matched×1187 | #207 |
| 6 | com.ximalaya.ting.android | 17 | 6075 | not_matched×2149 / MatchTimeout×1384 / query_child_unavailable×111 | #179 |
| 7 | com.sina.weibo | 8 | 5524 | MatchTimeout×3418 / not_matched×265 / query_root_unavailable×3 | #195 |
| 8 | jp.naver.line.android | 14 | 5488 | MatchTimeout×2305 / not_matched×1142 / query_root_unavailable×9 | #190,#206 |
| 9 | com.xingin.xhs | 17 | 4082 | MatchTimeout×2587 / not_matched×682 / node_unavailable×4 | #207 |
| 10 | com.tencent.mobileqq | 16 | 3353 | MatchTimeout×2106 / not_matched×487 | #191,#195 |
| 11 | com.twitter.android | 16 | 2396 | MatchTimeout×2396 | #206 |
| 12 | com.a7m3p9xv.t6qk2z8.app | 6 | 1946 | not_matched×845 / MatchTimeout×683 | #206 |
| 13 | com.deepseek.chat | 20 | 1776 | MatchTimeout×660 / not_matched×626 | #189,#207 |
| 14 | com.mci.smagazine | 30 | 1746 | MatchTimeout×568 / not_matched×391 / ActionLimitReached×28 | #203 |
| 15 | com.tencent.tmgp.supercell.clashofclans | 37 | 1316 | MatchTimeout×692 / not_matched×517 | #195 |
| 16 | com.eg.android.AlipayGphone | 19 | 1059 | not_matched×349 / MatchTimeout×316 / query_root_unavailable×3 | #189,#190 |
| 17 | com.nanocloud | 4 | 622 | not_matched×382 / query_root_unavailable×3 | #179,#191 |
| 18 | com.joshua.jptt | 1 | 572 | MatchTimeout×468 | #206 |
| 19 | com.tencent.mm | 7 | 568 | not_matched×396 / MatchTimeout×124 | #189,#195 |
| 20 | com.larus.nova | 1 | 246 | not_matched×80 | #206 |
| 21 | com.google.android.youtube | 1 | 239 | not_matched×211 | #206 |
| 22 | com.forest.client | 1 | 220 | not_matched×214 | #206 |
| 23 | com.google.android.inputmethod.latin | 1 | 203 | not_matched×189 | #206 |
| 24 | com.smile.gifmaker | 1 | 200 | query_root_unavailable×3 | #195 |
| 25 | tv.danmaku.bili | 1 | 170 | query_root_unavailable×1 | #191 |
| 26 | com.miui.weather2 | 1 | 148 | not_matched×15 | #195 |
| 27 | com.github.metacubex.clash.meta | 2 | 132 | not_matched×107 | #190 |
| 28 | com.alicloud.databox | 1 | 52 | query_root_unavailable×1 | #206 |
| 29 | com.google.android.googlequicksearchbox | 1 | 49 | not_matched×47 | #206 |
| 30 | com.bytedance.dreamina | 1 | 16 | not_matched×16 | #201 |

**评估轮总数 123531 · 状态分布 {'MatchTimeout': 92802, 'not_matched': 11947, 'query_child_unavailable': 111, 'query_root_unavailable': 29, 'ActionLimitReached': 28, 'node_unavailable': 4}**

关键结论：MatchTimeout 为最大单一状态（92802/104921 = 88%），集中于重动画长驻页面 App（阅读/短视频/漫画/社交）。完整根因分析与修复见 docs/v812-log-analysis.md。
