package li.gkd.app.subscription

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import li.gkd.app.record.EngineEventLogWriter
import li.gkd.db.SubscriptionIds

/**
 * v2.1.1 厂商预装应用官方补充规则（12h 反馈驱动 · 2026-12-03）。
 *
 * ## 背景（12h 反馈实证 #2105/#2107/#2108/#2020）
 *
 * 荣耀预装三件套（音乐/视频/运动健康）与飞鸟听书的开屏广告不跳过——
 * 两枚内嵌三方订阅（#86 aoguai / #667 Lin-arm 最新版 v89/v652）均不覆盖
 * 这些应用；667 的「开屏广告-全局」全局组对厂商预装系统应用默认
 * matchSystemApp=false 不生效。三方订阅仓库不可控（提规则靠 PR 排期），
 * 官方本地订阅补充规则是唯一可控兜底路径。
 *
 * ## 合入语义（本地订阅 #−2 = 用户所有权的规则面）
 *
 * - 仅**追加缺失**的应用条目（SubscriptionEditor.mergeApp：目标应用不存在
 *   → 整条新增；已存在 → 追加组，组名重复即拒绝跳过该应用——用户已有
 *   同名组时绝不覆盖）；
 * - 用户可在订阅页自由查看/停用/删除这些规则（本地订阅可见可编辑）；
 * - 一次性守卫（App.kt 持久化标记 merged_v{N}）：同版本只合入一次，
 *   用户删除后本版本不再强制回加；RULES_VERSION 抬升才合入新批次。
 * - 「卫士最多只保留两个订阅规则」（CLAUDE.md §二）指远端订阅源——本地
 *   订阅是官方补充面，不占远端名额。
 *
 * ## 规则设计
 *
 * 对齐社区订阅开屏组惯例：matchTime 10s + actionMaximum 1 + resetMatch app
 * + fastQuery；命中三档：文本「跳过」（长度<10 防误吃正文）/ desc 含跳过 /
 * vid 含 skip 且可点。应用级规则不受全局组 matchSystemApp 门控。
 */
object VendorSplashRules {
    /** 规则批次版本：抬升 = 向存量设备合入新一批应用（App.kt 守卫键联动）。
     *  v3（v2.1.14）：智联招聘（原奥怪订阅 #86 独有条目——订阅单源化移植，
     *  作者默认关语义原样保留，见 EmbeddedSubscriptions v2.1.14 注释）。
     *  v4（v2.1.18）：豆瓣（#2237 误触实锤——上游 667 订阅豆瓣开屏组含
     *  坐标点击①-④，left=width*0.875 布局偏移即点中广告本体拉起广告页；
     *  本批次双动作：官方安全规则合入本地订阅 + 上游坐标组一次性默认停用
     *  disableUpstreamDoubanCoordinateGroup——见 App.kt mergeVendorSplashRulesOnce）。
     *  v5（v2.1.20）：豆瓣升级（#2283 跳不过实锤——v4 零坐标政策在「图标式
     *  跳过钮无文本无控件 id」的豆瓣开屏变体上两面全失效：小米 23127PN0CC
     *  63~97 轮 not_matched，上游组又被批次 v4 停用，每次都跳不过）。
     *  根因闭环：上游 667 坐标①(0.10) 在 width=1200 设备上本应打 0.17 档
     *  （#2237 HONOR 误触同源——盲探级联的必然事故），而 AIsouler 订阅
     *  （12.2k★）已按屏宽分档校准：1216→0.09/1224→0.137/1440→0.125/
     *  ≥1200→0.17/<1200→0.137。v5 政策 = 宽度分档互斥单点（无级联）+
     *  互动广告标记 + v4 安全面原样保留；v4→v5 存量设备经
     *  upgradeDoubanGroupToV5 精确替换（用户改动/删除不覆盖）。
     *  v6（v2.1.20）：微信朋友圈误触治理（#2302「微信朋友圈规则经常误触，
     *  能不能优化准确一点」——小米 2410DPN6CC · Android 17 · 5 分钟日志窗口
     *  ①坐标点击 11 发 / ⑤返回键 6 发 / ①→⑤ 循环。上游组三重缺陷：
     *  ① 坐标规则 anyMatches 变体(b)「头像结构」对普通好友动态同样命中
     *  （[getChild(0).desc$="的头像"] 是每张卡片的共性，非广告特征）；
     *  ② ⑤误触后-按返回键 activityIds:[]（任意页）——武装后聊天页也被劫持返回；
     *  ③ 无 actionMaximum——同卡 ①失手开小程序→⑤返回→①再发的循环无上限）。
     *  v6 政策 = 准确优先三收紧：坐标仅保留「隐藏广告标记」变体(a)（不可见
     *  [text="广告"] 是广告卡特征，普通动态不带）+ actionMaximum=3（每页面
     *  会话最多 3 次坐标尝试，resetMatch 默认 activity 切页重置）+ ⑤返回白名单
     *  小程序/网页两类广告落地页（AppBrandUI/WebViewUI 前缀匹配覆盖 00/01 序号）；
     *  文字面（①可见「广告」文本）与结构面（①单击图标式）及 ②③④菜单链上游原样；
     *  官方组默认关（enable:false，上游应用级 enable:false + 组警告 opt-in 语义
     *  原样保留），上游组一次性默认停用（用户可在订阅页重开）。
     *  v7（v2.1.39）：微信小程序广告三连（用户实锤「用户打开微信小程序有广告
     *  不能去掉」）。社区订阅能力空白实证（2026-12-14 全量扫描）：667 订阅微信
     *  46 组中仅组10「开屏广告-微信小程序」（跳过文案，默认开）与组37「全屏
     *  广告-小程序弹窗广告」（GDT 结构 X 钮——挂在 enable:false 的全屏广告
     *  分类下默认不生效）触及小程序；插屏其余变体/激励视频全部零规则；
     *  AIsouler 订阅微信段同样只有朋友圈组——上游提规则靠 PR 排期不可控，
     *  官方本地订阅补充是唯一可控路径。新增独立 com.tencent.mm 条目（与 v6
     *  朋友圈条目并存——mergeApp 对已存在应用 appendAppGroups 组名重复即
     *  整应用拒绝，拆条目后老设备/新设备双路径都能合入新组）：
     *  ①「全屏广告-小程序插屏广告」（默认开）——跳过文案（含长度闸）+ 关闭
     *  广告/跳过广告文案 + GDT 容器结构 X 钮（选择器与 667 组37 逐字节同源，
     *  快照实证 i/13459614 等）；②「全屏广告-小程序激励视频」（默认开）——
     *  倒计时结束出现的关闭钮（关闭广告/跳过广告文案 + GDT 结构；倒计时中
     *  无钮可点不会误触）。误触红线（v5.0.0 时代「点胶囊关闭被踢出小程序」
     *  事故教训）：绝不匹配裸「关闭」文本/描述（胶囊钮 desc="关闭"，点它 =
     *  退出小程序）——所有关闭钮匹配必须「关闭广告/跳过广告」显式文案或
     *  广告标记锚定的 GDT 容器结构；resetMatch 用默认 activity（AppBrandUI
     *  窗口进入即重新武装，小程序随时打开随时在岗）不用 'app'（微信常驻
     *  前台时组早已超时）。
     *  v8（v2.1.40）：图标关闭钮覆盖 + 拼多多 back 误触治理（双实锤）。
     *  ① 用户实锤「新增自定义规则里，图标/无字按钮中没有我广告里对应的图标」
     *  （云马校园 cn.com.yunma.school.app 开屏：左下角圆形半透明 ✕，无文字
     *  无倒计时，美团视频创意）——本条目按六档模板全铺 text/desc/vid 三面
     *  （与荣耀音乐等既有条目同款），形态终极兜底交给快照图标候选
     *  （SnapshotRulePicks v2.1.40 第三类）与表单「图标控件钮」档。
     *  ② #2804 拼多多 back 误触（OPPO PKB110 · Android 17 · 用户实锤「点击
     *  个人中心会自动跳回首页」）：上游 667 订阅「拼多多 · 全屏广告-弹窗广告」
     *  组（key 2）规则 key:3 为 action:'back'，activityIds 覆盖首页主框架
     *  （HomeActivity/MainFrameActivity = 所有 tab 页），matches 是营销文案
     *  （「开心收下/立即领取/去领大额金币」等）——个人中心页正是营销活动
     *  入口（同款文案在场），用户点个人中心 → 引擎命中 → back → 弹回首页。
     *  治理复用 v4 豆瓣/v6 微信先例双动作：上游组一次性默认停用
     *  disableUpstreamPddFullscreenPopupGroup + 本批次合入安全版组
     *  「全屏广告-弹窗广告（安全版）」——剔除全部 back 动作，只保留上游
     *  结构点击式规则（「其他」菜单结构 / NewPageMaskActivity 继续拼单 /
     *  ImageView 图标钮结构）；纯营销弹窗（原 back 场景）安全版不处理
     *  （宁可不跳绝不误触——v7 红线同款纪律），组 desc 说明可重开上游组。
     *  v9（v2.1.41）：小程序提速 + 支付宝补盲（24h 反馈三连修）。
     *  ① #2816 提速回归（用户实锤「5秒开屏2秒后才跳过，上一版本开屏就跳」）：
     *     v7 插屏组规则① actionDelay 800 = 回归根因（跳过文案已命中却等
     *     0.8s 才点）——插屏组①/③ actionDelay 800→0/100，开屏就跳红线恢复；
     *     存量设备按组名精确定位替换（组键在 appendAppGroups 时被重映射，
     *     v5 豆瓣的按键升级路径不可复用——本函数按组名找组、键保号替换，
     *     用户改动/删除一概尊重不覆盖）。
     *  ② #2817 激励视频变体（v2.1.39 小程序广告仍不跳·无触发记录）：X 钮
     *     无标准 GDT 容器结构的变体补 vid close 档（≤130px 小钮闸 + 胶囊
     *     desc="关闭" 排除闸——胶囊红线不动）+ WebViewUI activity 补入
     *     （网页小程序内广告）。
     *  ③ #2823 支付宝零规则（667 订阅应用级 enable:false 全 46 组禁用——
     *     引擎日志实锤零触发）：官方补充规则合入（六档模板 + 图标 X 结构
     *     变体；误触红线：text.length 闸 + matchTime 10s + actionMaximum 1）。
     * v10（v2.1.43）：喜马拉雅开屏补盲（#2915 实锤「无障碍也开了、shizuku
     *     也授权了、也不在白名单还是不跳」）。全订阅生态扫描实证：667 v664
     *     与 AIsouler 最新版喜马拉雅均无「开屏广告」组（仅局部/全屏/分段
     *     广告组，全挂在默认关分类下），开屏全靠 667「开屏广告-全局」全局组
     *     兜底；全局组未命中变体（无文字无 vid 的图标关闭钮 / "点击跳过"
     *     等非标准形态）在本应用上零补充。本批次六档模板全铺 + close 小钮
     *     变体（≤130px 尺寸闸 + 可点闸）+ 关闭广告文案面，与荣耀音乐等既有
     *     条目同款纪律（matchTime 10s + actionMaximum 1 + resetMatch app）。
     * v11（v2.1.44）：豆瓣 v6 三重根因根治（#2921 实锤「豆瓣开屏不跳」
     *     多轮零触发）。#2921 现场证据链（与 v2.1.20 #2283 对照出新）：
     *     ① v5 宽度分档坐标过时——豆瓣开屏改版后五档全不中（v5 校准于
     *     AIsouler dist 快照，快照源未跟进）；② 上游 667 级联组
     *     （0.10→0.135→0.17→0.20 preKeys 链）被批次 v4 一次性停用后，
     *     级联自愈能力随组陪葬——v5 单点失手即全军覆没；③ 短手势 100ms
     *     （ViewConfiguration.getTapTimeout）在 Xiaomi Android 17 上不注册
     *     ——点击已派发但系统不响应（引擎侧 ActionPerformer
     *     reliableTapDurationMillis 同批根治，≥150ms）。v6 政策 = 级联
     *     官方化：key0 安全面 v5 原样（零误触红线不动）+ key1 结构化跳过
     *     钮（上游 667 v665 rule1 同源——@clickable 祖先精准点击）+ 坐标
     *     preKeys 级联双梯（keys20-24 宽屏 ≥1200：0.125→0.135→0.17→
     *     0.20→0.09；keys30-33 窄屏 720-1200：0.10→0.135→0.17→0.20——
     *     667 v665 key10-13 级联同构，宽屏梯剔除 0.10 档防 #2237 width=1200
     *     误触复发）+ actionMaximum 5（全梯走完 + 一次余量）。上游组停用
     *     维持（级联已官方化，双跑反而双击）。存量 v5 组经
     *     upgradeDoubanGroupToV6 精确替换（用户改动/删除不覆盖）。
     * v12（v2.1.46）：豆瓣盲坐标级联全量剪除（#3018/#2986 误触实锤——同一
     *     #2921 设备 Xiaomi 23127PN0CC · width=1200 在 v6 上复发且恶化：
     *     开屏窗口内级联规则 3-7 逐档烧完 25+ 次 clickCenter，用户实锤
     *     「跳广告会直接打开广告app（淘宝/京东/网页游戏）」+#2986「询问
     *     是否打开京东」弹窗——盲坐标在广告创意全屏可点的豆瓣新版上全梯
     *     命中广告热区拉起 deeplink，级联自愈把误点一次放大成连点五次。
     *     盲坐标的数学注定是赌布局：v5 五档校准于 AIsouler 快照，v6 注释
     *     自认 #2237「0.10 点中广告本体」，#3018 实锤剩余全梯同病——无门控
     *     纯容器坐标档永久出局（唯一安全形态是微信 v6 式结构标记门控）。
     *     v12 政策：key0 安全面/key1 结构化跳过钮/key2 互动标记三层原样，
     *     keys20-24/30-33 剪除，actionMaximum 5→3；图标式无文本无 id 变体
     *     回为「零补充」（无快照不猜结构，补精准选择器需用户拍屏反馈）。
     * v13（v2.1.46）：微信朋友圈精准组默认开启（#3030/#2969/#2967 不跳实锤
     *     ——朋友圈 opt-in 语义与用户预期错位的终局翻转）。
     *     病程与决策依据：v6（v2.1.20 #2302）把官方精准版设计为 opt-in
     *     （enable:false + 订阅页手动开），上游组因误触停用同批落地。此后
     *     2026-12 三位用户（vivo V2408A · Android 17 / HUAWEI PLA-AL10 ·
     *     Android 12，跨 v2.1.44/v2.1.45）连续实锤「朋友圈广告还是跳过不了」，
     *     引擎日志均为「已停用组[分段广告-朋友圈广告/…等43-46组]」——组
     *     停用即引擎不评估，与选择器是否匹配无关；PLA-AL10 设备其他应用
     *     拦截正常（累计 464），排除引擎/环境因素。反证检查：#2302 治理后
     *     全库搜索无一条朋友圈误触类反馈（上游头像启发式误触源已由 v6 三
     *     收紧结构性剪除——坐标只认隐藏广告标记 + actionMaximum=3 + 返回键
     *     只救广告落地页），而「不跳过」反馈已 4 条——opt-in 语义对普通用户
     *     不可发现（补盲通道实证：v2.1.43「广告规则一键开」enableAppAdGroups
     *     对本地订阅组因无 categories 归属恒跳过，一键开也够不着它）。
     *     政策 = 精准组默认开（enable:true），用户覆写仍最高优先（订阅页
     *     可停用，RuleGroupPolicy 组级覆写链原样）；规则内容零改动（误触
     *     三收紧原样保留）。存量 v2.1.20–v2.1.45 设备（组 enable:false 落
     *     库态）经 upgradeWechatMomentsGroupToV13 按组名精确定位替换（与
     *     v6 原文比对，用户改动/删除/手动开过一概尊重不覆盖，键保号）；新
     *     装/跳版设备经 APPS_JSON5 直合即默认开。 */
    const val RULES_VERSION = 14

    /**
     * v2 批次新应用选择器六档（#2154/#2155 实锤后加固）：前三档文字面（跳过
     * 包含 <10 / 关闭全等 / 关闭描述包含 <6），后三档控件面（vid skip/close
     * 且可点）——「左下角图标关闭钮」（#2154：uni-app DCloud 内嵌开屏，无文字
     * 只有图标/vid）与「无跳过字样的开屏」（#2155：正气 407 轮 not_matched）
     * 都在射程。关闭档刻意收窄（全等/长度<6）：防误吃正文里的「关闭」长句。
     */

    /** v2.1.41 批次 v9 微信小程序提速版条目（#2816/#2817 修订）——
     * APPS_JSON5 元素与 upgradeWechatMiniProgramGroupsToV9 的替换基准共用
     * （同一常量防两份漂移）。 */
    internal val WECHAT_MINIPROGRAM_V9_JSON5: String =
        """
            {
              id: 'com.tencent.mm',
              name: '微信',
              groups: [{
                key: 0,
                name: '全屏广告-小程序插屏广告',
                desc: '官方补充规则(v2.1.41 提速版)：打开小程序时的插屏/弹层广告自动关闭——跳过文案命中即点(开屏就跳) + 关闭广告文案 + 广告标记锚定X钮(GKD容器) + vid close 小钮变体；绝不碰右上角胶囊关闭钮',
                matchTime: 30000,
                forcedTime: 30000,
                actionMaximum: 2,
                activityIds: ['.plugin.appbrand.ui.AppBrandUI', '.plugin.appbrand.launching.AppBrandLaunchProxyUI', '.plugin.appbrand.ui.AppBrandPluginUI', '.plugin.webview.ui.tools.WebViewUI'],
                rules: [
                  {
                    key: 0,
                    name: '①点击[跳过]',
                    fastQuery: true,
                    matches: [
                      '[text*="跳过"][text.length<10][visibleToUser=true]',
                      '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    ],
                  },
                  {
                    key: 1,
                    name: '②点击[关闭广告]',
                    fastQuery: true,
                    matches: [
                      '[text="关闭广告" || text="关闭此广告" || text="跳过广告"][visibleToUser=true]',
                      '[desc="关闭广告" || desc="关闭此广告" || desc="跳过广告"][visibleToUser=true]',
                    ],
                  },
                  {
                    key: 2,
                    name: '③广告X钮(GDT容器)',
                    fastQuery: true,
                    actionDelay: 100,
                    actionCd: 300,
                    excludeMatches: '[text="跳过" || text="跳過"][visibleToUser=true]',
                    matches: '@ImageView[visibleToUser=true][childCount=0][text=null] < FrameLayout[childCount=1] < FrameLayout[childCount=1] <2 FrameLayout[childCount=2] - FrameLayout >4 [text="广告"]',
                  },
                  {
                    key: 3,
                    name: '④X钮(vid close 变体)',
                    fastQuery: true,
                    actionDelay: 100,
                    actionCd: 500,
                    excludeMatches: '[desc="关闭" || text="关闭"][visibleToUser=true]',
                    matches: '[vid*="close" || vid*="Close"][width<=130 && height<=130][visibleToUser=true]',
                  },
                ],
              }, {
                key: 1,
                name: '全屏广告-小程序激励视频',
                desc: '官方补充规则(v2.1.41)：激励视频倒计时结束出现的关闭钮自动点击（倒计时中无钮可点不会误触；不想自动关可在订阅页停用本组；如点不到请音量下键拍快照反馈）',
                matchTime: 60000,
                forcedTime: 30000,
                actionMaximum: 1,
                activityIds: ['.plugin.appbrand.ui.AppBrandUI', '.plugin.webview.ui.tools.WebViewUI'],
                rules: [
                  {
                    key: 0,
                    name: '①点击[关闭广告]',
                    fastQuery: true,
                    matches: [
                      '[text="关闭广告" || text="跳过广告"][visibleToUser=true]',
                      '[desc="关闭广告" || desc="跳过广告"][clickable=true][visibleToUser=true]',
                    ],
                  },
                  {
                    key: 1,
                    name: '②广告X钮(GDT容器)',
                    fastQuery: true,
                    actionDelay: 100,
                    actionCd: 500,
                    excludeMatches: '[text="跳过" || text="跳過"][visibleToUser=true]',
                    matches: '@ImageView[visibleToUser=true][childCount=0][text=null] < FrameLayout[childCount=1] < FrameLayout[childCount=1] <2 FrameLayout[childCount=2] - FrameLayout >4 [text="广告"]',
                  },
                  {
                    key: 2,
                    name: '③X钮(vid close 变体)',
                    fastQuery: true,
                    actionDelay: 100,
                    actionCd: 500,
                    excludeMatches: '[desc="关闭" || text="关闭"][visibleToUser=true]',
                    matches: '[vid*="close" || vid*="Close"][width<=130 && height<=130][visibleToUser=true]',
                  },
                ],
              }],
            }
        """.trimIndent()

