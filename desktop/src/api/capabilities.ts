import type { ServerInfoResponse } from "./types";

/**
 * 节点能力标准词典（与 JVM `ServerProtocol.kt`、Rust `mio-model/src/protocol.rs` 及契约文档 1:1 对齐）。
 * 回答「当前连上的 Agent 宿主机内核能干什么」，由 `/api/v1/info` 下发。
 */
export type CoreNodeCapability =
  | "core.chat"
  | "workenv"
  | "knowledge"
  | "memory"
  | "skills"
  | "plugins"
  | "automation"
  | "media"
  | "stats"
  | "web_search"
  | "voice"
  | "creation";

export type PlatformNodeCapability =
  | "browser"
  | "mobile"
  | "device"
  | "workenv.proot"
  | "local_audio";

export type NodeCapability = CoreNodeCapability | PlatformNodeCapability;

export interface NodeCapabilityDescriptor {
  id: NodeCapability;
  group: "core" | "platform";
  label: string;
}

export const NODE_CAPABILITY_LIST: readonly NodeCapabilityDescriptor[] = [
  { id: "core.chat", group: "core", label: "核心对话" },
  { id: "workenv", group: "core", label: "工作环境" },
  { id: "knowledge", group: "core", label: "知识库" },
  { id: "memory", group: "core", label: "记忆" },
  { id: "skills", group: "core", label: "技能" },
  { id: "plugins", group: "core", label: "插件沙箱" },
  { id: "automation", group: "core", label: "自动化" },
  { id: "media", group: "core", label: "媒体图库" },
  { id: "stats", group: "core", label: "统计用量" },
  { id: "web_search", group: "core", label: "联网搜索" },
  { id: "voice", group: "core", label: "语音服务" },
  { id: "creation", group: "core", label: "创作生图" },
  { id: "browser", group: "platform", label: "浏览器控制" },
  { id: "mobile", group: "platform", label: "手机操控" },
  { id: "device", group: "platform", label: "设备桥接" },
  { id: "workenv.proot", group: "platform", label: "PRoot 容器" },
  { id: "local_audio", group: "platform", label: "本机音频" },
];

const CAPABILITY_MAP = new Map<string, NodeCapabilityDescriptor>(
  NODE_CAPABILITY_LIST.map((item) => [item.id, item]),
);

const PLATFORM_ONLY_CAPS = new Set<string>([
  "browser",
  "mobile",
  "device",
  "workenv.proot",
  "local_audio",
]);

/** 新增核心能力词：兼容尚未升级的旧版 JVM 服务端（旧版仍上报 `flows` 且未拆分此三项） */
const NEW_CORE_CAPS = new Set<string>(["web_search", "voice", "creation"]);

/**
 * 判断当前已连接节点是否具备指定能力：
 * - 未连接节点时：通用核心项返回 `true`（页面内仍走 `DisconnectedCard` 提示），平台插头返回 `false`；
 * - 已连接节点时：平台插头严格按 `/api/v1/info` 显式宣告生效，绝不猜；
 * - 核心能力直查 `capabilities`，并对仍上报旧字段 `flows` 的老云端节点平滑兼容 `web_search/voice/creation`。
 */
export function hasNodeCapability(
  serverInfo: ServerInfoResponse | null | undefined,
  capability: NodeCapability | undefined,
): boolean {
  if (!capability) return true;
  if (!serverInfo) return !PLATFORM_ONLY_CAPS.has(capability);

  const declared = serverInfo.capabilities ?? [];
  if (declared.includes(capability)) return true;

  if (PLATFORM_ONLY_CAPS.has(capability)) return false;

  if (NEW_CORE_CAPS.has(capability)) {
    const isLegacyJvmBuild =
      declared.includes("flows") ||
      (declared.includes("core.chat") &&
        !declared.includes("web_search") &&
        !declared.includes("voice") &&
        !declared.includes("creation"));
    if (isLegacyJvmBuild) return true;
  }

  return false;
}

/** 将节点上报的 capabilities 按「通用核心 / 平台插头」分组，供节点管理页直观展示。 */
export function splitDeclaredCapabilities(serverInfo: ServerInfoResponse | null): {
  core: NodeCapabilityDescriptor[];
  platform: NodeCapabilityDescriptor[];
} {
  if (!serverInfo?.capabilities?.length) return { core: [], platform: [] };
  const core: NodeCapabilityDescriptor[] = [];
  const platform: NodeCapabilityDescriptor[] = [];
  const seen = new Set<string>();

  for (const raw of serverInfo.capabilities) {
    if (raw === "flows" || seen.has(raw)) continue;
    seen.add(raw);
    const meta = CAPABILITY_MAP.get(raw);
    if (meta) {
      if (meta.group === "platform") platform.push(meta);
      else core.push(meta);
    } else {
      platform.push({ id: raw as NodeCapability, group: "platform", label: raw });
    }
  }
  return { core, platform };
}

/**
 * 本机桌面壳能力表（与远端 `/api/v1/info` 完全隔离）：
 * 回答「眼前这个桌面客户端窗口本身支持什么能力」（透明悬浮伙伴、无边框窗口、Sidecar 内核等）。
 */
export type ShellHostOs = "windows" | "macos" | "linux" | "web";

export interface ShellCapabilities {
  isTauri: boolean;
  os: ShellHostOs;
  desktopPetOverlay: boolean;
  framelessWindow: boolean;
  windowControlsSide: "left" | "right";
  sidecarSupported: boolean;
}

function detectHostOs(isTauri: boolean): ShellHostOs {
  if (typeof navigator === "undefined") return "web";
  const ua = `${navigator.userAgent} ${navigator.platform}`.toLowerCase();
  if (!isTauri) return "web";
  if (ua.includes("win")) return "windows";
  if (ua.includes("mac")) return "macos";
  if (ua.includes("linux")) return "linux";
  return "web";
}

export function getShellCapabilities(): ShellCapabilities {
  const isTauri = typeof window !== "undefined" && "__TAURI_INTERNALS__" in window;
  const os = detectHostOs(isTauri);
  return {
    isTauri,
    os,
    desktopPetOverlay: isTauri,
    framelessWindow: isTauri,
    windowControlsSide: os === "macos" ? "left" : "right",
    sidecarSupported: isTauri,
  };
}
