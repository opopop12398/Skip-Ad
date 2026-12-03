#!/usr/bin/env bun
/**
 * v2.1.1 www E2E 注入服务器：以【真实资产】为根（gkd-android/src/main/assets/www/），
 * 仅在 index.html 的 app.js 之前注入 stub-bridge.js——测试的永远是当前 app.js
 * （此前各轮 ad-hoc 复制资产会随版本漂移，本服务器固化注入点）。
 *
 * 用法：bun run scripts/e2e-www/server.mjs [port]  （默认 3099，仅本机）
 * 页面控制面（浏览器 console / agent-browser evaluate）：
 *   window.__e2e.manifest = {...}     改应答清单
 *   window.__e2e.failUpdate = true    注入全部源失败
 *   window.__e2e.respondDelayMs = 3000  应答延迟
 *   window.__timeOffsetMs = 31*60*1000  推进 Date.now（回前台再检查测试）
 *   window.__e2e.updateCalls           netGetUpdateAsync 调用计数
 */
import { fileServer } from "bun";

const PORT = Number(process.argv[2] || 3099);
const ROOT = new URL("../../gkd-android/src/main/assets/www/", import.meta.url).pathname;
const STUB = new URL("./stub-bridge.js", import.meta.url).pathname;

Bun.serve({
  port: PORT,
  async fetch(req) {
    const url = new URL(req.url);
    if (url.pathname === "/__stub/stub-bridge.js") {
      return new Response(Bun.file(STUB), {
        headers: { "Content-Type": "application/javascript; charset=utf-8" },
      });
    }
    if (url.pathname === "/" || url.pathname === "/index.html") {
      const html = await Bun.file(ROOT + "index.html").text();
      const injected = html.replace(
        '<script src="app.js"></script>',
        '<script src="/__stub/stub-bridge.js"></script>\n<script src="app.js"></script>',
      );
      if (injected === html) {
        return new Response("harness: app.js script tag not found in index.html", { status: 500 });
      }
      return new Response(injected, {
        headers: { "Content-Type": "text/html; charset=utf-8" },
      });
    }
    // 其余静态资产直通真实 www 目录
    const path = ROOT + url.pathname.replace(/^\//, "");
    const file = Bun.file(path);
    if (await file.exists()) {
      const type = path.endsWith(".css") ? "text/css; charset=utf-8"
        : path.endsWith(".js") ? "application/javascript; charset=utf-8"
        : path.endsWith(".png") ? "image/png"
        : "application/octet-stream";
      return new Response(file, { headers: { "Content-Type": type } });
    }
    return new Response("not found", { status: 404 });
  },
});
console.log(`e2e-www harness on http://127.0.0.1:${PORT}/ (root: ${ROOT})`);
