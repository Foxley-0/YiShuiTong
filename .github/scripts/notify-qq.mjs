#!/usr/bin/env node
/**
 * 一水通发版 → QQ 群播报（官方 QQBot OpenAPI，纯出站 HTTPS，零第三方依赖，Node 18+）。
 *
 * 由 .github/workflows/minimal.yml 的 notify-qq job 在 v* tag 发版成功后调用。
 * 环境变量：
 *   QQ_APP_ID / QQ_CLIENT_SECRET / QQ_TARGET_OPENID（GitHub Secrets）
 *   RELEASE_TAG（如 v2.7.1）、REPO（Foxley-0/YiShuiTong）、NOTES_FILE（默认 RELEASE_NOTES.md）
 *   QQ_API_BASE（可选，默认 https://api.bot.qq.com）
 *
 * 安全：不打印 AppSecret / access_token。
 */
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const API_BASE = (process.env.QQ_API_BASE || "https://api.bot.qq.com").replace(/\/+$/, "");
const APP_ID = process.env.QQ_APP_ID || "";
const CLIENT_SECRET = process.env.QQ_CLIENT_SECRET || "";
const GROUP_OPENID = process.env.QQ_TARGET_OPENID || "";
const TAG = process.env.RELEASE_TAG || "";
const REPO = process.env.REPO || "Foxley-0/YiShuiTong";

export const GROUP_NOTE =
  "说明：GitHub 下载地址在国内访问比较困难；如果软件内更新遇到问题，可以直接在本群获取安装包。觉得好用的话，也欢迎推荐给身边的朋友！";

/** 去掉链接，规避平台「URL 未报备 / 不允许发送 URL」(304003 / 40054010)。 */
export function stripUrls(text) {
  const kept = [];
  for (const rawLine of String(text ?? "").split(/\r?\n/)) {
    let line = rawLine
      .replace(/\[([^\]]*)\]\(\s*https?:\/\/[^)\s]+\s*\)\s*/gi, "$1")
      .replace(/<https?:\/\/[^>\s]+>/gi, "")
      .replace(/https?:\/\/\S+/gi, "")
      .replace(/[ \t]{2,}/g, " ")
      .trimEnd();
    // 整行只剩「xxx：」这种链接标签时直接丢弃，避免留下空壳行
    if (/^[^：:\n]{0,24}[：:]\s*$/.test(line.trim())) continue;
    kept.push(line);
  }
  return kept.join("\n").replace(/\n{3,}/g, "\n\n").trim();
}

/** 去掉 RELEASE_NOTES.md 末尾的「## 说明」免责声明段（留在 Release 页面即可），群里用 GROUP_NOTE 收尾。 */
export function stripNotesTail(notes) {
  const lines = String(notes ?? "").split(/\r?\n/);
  const idx = lines.findIndex((l) => /^##\s+说明\s*$/.test(l.trim()));
  const kept = idx >= 0 ? lines.slice(0, idx) : lines;
  return kept.join("\n").trim();
}

export function truncate(text, max = 1600) {
  const s = String(text ?? "").trim();
  return s.length > max ? `${s.slice(0, max - 14)}\n…（内容过长已截断）` : s;
}

/** 确定要播报的版本号：tag 触发直接用 tag；手动测试（分支上触发）则从 build.gradle.kts 读 versionName 拼 v 前缀。 */
export function resolveTag(rawTag = TAG, cwd = process.cwd()) {
  const t = String(rawTag ?? "").trim();
  if (/^v\d+(?:\.\d+)*/i.test(t)) return t;
  const gradle = path.join(cwd, "minimal", "app", "build.gradle.kts");
  if (fs.existsSync(gradle)) {
    const m = fs.readFileSync(gradle, "utf8").match(/versionName\s*=\s*"([^"]+)"/);
    if (m) return `v${m[1]}`;
  }
  throw new Error("无法确定版本号：RELEASE_TAG 不是 v*，且未能在 minimal/app/build.gradle.kts 中读到 versionName");
}

export function buildMessage({ repo = REPO, tag = "", notes = "", testMode = false } = {}) {
  const versionTag = tag || resolveTag();
  const releaseUrl = `https://github.com/${repo}/releases/tag/${versionTag}`;
  const body = stripNotesTail(notes);
  const lines = [testMode ? "【一水通 新版本发布（测试）】" : "【一水通 新版本发布】", `版本号：${versionTag}`];
  if (testMode) lines.push("（测试播报，未发布新版本）");
  lines.push("");
  if (body) lines.push(body, "");
  lines.push(`GitHub 发布页（国内访问可能较慢）：${releaseUrl}`);
  lines.push(GROUP_NOTE);
  return truncate(lines.join("\n"));
}

async function request(method, route, { token, body } = {}) {
  const res = await fetch(`${API_BASE}${route}`, {
    method,
    headers: {
      ...(body ? { "content-type": "application/json" } : {}),
      ...(token ? { Authorization: `QQBot ${token}` } : {}),
    },
    ...(body ? { body: JSON.stringify(body) } : {}),
    signal: AbortSignal.timeout(15_000),
  });
  const data = await res.json().catch(() => ({}));
  return { res, data };
}

