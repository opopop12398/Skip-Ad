import { readFileSync } from "fs";
import { join } from "path";

// 凭据源三级链（v8.1.2+1 安全迁移轮 · 所有者 2026-11-29 新指令）：
//   1. 环境变量（SKIPAD_GH_TOKEN / GH_TOKEN / GITHUB_TOKEN）
//   2. 【新】工作环境持久凭据库 ~/.config/skip-ad/gh-token（模式 600，
//      位于仓库目录之外——项目被公开/复制/打包/上传时凭据不随项目走）
//   3. 仓库根【未入库】文件 local-gh-token（.gitignore local-* 规则管辖区，
//      保留为其他授权环境的兼容回退）
//
// 历史（金库已移除）：
//   · v7.15.4 曾按所有者当时指令「把令牌加密放在源码里」引入
//     scripts/release-token-vault.mjs 密文金库（双层 XOR+Base64，密文与
//     解密材料同库存放）；
//   · 2026-11-29 所有者新指令推翻该形态：仓库内「加密令牌 + 同仓解密
//     材料」属伪安全方案，令牌必须彻底迁出仓库与 APK 构建面——金库
//     文件已删除（详见 docs/SECURITY.md R1-2026-11-29 更新）；
//   · 轮换路径随之变更：新令牌写入 ~/.config/skip-ad/gh-token（或经
//     SKIPAD_GH_TOKEN 注入），不再存在任何「入库加密」通道。
const TOKEN_RE = /^[A-Za-z0-9_-]{20,}$/; // v2.1.2：追加连字符——2026 Actions GITHUB_TOKEN 新格式含 '-'（旧 [A-Za-z0-9_] 拒之致 merge-nvn 在 Actions 内落到仓内回退并崩溃）

function readTokenFile(p) {
  try {
    const t = readFileSync(p, "utf-8").trim();
    return t.length > 0 ? t : null;
  } catch {
    return null;
  }
}

/** 工作环境持久凭据库路径（仓库目录之外 · 所有者 2026-11-29 指令固化） */
export const ENV_STORE_PATH = join(
  process.env.HOME || "/home/z",
  ".config/skip-ad/gh-token",
);

export function getGhToken() {
  const env = process.env.SKIPAD_GH_TOKEN || process.env.GH_TOKEN || process.env.GITHUB_TOKEN;
  if (env && TOKEN_RE.test(env)) return env;
  const store = readTokenFile(ENV_STORE_PATH); // 环境凭据库（优先于仓内回退）
  if (store && TOKEN_RE.test(store)) return store;
  // v2.1.2 Node 兼容：import.meta.dir 是 Bun 专属（Node 下 undefined →
  // path.join 抛 TypeError——merge-nvn 在 GitHub Actions Node 22 实锤崩溃）；
  // import.meta.url + fileURLToPath 双运行时通用
  const here = new URL(".", import.meta.url).pathname;
  const local = readTokenFile(join(here, "..", "local-gh-token"));
  if (local && TOKEN_RE.test(local)) return local;
  return "";
}
