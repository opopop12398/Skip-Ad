#!/usr/bin/env python3
"""专项治理第一步：采集最新 200 条有效用户反馈的元数据 + 答复状态 + 日志信号。

输出：
  /tmp/fb200/issues.json    — 200 条反馈元数据清单
  /tmp/fb200/bodies/*.json  — 每条完整正文（含引擎日志）
  /tmp/fb200/summary.md     — 扫描统计
"""
import json, os, re, sys, time, urllib.request

TOKEN = open(os.path.expanduser("~/.config/skip-ad/gh-token")).read().strip()
REPO = "xiaobaiba999/Skip-Ad"
API = f"https://api.github.com/repos/{REPO}"
HDRS = {"Authorization": f"token {TOKEN}", "User-Agent": "fb200-scan"}

def api(url, retries=3):
    for i in range(retries):
        try:
            req = urllib.request.Request(url, headers=HDRS)
            with urllib.request.urlopen(req, timeout=30) as r:
                return json.load(r), r.headers
        except Exception as e:
            if i == retries - 1:
                raise
            time.sleep(2 * (i + 1))

os.makedirs("/tmp/fb200/bodies", exist_ok=True)

# ── 1. 分页拉取 issues（倒序），直到凑满 200 条有效反馈 ──
valid, excluded, page, seen = [], [], 1, set()
while len(valid) < 200 and page <= 10:
    issues, hdrs = api(f"{API}/issues?state=all&sort=created&direction=desc&per_page=100&page={page}")
    if not issues:
        break
    for it in issues:
        if it["id"] in seen:
            continue
        seen.add(it["id"])
        if "pull_request" in it:
            excluded.append((it["number"], "PR（非 Issue）"))
            continue
        t = it["title"] or ""
        # 有效用户反馈 = [意见反馈]（手动）或 [引擎日志]（设备上传）
        if t.startswith("[意见反馈]") or t.startswith("[引擎日志]"):
            if len(valid) < 200:
                valid.append(it)
        else:
            # 其他标题：维护通知/机器人/讨论——记录排除原因
            excluded.append((it["number"], f"非反馈类型标题：{t[:60]}"))
    # rate limit 保护
    remaining = int(hdrs.get("X-RateLimit-Remaining", "5000"))
    if remaining < 200:
        print(f"⚠ rate limit 剩 {remaining}，暂停至重置", file=sys.stderr)
        reset = int(hdrs.get("X-RateLimit-Reset", "0"))
        time.sleep(max(0, reset - time.time()) + 2)
    page += 1

print(f"有效反馈：{len(valid)} · 排除：{len(excluded)}")

# ── 2. 逐条解析元数据 + 答复状态 ──
records = []
for it in valid:
    n = it["number"]
    body = it.get("body") or ""
    # 记录头 <!-- skip-ad-record:{...} -->
    hdr_m = re.search(r"<!-- skip-ad-record:(\{.*?\}) -->", body)
    hdr = json.loads(hdr_m.group(1)) if hdr_m else {}
    # 问题描述段
    desc = ""
    if "## 问题描述" in body:
        desc = body.split("## 问题描述")[1].split("##")[0].strip()[:300]
    # 官方答复状态（有评论才拉）
    official_replied = False
    if it.get("comments", 0) > 0:
        try:
            comments, _ = api(f"{API}/issues/{n}/comments?per_page=100")
            official_replied = any(
                c.get("author_association") in ("OWNER", "COLLABORATOR", "MEMBER")
                for c in comments
            )
        except Exception as e:
            print(f"⚠ #{n} comments 拉取失败: {e}", file=sys.stderr)
    # 日志信号统计（正文内 kind 计数）
    kinds = {}
    for k in re.findall(r'"kind":"([a-z_]+)"', body):
        kinds[k] = kinds.get(k, 0) + 1
    # 关键信号行
    signals = {
        "disabled_groups_rows": len(re.findall(r"已停用组\[", body)),
        "match_miss_rows": len(re.findall(r"规则未命中（", body)),
        "action_no_effect": len(re.findall(r"🔁点击后广告疑似仍在|🔁执行后目标仍在", body)),
        "confirmed_skip": len(re.findall(r"✅已确认广告消失", body)),
        "action_failed": len(re.findall(r"❌ 动作失败", body)),
        "result_unknown": len(re.findall(r"❔ 跳过结果未确认", body)),
        "no_rules": len(re.findall(r"🧭 应用暂无规则|app_no_rules", body)),
        "incompat": len(re.findall(r"不兼容组\[", body)),
        "service_issues": len(re.findall(r"service_disconnected|a11y_enable_failed|无障碍服务未运行", body)),
    }
    rec = {
        "n": n,
        "created": it["created_at"],
        "title": it["title"],
        "state": it["state"],
        "type": hdr.get("type") or ("意见反馈" if "[意见反馈]" in it["title"] else "引擎日志"),
        "device": hdr.get("model", ""),
        "android": hdr.get("android", ""),
        "ver": hdr.get("ver", ""),
        "code": hdr.get("code", ""),
        "fbType": hdr.get("fbType", ""),
        "app": hdr.get("app", ""),
        "dev_id": hdr.get("device", ""),
        "desc": desc,
        "comments": it.get("comments", 0),
        "official_replied": official_replied,
        "kinds": kinds,
        "signals": signals,
        "body_len": len(body),
    }
    records.append(rec)
    with open(f"/tmp/fb200/bodies/{n}.json", "w", encoding="utf-8") as f:
        json.dump({"title": it["title"], "body": body}, f, ensure_ascii=False)

with open("/tmp/fb200/issues.json", "w", encoding="utf-8") as f:
    json.dump(records, f, ensure_ascii=False, indent=1)

# ── 3. 统计 ──
fb = [r for r in records if r["type"] == "意见反馈"]
el = [r for r in records if r["type"] == "引擎日志"]
print(f"  意见反馈：{len(fb)} · 引擎日志：{len(el)}")
print(f"  官方已答复：{sum(1 for r in records if r['official_replied'])}")
print(f"  未答复：{sum(1 for r in records if not r['official_replied'])}")
vers = {}
for r in records:
    vers[r["ver"]] = vers.get(r["ver"], 0) + 1
print(f"  版本分布：{dict(sorted(vers.items(), key=lambda x: -x[1]))}")
fbtypes = {}
for r in fb:
    fbtypes[r["fbType"]] = fbtypes.get(r["fbType"], 0) + 1
print(f"  反馈类型分布：{fbtypes}")
print(f"  时间范围：{records[-1]['created'][:10]} ~ {records[0]['created'][:10]}")