function fail(code, res, data) {
  const trace = res.headers.get("x-tps-trace-id") || data?.trace_id || "";
  const err = new Error(`QQ ${code}: ${data?.message ?? res.statusText}${trace ? `（trace_id=${trace}）` : ""}`);
  err.code = code;
  return err;
}

export async function getAccessToken(tokenRef, force = false) {
  if (!force && tokenRef.token) return tokenRef.token;
  const { res, data } = await request("POST", "/app/getAppAccessToken", {
    body: { appId: APP_ID, clientSecret: CLIENT_SECRET },
  });
  if (!res.ok || !data.access_token) {
    throw fail(data.err_code ?? data.code ?? res.status, res, data);
  }
  tokenRef.token = data.access_token;
  return tokenRef.token;
}

/** 预检：直接问 QQ 服务端这个群有没有开「机器人主动在群聊内发言」，避免发出去才吃 40034105。 */
async function preflightGroupState(tokenRef) {
  const { res, data } = await request("GET", `/v2/groups/${encodeURIComponent(GROUP_OPENID)}/bot_state`, {
    token: tokenRef.token,
  });
  if (res.status === 401) {
    await getAccessToken(tokenRef, true);
    return preflightGroupState(tokenRef);
  }
  if (res.status === 404 || data?.err_code === 40011002) {
    console.log("[notify-qq] 提示：bot_state 状态接口当前不可用，跳过预检直接尝试发送");
    return;
  }
  if (!res.ok || (data.err_code ?? data.code) !== undefined) {
    throw fail(data.err_code ?? data.code ?? res.status, res, data);
  }
  if (data.allow_proactive_msg !== true) {
    const err = new Error(
      `群主动消息开关未开启（服务端 bot_state.allow_proactive_msg=${data.allow_proactive_msg}）：` +
        "请群主用最新版手机 QQ 进入群机器人资料卡，打开「机器人主动在群聊内发言」开关后重跑本任务",
    );
    err.code = "GROUP_PROACTIVE_OFF";
    throw err;
  }
  console.log("[notify-qq] 预检通过：群允许机器人主动发言（allow_proactive_msg=true）");
}

export async function sendText(content, tokenRef) {
  await getAccessToken(tokenRef);
  let { res, data } = await request("POST", `/v2/groups/${encodeURIComponent(GROUP_OPENID)}/messages`, {
    token: tokenRef.token,
    body: { msg_type: 0, content },
  });
  if (res.status === 401) {
    await getAccessToken(tokenRef, true);
    ({ res, data } = await request("POST", `/v2/groups/${encodeURIComponent(GROUP_OPENID)}/messages`, {
      token: tokenRef.token,
      body: { msg_type: 0, content },
    }));
  }
  const errCode = data?.err_code ?? data?.code;
  if (!res.ok || (errCode !== undefined && errCode !== 0)) {
    throw fail(errCode ?? res.status, res, data);
  }
  return data;
}

export async function main() {
  const missing = [];
  if (!APP_ID) missing.push("QQ_APP_ID");
  if (!CLIENT_SECRET) missing.push("QQ_CLIENT_SECRET");
  if (!GROUP_OPENID) missing.push("QQ_TARGET_OPENID");
  if (missing.length) {
    throw new Error(`缺少配置：${missing.join("、")}（QQ_* 三项填在仓库 Secrets 里）`);
  }

  const testMode = process.env.NOTIFY_TEST === "true" || process.env.NOTIFY_TEST === "1";
  const tag = resolveTag();

  const notesPath = path.resolve(process.cwd(), process.env.NOTES_FILE || "RELEASE_NOTES.md");
  let notes = "";
  if (fs.existsSync(notesPath)) notes = fs.readFileSync(notesPath, "utf8");
  else console.log(`[notify-qq] 未找到 ${notesPath}，播报将只含版本号与群说明`);

  const message = buildMessage({ notes, tag, testMode });
  console.log(`[notify-qq] 目标版本：${tag}${testMode ? "（测试播报，未发布新版本）" : ""}`);
  console.log("[notify-qq] 待发内容预览：\n" + message.slice(0, 400) + (message.length > 400 ? "\n…" : ""));

  const tokenRef = { token: "" };
  await preflightGroupState(tokenRef);

  try {
    const r = await sendText(message, tokenRef);
    console.log(`[notify-qq] ✅ 已推送到 QQ 群，消息 ID：${r.id ?? ""}`);
  } catch (err) {
    if (err.code === 304003 || err.code === 40054010) {
      console.log(`[notify-qq] ⚠️ 原消息含未报备 URL（QQ ${err.code}），自动去掉链接后重试……`);
      const r = await sendText(stripUrls(message), tokenRef);
      console.log(`[notify-qq] ✅ 去链接重发成功，消息 ID：${r.id ?? ""}`);
      return;
    }
    throw err;
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  main().catch((err) => {
    console.error(`[notify-qq] ❌ 推送失败：${err.message}`);
    process.exit(1);
  });
}