    /** v2.1.75 修复版 v10 微信小程序条目（v9 的「跳过/关闭广告」档误把多个
     *  OR 变体写进 matches 数组——本引擎 matches 是 AND（全部条件命中、最后
     *  一个为点击目标），真实「跳过」钮通常只有 text 或只有 desc，导致 v9
     *  跳过档静默失败、实际全靠上游 667/777 规则兜底。v10 将全部 OR 变体
     *  迁入 anyMatches 任一命中即点，并补充变体：vid skip 控件面、跳过此广告
     *  / 关闭此广告 文案、描述面关闭钮。误触红线原样：绝不裸匹配「关闭」
     *  （胶囊钮 desc="关闭" 点它 = 退出小程序）。
     *  V7/V9 常量冻结为存量升级基准（ensureWechatMiniProgramV10
     *  按组名定位、键保号替换；用户改动/删除一概尊重不覆盖）。 */
    internal val WECHAT_MINIPROGRAM_V10_JSON5: String =
        """
            {
              id: 'com.tencent.mm',
              name: '微信',
              groups: [{
                key: 0,
                name: '全屏广告-小程序插屏广告',
                desc: '官方补充规则(v2.1.75 修复版)：打开小程序时的插屏/弹层广告自动关闭——跳过文案/描述/控件任一命中即点(开屏就跳) + 关闭广告文案 + 广告标记锚定X钮(GKD容器) + vid close 小钮变体；绝不碰右上角胶囊关闭钮',
                matchTime: 30000,
                forcedTime: 30000,
                actionMaximum: 2,
                activityIds: ['.plugin.appbrand.ui.AppBrandUI', '.plugin.appbrand.launching.AppBrandLaunchProxyUI', '.plugin.appbrand.ui.AppBrandPluginUI', '.plugin.webview.ui.tools.WebViewUI'],
                rules: [
                  {
                    key: 0,
                    name: '①点击[跳过]',
                    fastQuery: true,
                    anyMatches: [
                      '[text*="跳过"][text.length<10][visibleToUser=true]',
                      '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                      '[vid*="skip" || vid*="Skip"][clickable=true][visibleToUser=true]',
                    ],
                  },
                  {
                    key: 1,
                    name: '②点击[关闭广告]',
                    fastQuery: true,
                    anyMatches: [
                      '[text="关闭广告" || text="关闭此广告" || text="跳过广告" || text="跳过此广告"][visibleToUser=true]',
                      '[desc="关闭广告" || desc="关闭此广告" || desc="跳过广告" || desc="跳过此广告"][visibleToUser=true]',
                    ],
                  },
                  {
                    key: 2,
                    name: '③广告X钮(GDT容器)',
                    fastQuery: true,
                    actionDelay: 100,
                    actionCd: 300,
                    excludeMatches: '[text="跳过" || text="跳過"][visibleToUser=true]',
                    matches: '@ImageView[visibleToUser=true][childCount=0][text=null] < FrameLayout[childCount=1] < FrameLayout[childCount=1] <2 FrameLayout[childCount=2] - FrameLayout >4 [text="广告"]',
                  },
                  {
                    key: 3,
                    name: '④X钮(vid close 变体)',
                    fastQuery: true,
                    actionDelay: 100,
                    actionCd: 500,
                    excludeMatches: '[desc="关闭" || text="关闭"][visibleToUser=true]',
                    matches: '[vid*="close" || vid*="Close"][width<=130 && height<=130][visibleToUser=true]',
                  },
                ],
              }, {
                key: 1,
                name: '全屏广告-小程序激励视频',
                desc: '官方补充规则(v2.1.75 修复版)：激励视频倒计时结束出现的关闭钮自动点击（倒计时中无钮可点不会误触；不想自动关可在订阅页停用本组；如点不到请音量下键拍快照反馈）',
                matchTime: 60000,
                forcedTime: 30000,
                actionMaximum: 1,
                activityIds: ['.plugin.appbrand.ui.AppBrandUI', '.plugin.webview.ui.tools.WebViewUI'],
                rules: [
                  {
                    key: 0,
                    name: '①点击[关闭广告]',
                    fastQuery: true,
                    anyMatches: [
                      '[text="关闭广告" || text="跳过广告" || text="关闭此广告" || text="跳过此广告"][visibleToUser=true]',
                      '[desc="关闭广告" || desc="跳过广告" || desc="关闭此广告" || desc="跳过此广告"][visibleToUser=true]',
                    ],
                  },
                  {
                    key: 1,
                    name: '②广告X钮(GDT容器)',
                    fastQuery: true,
                    actionDelay: 100,
                    actionCd: 500,
                    excludeMatches: '[text="跳过" || text="跳過"][visibleToUser=true]',
                    matches: '@ImageView[visibleToUser=true][childCount=0][text=null] < FrameLayout[childCount=1] < FrameLayout[childCount=1] <2 FrameLayout[childCount=2] - FrameLayout >4 [text="广告"]',
                  },
                  {
                    key: 2,
                    name: '③X钮(vid close 变体)',
                    fastQuery: true,
                    actionDelay: 100,
                    actionCd: 500,
                    excludeMatches: '[desc="关闭" || text="关闭"][visibleToUser=true]',
                    matches: '[vid*="close" || vid*="Close"][width<=130 && height<=130][visibleToUser=true]',
                  },
                ],
              }],
            }
        """.trimIndent()

    /**
     * v2.1.76 提速版 v11 微信小程序条目（v10 基础上保持跳过语义不变，只做提速）：
     * · 规则写入本地优先 order=-1000000：评估始终先于厂商 priorityTime 慢规则，
     *   小程序开屏轮次首条即评估，不被数十条厂商规则拖到根节点过期；
     * · 进入小程序容器后 AndroidMatchHost 以 220ms 短窗快扫（见 checkFutureStartJob）；
     * · 跳过/关闭广告档 actionCd 1000→300ms：首击遇到 stale 节点失败后更快重试，
     *   组 actionMaximum=2 保持防连点红线；
     * · 真实内容窗口从隐藏窗口栈读取（getWindowInfos），事件 source 为 0 子节点空壳时不空转。
     * 跳过/关闭/X 钮选择器与 v10 完全一致（误触红线：绝不裸匹配「关闭」）。
     */
    internal val WECHAT_MINIPROGRAM_V11_JSON5: String =
        """
            {
              id: 'com.tencent.mm',
              name: '微信',
              groups: [{
                key: 0,
                name: '全屏广告-小程序插屏广告',
                desc: '官方补充规则(v2.1.76 提速版)：打开小程序时的插屏/弹层广告自动关闭——跳过文案/描述/控件任一命中即点(开屏就跳，优先评估+短窗快扫) + 关闭广告文案 + 广告标记锚定X钮(GKD容器) + vid close 小钮变体；绝不碰右上角胶囊关闭钮',
                ignoreGlobalGroupMatch: true,
                matchTime: 30000,
                forcedTime: 30000,
                actionMaximum: 2,
                resetMatch: 'activity',
                activityIds: ['.plugin.appbrand.ui.AppBrandUI', '.plugin.appbrand.launching.AppBrandLaunchProxyUI', '.plugin.appbrand.ui.AppBrandPluginUI', '.plugin.webview.ui.tools.WebViewUI'],
                rules: [
                  {
                    key: 0,
                    name: '①点击[跳过]',
                    fastQuery: true,
                    actionCd: 300,
                    actionMaximum: 2,
                    order: -1000000,
                    anyMatches: [
                      '[text*="跳过"][text.length<10][visibleToUser=true]',
                      '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                      '[vid*="skip" || vid*="Skip"][clickable=true][visibleToUser=true]',
                    ],
                  },
                  {
                    key: 1,
                    name: '②点击[关闭广告]',
                    fastQuery: true,
                    actionCd: 300,
                    actionMaximum: 2,
                    order: -1000000,
                    anyMatches: [
                      '[text="关闭广告" || text="关闭此广告" || text="跳过广告" || text="跳过此广告"][visibleToUser=true]',
                      '[desc="关闭广告" || desc="关闭此广告" || desc="跳过广告" || desc="跳过此广告"][visibleToUser=true]',
                    ],
                  },
                  {
                    key: 2,
                    name: '③广告X钮(GDT容器)',
                    fastQuery: true,
                    actionDelay: 100,
                    actionCd: 300,
                    order: -1000000,
                    excludeMatches: '[text="跳过" || text="跳過"][visibleToUser=true]',
                    matches: '@ImageView[visibleToUser=true][childCount=0][text=null] < FrameLayout[childCount=1] < FrameLayout[childCount=1] <2 FrameLayout[childCount=2] - FrameLayout >4 [text="广告"]',
                  },
                  {
                    key: 3,
                    name: '④X钮(vid close 变体)',
                    fastQuery: true,
                    actionDelay: 100,
                    actionCd: 500,
                    order: -1000000,
                    excludeMatches: '[desc="关闭" || text="关闭"][visibleToUser=true]',
                    matches: '[vid*="close" || vid*="Close"][width<=130 && height<=130][visibleToUser=true]',
                  },
                ],
              }, {
                key: 1,
                name: '全屏广告-小程序激励视频',
                desc: '官方补充规则(v2.1.76 提速版)：激励视频倒计时结束出现的关闭钮自动点击（倒计时中无钮可点不会误触；不想自动关可在订阅页停用本组；如点不到请音量下键拍快照反馈）',
                ignoreGlobalGroupMatch: true,
                matchTime: 60000,
                forcedTime: 30000,
                actionMaximum: 1,
                resetMatch: 'activity',
                activityIds: ['.plugin.appbrand.ui.AppBrandUI', '.plugin.webview.ui.tools.WebViewUI'],
                rules: [
                  {
                    key: 0,
                    name: '①点击[关闭广告]',
                    fastQuery: true,
                    actionCd: 300,
                    order: -1000000,
                    anyMatches: [
                      '[text="关闭广告" || text="跳过广告" || text="关闭此广告" || text="跳过此广告"][visibleToUser=true]',
                      '[desc="关闭广告" || desc="跳过广告" || desc="关闭此广告" || desc="跳过此广告"][visibleToUser=true]',
                    ],
                  },
                  {
                    key: 1,
                    name: '②广告X钮(GDT容器)',
                    fastQuery: true,
                    actionDelay: 100,
                    actionCd: 300,
                    order: -1000000,
                    excludeMatches: '[text="跳过" || text="跳過"][visibleToUser=true]',
                    matches: '@ImageView[visibleToUser=true][childCount=0][text=null] < FrameLayout[childCount=1] < FrameLayout[childCount=1] <2 FrameLayout[childCount=2] - FrameLayout >4 [text="广告"]',
                  },
                  {
                    key: 2,
                    name: '③X钮(vid close 变体)',
                    fastQuery: true,
                    actionDelay: 100,
                    actionCd: 300,
                    order: -1000000,
                    excludeMatches: '[desc="关闭" || text="关闭"][visibleToUser=true]',
                    matches: '[vid*="close" || vid*="Close"][width<=130 && height<=130][visibleToUser=true]',
                  },
                ],
              }],
            }
        """.trimIndent()

    /** v2.1.20 批次 v6 朋友圈条目**冻结原文**（upgradeWechatMomentsGroupToV13
     * 的精确匹配基准——存量 v2.1.20–v2.1.45 设备上朋友圈组的存储态 = 本
     * 原文解析后按组名定位、键替换为实际存储键；用户编辑过/手动开过
     * enable 的组与原文不一致 → 不覆盖）。规则内容自 v6 起从未变过，
     * v13 仅翻转 enable 默认与 desc——内容面字节级冻结防漂移（V4/V5/V6_
     * DOUBAN_JSON5 同款纪律）。 */
    internal val V6_WECHAT_MOMENTS_JSON5: String =
        """
            {
              id: 'com.tencent.mm',
              name: '微信',
              groups: [{
                key: 0,
                name: '分段广告-朋友圈广告',
                desc: '官方精准版(v2.1.20 #2302)：文字/结构点击 + 隐藏广告标记坐标(限3次) + 返回键只救广告落地页；默认关闭，朋友圈规则固有误触风险仍存，谨慎开启',
                enable: false,
                activityIds: ['.plugin.sns.ui.SnsTimeLineUI', '.plugin.sns.ui.improve.ImproveSnsTimelineUI', '.plugin.profile.ui.ContactInfoUI'],
                rules: [
                  {
                    key: 0,
                    name: '①点击[广告]',
                    fastQuery: true,
                    matches: '@LinearLayout[clickable=true] > [text="广告" || text="廣告" || text="Sponsored"][visibleToUser=true]',
                  },
                  {
                    key: 1,
                    name: '①坐标点击[广告]',
                    fastQuery: true,
                    actionDelay: 300,
                    actionMaximum: 3,
                    position: { left: 'width * 0.9223', top: 'height * 0.5' },
                    matches: '@LinearLayout >2 [text="广告"][visibleToUser=false]',
                  },
                  {
                    key: 2,
                    name: '①单击[广告]',
                    matches: '[getChild(0).desc$="的头像"] >2 [childCount=2] > LinearLayout[text=null][clickable=true][childCount=0][index=1]',
                  },
                  {
                    preKeys: [0, 1, 2],
                    key: 25,
                    name: '②点击[关闭]',
                    fastQuery: true,
                    anyMatches: [
                      '[text^="关闭" || text*="Close" || text="關閉此廣告"][clickable=true][visibleToUser=true]',
                      '@LinearLayout[clickable=true] > [text="关闭该广告" || text*="Close"][visibleToUser=true]',
                      '@LinearLayout[index=1][clickable=true] <2 * < * - [text*="广告"]',
                      '@[text="关闭该广告"] -2 [text^="对这条广告不感兴趣"][visibleToUser=true]',
                    ],
                  },
                  {
                    preKeys: [25],
                    key: 50,
                    name: '③点击[关闭]',
                    matches: '[text="直接关闭" || text="Close" || text="关闭广告"][clickable=true]',
                  },
                  {
                    preKeys: [50],
                    key: 75,
                    name: '④点击[确认]',
                    fastQuery: true,
                    matches: '@[text="确认"][visibleToUser=true] -2 [text="不感兴趣原因"]',
                  },
                  {
                    key: 100,
                    preKeys: [1],
                    name: '⑤误触后-按[返回键]',
                    action: 'back',
                    fastQuery: true,
                    matchRoot: true,
                    actionDelay: 50,
                    activityIds: ['.plugin.appbrand.ui.AppBrandUI', '.plugin.webview.ui.tools.WebViewUI'],
                    matches: '[parent=null]',
                  },
                  {
                    key: 101,
                    preKeys: [1],
                    name: '⑤误触右上角-点击[取消]',
                    fastQuery: true,
                    matches: '@LinearLayout[clickable=true] > [text="取消"]',
                  },
                ],
              }],
            }
        """.trimIndent()

    /** v2.1.46 批次 v13 朋友圈条目（#3030/#2969/#2967 终局翻转：默认开启）。
     * 与 V6_WECHAT_MOMENTS_JSON5 的差异（刻意仅两处）：enable false→true +
     * desc 更新为默认开口径（含停用指引——默认开启的打扰面必须有用户可达
     * 的关闭入口）。规则内容/组名/activityIds/键全部字节级一致——升级
     * 精确比对与匹配行为面零变化（误触三收紧原样保留）。 */
    internal val V13_WECHAT_MOMENTS_JSON5: String =
        """
            {
              id: 'com.tencent.mm',
              name: '微信',
              groups: [{
                key: 0,
                name: '分段广告-朋友圈广告',
                desc: '官方精准版(v2.1.46 批次v13 默认开启)：文字/结构点击 + 隐藏广告标记坐标(限3次) + 返回键只救广告落地页；不想跳朋友圈广告可在订阅规则页停用本组',
                enable: true,
                activityIds: ['.plugin.sns.ui.SnsTimeLineUI', '.plugin.sns.ui.improve.ImproveSnsTimelineUI', '.plugin.profile.ui.ContactInfoUI'],
                rules: [
                  {
                    key: 0,
                    name: '①点击[广告]',
                    fastQuery: true,
                    matches: '@LinearLayout[clickable=true] > [text="广告" || text="廣告" || text="Sponsored"][visibleToUser=true]',
                  },
                  {
                    key: 1,
                    name: '①坐标点击[广告]',
                    fastQuery: true,
                    actionDelay: 300,
                    actionMaximum: 3,
                    position: { left: 'width * 0.9223', top: 'height * 0.5' },
                    matches: '@LinearLayout >2 [text="广告"][visibleToUser=false]',
                  },
                  {
                    key: 2,
                    name: '①单击[广告]',
                    matches: '[getChild(0).desc$="的头像"] >2 [childCount=2] > LinearLayout[text=null][clickable=true][childCount=0][index=1]',
                  },
                  {
                    preKeys: [0, 1, 2],
                    key: 25,
                    name: '②点击[关闭]',
                    fastQuery: true,
                    anyMatches: [
                      '[text^="关闭" || text*="Close" || text="關閉此廣告"][clickable=true][visibleToUser=true]',
                      '@LinearLayout[clickable=true] > [text="关闭该广告" || text*="Close"][visibleToUser=true]',
                      '@LinearLayout[index=1][clickable=true] <2 * < * - [text*="广告"]',
                      '@[text="关闭该广告"] -2 [text^="对这条广告不感兴趣"][visibleToUser=true]',
                    ],
                  },
                  {
                    preKeys: [25],
                    key: 50,
                    name: '③点击[关闭]',
                    matches: '[text="直接关闭" || text="Close" || text="关闭广告"][clickable=true]',
                  },
                  {
                    preKeys: [50],
                    key: 75,
                    name: '④点击[确认]',
                    fastQuery: true,
                    matches: '@[text="确认"][visibleToUser=true] -2 [text="不感兴趣原因"]',
                  },
                  {
                    key: 100,
                    preKeys: [1],
                    name: '⑤误触后-按[返回键]',
                    action: 'back',
                    fastQuery: true,
                    matchRoot: true,
                    actionDelay: 50,
                    activityIds: ['.plugin.appbrand.ui.AppBrandUI', '.plugin.webview.ui.tools.WebViewUI'],
                    matches: '[parent=null]',
                  },
                  {
                    key: 101,
                    preKeys: [1],
                    name: '⑤误触右上角-点击[取消]',
                    fastQuery: true,
                    matches: '@LinearLayout[clickable=true] > [text="取消"]',
                  },
                ],
              }],
            }
        """.trimIndent()

