#!/usr/bin/env bun
/**
 * v8.1.8 订阅择优实证分析：按 subsId 统计 176 份日志正文中
 * action_performed / action_no_effect / splash_dismissed / result_unknown 的贡献，
 * 以及 match_miss 窗口中各订阅组的出现频次（MatchTimeout 归因）。
 * 数据源：reports/issue-parse-v818/body-*.md
 */
import { readdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";

const DIR = "/home/z/skip-ad-repo/reports/issue-parse-v818";
const files = readdirSync(DIR).filter(f => f.startsWith("body-") && f.endsWith(".md"));

const subs = {};
const bump = (id, key, n = 1) => {
  subs[id] = subs[id] || { performed: 0, noEffect: 0, dismissed: 0, unknown: 0, missGroups: 0, versions: new Set() };
  subs[id][key] += n;
};

for (const f of files) {
  const body = readFileSync(join(DIR, f), "utf-8");
  // action 行：detail 含 subsId
  for (const m of body.matchAll(/"kind":"action_performed"[^\n]*?"subsId":(\d+)/g)) bump(m[1], "performed");
  // 结果行按「订阅NNN·组名」前缀归因
  for (const m of body.matchAll(/✅ 跳过结果确认（[^）]*?（订阅(\d+)·/g)) bump(m[1], "dismissed");
  for (const m of body.matchAll(/🔁 点击后广告疑似仍在（(?:[^）]*·)?订阅(\d+)·/g)) bump(m[1], "noEffect");
  for (const m of body.matchAll(/❔ 跳过结果未确认（[^）]*?（订阅(\d+)·/g)) bump(m[1], "unknown");
  // no_effect 行格式是（app · 订阅N·组 · 规则）
  for (const m of body.matchAll(/🔁 点击后广告疑似仍在（[a-z0-9_.]+ · 订阅(\d+)·/g)) bump(m[1], "noEffect");
  // match_miss 窗口中订阅组出现（MatchTimeout/未命中归因）
  for (const m of body.matchAll(/组\[([^\]]+)\]/g)) {
    for (const g of m[1].split(" / ")) {
      const id = g.match(/^订阅(\d+)·/)?.[1];
      if (id) bump(id, "missGroups");
    }
  }
  // 订阅版本行
  for (const m of body.matchAll(/订阅#(\d+) [^ ]+ v(\d+)/g)) {
    subs[m[1]] = subs[m[1]] || { performed: 0, noEffect: 0, dismissed: 0, unknown: 0, missGroups: 0, versions: new Set() };
    subs[m[1]].versions.add(m[2]);
  }
}

const nameOf = { "667": "Lin-arm(id667)", "86": "aoguai(id86)", "233": "ganlinte(id233)", "-2": "本地订阅" };
const rows = Object.entries(subs).sort((a, b) => (b[1].performed + b[1].dismissed) - (a[1].performed + a[1].dismissed));
let out = "# 订阅实证分析（176 份 12h 日志）\n\n";
out += "| 订阅 | 动作执行 | 确认消失✅ | 疑似无效🔁 | 未确认❔ | 未命中窗口参与 | 版本样本 |\n|---|---|---|---|---|---|---|\n";
for (const [id, s] of rows) {
  out += `| ${nameOf[id] || id} | ${s.performed} | ${s.dismissed} | ${s.noEffect} | ${s.unknown} | ${s.missGroups} | ${[...s.versions].join(",") || "-"} |\n`;
}
out += "\n说明：确认消失/疑似无效按结果行的「订阅N·组名」前缀归因；未命中窗口参与=match_miss 窗口组列表中出现次数（选择器跑不完=MatchTimeout 主因归因粗口径）。\n";
writeFileSync(join(DIR, "subs-performance.md"), out);
console.log(out);