    /**
     * v2.1.75 批次 v14 朋友圈精准组（对 v2.1.74 反馈 #3644 修复）。
     *
     * 病灶实证：WeChat 8.0.81 的 ImproveSnsTimelineUI 上 v13 组 `①点击[广告]`
     * 要求父级 LinearLayout[clickable=true]，通知栏日志 140→896 轮
     * not_matched×380 + PrerequisitePending×512（②③④⑤菜单链均等待①武装），
     * 结果朋友圈广告完全无动作。
     *
     * 与参考实现 v2.6.192 `rules_brand.json` 的微信朋友圈规则对齐（同时保留
     * 我方误触红线：仅朋友圈三页 + 关闭原因弹窗，最多 6 次、每条带冷却）：
     * · 广告入口改为文案锚点 clickCenter（不再绑定特定父容器 clickable）；
     * · 独立命中「关闭该广告」「直接关闭」「关闭广告」——不再要求先点广告；
     * · 新增 `.ui.widget.dialog.f4` 关闭原因弹窗：「关闭该广告的原因」+
     *   「直接关闭」同时在场才点，避免同名按钮误触。
     *
     * 升级策略：存量 v13/v6 原样组由 [ensureWechatMomentsV14] 幂等替换（组名/
     * 键/默认开启不变）；用户编辑过/手动停过的组一律尊重不覆盖。
     */
    internal val V14_WECHAT_MOMENTS_JSON5: String =
        """
            {
              id: 'com.tencent.mm',
              name: '微信',
              groups: [{
                key: 0,
                name: '分段广告-朋友圈广告',
                desc: '官方精准版(v2.1.75 批次v14 默认开启)：文案直点 + 关闭菜单/直接关闭 + 关闭原因弹窗；不想跳朋友圈广告可在订阅规则页停用本组',
                enable: true,
                activityIds: ['.plugin.sns.ui.SnsTimeLineUI', '.plugin.sns.ui.improve.ImproveSnsTimelineUI', '.plugin.profile.ui.ContactInfoUI', '.ui.widget.dialog.f4'],
                actionMaximum: 6,
                resetMatch: 'activity',
                rules: [
                  {
                    key: 0,
                    name: '①点击[广告]',
                    fastQuery: true,
                    action: 'clickCenter',
                    actionCd: 600,
                    matches: '[text="广告" || text="廣告" || text="Sponsored"][visibleToUser=true]',
                  },
                  {
                    key: 1,
                    name: '①点击[关闭该广告]',
                    fastQuery: true,
                    action: 'clickCenter',
                    actionCd: 400,
                    matches: '[text="关闭该广告"][visibleToUser=true]',
                  },
                  {
                    key: 2,
                    name: '①点击[直接关闭]',
                    fastQuery: true,
                    action: 'clickCenter',
                    actionCd: 400,
                    matches: '[text="直接关闭"][visibleToUser=true]',
                  },
                  {
                    key: 3,
                    name: '②关闭原因弹窗[直接关闭]',
                    fastQuery: true,
                    action: 'clickCenter',
                    actionCd: 400,
                    activityIds: ['.ui.widget.dialog.f4'],
                    matches: [
                      '[text="关闭该广告的原因"][visibleToUser=true]',
                      '[text="直接关闭"][visibleToUser=true]',
                    ],
                  },
                  {
                    key: 4,
                    name: '①点击[关闭广告]',
                    fastQuery: true,
                    action: 'clickCenter',
                    actionCd: 400,
                    matches: '[text="关闭广告"][visibleToUser=true]',
                  },
                ],
              }],
            }
        """.trimIndent()

    /**
     * v2.1.75 修正：8.0.81「广告 ⌄」卡片真机闭环版（v15）。
     *
     * 真机问题（Xiaomi 2410DPN6CC · WeChat 8.0.81）：
     * · 朋友圈「广告 ⌄」卡片：v14 点击「广告」后弹层挂在 ImproveSnsTimelineUI 的
     *   PopupWindow；v14 的关闭/直接关闭规则带 activityIds 限制（且旧版 f4），
     *   弹窗窗口下活动身份不再等于 SNS 页面，后续步骤无法执行；
     * · 「广告」标记节点可能带额外空白/组合文本，仅精确 text="广告" 可能漏命中。
     *
     * v15 修正：
     * ① 组级不再写死 activityIds；只在「点广告入口」规则上保留朋友圈三页限定；
     * ② 关闭该广告 / 关闭原因弹窗→直接关闭 规则不限定 Activity（PopupWindow
     *    窗口也能执行）——文案专有，误触风险低；
     * ③ 「广告」入口同时提供精确文案 + 短前缀文案（长度/尺寸闸）兜底。
     */
    internal val V15_WECHAT_MOMENTS_JSON5: String =
        """
            {
              id: 'com.tencent.mm',
              name: '微信',
              groups: [{
                key: 0,
                name: '分段广告-朋友圈广告',
                desc: '官方精准版(v2.1.75 8.0.81 修正版)：广告标记直点 + 关闭该广告 + 关闭原因弹窗直接关闭；默认开启，可在订阅规则页停用本组',
                enable: true,
                actionMaximum: 6,
                resetMatch: 'activity',
                rules: [
                  {
                    key: 0,
                    name: '①点击[广告]',
                    fastQuery: true,
                    action: 'clickCenter',
                    actionCd: 700,
                    actionMaximum: 4,
                    activityIds: ['.plugin.sns.ui.SnsTimeLineUI', '.plugin.sns.ui.improve.ImproveSnsTimelineUI', '.plugin.profile.ui.ContactInfoUI'],
                    matches: '[text="广告" || text="廣告" || text="Sponsored"][visibleToUser=true]',
                  },
                  {
                    key: 1,
                    name: '①点击[广告-短文案兜底]',
                    fastQuery: true,
                    action: 'clickCenter',
                    actionCd: 700,
                    actionMaximum: 4,
                    activityIds: ['.plugin.sns.ui.SnsTimeLineUI', '.plugin.sns.ui.improve.ImproveSnsTimelineUI', '.plugin.profile.ui.ContactInfoUI'],
                    matches: '[text*="广告"][text.length<8][visibleToUser=true][width<420 && height<180]',
                  },
                  {
                    key: 2,
                    name: '①点击[关闭该广告]',
                    fastQuery: true,
                    action: 'clickCenter',
                    actionCd: 500,
                    actionMaximum: 4,
                    matches: '[text="关闭该广告" || desc="关闭该广告"][visibleToUser=true]',
                  },
                  {
                    key: 3,
                    name: '②关闭原因弹窗[直接关闭]',
                    fastQuery: true,
                    action: 'clickCenter',
                    actionCd: 500,
                    actionMaximum: 4,
                    matches: [
                      '[text="关闭该广告的原因"][visibleToUser=true]',
                      '[text="直接关闭"][visibleToUser=true]',
                    ],
                  },
                  {
                    key: 4,
                    name: '①点击[关闭此广告]',
                    fastQuery: true,
                    action: 'clickCenter',
                    actionCd: 500,
                    actionMaximum: 4,
                    matches: '[text="关闭此广告" || text="關閉此廣告" || desc="关闭此广告"][visibleToUser=true]',
                  },
                ],
              }],
            }
        """.trimIndent()

    /**
     * v2.1.76 朋友圈精准组 v16（对照参考实现与 GKD 窗口读取链路的最终适配版）。
     *
     * 诊断（v15 仍不跳的根因，全部来自源码对照）：
     * ① 微信朋友圈/小程序的真实内容在独立窗口层，`rootInActiveWindow` 只返回空壳，
     *    公开 `getWindows()` 还会过滤被应用屏蔽的窗口 —— 引擎对着空树评估，选择器写得对也不命中
     *    （已由 AndroidMatchHost 隐藏窗口栈 + 顶层内容窗口根修复）；
     * ② v15 的「[text*="广告"] 短文案兜底」与精确「广告」规则同屏重叠，一轮内先后点击同一胶囊
     *    会把刚弹出的菜单点掉 → 关闭该广告永远没机会执行；
     * ③ v15 缺「直接关闭」在朋友圈两页的独立规则（只有原因弹窗双条件版），两步路径漏跳；
     * ④ 规则没有本地优先 order，被微信大量 priorityTime 厂商规则排在后面，根节点过期后饿死。
     *
     * v16 规则与参考实现 brand 规则逐项对齐（自然语言备注只写本项目内部术语）：
     * · 组级不写死 Activity（由各规则限定），ignoreGlobalGroupMatch 防全局规则抢点；
     * · ① 广告入口：精确 [text="广告"] + 朋友圈两页 + fastQuery + clickCenter；
     * · ② 关闭该广告：朋友圈两页限定；③ 直接关闭：朋友圈两页限定（覆盖两步/三步路径）；
     * · ④ 关闭原因弹窗：`.ui.widget.dialog.f4` 同时出现原因标题与直接关闭才点；
     * · 全部规则 order=-1000000：排在厂商 priorityTime 规则之前评估；
     * · 若某些微信版本/机型仍无法稳定跳过（例如窗口层被 ROM 完全屏蔽），
     *   本组描述明确标注该形态属上游订阅源尚未实现。
     */
    internal val V16_WECHAT_MOMENTS_JSON5: String =
        """
            {
              id: 'com.tencent.mm',
              name: '微信',
              groups: [{
                key: 0,
                name: '分段广告-朋友圈广告',
                desc: '官方精准版(v2.1.76 8.0.81 窗口适配)：广告标记直点 + 关闭该广告 + 直接关闭 + 关闭原因弹窗；若仍无法跳过，该形态属上游订阅源尚未实现。可在订阅规则页停用本组',
                enable: true,
                ignoreGlobalGroupMatch: true,
                actionMaximum: 6,
                resetMatch: 'activity',
                rules: [
                  {
                    key: 0,
                    name: '①点击[广告]',
                    fastQuery: true,
                    action: 'clickCenter',
                    actionCd: 800,
                    actionMaximum: 4,
                    order: -1000000,
                    activityIds: ['.plugin.sns.ui.SnsTimeLineUI', '.plugin.sns.ui.improve.ImproveSnsTimelineUI'],
                    matches: '[text="广告"][visibleToUser=true]',
                  },
                  {
                    key: 1,
                    name: '①点击[关闭该广告]',
                    fastQuery: true,
                    action: 'clickCenter',
                    actionCd: 800,
                    actionMaximum: 4,
                    order: -1000000,
                    activityIds: ['.plugin.sns.ui.SnsTimeLineUI', '.plugin.sns.ui.improve.ImproveSnsTimelineUI'],
                    matches: '[text="关闭该广告"][visibleToUser=true]',
                  },
                  {
                    key: 2,
                    name: '①点击[直接关闭]',
                    fastQuery: true,
                    action: 'clickCenter',
                    actionCd: 800,
                    actionMaximum: 4,
                    order: -1000000,
                    activityIds: ['.plugin.sns.ui.SnsTimeLineUI', '.plugin.sns.ui.improve.ImproveSnsTimelineUI'],
                    matches: '[text="直接关闭"][visibleToUser=true]',
                  },
                  {
                    key: 3,
                    name: '②关闭原因弹窗[直接关闭]',
                    fastQuery: true,
                    action: 'clickCenter',
                    actionCd: 800,
                    actionMaximum: 4,
                    order: -1000000,
                    activityIds: ['.ui.widget.dialog.f4'],
                    matches: [
                      '[text="关闭该广告的原因"][visibleToUser=true]',
                      '[text="直接关闭"][visibleToUser=true]',
                    ],
                  },
                ],
              }],
            }
        """.trimIndent()

    /** 官方补充应用清单（JSON5 应用对象——经 SubscriptionInputParser 标准校验链）。 */
    val APPS_JSON5: List<String> =
        listOf(
            // 荣耀音乐（#2108 实锤：开屏广告无法跳过 · HONOR BKQ-AN10）
            """
            {
              id: 'com.hihonor.cloudmusic',
              name: '荣耀音乐',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.1)：点击跳过',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  anyMatches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 荣耀视频（#2107 实锤：开屏广告无法跳过 · HONOR BKQ-AN10）
            """
            {
              id: 'com.hihonor.youku.video',
              name: '荣耀视频',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.1)：点击跳过',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  anyMatches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 荣耀运动健康（#2105 实锤：开屏广告无法跳过 · HONOR BKQ-AN10）
            """
            {
              id: 'com.hihonor.health',
              name: '荣耀运动健康',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.1)：点击跳过',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  anyMatches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 飞鸟听书（#2020 实锤：开屏广告无法跳过 · HONOR PTP-AN10——
            // 用户侧 aoguai v89 的兜底查询曾命中，最新订阅已无该应用条目）
            """
            {
              id: 'cn.longniu.pages',
              name: '飞鸟听书',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.1)：点击跳过',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  anyMatches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 今日油价（#2154 实锤：广告没跳过 · 关闭窗口在左下角就不会进行关闭 ·
            // vivo V2547DA——uni-app/DCloud 内嵌开屏（io.dcloud.PandoraEntryActivity），
            // 18 轮评估全未命中：三方订阅只覆盖了优量汇 PortraitADActivity 变体）
            """
            {
              id: 'com.chuange.youjia',
              name: '今日油价',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.11 #2154)：点击跳过/关闭（含左下角图标钮）',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  anyMatches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[text="关闭"][visibleToUser=true]',
                    '[desc*="关闭"][desc.length<6][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                    '[vid*="close"][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 正气（#2155 实锤：广告没跳过 · HONOR BKQ-AN90——com.yxl.medicinemanager
            // 407 轮评估全未命中：两枚三方订阅均无该应用条目，全局组也追不上其布局）
            """
            {
              id: 'com.yxl.medicinemanager',
              name: '正气',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.11 #2155)：点击跳过/关闭',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  anyMatches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[text="关闭"][visibleToUser=true]',
                    '[desc*="关闭"][desc.length<6][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                    '[vid*="close"][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 智联招聘（v2.1.14 订阅单源化移植：原奥怪订阅 #86 v89 唯一不被 667
            // 覆盖的应用——两组规则在奥怪内即作者默认关 enable:false，移植后语义
            // 原样保留（默认关，需用户在规则页手动开启），零误触面变化）
            """
            {
              id: 'com.zhaopin.social',
              name: '智联招聘',
              groups: [
                {
                  key: 2,
                  name: '局部广告-我的页面卡片广告',
                  desc: '官方补充规则(v3)：关闭我的页面卡片广告（默认关，按需开启）',
                  enable: false,
                  fastQuery: true,
                  activityIds: 'com.zhaopin.social.homepage.ZSC_MainTabActivity',
                  rules: [{
                    matches: '[id="com.zhaopin.social:id/rl_banner_close"][visibleToUser=true][clickable=true]',
                  }],
                },
                {
                  key: 3,
                  name: '全屏广告-社区页面弹窗广告',
                  desc: '官方补充规则(v3)：关闭社区页弹窗推广（默认关，按需开启）',
                  enable: false,
                  activityIds: ['com.zhaopin.social.homepage.ZSC_MainTabActivity'],
                  rules: [{
                    matches: 'ImageView[clickable=true&&focusable=true] < FrameLayout + FrameLayout > ImageView[clickable=false&&focusable=false]',
                  }],
                },
              ],
            }
            """.trimIndent(),
            // 豆瓣（v7 · v2.1.46 · #3018/#2986 盲坐标误触根治——级联全量剪除）。
            //
            // #3018/#2986 现场证据（同一 #2921 设备 Xiaomi 23127PN0CC ·
            // Android 17 · width=1200 · v2.1.45）：上游 667 豆瓣组停用态下
            // 本地订阅组触发「clickCenter × 级联规则 3-7 逐档烧完」（20:31
            // 窗口 25+ 发，/root|/event|/verify 三源反复补发），用户实锤
            // 「广告是淘宝会直接打开淘宝app」+#2986「京东广告弹窗询问是否
            // 打开京东」——盲坐标落在广告热区拉起 deeplink。v6 级联自愈
            // 设计（首档不中逐档补点）在该版豆瓣上全部落点都在广告本体，
            // 级联反而把「误点一次」放大成「连点五次」。盲坐标唯一安全
            // 形态是微信 v6 式结构标记门控（matches 先钉住广告卡特征再点
            // 坐标）；无门控纯容器坐标档永久出局。
            //
            // v7 规则面（三层，全部选择器锚定、零坐标）：
            // ① 安全面（v5/v6 key0 原样）：六档文本/控件选择器 + sdk_view
            //    小控件关闭钮——有文字/控件 id 的开屏变体精准点击；
            // ② 结构化跳过钮（667 v665 rule1 同源）：可见「跳过」文本的
            //    两层 @clickable 祖先 + 尺寸闸（<500x300）防误吃正文；
            // ③ 互动广告标记（667 rule0 同款）：广告页脚标记文案附近的
            //    小型可点控件（尺寸闸 <200x200）。
            // 图标式无文本无 id 变体（#2283/#2921 场景）回为「零补充」——
            // 无快照不猜结构，补精准选择器需用户拍屏反馈；宁可不跳
            // 绝不点进广告（#2237/#3018 两轮实锤永久规约）。
            //
            // actionMaximum 5→3：v6 的 5 是级联专项（全梯+余量），剪梯后
            // 三层各自命中即点，3 次留菜单链余量。上游 667 组停用维持。
            """
            {
              id: 'com.douban.frodo',
              name: '豆瓣',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.46 #3018/#2986)：安全点击 + 结构化跳过钮 + 互动广告标记（盲坐标级联已剪除——点进广告根治）',
                matchTime: 10000,
                actionMaximum: 3,
                resetMatch: 'app',
                rules: [
                  {
                    key: 0,
                    fastQuery: true,
                    anyMatches: [
                      '[text*="跳过"][text.length<10][visibleToUser=true]',
                      '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                      '[text="关闭"][visibleToUser=true]',
                      '[desc*="关闭"][desc.length<6][visibleToUser=true]',
                      '[vid*="skip"][clickable=true][visibleToUser=true]',
                      '[vid*="close"][clickable=true][visibleToUser=true]',
                      '@View[width<170 && height<170] <3 FrameLayout <2 FrameLayout < [vid="sdk_view"]',
                      '@View[width<170 && height<170] <3 FrameLayout[childCount=3] < [vid="sdk_view"]',
                    ],
                  },
                  {
                    key: 1,
                    fastQuery: true,
                    matches: '@[clickable=true] >2 [text*="跳过"][text.length<10][width<500 && height<300][visibleToUser=true]',
                  },
                  {
                    key: 2,
                    fastQuery: true,
                    matches: '@View[text=null][clickable=true][childCount=0][visibleToUser=true][width<200 && height<200] +(1,2) TextView[index=parent.childCount.minus(1)][childCount=0] <n FrameLayout[childCount>2][text=null][desc=null] >(n+6) [text*="第三方应用" || text*="扭动手机" || text*="点击或上滑" || text*="省钱好物" || text*="扭一扭"][visibleToUser=true]',
                  },
                ],
              }],
            }
            """.trimIndent(),
            // 微信朋友圈（v6 合入 · v13 批次默认开启——#3030/#2969/#2967
            // 「朋友圈广告还是跳过不了」终局：opt-in 语义对普通用户不可发现，
            // 组停用即引擎不评估。v13 翻转 enable 默认为 true（规则内容/误触
            // 三收紧零改动；存量设备走 upgradeWechatMomentsGroupToV13；冻结
            // 原文与决策依据见 V6_WECHAT_MOMENTS_JSON5 与 RULES_VERSION 注释）。
            V16_WECHAT_MOMENTS_JSON5,
            // 微信小程序广告三连（v2.1.39 v7 首入；v2.1.41 v9 提速修订；
            // v2.1.75 v10 修复 OR 变体迁入 anyMatches；v2.1.76 v11 提速——保留
            // v10 全部选择器语义，增加本地优先 order + 首击失败 300ms 重试；存量
            // v7/v9/v10 走 ensureWechatMiniProgramV11 按组名精确定位替换——
            // 正文见 WECHAT_MINIPROGRAM_V11_JSON5 常量）。
            WECHAT_MINIPROGRAM_V11_JSON5,
            // 支付宝（v2.1.41 批次 v9 · #2823 用户实锤「支付宝无法跳过」——
            // 667 订阅应用级 enable:false 全组禁用（引擎日志实锤零触发记录），
            // 官方本地订阅补盲。六档模板 + 图标 X 结构变体；误触红线：
            // text.length 闸防吃正文 + matchTime 10s + actionMaximum 1 +
            // resetMatch app（冷启动窗口外不活跃，首页/支付页零风险）。
            """
            {
              id: 'com.eg.android.AlipayGphone',
              name: '支付宝',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.41 #2823)：点击跳过/关闭（上游订阅默认禁用支付宝段，官方补盲）',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  anyMatches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                    '[vid*="close"][clickable=true][visibleToUser=true]',
                    '@ImageView[width<130 && height<130][visibleToUser=true] <2 FrameLayout[childCount<=3]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 云马校园（v2.1.40 批次 v8 · 用户实锤「图标/无字按钮中没有我广告
            // 里对应的图标」——开屏为美团视频创意，关闭钮是左下角圆形半透明 ✕，
            // 无文字无倒计时）。六档模板全铺 text/desc/vid 三面；图标钮的终极
            // 兜底 = 快照图标候选（SnapshotRulePicks 第三类）+ 表单「图标控件
            // 钮」档——快照里选不到时请拍快照自建（组 desc 引导）。
            """
            {
              id: 'cn.com.yunma.school.app',
              name: '云马校园',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.40)：点击跳过/关闭（含图标钮 vid 档）；左下角圆形✕图标钮选不到时——音量下键拍快照，在「图标」区点它建规则',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  anyMatches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                    '[text="关闭广告" || text="跳过广告"][visibleToUser=true]',
                    '[desc="关闭广告" || desc="跳过广告"][visibleToUser=true]',
                    '[vid*="close"][vid.length<24][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 拼多多全屏弹窗安全版（v2.1.40 批次 v8 · #2804 back 误触治理）。
            // 上游组（key 2，含 action:'back' + 首页主框架 activityIds）已随本
            // 批次一次性默认停用；本组只收上游三条结构点击式规则（无 back）：
            // ① HomeActivity「其他」菜单结构（上游 key:4 原样）
            // ② NewPageMaskActivity 继续拼单/先去逛逛（上游 key:5 原样）
            // ③ 首页图标钮结构（上游 key:7 原样——ImageView 小图标 <
            //    ViewGroup 链，点击式关闭，无 vid 面的自绘变体也在射程）。
            // 纯营销弹窗（上游 back 场景）安全版不处理：宁可不跳绝不误触。
            """
            {
              id: 'com.xunmeng.pinduoduo',
              name: '拼多多',
              groups: [{
                key: 0,
                name: '全屏广告-弹窗广告（安全版）',
                desc: '官方补充规则(v2.1.40 #2804)：只点结构关闭钮，绝不按返回键（根治「点个人中心被弹回首页」）；营销弹窗不处理（宁可不跳绝不误触）——需要 back 跳过的可在订阅页重开上游组',
                matchTime: 10000,
                actionMaximum: 3,
                resetMatch: 'activity',
                rules: [
                  {
                    key: 0,
                    name: '①「其他」菜单结构(Home)',
                    fastQuery: true,
                    activityIds: '.ui.activity.HomeActivity',
                    matches: '@ViewGroup[clickable=true] - ViewGroup[childCount=3] >2 [text="其他"]',
                  },
                  {
                    key: 1,
                    name: '②继续拼单/先去逛逛(Mask)',
                    fastQuery: true,
                    activityIds: '.activity.NewPageMaskActivity',
                    matches: ['[text="继续拼单"]', '@[clickable=true] > [text="先去逛逛"]'],
                  },
                  {
                    key: 2,
                    name: '③首页图标钮结构',
                    activityIds: ['.ui.activity.HomeActivity', '.ui.activity.MainFrameActivity'],
                    matches: 'ImageView[childCount=0][width<130&&height<130] < ViewGroup[childCount=1] < @ViewGroup[childCount=1][clickable=true][visibleToUser=true] <(1,2) ViewGroup <(1,2) ViewGroup < ViewGroup < FrameLayout < FrameLayout < FrameLayout < FrameLayout < FrameLayout <(1,2,3) [parent=null]',
                  },
                ],
              }],
            }
            """.trimIndent(),
            // 喜马拉雅开屏补盲（v2.1.43 批次 v10 · #2915 实锤）。667 v664 与
            // AIsouler 均无喜马拉雅开屏组，全局组未命中变体零补充：六档模板
            // 全铺（跳过/关闭广告/原图文案 + desc + vid skip/close + 尺寸闸）。
            // 误触红线：文字面全部 length 闸 + matchTime 10s + actionMaximum 1
            // + resetMatch app；close 小钮尺寸闸 ≤130px 且可点（不碰正文关闭
            // 长句——同 v2.1.41 微信小程序④档纪律）。
            """
            {
              id: 'com.ximalaya.ting.android',
              name: '喜马拉雅',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.43)：点击跳过/关闭——订阅作者未覆盖喜马拉雅开屏（全靠全局兜底），本组补齐图标钮与文案变体；不跳时请音量下键拍快照反馈',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  anyMatches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                    '[text="关闭广告" || text="跳过广告"][visibleToUser=true]',
                    '[desc="关闭广告" || desc="跳过广告"][visibleToUser=true]',
                    '[vid*="close"][vid.length<24][clickable=true][width<=130 && height<=130][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
        )

    /**
     * 旧版「六档/八档模板」原文冻结基线（v2.1.75 anyMatches 迁移用）。
     * 这些旧条目把 OR 变体写进 matches 数组，在 AND 语义下实际永不命中；
     * 改 APPS_JSON5 为 anyMatches 后，存量设备按本基线精确比对后替换
     * （键保号；用户改过/删除的组不覆盖）。
     */
    internal val LEGACY_SPLASH_MATCHES_JSON5: List<String> =
        listOf(
            // 荣耀音乐（v2.1.1 原文）
            """
            {
              id: 'com.hihonor.cloudmusic',
              name: '荣耀音乐',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.1)：点击跳过',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  matches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 荣耀视频（v2.1.1 原文）
            """
            {
              id: 'com.hihonor.youku.video',
              name: '荣耀视频',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.1)：点击跳过',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  matches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 荣耀运动健康（v2.1.1 原文）
            """
            {
              id: 'com.hihonor.health',
              name: '荣耀运动健康',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.1)：点击跳过',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  matches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 飞鸟听书（v2.1.1 原文）
            """
            {
              id: 'cn.longniu.pages',
              name: '飞鸟听书',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.1)：点击跳过',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  matches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 今日油价（v2.1.11 原文）
            """
            {
              id: 'com.chuange.youjia',
              name: '今日油价',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.11 #2154)：点击跳过/关闭（含左下角图标钮）',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  matches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[text="关闭"][visibleToUser=true]',
                    '[desc*="关闭"][desc.length<6][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                    '[vid*="close"][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 正气（v2.1.11 原文）
            """
            {
              id: 'com.yxl.medicinemanager',
              name: '正气',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.11 #2155)：点击跳过/关闭',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  matches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[text="关闭"][visibleToUser=true]',
                    '[desc*="关闭"][desc.length<6][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                    '[vid*="close"][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 豆瓣（v2.1.46 v7 原文）
            """
            {
              id: 'com.douban.frodo',
              name: '豆瓣',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.46 #3018/#2986)：安全点击 + 结构化跳过钮 + 互动广告标记（盲坐标级联已剪除——点进广告根治）',
                matchTime: 10000,
                actionMaximum: 3,
                resetMatch: 'app',
                rules: [
                  {
                    key: 0,
                    fastQuery: true,
                    matches: [
                      '[text*="跳过"][text.length<10][visibleToUser=true]',
                      '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                      '[text="关闭"][visibleToUser=true]',
                      '[desc*="关闭"][desc.length<6][visibleToUser=true]',
                      '[vid*="skip"][clickable=true][visibleToUser=true]',
                      '[vid*="close"][clickable=true][visibleToUser=true]',
                      '@View[width<170 && height<170] <3 FrameLayout <2 FrameLayout < [vid="sdk_view"]',
                      '@View[width<170 && height<170] <3 FrameLayout[childCount=3] < [vid="sdk_view"]',
                    ],
                  },
                  {
                    key: 1,
                    fastQuery: true,
                    matches: '@[clickable=true] >2 [text*="跳过"][text.length<10][width<500 && height<300][visibleToUser=true]',
                  },
                  {
                    key: 2,
                    fastQuery: true,
                    matches: '@View[text=null][clickable=true][childCount=0][visibleToUser=true][width<200 && height<200] +(1,2) TextView[index=parent.childCount.minus(1)][childCount=0] <n FrameLayout[childCount>2][text=null][desc=null] >(n+6) [text*="第三方应用" || text*="扭动手机" || text*="点击或上滑" || text*="省钱好物" || text*="扭一扭"][visibleToUser=true]',
                  },
                ],
              }],
            }
            """.trimIndent(),
            // 支付宝（v2.1.41 原文）
            """
            {
              id: 'com.eg.android.AlipayGphone',
              name: '支付宝',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.41 #2823)：点击跳过/关闭（上游订阅默认禁用支付宝段，官方补盲）',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  matches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                    '[vid*="close"][clickable=true][visibleToUser=true]',
                    '@ImageView[width<130 && height<130][visibleToUser=true] <2 FrameLayout[childCount<=3]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 云马校园（v2.1.40 原文）
            """
            {
              id: 'cn.com.yunma.school.app',
              name: '云马校园',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.40)：点击跳过/关闭（含图标钮 vid 档）；左下角圆形✕图标钮选不到时——音量下键拍快照，在「图标」区点它建规则',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  matches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                    '[text="关闭广告" || text="跳过广告"][visibleToUser=true]',
                    '[desc="关闭广告" || desc="跳过广告"][visibleToUser=true]',
                    '[vid*="close"][vid.length<24][clickable=true][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
            // 喜马拉雅（v2.1.43 原文）
            """
            {
              id: 'com.ximalaya.ting.android',
              name: '喜马拉雅',
              groups: [{
                key: 0,
                name: '开屏广告',
                desc: '官方补充规则(v2.1.43)：点击跳过/关闭——订阅作者未覆盖喜马拉雅开屏（全靠全局兜底），本组补齐图标钮与文案变体；不跳时请音量下键拍快照反馈',
                matchTime: 10000,
                actionMaximum: 1,
                resetMatch: 'app',
                rules: [{
                  fastQuery: true,
                  matches: [
                    '[text*="跳过"][text.length<10][visibleToUser=true]',
                    '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    '[vid*="skip"][clickable=true][visibleToUser=true]',
                    '[text="关闭广告" || text="跳过广告"][visibleToUser=true]',
                    '[desc="关闭广告" || desc="跳过广告"][visibleToUser=true]',
                    '[vid*="close"][vid.length<24][clickable=true][width<=130 && height<=130][visibleToUser=true]',
                  ],
                }],
              }],
            }
            """.trimIndent(),
        )

    /** 单条应用 JSON5 → RawApp（标准校验链：选择器语法/组名/键规范化）。 */
    fun parseApp(source: String): RawSubscription.RawApp? {
        val parser =
            when (val parsed = SubscriptionInputParser.parse(source)) {
                is SubscriptionEditResult.Rejected -> return null
                is SubscriptionEditResult.Success -> parsed.value
            }
        return when (val app = parser.parseApp()) {
            is SubscriptionEditResult.Rejected -> null
            is SubscriptionEditResult.Success -> app.value
        }
    }

    data class MergeOutcome(
        val mergedApps: List<String>,
        /** 已有同名组（用户规则在场）而跳过的应用。 */
        val skippedApps: List<String>,
        val rejectedApps: List<String>,
    ) {
        val isEmpty: Boolean
            get() = mergedApps.isEmpty() && skippedApps.isEmpty() && rejectedApps.isEmpty()
    }

    /**
     * 合入本地订阅（订阅库已就绪后调用；App.kt 负责一次性守卫）。
     * 逐条 mergeApp：解析失败/组名冲突 → 跳过该应用记录在案，绝不中断批次。
     */
    suspend fun mergeIntoLocalSubscription(): MergeOutcome =
        withContext(Dispatchers.IO) {
            val merged = mutableListOf<String>()
            val skipped = mutableListOf<String>()
            val rejected = mutableListOf<String>()
            for (source in APPS_JSON5) {
                val app = parseApp(source)
                if (app == null) {
                    rejected.add(source.lineSequence().firstOrNull { it.contains("id:") }?.trim() ?: "?")
                    continue
                }
                try {
                    when (
                        val result =
                            SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { subscription ->
                                subscription.editResult { mergeApp(app) }
                            }
                    ) {
                        is SubscriptionEditResult.Rejected -> skipped.add(app.id)
                        is SubscriptionEditResult.Success -> {
                            if (result.value) merged.add(app.id)
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 订阅库异常态（快照 Failure 等）：跳过该应用，绝不中断批次
                    rejected.add(app.id)
                }
            }
            MergeOutcome(merged, skipped, rejected)
        }

    /** 合入结果引擎日志（一条汇总——遵循日志简约纪律，不逐应用刷屏）。 */
    fun logOutcome(outcome: MergeOutcome) {
        if (outcome.isEmpty) return
        val parts = mutableListOf<String>()
        if (outcome.mergedApps.isNotEmpty()) {
            parts.add("新增 " + outcome.mergedApps.size + " 款：" + outcome.mergedApps.joinToString("、"))
        }
        if (outcome.skippedApps.isNotEmpty()) {
            parts.add("跳过 " + outcome.skippedApps.size + " 款（已有同名规则组，不覆盖）")
        }
        if (outcome.rejectedApps.isNotEmpty()) {
            parts.add("解析失败 " + outcome.rejectedApps.size + " 款")
        }
        EngineEventLogWriter.log(
            kind = "vendor_rules_merged",
            message =
                "📦 厂商预装应用补充规则已合入本地订阅（批次 v$RULES_VERSION）：" +
                    parts.joinToString("；") + "——可在订阅页查看或删除",
        )
    }

    /** v2.1.39 批次 v7 微信小程序条目原文（upgradeWechatMiniProgramGroupsToV9
     * 的精确匹配基准——存量设备上这两组的存储态 = 本原文解析后按组名定位、
     * 键替换为实际存储键；用户编辑过的组与原文不一致 → 不覆盖）。 */
    internal val V7_WECHAT_MINIPROGRAM_JSON5: String =
        """
            {
              id: 'com.tencent.mm',
              name: '微信',
              groups: [{
                key: 0,
                name: '全屏广告-小程序插屏广告',
                desc: '官方补充规则(v2.1.39)：打开小程序时的插屏/弹层广告自动关闭——跳过文案 + 关闭广告文案 + 广告标记锚定X钮（GKD 容器结构）；绝不碰右上角胶囊关闭钮',
                matchTime: 30000,
                forcedTime: 30000,
                actionMaximum: 2,
                activityIds: ['.plugin.appbrand.ui.AppBrandUI', '.plugin.appbrand.launching.AppBrandLaunchProxyUI', '.plugin.appbrand.ui.AppBrandPluginUI'],
                rules: [
                  {
                    key: 0,
                    name: '①点击[跳过]',
                    fastQuery: true,
                    actionDelay: 800,
                    matches: [
                      '[text*="跳过"][text.length<10][visibleToUser=true]',
                      '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                    ],
                  },
                  {
                    key: 1,
                    name: '②点击[关闭广告]',
                    fastQuery: true,
                    matches: [
                      '[text="关闭广告" || text="关闭此广告" || text="跳过广告"][visibleToUser=true]',
                      '[desc="关闭广告" || desc="关闭此广告" || desc="跳过广告"][visibleToUser=true]',
                    ],
                  },
                  {
                    key: 2,
                    name: '③广告X钮(GDT容器)',
                    fastQuery: true,
                    actionDelay: 300,
                    actionCd: 300,
                    excludeMatches: '[text="跳过" || text="跳過"][visibleToUser=true]',
                    matches: '@ImageView[visibleToUser=true][childCount=0][text=null] < FrameLayout[childCount=1] < FrameLayout[childCount=1] <2 FrameLayout[childCount=2] - FrameLayout >4 [text="广告"]',
                  },
                ],
              }, {
                key: 1,
                name: '全屏广告-小程序激励视频',
                desc: '官方补充规则(v2.1.39)：激励视频倒计时结束出现的关闭钮自动点击（倒计时中无钮可点不会误触；不想自动关可在订阅页停用本组；如点不到请音量下键拍快照反馈）',
                matchTime: 60000,
                forcedTime: 30000,
                actionMaximum: 1,
                activityIds: ['.plugin.appbrand.ui.AppBrandUI'],
                rules: [
                  {
                    key: 0,
                    name: '①点击[关闭广告]',
                    fastQuery: true,
                    matches: [
                      '[text="关闭广告" || text="跳过广告"][visibleToUser=true]',
                      '[desc="关闭广告" || desc="跳过广告"][clickable=true][visibleToUser=true]',
                    ],
                  },
                  {
                    key: 1,
                    name: '②广告X钮(GDT容器)',
                    fastQuery: true,
                    actionDelay: 300,
                    actionCd: 500,
                    excludeMatches: '[text="跳过" || text="跳過"][visibleToUser=true]',
                    matches: '@ImageView[visibleToUser=true][childCount=0][text=null] < FrameLayout[childCount=1] < FrameLayout[childCount=1] <2 FrameLayout[childCount=2] - FrameLayout >4 [text="广告"]',
                  },
                ],
              }],
            }
        """.trimIndent()

    /** v9 升级结果（App.kt 记引擎日志，不改批次标记——失败不阻断批次）。 */
    enum class WechatMiniProgramUpgradeOutcome {
        /** 未被用户改动的组已替换为 v9 提速版（至少一组）。 */
        Upgraded,

        /** 本地订阅无微信应用（用户删除/全新安装走 APPS_JSON5 直合）→ 不回加。 */
        AppAbsent,

        /** 两组都不在场（用户删除）→ 不重建。 */
        GroupsAbsent,

        /** 在场组全部被用户编辑过（与 v7 原文不一致）→ 不覆盖。 */
        GroupsModified,

        /** 替换被并发编辑拒绝 → 下次批次不再重试。 */
        Conflict,

        /** 条目解析失败（防御分支，测试钉死不可达）。 */
        InternalError,
    }

    /**
     * v2.1.41 批次 v9 配套动作：存量设备微信小程序两组精确升级（#2816
     * 插屏提速 + #2817 激励视频变体）。
     *
     * 与豆瓣 v5 升级的路径差异（关键）：v7 两组在 appendAppGroups 合入时
     * **组键被 normalizeAppGroupKeys 重映射**（朋友圈组先入占 0/1，小程序组
     * 拿 max+1 键）——按键定位不可行。本函数按**组名**定位（组名在应用内
     * 唯一，validateGroupNames 保证），键保号替换：expectedGroup = 存储组
     * 本体（已先比对「v7 原文换实际键」与存储组完全一致，不一致 = 用户
     * 改过，该组不覆盖）。用户删除的组不重建、改动组原样保留。
     */
    suspend fun upgradeWechatMiniProgramGroupsToV9(): WechatMiniProgramUpgradeOutcome {
        val blocked =
            SubscriptionRepository.withSubscription(SubscriptionIds.LOCAL) { subscription ->
                upgradeWechatMiniProgramIn(subscription).let {
                    if (it == WechatMiniProgramUpgradeOutcome.Upgraded) null else it
                }
            }
        blocked?.let { return it }
        val result =
            SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { current ->
                val v7App = parseApp(V7_WECHAT_MINIPROGRAM_JSON5)
                val v9App = parseApp(WECHAT_MINIPROGRAM_V9_JSON5)
                val app = current.apps.find { it.id == WECHAT_APP_ID }
                if (v7App == null || v9App == null || app == null) {
                    return@editSubscription SubscriptionEditResult.Rejected(
                        SubscriptionFailureReason.RuleEditConflict,
                    )
                }
                val pairs =
                    v7App.groups.mapNotNull { v7Group ->
                        val stored = app.groups.find { it.name == v7Group.name } ?: return@mapNotNull null
                        val v9Group = v9App.groups.find { it.name == v7Group.name } ?: return@mapNotNull null
                        if (stored != v7Group.copy(key = stored.key)) return@mapNotNull null
                        stored to v9Group
                    }
                if (pairs.isEmpty()) {
                    return@editSubscription SubscriptionEditResult.Rejected(
                        SubscriptionFailureReason.RuleEditConflict,
                    )
                }
                current.editResult {
                    for ((stored, v9Group) in pairs) {
                        val r = replaceAppGroup(app, stored.key, stored, v9Group.copy(key = stored.key))
                        if (r is SubscriptionEditResult.Rejected) return@editResult r
                    }
                    SubscriptionEditResult.Success(Unit)
                }
            }
        return when (result) {
            is SubscriptionEditResult.Success -> WechatMiniProgramUpgradeOutcome.Upgraded
            is SubscriptionEditResult.Rejected -> WechatMiniProgramUpgradeOutcome.Conflict
        }
    }

    /** 升级判定的纯函数核心（无 IO——测试直测）。
     * Upgraded = 至少一组在场且未被改动（可替换）；全部在场组被改动 =
     * GroupsModified；全部缺失 = GroupsAbsent；应用缺失 = AppAbsent。 */
    fun upgradeWechatMiniProgramIn(
        subscription: RawSubscription,
    ): WechatMiniProgramUpgradeOutcome {
        val v7App = parseApp(V7_WECHAT_MINIPROGRAM_JSON5)
            ?: return WechatMiniProgramUpgradeOutcome.InternalError
        val v9App = parseApp(WECHAT_MINIPROGRAM_V9_JSON5)
            ?: return WechatMiniProgramUpgradeOutcome.InternalError
        // v9 与 v7 组名集合一致（升级不改名）——防御断言
        if (v7App.groups.map { it.name }.toSet() != v9App.groups.map { it.name }.toSet()) {
            return WechatMiniProgramUpgradeOutcome.InternalError
        }
        val app = subscription.apps.find { it.id == WECHAT_APP_ID }
            ?: return WechatMiniProgramUpgradeOutcome.AppAbsent
        var absent = 0
        var modified = 0
        var clean = 0
        for (v7Group in v7App.groups) {
            val stored = app.groups.find { it.name == v7Group.name }
            if (stored == null) {
                absent++
            } else if (stored == v7Group.copy(key = stored.key)) {
                clean++
            } else {
                modified++
            }
        }
        return when {
            absent == v7App.groups.size -> WechatMiniProgramUpgradeOutcome.GroupsAbsent
            clean == 0 -> WechatMiniProgramUpgradeOutcome.GroupsModified
            else -> WechatMiniProgramUpgradeOutcome.Upgraded
        }
    }

    /**
     * v2.1.75 修复版 v10：存量 v7/v9 微信小程序两组 → v10（matches AND 误用修复
     * + anyMatches 变体补充）。每次启动幂等核验；用户改动/删除的组一律不覆盖。
     */
    suspend fun ensureWechatMiniProgramV10(): WechatMiniProgramUpgradeOutcome {
        val blocked =
            SubscriptionRepository.withSubscription(SubscriptionIds.LOCAL) { subscription ->
                upgradeWechatMiniProgramToV10In(subscription).let {
                    if (it == WechatMiniProgramUpgradeOutcome.Upgraded) null else it
                }
            }
        blocked?.let { return it }
        val result =
            SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { current ->
                val v10App = parseApp(WECHAT_MINIPROGRAM_V10_JSON5)
                val v7App = parseApp(V7_WECHAT_MINIPROGRAM_JSON5)
                val v9App = parseApp(WECHAT_MINIPROGRAM_V9_JSON5)
                val app = current.apps.find { it.id == WECHAT_APP_ID }
                if (v10App == null || v7App == null || v9App == null || app == null) {
                    return@editSubscription SubscriptionEditResult.Rejected(
                        SubscriptionFailureReason.RuleEditConflict,
                    )
                }
                val baselines = listOf(v7App, v9App)
                val pairs =
                    v10App.groups.mapNotNull { v10Group ->
                        val stored = app.groups.find { it.name == v10Group.name } ?: return@mapNotNull null
                        val clean =
                            baselines.any { base ->
                                base.groups.any { it.name == v10Group.name && it.copy(key = stored.key) == stored }
                            }
                        if (clean) stored to v10Group else null
                    }
                if (pairs.isEmpty()) {
                    return@editSubscription SubscriptionEditResult.Rejected(
                        SubscriptionFailureReason.RuleEditConflict,
                    )
                }
                current.editResult {
                    for ((stored, v10Group) in pairs) {
                        val r =
                            replaceAppGroup(
                                app, stored.key, stored,
                                v10Group.copy(key = stored.key, enable = stored.enable ?: v10Group.enable),
                            )
                        if (r is SubscriptionEditResult.Rejected) return@editResult r
                    }
                    SubscriptionEditResult.Success(Unit)
                }
            }
        return when (result) {
            is SubscriptionEditResult.Success -> WechatMiniProgramUpgradeOutcome.Upgraded
            is SubscriptionEditResult.Rejected -> WechatMiniProgramUpgradeOutcome.Conflict
        }
    }

    /** v10 升级判定的纯函数核心（无 IO——测试直测；v7/v9 两种存量基线均可升级）。 */
    fun upgradeWechatMiniProgramToV10In(subscription: RawSubscription): WechatMiniProgramUpgradeOutcome {
        val v10App = parseApp(WECHAT_MINIPROGRAM_V10_JSON5)
            ?: return WechatMiniProgramUpgradeOutcome.InternalError
        val baselines =
            listOf(
                parseApp(V7_WECHAT_MINIPROGRAM_JSON5) ?: return WechatMiniProgramUpgradeOutcome.InternalError,
                parseApp(WECHAT_MINIPROGRAM_V9_JSON5) ?: return WechatMiniProgramUpgradeOutcome.InternalError,
            )
        val names = v10App.groups.map { it.name }.toSet()
        if (baselines.any { it.groups.map { g -> g.name }.toSet() != names }) {
            return WechatMiniProgramUpgradeOutcome.InternalError
        }
        val app = subscription.apps.find { it.id == WECHAT_APP_ID }
            ?: return WechatMiniProgramUpgradeOutcome.AppAbsent
        var absent = 0
        var clean = 0
        for (v10Group in v10App.groups) {
            val stored = app.groups.find { it.name == v10Group.name }
            if (stored == null) {
                absent++
            } else if (baselines.any { base ->
                    base.groups.any { it.name == v10Group.name && it.copy(key = stored.key) == stored }
                }
            ) {
                clean++
            }
        }
        return when {
            absent == v10App.groups.size -> WechatMiniProgramUpgradeOutcome.GroupsAbsent
            clean == 0 -> WechatMiniProgramUpgradeOutcome.GroupsModified
            else -> WechatMiniProgramUpgradeOutcome.Upgraded
        }
    }

    /**
     * v2.1.76 提速版 v11：存量 v7/v9/v10 微信小程序两组 → v11（保持跳过语义，
     * 写入本地优先 order=-1000000 + 首击失败 300ms 快速重试）。每次启动幂等核验，
     * 用户改动/删除的组一律不覆盖。
     */
    suspend fun ensureWechatMiniProgramV11(): WechatMiniProgramUpgradeOutcome {
        val blocked =
            SubscriptionRepository.withSubscription(SubscriptionIds.LOCAL) { subscription ->
                upgradeWechatMiniProgramToV11In(subscription).let {
                    if (it == WechatMiniProgramUpgradeOutcome.Upgraded) null else it
                }
            }
        blocked?.let { return it }
        val result =
            SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { current ->
                val v11App = parseApp(WECHAT_MINIPROGRAM_V11_JSON5)
                val baselines =
                    listOf(
                        parseApp(V7_WECHAT_MINIPROGRAM_JSON5),
                        parseApp(WECHAT_MINIPROGRAM_V9_JSON5),
                        parseApp(WECHAT_MINIPROGRAM_V10_JSON5),
                    )
                val app = current.apps.find { it.id == WECHAT_APP_ID }
                if (v11App == null || baselines.any { it == null } || app == null) {
                    return@editSubscription SubscriptionEditResult.Rejected(
                        SubscriptionFailureReason.RuleEditConflict,
                    )
                }
                val pairs =
                    v11App.groups.mapNotNull { v11Group ->
                        val stored = app.groups.find { it.name == v11Group.name } ?: return@mapNotNull null
                        val clean =
                            baselines.filterNotNull().any { base ->
                                base.groups.any { it.name == v11Group.name && it.copy(key = stored.key) == stored }
                            }
                        if (clean) stored to v11Group else null
                    }
                if (pairs.isEmpty()) {
                    return@editSubscription SubscriptionEditResult.Rejected(
                        SubscriptionFailureReason.RuleEditConflict,
                    )
                }
                current.editResult {
                    for ((stored, v11Group) in pairs) {
                        val r =
                            replaceAppGroup(
                                app, stored.key, stored,
                                v11Group.copy(key = stored.key, enable = stored.enable ?: v11Group.enable),
                            )
                        if (r is SubscriptionEditResult.Rejected) return@editResult r
                    }
                    SubscriptionEditResult.Success(Unit)
                }
            }
        return when (result) {
            is SubscriptionEditResult.Success -> WechatMiniProgramUpgradeOutcome.Upgraded
            is SubscriptionEditResult.Rejected -> WechatMiniProgramUpgradeOutcome.Conflict
        }
    }

    /** v11 升级判定的纯函数核心（无 IO——测试直测；v7/v9/v10 存量基线均可升级）。 */
    fun upgradeWechatMiniProgramToV11In(subscription: RawSubscription): WechatMiniProgramUpgradeOutcome {
        val v11App = parseApp(WECHAT_MINIPROGRAM_V11_JSON5)
            ?: return WechatMiniProgramUpgradeOutcome.InternalError
        val baselines =
            listOf(
                parseApp(V7_WECHAT_MINIPROGRAM_JSON5) ?: return WechatMiniProgramUpgradeOutcome.InternalError,
                parseApp(WECHAT_MINIPROGRAM_V9_JSON5) ?: return WechatMiniProgramUpgradeOutcome.InternalError,
                parseApp(WECHAT_MINIPROGRAM_V10_JSON5) ?: return WechatMiniProgramUpgradeOutcome.InternalError,
            )
        val names = v11App.groups.map { it.name }.toSet()
        if (baselines.any { it.groups.map { g -> g.name }.toSet() != names }) {
            return WechatMiniProgramUpgradeOutcome.InternalError
        }
        val app = subscription.apps.find { it.id == WECHAT_APP_ID }
            ?: return WechatMiniProgramUpgradeOutcome.AppAbsent
        var absent = 0
        var clean = 0
        for (v11Group in v11App.groups) {
            val stored = app.groups.find { it.name == v11Group.name }
            if (stored == null) {
                absent++
            } else if (baselines.any { base ->
                    base.groups.any { it.name == v11Group.name && it.copy(key = stored.key) == stored }
                }
            ) {
                clean++
            }
        }
        return when {
            absent == v11App.groups.size -> WechatMiniProgramUpgradeOutcome.GroupsAbsent
            clean == 0 -> WechatMiniProgramUpgradeOutcome.GroupsModified
            else -> WechatMiniProgramUpgradeOutcome.Upgraded
        }
    }

    /** v13 朋友圈组默认开启升级的结果（App.kt 记引擎日志，不改批次标记——失败不阻断批次）。 */
    enum class WechatMomentsUpgradeOutcome {
        /** 存量 v6 原样组已替换为 v13 默认开启版（组名/键/规则内容不变，仅 enable 与 desc 翻新）。 */
        Upgraded,

        /** 本地订阅无微信应用（用户删除/全新安装走 APPS_JSON5 直合 v13 默认开）→ 不回加。 */
        AppAbsent,

        /** 朋友圈组不在场（用户删除）→ 不重建。 */
        GroupsAbsent,

        /** 组与 v6 原文不一致（用户编辑过/已在订阅页手动开过 enable——自行处置态）→ 不覆盖。 */
        GroupsModified,

        /** 替换被并发编辑拒绝 → 下次批次不再重试。 */
        Conflict,

        /** 基准常量解析失败（防御分支，测试钉死不可达）。 */
        InternalError,
    }

    /**
     * v2.1.46 批次 v13 配套动作：存量设备（v2.1.20–v2.1.45 合入过 v6
     * 朋友圈组、enable:false 落库）的「分段广告-朋友圈广告」组精确升级为
     * v13 默认开启版（#3030/#2969/#2967「朋友圈广告还是跳过不了」终局）。
     *
     * 路径与 v9 小程序升级同构：组键在 appendAppGroups 合入时可能被
     * normalizeAppGroupKeys 重映射（v7 小程序批次后微信应用含多组）——按
     * **组名**定位（组名在应用内唯一，validateGroupNames 保证），键保号
     * 替换；expectedGroup = 存储组本体（已先比对「v6 原文换实际键」与存储
     * 组完全一致——**用户手动开过 enable 的组与原文不一致，天然不覆盖**
     * （该设备已自行处置），编辑/删除同理尊重）。升级仅翻转 enable 默认
     * 与 desc，规则内容字节级一致（误触三收紧原样）；用户的组级开关覆写
     * （AppGroupConfig subsId=-2）跨升级保留且仍最高优先——升级后用户仍
     * 可在订阅规则页随时停用（RuleGroupPolicy 生效链原样）。
     *
     * 全新安装/跳版升级（≤v2.1.19 直升 v2.1.46+）不走本函数：本地订阅无
     * 朋友圈组，APPS_JSON5 v13 内容（enable:true）首次合入即默认开。
     *
     * @return 升级结果（App.kt 记引擎日志，不改批次标记——失败不阻断批次）
     */
    suspend fun upgradeWechatMomentsGroupToV13(): WechatMomentsUpgradeOutcome {
        val blocked =
            SubscriptionRepository.withSubscription(SubscriptionIds.LOCAL) { subscription ->
                upgradeWechatMomentsIn(subscription).let {
                    if (it == WechatMomentsUpgradeOutcome.Upgraded) null else it
                }
            }
        blocked?.let { return it }
        val result =
            SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { current ->
                val v6Group = parseApp(V6_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                val v13Group = parseApp(V13_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                val app = current.apps.find { it.id == WECHAT_APP_ID }
                if (v6Group == null || v13Group == null || app == null) {
                    return@editSubscription SubscriptionEditResult.Rejected(
                        SubscriptionFailureReason.RuleEditConflict,
                    )
                }
                val stored = app.groups.find { it.name == v6Group.name }
                if (stored == null || stored != v6Group.copy(key = stored.key)) {
                    return@editSubscription SubscriptionEditResult.Rejected(
                        SubscriptionFailureReason.RuleEditConflict,
                    )
                }
                current.editResult {
                    replaceAppGroup(app, stored.key, stored, v13Group.copy(key = stored.key))
                }
            }
        return when (result) {
            is SubscriptionEditResult.Success -> WechatMomentsUpgradeOutcome.Upgraded
            is SubscriptionEditResult.Rejected -> WechatMomentsUpgradeOutcome.Conflict
        }
    }

    /**
     * v2.1.75 批次 v14：存量 v13/v6 朋友圈组 → v14 精准组（#3644 修复）。
     * 每次启动幂等核验：已是 v14 或用户改动过 → 直接返回不触碰。
     */
    suspend fun ensureWechatMomentsV14(): WechatMomentsUpgradeOutcome {
        val blocked =
            SubscriptionRepository.withSubscription(SubscriptionIds.LOCAL) { subscription ->
                upgradeWechatMomentsToV14In(subscription).let {
                    if (it == WechatMomentsUpgradeOutcome.Upgraded) null else it
                }
            }
        blocked?.let { return it }
        val result =
            SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { current ->
                val v6Group = parseApp(V6_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                val v13Group = parseApp(V13_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                val v14Group = parseApp(V14_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                val app = current.apps.find { it.id == WECHAT_APP_ID }
                if (v6Group == null || v13Group == null || v14Group == null || app == null) {
                    return@editSubscription SubscriptionEditResult.Rejected(
                        SubscriptionFailureReason.RuleEditConflict,
                    )
                }
                val stored = app.groups.find { it.name == v14Group.name }
                val baseline = stored?.let { s ->
                    listOf(v6Group, v13Group).firstOrNull { s == it.copy(key = s.key) }
                }
                if (stored == null || baseline == null) {
                    return@editSubscription SubscriptionEditResult.Rejected(
                        SubscriptionFailureReason.RuleEditConflict,
                    )
                }
                current.editResult {
                    replaceAppGroup(app, stored.key, stored, v14Group.copy(key = stored.key))
                }
            }
        return when (result) {
            is SubscriptionEditResult.Success -> WechatMomentsUpgradeOutcome.Upgraded
            is SubscriptionEditResult.Rejected -> WechatMomentsUpgradeOutcome.Conflict
        }
    }

    /**
     * v2.1.75 修正版：存量 v14/v13/v6 朋友圈组 → v15（8.0.81「广告 ⌄」弹窗窗口修复）。
     * 每次启动幂等核验；用户改动过的组一律不覆盖。
     */
    suspend fun ensureWechatMomentsV15(): WechatMomentsUpgradeOutcome {
        val blocked =
            SubscriptionRepository.withSubscription(SubscriptionIds.LOCAL) { subscription ->
                upgradeWechatMomentsToV15In(subscription).let {
                    if (it == WechatMomentsUpgradeOutcome.Upgraded) null else it
                }
            }
        blocked?.let { return it }
        val result =
            SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { current ->
                val v6Group = parseApp(V6_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                val v13Group = parseApp(V13_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                val v14Group = parseApp(V14_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                val v15Group = parseApp(V15_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                val app = current.apps.find { it.id == WECHAT_APP_ID }
                if (v6Group == null || v13Group == null || v14Group == null || v15Group == null || app == null) {
                    return@editSubscription SubscriptionEditResult.Rejected(
                        SubscriptionFailureReason.RuleEditConflict,
                    )
                }
                val stored = app.groups.find { it.name == v15Group.name }
                val baseline = stored?.let { s ->
                    listOf(v6Group, v13Group, v14Group).firstOrNull { baseline ->
                        // 忽略 enable 差异（v6 默认关，用户手动开后 enable=true 的存量设备
                        // 历史上被 v13 精确比对跳过——正是老设备仍跑旧 v6/v13 的成因）。
                        s.copy(enable = baseline.enable) == baseline.copy(key = s.key)
                    }
                }
                if (stored == null || baseline == null) {
                    return@editSubscription SubscriptionEditResult.Rejected(
                        SubscriptionFailureReason.RuleEditConflict,
                    )
                }
                current.editResult {
                    replaceAppGroup(
                        app, stored.key, stored,
                        v15Group.copy(key = stored.key, enable = stored.enable ?: v15Group.enable),
                    )
                }
            }
        return when (result) {
            is SubscriptionEditResult.Success -> WechatMomentsUpgradeOutcome.Upgraded
            is SubscriptionEditResult.Rejected -> WechatMomentsUpgradeOutcome.Conflict
        }
    }

    /** v15 升级判定的纯函数核心（无 IO——测试直测）。 */
    fun upgradeWechatMomentsToV15In(subscription: RawSubscription): WechatMomentsUpgradeOutcome {
        val baselines = listOf(
            parseApp(V6_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                ?: return WechatMomentsUpgradeOutcome.InternalError,
            parseApp(V13_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                ?: return WechatMomentsUpgradeOutcome.InternalError,
            parseApp(V14_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                ?: return WechatMomentsUpgradeOutcome.InternalError,
        )
        val v15Group = parseApp(V15_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
            ?: return WechatMomentsUpgradeOutcome.InternalError
        if (baselines.any { it.name != v15Group.name }) return WechatMomentsUpgradeOutcome.InternalError
        val app = subscription.apps.find { it.id == WECHAT_APP_ID }
            ?: return WechatMomentsUpgradeOutcome.AppAbsent
        val stored = app.groups.find { it.name == v15Group.name }
            ?: return WechatMomentsUpgradeOutcome.GroupsAbsent
        // enable 不参与基线比对：v6 默认关、用户手动开过的存量组（enable=true）也要能升级。
        val baseline = baselines.any { stored.copy(enable = it.enable) == it.copy(key = stored.key) }
        return if (baseline) WechatMomentsUpgradeOutcome.Upgraded
        else WechatMomentsUpgradeOutcome.GroupsModified
    }

    /**
     * v2.1.76 朋友圈精准组 v16：存量 v6/v13/v14/v15 官方基线 → v16。
     * 每次启动幂等核验；用户改动过/手动停用过的组仍尊重其 enable 与内容，不覆盖。
     */
    suspend fun ensureWechatMomentsV16(): WechatMomentsUpgradeOutcome {
        val blocked =
            SubscriptionRepository.withSubscription(SubscriptionIds.LOCAL) { subscription ->
                upgradeWechatMomentsToV16In(subscription).let {
                    if (it == WechatMomentsUpgradeOutcome.Upgraded) null else it
                }
            }
        blocked?.let { return it }
        val result =
            SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { current ->
                val v6Group = parseApp(V6_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                val v13Group = parseApp(V13_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                val v14Group = parseApp(V14_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                val v15Group = parseApp(V15_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                val v16Group = parseApp(V16_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                val app = current.apps.find { it.id == WECHAT_APP_ID }
                if (v6Group == null || v13Group == null || v14Group == null || v15Group == null ||
                    v16Group == null || app == null
                ) {
                    return@editSubscription SubscriptionEditResult.Rejected(
                        SubscriptionFailureReason.RuleEditConflict,
                    )
                }
                val stored = app.groups.find { it.name == v16Group.name }
                val baseline = stored?.let { s ->
                    listOf(v6Group, v13Group, v14Group, v15Group).firstOrNull { baseline ->
                        s.copy(enable = baseline.enable) == baseline.copy(key = s.key)
                    }
                }
                if (stored == null || baseline == null) {
                    return@editSubscription SubscriptionEditResult.Rejected(
                        SubscriptionFailureReason.RuleEditConflict,
                    )
                }
                current.editResult {
                    replaceAppGroup(
                        app, stored.key, stored,
                        v16Group.copy(key = stored.key, enable = stored.enable ?: v16Group.enable),
                    )
                }
            }
        return when (result) {
            is SubscriptionEditResult.Success -> WechatMomentsUpgradeOutcome.Upgraded
            is SubscriptionEditResult.Rejected -> WechatMomentsUpgradeOutcome.Conflict
        }
    }

    /** v16 升级判定的纯函数核心（无 IO——测试直测；enable 不参与基线比对）。 */
    fun upgradeWechatMomentsToV16In(subscription: RawSubscription): WechatMomentsUpgradeOutcome {
        val baselines = listOf(
            parseApp(V6_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                ?: return WechatMomentsUpgradeOutcome.InternalError,
            parseApp(V13_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                ?: return WechatMomentsUpgradeOutcome.InternalError,
            parseApp(V14_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                ?: return WechatMomentsUpgradeOutcome.InternalError,
            parseApp(V15_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
                ?: return WechatMomentsUpgradeOutcome.InternalError,
        )
        val v16Group = parseApp(V16_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
            ?: return WechatMomentsUpgradeOutcome.InternalError
        if (baselines.any { it.name != v16Group.name }) return WechatMomentsUpgradeOutcome.InternalError
        val app = subscription.apps.find { it.id == WECHAT_APP_ID }
            ?: return WechatMomentsUpgradeOutcome.AppAbsent
        val stored = app.groups.find { it.name == v16Group.name }
            ?: return WechatMomentsUpgradeOutcome.GroupsAbsent
        val baseline = baselines.any { stored.copy(enable = it.enable) == it.copy(key = stored.key) }
        return if (baseline) WechatMomentsUpgradeOutcome.Upgraded
        else WechatMomentsUpgradeOutcome.GroupsModified
    }

    /** v14 升级判定的纯函数核心（无 IO——测试直测）。 */
    fun upgradeWechatMomentsToV14In(subscription: RawSubscription): WechatMomentsUpgradeOutcome {
        val v6Group = parseApp(V6_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
            ?: return WechatMomentsUpgradeOutcome.InternalError
        val v13Group = parseApp(V13_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
            ?: return WechatMomentsUpgradeOutcome.InternalError
        val v14Group = parseApp(V14_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
            ?: return WechatMomentsUpgradeOutcome.InternalError
        if (v14Group.name != v13Group.name) return WechatMomentsUpgradeOutcome.InternalError
        val app = subscription.apps.find { it.id == WECHAT_APP_ID }
            ?: return WechatMomentsUpgradeOutcome.AppAbsent
        val stored = app.groups.find { it.name == v14Group.name }
            ?: return WechatMomentsUpgradeOutcome.GroupsAbsent
        val baseline = listOf(v6Group, v13Group).any { stored == it.copy(key = stored.key) }
        return if (baseline) WechatMomentsUpgradeOutcome.Upgraded
        else WechatMomentsUpgradeOutcome.GroupsModified
    }

    /** v13 升级判定的纯函数核心（无 IO——测试直测）。
     * Upgraded = 朋友圈组在场且与 v6 原文（键替换后）完全一致（可替换）；
     * GroupsModified = 在场但被用户改动/手动开过；GroupsAbsent = 被删除；
     * AppAbsent = 本地订阅无微信应用。 */
    fun upgradeWechatMomentsIn(
        subscription: RawSubscription,
    ): WechatMomentsUpgradeOutcome {
        val v6Group = parseApp(V6_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
            ?: return WechatMomentsUpgradeOutcome.InternalError
        val v13Group = parseApp(V13_WECHAT_MOMENTS_JSON5)?.groups?.singleOrNull()
            ?: return WechatMomentsUpgradeOutcome.InternalError
        // v13 与 v6 组名一致（升级不改名）——防御断言
        if (v6Group.name != v13Group.name) return WechatMomentsUpgradeOutcome.InternalError
        val app = subscription.apps.find { it.id == WECHAT_APP_ID }
            ?: return WechatMomentsUpgradeOutcome.AppAbsent
        val stored = app.groups.find { it.name == v6Group.name }
            ?: return WechatMomentsUpgradeOutcome.GroupsAbsent
        return if (stored == v6Group.copy(key = stored.key)) {
            WechatMomentsUpgradeOutcome.Upgraded
        } else {
            WechatMomentsUpgradeOutcome.GroupsModified
        }
    }

    /** v4 批次豆瓣条目原文（upgradeDoubanGroupToV5 的 expectedGroup 精确
     * 匹配基准——只替换未被用户改动的 v4 组，用户编辑/删除/自建一概尊重）。 */
    private val V4_DOUBAN_JSON5: String =
        """
        {
          id: 'com.douban.frodo',
          name: '豆瓣',
          groups: [{
            key: 0,
            name: '开屏广告',
            desc: '官方补充规则(v2.1.18 #2237)：安全点击跳过/关闭（坐标点击误触治理——上游坐标组已默认停用）',
            matchTime: 10000,
            actionMaximum: 2,
            resetMatch: 'app',
            rules: [{
              fastQuery: true,
              matches: [
                '[text*="跳过"][text.length<10][visibleToUser=true]',
                '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                '[text="关闭"][visibleToUser=true]',
                '[desc*="关闭"][desc.length<6][visibleToUser=true]',
                '[vid*="skip"][clickable=true][visibleToUser=true]',
                '[vid*="close"][clickable=true][visibleToUser=true]',
                '@View[width<170 && height<170] <3 FrameLayout <2 FrameLayout < [vid="sdk_view"]',
                '@View[width<170 && height<170] <3 FrameLayout[childCount=3] < [vid="sdk_view"]',
              ],
            }],
          }],
        }
        """.trimIndent()

    /** v5 批次豆瓣条目原文（upgradeDoubanGroupToV6 的 expectedGroup 精确
     * 匹配基准——v2.1.20-v2.1.43 设备在场的豆瓣组形态；多行字符串不可
     * const（编译期常量限基本类型/单行），私有 val 等值语义不变）。 */
    private val V5_DOUBAN_JSON5: String =
        """
        {
          id: 'com.douban.frodo',
          name: '豆瓣',
          groups: [{
            key: 0,
            name: '开屏广告',
            desc: '官方补充规则(v2.1.20 #2283)：安全点击 + 宽度分档坐标（无级联误触）+ 互动广告标记',
            matchTime: 10000,
            actionMaximum: 2,
            resetMatch: 'app',
            rules: [
              {
                key: 0,
                fastQuery: true,
                matches: [
                  '[text*="跳过"][text.length<10][visibleToUser=true]',
                  '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                  '[text="关闭"][visibleToUser=true]',
                  '[desc*="关闭"][desc.length<6][visibleToUser=true]',
                  '[vid*="skip"][clickable=true][visibleToUser=true]',
                  '[vid*="close"][clickable=true][visibleToUser=true]',
                  '@View[width<170 && height<170] <3 FrameLayout <2 FrameLayout < [vid="sdk_view"]',
                  '@View[width<170 && height<170] <3 FrameLayout[childCount=3] < [vid="sdk_view"]',
                ],
              },
              {
                key: 1,
                fastQuery: true,
                matches: '@View[text=null][clickable=true][childCount=0][visibleToUser=true][width<200 && height<200] +(1,2) TextView[index=parent.childCount.minus(1)][childCount=0] <n FrameLayout[childCount>2][text=null][desc=null] >(n+6) [text*="第三方应用" || text*="扭动手机" || text*="点击或上滑" || text*="省钱好物" || text*="扭一扭"][visibleToUser=true]',
              },
              {
                key: 10,
                fastQuery: true,
                position: { left: 'width * 0.868', top: 'width * 0.09' },
                matches: '[vid="ad_parent" || vid="ad_view" || vid="sdk_view"][visibleToUser=true][childCount!=0][width=1216]',
              },
              {
                key: 11,
                fastQuery: true,
                position: { left: 'width * 0.875', top: 'width * 0.125' },
                matches: '[vid="ad_parent" || vid="ad_view" || vid="sdk_view"][visibleToUser=true][childCount!=0][width=1440]',
              },
              {
                key: 12,
                fastQuery: true,
                position: { left: 'width * 0.875', top: 'width * 0.137' },
                matches: '[vid="ad_parent" || vid="ad_view" || vid="sdk_view"][visibleToUser=true][childCount!=0][width=1224]',
              },
              {
                key: 13,
                fastQuery: true,
                position: { left: 'width * 0.875', top: 'width * 0.137' },
                matches: '[vid="ad_parent" || vid="ad_view" || vid="sdk_view"][visibleToUser=true][childCount!=0][width>=720 && width<1200]',
              },
              {
                key: 14,
                fastQuery: true,
                position: { left: 'width * 0.875', top: 'width * 0.17' },
                matches: '[vid="ad_parent" || vid="ad_view" || vid="sdk_view"][visibleToUser=true][childCount!=0][width>=1200 && width!=1216 && width!=1224 && width!=1440]',
              },
            ],
          }],
        }
        """.trimIndent()

    /** v6 批次豆瓣条目原文（upgradeDoubanGroupToV7 的 expectedGroup 精确匹配
     * 基准——v2.1.44/v2.1.45 设备在场的豆瓣组形态（#2921 级联版）；v2.1.46
     * 批次 v12 起该组被 v7 剪梯版替换，本原文仅作存量精确匹配用）。 */
    internal val V6_DOUBAN_JSON5: String =
        """
        {
          id: 'com.douban.frodo',
          name: '豆瓣',
          groups: [{
            key: 0,
            name: '开屏广告',
            desc: '官方补充规则(v2.1.44 #2921)：安全点击 + 结构化跳过钮 + 坐标级联自愈（宽屏剔除0.10误触档）',
            matchTime: 10000,
            actionMaximum: 5,
            resetMatch: 'app',
            rules: [
              {
                key: 0,
                fastQuery: true,
                matches: [
                  '[text*="跳过"][text.length<10][visibleToUser=true]',
                  '[desc*="跳过"][desc.length<10][visibleToUser=true]',
                  '[text="关闭"][visibleToUser=true]',
                  '[desc*="关闭"][desc.length<6][visibleToUser=true]',
                  '[vid*="skip"][clickable=true][visibleToUser=true]',
                  '[vid*="close"][clickable=true][visibleToUser=true]',
                  '@View[width<170 && height<170] <3 FrameLayout <2 FrameLayout < [vid="sdk_view"]',
                  '@View[width<170 && height<170] <3 FrameLayout[childCount=3] < [vid="sdk_view"]',
                ],
              },
              {
                key: 1,
                fastQuery: true,
                matches: '@[clickable=true] >2 [text*="跳过"][text.length<10][width<500 && height<300][visibleToUser=true]',
              },
              {
                key: 2,
                fastQuery: true,
                matches: '@View[text=null][clickable=true][childCount=0][visibleToUser=true][width<200 && height<200] +(1,2) TextView[index=parent.childCount.minus(1)][childCount=0] <n FrameLayout[childCount>2][text=null][desc=null] >(n+6) [text*="第三方应用" || text*="扭动手机" || text*="点击或上滑" || text*="省钱好物" || text*="扭一扭"][visibleToUser=true]',
              },
              {
                key: 20,
                fastQuery: true,
                position: { left: 'width * 0.875', top: 'width * 0.125' },
                matches: '[vid="ad_parent" || vid="ad_view" || vid="sdk_view"][visibleToUser=true][childCount!=0][width>=1200]',
              },
              {
                key: 21,
                preKeys: [20],
                fastQuery: true,
                position: { left: 'width * 0.875', top: 'width * 0.135' },
                matches: '[vid="ad_parent" || vid="ad_view" || vid="sdk_view"][visibleToUser=true][childCount!=0][width>=1200]',
              },
              {
                key: 22,
                preKeys: [21],
                fastQuery: true,
                position: { left: 'width * 0.875', top: 'width * 0.17' },
                matches: '[vid="ad_parent" || vid="ad_view" || vid="sdk_view"][visibleToUser=true][childCount!=0][width>=1200]',
              },
              {
                key: 23,
                preKeys: [22],
                fastQuery: true,
                position: { left: 'width * 0.875', top: 'width * 0.20' },
                matches: '[vid="ad_parent" || vid="ad_view" || vid="sdk_view"][visibleToUser=true][childCount!=0][width>=1200]',
              },
              {
                key: 24,
                preKeys: [23],
                fastQuery: true,
                position: { left: 'width * 0.868', top: 'width * 0.09' },
                matches: '[vid="ad_parent" || vid="ad_view" || vid="sdk_view"][visibleToUser=true][childCount!=0][width>=1200]',
              },
              {
                key: 30,
                fastQuery: true,
                position: { left: 'width * 0.875', top: 'width * 0.10' },
                matches: '[vid="ad_parent" || vid="ad_view" || vid="sdk_view"][visibleToUser=true][childCount!=0][width>=720 && width<1200]',
              },
              {
                key: 31,
                preKeys: [30],
                fastQuery: true,
                position: { left: 'width * 0.875', top: 'width * 0.135' },
                matches: '[vid="ad_parent" || vid="ad_view" || vid="sdk_view"][visibleToUser=true][childCount!=0][width>=720 && width<1200]',
              },
              {
                key: 32,
                preKeys: [31],
                fastQuery: true,
                position: { left: 'width * 0.875', top: 'width * 0.17' },
                matches: '[vid="ad_parent" || vid="ad_view" || vid="sdk_view"][visibleToUser=true][childCount!=0][width>=720 && width<1200]',
              },
              {
                key: 33,
                preKeys: [32],
                fastQuery: true,
                position: { left: 'width * 0.875', top: 'width * 0.20' },
                matches: '[vid="ad_parent" || vid="ad_view" || vid="sdk_view"][visibleToUser=true][childCount!=0][width>=720 && width<1200]',
              },
            ],
          }],
        }
        """.trimIndent()

    /** v5 豆瓣升级结果（App.kt 只记日志，不改批次标记）。 */
    enum class DoubanUpgradeOutcome {
        /** v4 组在场且未被改动 → 已替换为 v5。 */
        Upgraded,

        /** 本地订阅无豆瓣应用（用户删除 / 全新安装首合并路径）→ 不回加。 */
        AppAbsent,

        /** 豆瓣应用在场但无 key=0 组（用户删除该组）→ 不重建。 */
        GroupAbsent,

        /** v4 组被用户编辑过（与 v4 原文不一致）→ 不覆盖。 */
        GroupModified,

        /** 替换被并发编辑拒绝（用户同时改规则）→ 下次批次不再重试。 */
        Conflict,

        /** v5 条目自身解析失败（防御分支，测试钉死不可达）。 */
        InternalError,
    }

    /**
     * v2.1.20 批次 v5 配套动作：存量设备的 v4 豆瓣组精确升级到 v5。
     *
     * 背景：mergeApp 对同名组一概拒绝（用户规则永不让位），批次 v5 的豆瓣
     * 新规则在 v2.1.19 设备上永远进不去——#2283 的修复必须走本函数。
     *
     * 语义（三层用户尊重）：
     * · 豆瓣应用被用户删除 → 不回加（v4 头注释「用户删除后本批次不再回加」）；
     * · key=0 组被用户删除 → 不重建；
     * · 组内容与 v4 原文不一致（用户编辑过）→ 不覆盖；
     * · 组与 v4 原文完全一致 → replaceAppGroup 原子替换（组键 0 不变，
     *   用户的组开关覆写（AppGroupConfig subsId=-2）跨升级保留）。
     *
     * 全新安装/跳版升级（≤v2.1.17 → v2.1.20）不走本函数：本地订阅无豆瓣
     * 条目，APPS_JSON5 v5 内容经 mergeIntoLocalSubscription 首次合入即最新。
     *
     * @return 升级结果（App.kt 记引擎日志，不改批次标记——失败不阻断批次）
     */
    /** v4→v5 升级判定的纯函数核心（无 IO——测试直测）。
     * @return 结果 + 升级成功时的新订阅对象（调用方落库） */
    fun upgradeDoubanGroupIn(
        subscription: RawSubscription,
    ): Pair<DoubanUpgradeOutcome, RawSubscription?> {
        val v4Group = parseApp(V4_DOUBAN_JSON5)?.groups?.singleOrNull()
            ?: return DoubanUpgradeOutcome.InternalError to null
        // v2.1.44：APPS_JSON5 豆瓣条目已是 v6——v4→v5 升级的替换目标改取
        // V5_DOUBAN_JSON5 原文（批次原文常量化），随后的 upgradeDoubanGroupToV6
        // 在同一批次流内接力 v5→v6（App.kt 顺序调用，跳版设备两跳落位 v6）。
        val v5Group = parseApp(V5_DOUBAN_JSON5)?.groups?.singleOrNull()
            ?: return DoubanUpgradeOutcome.InternalError to null
        val app = subscription.apps.find { it.id == DOUBAN_APP_ID }
        when {
            app == null -> return DoubanUpgradeOutcome.AppAbsent to null
            app.groups.none { it.key == v4Group.key } ->
                return DoubanUpgradeOutcome.GroupAbsent to null
            app.groups.single { it.key == v4Group.key } != v4Group ->
                return DoubanUpgradeOutcome.GroupModified to null
        }
        // replaceAppGroup 对缺失应用会走插入分支——预检已保证在场，此处仅
        // 防御并发删除竞态（RuleMissing 拒绝，绝不回加）
        val result =
            subscription.editResult {
                val currentApp =
                    subscription.apps.find { it.id == DOUBAN_APP_ID }
                        ?: return@editResult SubscriptionEditResult.Rejected(
                            SubscriptionFailureReason.RuleMissing,
                        )
                replaceAppGroup(currentApp, v4Group.key, v4Group, v5Group)
            }
        return when (result) {
            is SubscriptionEditResult.Success -> DoubanUpgradeOutcome.Upgraded to result.value
            is SubscriptionEditResult.Rejected -> DoubanUpgradeOutcome.Conflict to null
        }
    }

    suspend fun upgradeDoubanGroupToV5(): DoubanUpgradeOutcome {
        // 读锁预检：用户删除/编辑场景直接返回（不回加不覆盖）
        val blocked =
            SubscriptionRepository.withSubscription(SubscriptionIds.LOCAL) { subscription ->
                upgradeDoubanGroupIn(subscription).first.let {
                    if (it == DoubanUpgradeOutcome.Upgraded) null else it
                }
            }
        blocked?.let { return it }
        // 原子替换（replaceAppGroup 自带 expectedGroup 精确匹配——编辑竞态
        // 由 RuleEditConflict 拦截，绝不覆盖用户刚做的改动）
        val result =
            SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { current ->
                val (outcome, next) = upgradeDoubanGroupIn(current)
                when (outcome) {
                    DoubanUpgradeOutcome.Upgraded ->
                        SubscriptionEditResult.Success(requireNotNull(next))
                    else -> SubscriptionEditResult.Rejected(SubscriptionFailureReason.RuleEditConflict)
                }
            }
        return when (result) {
            is SubscriptionEditResult.Success -> DoubanUpgradeOutcome.Upgraded
            is SubscriptionEditResult.Rejected -> DoubanUpgradeOutcome.Conflict
        }
    }

    /**
     * v2.1.44 批次 v11 配套动作：存量设备的 v5 豆瓣组精确升级到 v6
     * （#2921 三重根因根治——级联官方化）。
     *
     * 与 v4→v5 升级同构（三层用户尊重语义原样）：
     * · 豆瓣应用被用户删除 → 不回加；
     * · key=0 组被用户删除 → 不重建；
     * · 组内容与 v5 原文不一致（用户编辑过）→ 不覆盖；
     * · 组与 v5 原文完全一致 → replaceAppGroup 原子替换（组键 0 不变，
     *   用户的组开关覆写跨升级保留）。
     *
     * 跳版链路（≤v2.1.19 → v2.1.44 直升）：App.kt 批次流先跑 v5 升级
     * （v4→v5）再跑本函数（v5→v6）——两跳都在同一次批次执行内完成，
     * 豆瓣组落位 v6。全新安装首合并路径直接合入 APPS_JSON5 v6 内容，
     * 不经本函数。
     *
     * @return 升级结果（App.kt 记引擎日志，不改批次标记——失败不阻断批次）
     */
    fun upgradeDoubanGroupV6In(
        subscription: RawSubscription,
    ): Pair<DoubanUpgradeOutcome, RawSubscription?> {
        val v5Group = parseApp(V5_DOUBAN_JSON5)?.groups?.singleOrNull()
            ?: return DoubanUpgradeOutcome.InternalError to null
        // v2.1.46：APPS_JSON5 豆瓣条目已是 v7（剪梯版）——v5→v6 升级的替换
        // 目标改取 V6_DOUBAN_JSON5 冻结原文（批次原文常量化），随后的
        // upgradeDoubanGroupToV7 在同一批次流内接力 v6→v7（App.kt 顺序
        // 调用，跳版设备三跳落位 v7）。
        val v6Group = parseApp(V6_DOUBAN_JSON5)?.groups?.singleOrNull()
            ?: return DoubanUpgradeOutcome.InternalError to null
        val app = subscription.apps.find { it.id == DOUBAN_APP_ID }
        when {
            app == null -> return DoubanUpgradeOutcome.AppAbsent to null
            app.groups.none { it.key == v5Group.key } ->
                return DoubanUpgradeOutcome.GroupAbsent to null
            app.groups.single { it.key == v5Group.key } != v5Group ->
                return DoubanUpgradeOutcome.GroupModified to null
        }
        // replaceAppGroup 对缺失应用会走插入分支——预检已保证在场，此处仅
        // 防御并发删除竞态（RuleMissing 拒绝，绝不回加）
        val result =
            subscription.editResult {
                val currentApp =
                    subscription.apps.find { it.id == DOUBAN_APP_ID }
                        ?: return@editResult SubscriptionEditResult.Rejected(
                            SubscriptionFailureReason.RuleMissing,
                        )
                replaceAppGroup(currentApp, v5Group.key, v5Group, v6Group)
            }
        return when (result) {
            is SubscriptionEditResult.Success -> DoubanUpgradeOutcome.Upgraded to result.value
            is SubscriptionEditResult.Rejected -> DoubanUpgradeOutcome.Conflict to null
        }
    }

    suspend fun upgradeDoubanGroupToV6(): DoubanUpgradeOutcome {
        // 读锁预检：用户删除/编辑场景直接返回（不回加不覆盖）
        val blocked =
            SubscriptionRepository.withSubscription(SubscriptionIds.LOCAL) { subscription ->
                upgradeDoubanGroupV6In(subscription).first.let {
                    if (it == DoubanUpgradeOutcome.Upgraded) null else it
                }
            }
        blocked?.let { return it }
        // 原子替换（replaceAppGroup 自带 expectedGroup 精确匹配——编辑竞态
        // 由 RuleEditConflict 拦截，绝不覆盖用户刚做的改动）
        val result =
            SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { current ->
                val (outcome, next) = upgradeDoubanGroupV6In(current)
                when (outcome) {
                    DoubanUpgradeOutcome.Upgraded ->
                        SubscriptionEditResult.Success(requireNotNull(next))
                    else -> SubscriptionEditResult.Rejected(SubscriptionFailureReason.RuleEditConflict)
                }
            }
        return when (result) {
            is SubscriptionEditResult.Success -> DoubanUpgradeOutcome.Upgraded
            is SubscriptionEditResult.Rejected -> DoubanUpgradeOutcome.Conflict
        }
    }

    /**
     * v2.1.46 批次 v12 配套动作：存量设备的 v6 豆瓣组精确升级到 v7
     * （#3018/#2986 盲坐标级联剪除——点进广告根治）。
     *
     * 与 v4→v5/v5→v6 升级同构（三层用户尊重语义原样）：
     * · 豆瓣应用被用户删除 → 不回加；
     * · key=0 组被用户删除 → 不重建；
     * · 组内容与 v6 原文不一致（用户编辑过）→ 不覆盖；
     * · 组与 v6 原文完全一致 → replaceAppGroup 原子替换（组键 0 不变，
     *   用户的组开关覆写跨升级保留）。
     *
     * 跳版链路（≤v2.1.19 → v2.1.46 直升）：App.kt 批次流先跑 v5 升级
     * （v4→v5）再跑 v6 升级（v5→v6）再跑本函数（v6→v7）——三跳都在
     * 同一次批次执行内完成，豆瓣组落位 v7。全新安装首合并路径直接合入
     * APPS_JSON5 v7 内容，不经本函数。
     *
     * @return 升级结果（App.kt 记引擎日志，不改批次标记——失败不阻断批次）
     */
    fun upgradeDoubanGroupV7In(
        subscription: RawSubscription,
    ): Pair<DoubanUpgradeOutcome, RawSubscription?> {
        val v6Group = parseApp(V6_DOUBAN_JSON5)?.groups?.singleOrNull()
            ?: return DoubanUpgradeOutcome.InternalError to null
        val v7Group =
            APPS_JSON5
                .mapNotNull { parseApp(it) }
                .find { it.id == DOUBAN_APP_ID }
                ?.groups?.singleOrNull()
                ?: return DoubanUpgradeOutcome.InternalError to null
        val app = subscription.apps.find { it.id == DOUBAN_APP_ID }
        when {
            app == null -> return DoubanUpgradeOutcome.AppAbsent to null
            app.groups.none { it.key == v6Group.key } ->
                return DoubanUpgradeOutcome.GroupAbsent to null
            app.groups.single { it.key == v6Group.key } != v6Group ->
                return DoubanUpgradeOutcome.GroupModified to null
        }
        // replaceAppGroup 对缺失应用会走插入分支——预检已保证在场，此处仅
        // 防御并发删除竞态（RuleMissing 拒绝，绝不回加）
        val result =
            subscription.editResult {
                val currentApp =
                    subscription.apps.find { it.id == DOUBAN_APP_ID }
                        ?: return@editResult SubscriptionEditResult.Rejected(
                            SubscriptionFailureReason.RuleMissing,
                        )
                replaceAppGroup(currentApp, v6Group.key, v6Group, v7Group)
            }
        return when (result) {
            is SubscriptionEditResult.Success -> DoubanUpgradeOutcome.Upgraded to result.value
            is SubscriptionEditResult.Rejected -> DoubanUpgradeOutcome.Conflict to null
        }
    }

    suspend fun upgradeDoubanGroupToV7(): DoubanUpgradeOutcome {
        // 读锁预检：用户删除/编辑场景直接返回（不回加不覆盖）
        val blocked =
            SubscriptionRepository.withSubscription(SubscriptionIds.LOCAL) { subscription ->
                upgradeDoubanGroupV7In(subscription).first.let {
                    if (it == DoubanUpgradeOutcome.Upgraded) null else it
                }
            }
        blocked?.let { return it }
        // 原子替换（replaceAppGroup 自带 expectedGroup 精确匹配——编辑竞态
        // 由 RuleEditConflict 拦截，绝不覆盖用户刚做的改动）
        val result =
            SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { current ->
                val (outcome, next) = upgradeDoubanGroupV7In(current)
                when (outcome) {
                    DoubanUpgradeOutcome.Upgraded ->
                        SubscriptionEditResult.Success(requireNotNull(next))
                    else -> SubscriptionEditResult.Rejected(SubscriptionFailureReason.RuleEditConflict)
                }
            }
        return when (result) {
            is SubscriptionEditResult.Success -> DoubanUpgradeOutcome.Upgraded
            is SubscriptionEditResult.Rejected -> DoubanUpgradeOutcome.Conflict
        }
    }

    /**
     * v2.1.75 修正：存量「六档/八档模板」旧规则（matches 误用 AND）→ 新版 anyMatches。
     * 覆盖 10 个条目（荣耀三件套/飞鸟听书/今日油价/正气/豆瓣 v7/支付宝/云马校园/喜马拉雅）；
     * 与 [LEGACY_SPLASH_MATCHES_JSON5] 旧原文精确比对（键保号），只替换未被用户改动的组；
     * 用户改动/删除/新建一概不覆盖；已是新版或应用不在场直接跳过。
     * @return Pair(已升级 appId 列表, 更新后的订阅；无改动或冲突时 second = null)
     */
    fun migrateSplashMatchesToAnyMatchesIn(
        subscription: RawSubscription,
    ): Pair<List<String>, RawSubscription?> {
        val legacyApps =
            LEGACY_SPLASH_MATCHES_JSON5.mapNotNull { parseApp(it) }.associateBy { it.id }
        val targetApps =
            APPS_JSON5.mapNotNull { parseApp(it) }.associateBy { it.id }
        val upgraded = mutableListOf<String>()
        val result =
            subscription.editResult {
                for ((appId, legacyApp) in legacyApps) {
                    val legacyGroup = legacyApp.groups.singleOrNull() ?: continue
                    val targetGroup =
                        targetApps[appId]?.groups?.firstOrNull { it.name == legacyGroup.name }
                            ?: continue
                    val app = subscription.apps.find { it.id == appId } ?: continue
                    val stored = app.groups.find { it.name == legacyGroup.name } ?: continue
                    if (stored != legacyGroup.copy(key = stored.key)) continue
                    val r =
                        replaceAppGroup(
                            app, stored.key, stored,
                            targetGroup.copy(key = stored.key, enable = stored.enable ?: targetGroup.enable),
                        )
                    if (r is SubscriptionEditResult.Rejected) return@editResult r
                    upgraded += appId
                }
                SubscriptionEditResult.Success(Unit)
            }
        return when (result) {
            is SubscriptionEditResult.Success ->
                if (upgraded.isEmpty()) emptyList<String>() to null
                else upgraded.toList() to result.value
            is SubscriptionEditResult.Rejected -> emptyList<String>() to null
        }
    }

    /**
     * 存量设备迁移入口（App.kt mergeVendorSplashRulesOnce 批次流调用，紧跟豆瓣
     * v6→v7 升级之后；RULES_VERSION=14 抬升后每台设备只执行一次；无改动返回空列表）。
     * 豆瓣旧 v7 组由本迁移统一替换为 anyMatches 版新条目。
     */
    suspend fun upgradeSplashMatchesToAnyMatches(): List<String> {
        var upgraded: List<String> = emptyList()
        val result =
            SubscriptionRepository.editSubscription(SubscriptionIds.LOCAL) { current ->
                val (ids, next) = migrateSplashMatchesToAnyMatchesIn(current)
                if (ids.isEmpty() || next == null) {
                    SubscriptionEditResult.Rejected(SubscriptionFailureReason.RuleEditConflict)
                } else {
                    upgraded = ids
                    SubscriptionEditResult.Success(next)
                }
            }
        return when (result) {
            is SubscriptionEditResult.Success -> upgraded
            is SubscriptionEditResult.Rejected -> emptyList()
        }
    }

    /**
     * v2.1.18 批次 v4 配套动作：上游 667 订阅「豆瓣 · 开屏广告」组（key=-1，
     * 内含坐标点击①-④——#2237 误触源）一次性默认停用。
     *
     * 写入 AppGroupConfig(subsId=667, appId=com.douban.frodo, groupKey=-1,
     * enable=false)——组配置键独立于订阅内容，667 每日同步更新后依然生效
     * （上游改组键/删组时配置被 SubscriptionPersistence 判 obsolete 自动清理，
     * 届时上游若已自治坐标误触则无需我们再拦）。用户可在「订阅页 → 按应用
     * 搜索 → 豆瓣」随时重开（组覆写开压过本默认）。
     *
     * 幂等：组配置已是 off 时 setGroupJson 原样覆写同值；App.kt 批次守卫
     * （merged_v4）保证整个动作只跑一次。失败（667 被用户删除/订阅库未就绪）
     * 由调用方 runCatching 兜住——不影响批次标记（667 不在场 = 用户没有
     * 坐标规则，无需停用）。
     *
     * @return true = 停用成功；false/SyntaxException = 未生效（调用方只记日志）
     */
    suspend fun disableUpstreamDoubanCoordinateGroup(): Boolean {
        val json =
            SubsCategoryControls.setGroupJson(
                subsId = DOUBAN_UPSTREAM_SUBS_ID,
                appId = DOUBAN_APP_ID,
                groupKey = DOUBAN_UPSTREAM_GROUP_KEY,
                action = "off",
            )
        val ok = json.contains("\"ok\":true")
        if (ok) {
            EngineEventLogWriter.log(
                kind = "douban_coordinate_governed",
                message =
                    "🛡️ 豆瓣开屏误触治理（#2237）：上游订阅坐标点击组已默认停用，" +
                        "官方安全规则（文本/控件面，无坐标）已合入本地订阅——需要坐标兜底可在订阅页按应用重开",
            )
        }
        return ok
    }

    /** 豆瓣上游治理常量（667 = 唯一内嵌远端订阅 id，见 EmbeddedSubscriptions.seeds）。 */
    private const val DOUBAN_UPSTREAM_SUBS_ID = 667L
    private const val DOUBAN_APP_ID = "com.douban.frodo"
    private const val DOUBAN_UPSTREAM_GROUP_KEY = -1

    /**
     * v2.1.20 批次 v6 配套动作：上游 667 订阅「微信 · 分段广告-朋友圈广告」组
     * （key 0，内含头像启发式坐标点击 + 任意页返回链——#2302 误触源）一次性
     * 默认停用。
     *
     * 与豆瓣治理的语义差异（重要）：
     * · 豆瓣（v4）：上游组默认开（开屏广告组，误触即默认事故）→ 停用是止损；
     * · 微信（v6）：上游应用级 enable:false（全部 45+ 组 opt-in）——本停用只对
     *   「已手动开启朋友圈组」的设备产生实际效果（#2302 投诉人群），未开启设备
     *   组配置惰性（应用级关已挡住评估）。官方精准版组（本地订阅，默认关）
     *   已就位——想用的用户在订阅页开启官方组即可。
     *
     * 写入 AppGroupConfig(subsId=667, appId=com.tencent.mm, groupKey=0,
     * enable=false)——组配置键独立于订阅内容，667 每日同步更新后依然生效
     * （上游改组键/删组时配置被 SubscriptionPersistence 判 obsolete 自动清理，
     * 届时上游若已自治误触则无需我们再拦）。用户可在「订阅页 → 按应用搜索 →
     * 微信」随时重开（组覆写开压过本默认）。
     *
     * 幂等：组配置已是 off 时 setGroupJson 原样覆写同值；App.kt 批次守卫
     * （merged_v6）保证整个动作只跑一次——批次 v7+ 绝不重写（用户可能已手动
     * 重开，重写即覆盖用户选择——豆瓣 v5 已立此规）。失败（667 被用户删除/
     * 订阅库未就绪）由调用方 runCatching 兜住——不影响批次标记。
     *
     * @return true = 停用成功；false/SyntaxException = 未生效（调用方只记日志）
     */
    suspend fun disableUpstreamWechatMomentsGroup(): Boolean {
        val json =
            SubsCategoryControls.setGroupJson(
                subsId = WECHAT_UPSTREAM_SUBS_ID,
                appId = WECHAT_APP_ID,
                groupKey = WECHAT_UPSTREAM_GROUP_KEY,
                action = "off",
            )
        val ok = json.contains("\"ok\":true")
        if (ok) {
            EngineEventLogWriter.log(
                kind = "wechat_moments_governed",
                message =
                    "🛡️ 微信朋友圈误触治理（#2302）：上游订阅朋友圈规则组已默认停用" +
                        "（头像启发式坐标 + 任意页返回键 = 误触源），官方精准版已合入本地订阅" +
                        "（默认开启：文案直点 + 关闭菜单/直接关闭 + 关闭原因弹窗，最多 6 次）" +
                        "——不想跳朋友圈广告可在订阅规则页停用官方组",
            )
        }
        return ok
    }

    /** 微信上游治理常量（667 = 唯一内嵌远端订阅 id；朋友圈组 key 0 = 微信应用首组）。 */
    private const val WECHAT_UPSTREAM_SUBS_ID = 667L
    private const val WECHAT_APP_ID = "com.tencent.mm"
    private const val WECHAT_UPSTREAM_GROUP_KEY = 0

    /**
     * v2.1.40 批次 v8 配套动作：上游 667 订阅「拼多多 · 全屏广告-弹窗广告」组
     * （key 2，规则 key:3 action:'back' + activityIds 覆盖首页主框架——#2804
     * 误触源：用户点个人中心 → 营销文案命中 → back → 弹回首页）一次性默认停用。
     *
     * 与 v6 微信同构：停用只对「该组处于开启态」的设备生效（上游拼多多应用级
     * enable:false 的 opt-in 语义原样保留——667 全量扫描时组默认关，#2804
     * 投诉人群是手动/分类开启的设备）。官方安全版组（本地订阅，本批次合入：
     * 只点结构关闭钮，无 back）已就位——需要弹窗跳过的用户开安全版组即可。
     *
     * 写入 AppGroupConfig(subsId=667, appId=com.xunmeng.pinduoduo, groupKey=2,
     * enable=false)——组配置键独立于订阅内容，667 每日同步更新后依然生效
     * （上游改组键/删组时配置被 SubscriptionPersistence 判 obsolete 自动清理，
     * 届时上游若已剔除 back 规则则无需我们再拦）。用户可在「订阅页 → 按应用
     * 搜索 → 拼多多」随时重开（组覆写开压过本默认——重开即恢复 back 行为，
     * 重开者自负其误触，组 desc 已注明安全版差异）。
     *
     * 幂等：组配置已是 off 时 setGroupJson 原样覆写同值；App.kt 批次守卫
     * （merged_v8）保证整个动作只跑一次——批次 v9+ 绝不重写（用户可能已手动
     * 重开，重写即覆盖用户选择——v4 豆瓣已立此规）。失败（667 被用户删除/
     * 订阅库未就绪）由调用方 runCatching 兜住——不影响批次标记。
     *
     * @return true = 停用成功；false = 未生效（调用方只记日志）
     */
    suspend fun disableUpstreamPddFullscreenPopupGroup(): Boolean {
        val json =
            SubsCategoryControls.setGroupJson(
                subsId = PDD_UPSTREAM_SUBS_ID,
                appId = PDD_APP_ID,
                groupKey = PDD_UPSTREAM_GROUP_KEY,
                action = "off",
            )
        val ok = json.contains("\"ok\":true")
        if (ok) {
            EngineEventLogWriter.log(
                kind = "pdd_back_governed",
                message =
                    "🛡️ 拼多多 back 误触治理（#2804）：上游订阅弹窗广告规则组已默认停用" +
                        "（返回键动作挂在首页主框架上——点个人中心被弹回首页的误触源），" +
                        "官方安全版已合入本地订阅（只点结构关闭钮，绝不按返回键）" +
                        "——需要弹窗跳过的请在订阅页开启安全版组",
            )
        }
        return ok
    }

    /** 拼多多上游治理常量（667 订阅拼多多「全屏广告-弹窗广告」组 key 2——
     * 2026-12-14 全量解析实证：组内规则 key:3 为唯一 action:'back'，
     * activityIds ['.ui.activity.HomeActivity','.ui.activity.MainFrameActivity']）。 */
    private const val PDD_UPSTREAM_SUBS_ID = 667L
    private const val PDD_APP_ID = "com.xunmeng.pinduoduo"
    private const val PDD_UPSTREAM_GROUP_KEY = 2

    /* ══════════ v2.1.47 上游误触组治理自愈（每启动幂等核验）══════════
     *
     * 病灶（#3075 实锤）：v2.1.46 vivo V2337A 设备引擎日志「组[本地·分段
     * 广告-朋友圈广告 / 订阅667·分段广告-朋友圈广告]」——上游 667 朋友圈组
     * 与本地 v13 精准组**双跑**。上游组含 v6 治理已剪除的头像启发式坐标
     * 变体（#2302 误触源）——治理组覆写行（AppGroupConfig enable=false）
     * 在该设备上不存在。组覆写一旦缺失，用户开启「分段广告」分类即可复活
     * 上游组（分类覆写 < 组覆写 < 无组覆写时分类生效——RuleGroupPolicy
     * 优先级链），双跑 + 误触源回归。
     *
     * 覆写行丢失的全部已知路径（一次性批次写入的固有脆弱性）：
     * ① 订阅删除重置：667 行被删（SubscriptionPersistence.delete 同删全部
     *    组配置），ensureEmbeddedSubscriptions 补行重种后组配置不回填——
     *    批次标记（merged_v{N}）已落，永不重跑；
     * ② H5「恢复默认」：治理组在「按应用搜索」显示为「已手动关闭」，用户
     *    （如 #3075 病程：广告不跳 → 翻规则页 → 见组被关 → 恢复默认）删行
     *    即解除治理；v2.1.20 v6 注释只保护了「覆写开」（row=true 尊重），
     *    对删行无保护；
     * ③ 批次执行路径异常：mergeIntoLocalSubscription 抛异常时整段 try 跳
     *    catch——后续治理调用全部未执行（空结果守卫只覆盖 rejectedApps
     *    全拒态，不覆盖异常态）。
     *
     * 修复语义（误触红线优先——「宁可不跳绝不点进广告」§5.9）：
     * · 每次启动在订阅库就绪后核验治理组覆写行，**行缺失即重写 off**（自愈
     *   ①②③全部丢失路径）；
     * · 组按**组名**锚定（组键随上游改版漂移——v9 小程序组键重映射先例；
     *   旧键行被 cleanupConfigs 判 obsolete 清理后，按当前键重写即自愈键漂移）；
     * · **行存在（含 enable=true）一概不动**——用户显式开启（覆写开压过
     *   治理）与批次已治理（row=false）都尊重，绝不覆盖用户选择；
     * · 上游删组/删应用 → 按名找不到 → 自然跳过（不报错——豆瓣坐标组
     *   已被上游作者移除，DOUBAN_UPSTREAM_GROUP_KEY=-1 的历史 no-op 实证
     *   键锚定不可靠，本函数不沿用）；
     * · 写入走与批次治理同一 setGroupJson 链（事务 + 引擎响应式刷新），
     *   每次实际写入落一条治理日志（反馈可解释），无写入零日志零 DB 写。
     */
    private data class GovernedUpstreamGroup(
        val appId: String,
        val groupName: String,
        val issueRef: String,
        val reasonShort: String,
    )

    private val GOVERNED_UPSTREAM_GROUPS =
        listOf(
            GovernedUpstreamGroup(
                appId = WECHAT_APP_ID,
                groupName = "分段广告-朋友圈广告",
                issueRef = "#2302",
                reasonShort = "头像启发式坐标 + 任意页返回链（v6 治理剪除的误触源），本地 v13 精准组已默认开启",
            ),
            GovernedUpstreamGroup(
                appId = PDD_APP_ID,
                groupName = "全屏广告-弹窗广告",
                issueRef = "#2804",
                reasonShort = "back 动作挂在首页主框架（点个人中心被弹回首页），本地安全版组已就位",
            ),
        )

    /** 单个待写入治理行（纯函数核心 [governedGroupWrites] 的输出）。 */
    data class GovernanceWrite(
        val appId: String,
        val groupKey: Int,
        val groupName: String,
        val issueRef: String,
        val reasonShort: String,
    )

    /**
     * 治理决策纯函数：给定当前 667 订阅与既有组覆写行，返回需要（重）写入
     * off 的治理组清单。行存在（任何值）→ 尊重不写；组/应用不在 → 跳过。
     * jvmTest 直测（不触 Db/仓库）。
     */
    internal fun governedGroupWrites(
        subscription: RawSubscription?,
        existingAppGroupConfigs: List<li.gkd.db.SubsAppGroupConfig>,
    ): List<GovernanceWrite> {
        if (subscription == null || subscription.id != UPSTREAM_GOVERNANCE_SUBS_ID) return emptyList()
        val existingKeys =
            existingAppGroupConfigs
                .filter { it.subsId == UPSTREAM_GOVERNANCE_SUBS_ID }
                .mapTo(mutableSetOf()) { it.appId to it.groupKey }
        val writes = mutableListOf<GovernanceWrite>()
        GOVERNED_UPSTREAM_GROUPS.forEach { target ->
            val app = subscription.apps.find { it.id == target.appId } ?: return@forEach
            val group = app.groups.find { it.name == target.groupName } ?: return@forEach
            if ((target.appId to group.key) in existingKeys) return@forEach
            writes +=
                GovernanceWrite(
                    appId = target.appId,
                    groupKey = group.key,
                    groupName = group.name,
                    issueRef = target.issueRef,
                    reasonShort = target.reasonShort,
                )
        }
        return writes
    }

    /**
     * 每启动治理自愈入口（App.kt 订阅初始化后调用，runCatching 兜底）：
     * 订阅库未就绪/667 不在场 → 静默返回（下次启动再核验）；有缺失行 →
     * 逐组重写 off + 治理日志。
     */
    suspend fun ensureUpstreamGroupGovernance() {
        val snapshot =
            (li.gkd.app.subscription.SubscriptionRepository.snapshotFlow.value
                as? li.gkd.app.state.Loadable.Ready)?.value ?: return
        val subscription = snapshot.subscriptions[UPSTREAM_GOVERNANCE_SUBS_ID] ?: return
        val configs =
            try {
                li.gkd.db.SubscriptionConfigStore.capture()
            } catch (_: Throwable) {
                return
            }
        val writes = governedGroupWrites(subscription, configs.appGroupConfigs)
        writes.forEach { w ->
            val json =
                SubsCategoryControls.setGroupJson(
                    subsId = UPSTREAM_GOVERNANCE_SUBS_ID,
                    appId = w.appId,
                    groupKey = w.groupKey,
                    action = "off",
                )
            if (json.contains("\"ok\":true")) {
                EngineEventLogWriter.log(
                    kind = "upstream_group_governed",
                    message =
                        "🛡️ 上游误触组治理自愈（${w.issueRef}）：订阅667「${w.groupName}」组覆写已重建" +
                            "（${w.reasonShort}）——该组因含误触源默认停用，本地安全版规则已就位；" +
                            "确需上游原版行为可在「按应用搜索」显式开启该组（覆写开压过治理且不再回改）",
                )
            }
        }
    }

    /** 治理目标订阅（667 = 唯一内嵌远端订阅，见 EmbeddedSubscriptions.seeds）。 */
    private const val UPSTREAM_GOVERNANCE_SUBS_ID = 667L

    /* ══════════ v2.1.75 微信小程序重复组治理（#3636/#3637 修复）══════════
     * 病灶实证（v2.1.74 反馈 #3637 日志）：AppBrandUI00 上 667/666/557/825
     * 的「开屏广告-微信小程序」与 777 的「🧩小程序-开屏广告-跳过」与本地
     * 「全屏广告-小程序插屏广告」同时在场——1 秒内 3 次 clickCenter 全部
     * 命中但「点击后广告疑似仍在」，随后对同一目标的确认出现 1,247,912ms
     * 异常证据。上游同名组在 AppBrandUI 上并发抢点（多条规则各自点中
     * 「广告」标签或不同节点），本地 v9 组才是带长度闸/结构闸的安全版。
     *
     * 治理口径与朋友圈/拼多多同源：仅在本地微信小程序组在场时，把其他
     * 订阅中的重复组一次性默认停用（已有组覆写行的用户选择一律尊重不重写）。
     * v2.1.75 修正：777「🧩小程序-开屏广告-跳过」单 selector 规则在 #3637
     * 日志中是唯一被确认「广告已消失」的干净点击（667 反而在其后连点 3 次），
     * 故治理仅停用 667/666/557/825 的同名「开屏广告-微信小程序」组，保留
     * 777 组作为兜底；本地 v10 修复版（anyMatches）继续承担跳过/关闭广告/
     * X 钮/vid close 四档。
     */
    private val WECHAT_MINI_PROGRAM_DUPLICATE_GROUPS =
        setOf("开屏广告-微信小程序")

    data class MiniProgramGovernanceWrite(
        val subsId: Long,
        val appId: String,
        val groupKey: Int,
        val groupName: String,
    )

    internal fun wechatMiniProgramGovernanceWrites(
        subscriptions: Map<Long, RawSubscription>,
        existingAppGroupConfigs: List<li.gkd.db.SubsAppGroupConfig>,
    ): List<MiniProgramGovernanceWrite> {
        val local = subscriptions[SubscriptionIds.LOCAL] ?: return emptyList()
        val localWechat = local.apps.find { it.id == WECHAT_APP_ID } ?: return emptyList()
        val localHasMini = localWechat.groups.any {
            it.name == "全屏广告-小程序插屏广告" || it.name == "全屏广告-小程序激励视频"
        }
        if (!localHasMini) return emptyList()
        val existing = existingAppGroupConfigs.mapTo(mutableSetOf()) {
            Triple(it.subsId, it.appId, it.groupKey)
        }
        val writes = mutableListOf<MiniProgramGovernanceWrite>()
        subscriptions.forEach { (subsId, subscription) ->
            if (subsId == SubscriptionIds.LOCAL) return@forEach
            val app = subscription.apps.find { it.id == WECHAT_APP_ID } ?: return@forEach
            app.groups.forEach { group ->
                if (group.name in WECHAT_MINI_PROGRAM_DUPLICATE_GROUPS &&
                    Triple(subsId, WECHAT_APP_ID, group.key) !in existing) {
                    writes += MiniProgramGovernanceWrite(subsId, WECHAT_APP_ID, group.key, group.name)
                }
            }
        }
        return writes
    }

    suspend fun ensureWechatMiniProgramGovernance() {
        val snapshot =
            (li.gkd.app.subscription.SubscriptionRepository.snapshotFlow.value
                as? li.gkd.app.state.Loadable.Ready)?.value ?: return
        val configs =
            try {
                li.gkd.db.SubscriptionConfigStore.capture()
            } catch (_: Throwable) {
                return
            }
        wechatMiniProgramGovernanceWrites(snapshot.subscriptions, configs.appGroupConfigs).forEach { w ->
            val json =
                SubsCategoryControls.setGroupJson(
                    subsId = w.subsId,
                    appId = w.appId,
                    groupKey = w.groupKey,
                    action = "off",
                )
            if (json.contains("\"ok\":true")) {
                EngineEventLogWriter.log(
                    kind = "wechat_miniprogram_governed",
                    message =
                        "🛡️ 微信小程序重复规则治理（#3637）：订阅${w.subsId}「${w.groupName}」组已默认停用" +
                            "（多订阅同名组并发抢点导致误点/连点），本地官方 v10 修复版继续承担跳过/关闭/X 钮，" +
                            "订阅777 的「🧩小程序-开屏广告-跳过」保留兜底" +
                            "——如需原版行为可在「按应用搜索」显式开启该组",
                )
            }
        }
    }
}
