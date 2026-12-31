import type { ServerInfoResponse } from "./types";

/**
 * 节点能力标准词典（与 JVM `ServerProtocol.kt`、Rust `mio-model/src/protocol.rs` 及契约文档 1:1 对齐）。
 * 回答「当前连上的 Agent 宿主机内核能干什么」，由 `/api/v1/info` 下发。
 */
export type CoreNodeCapability =
  | "core.chat"
  | "workspace"
  | "knowledge"
  | "memory"
  | "skills"
  | "plugins"
  | "automation"
  | "media"
  | "stats"
  | "web_search"
  | "voice"
  | "creation"
  | "observability.flow";

export type PlatformNodeCapability =
  | "browser"
  | "mobile"
  | "device"
  | "linux_container"
  | "linux_container.proot"
  | "local_audio"
  | "sandbox";

export type NodeCapability = CoreNodeCapability | PlatformNodeCapability;

export interface NodeCapabilityDescriptor {
  id: NodeCapability;
  group: "core" | "platform";
  label: string;
}

export const NODE_CAPABILITY_LIST: readonly NodeCapabilityDescriptor[] = [
  { id: "core.chat", group: "core", label: "核心对话" },
  { id: "workspace", group: "core", label: "文件与终端" },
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
  { id: "observability.flow", group: "core", label: "活体流探针" },
  { id: "browser", group: "platform", label: "浏览器控制" },
  { id: "mobile", group: "platform", label: "手机操控" },
  { id: "device", group: "platform", label: "设备桥接" },
  { id: "linux_container", group: "platform", label: "Linux 容器" },
  { id: "linux_container.proot", group: "platform", label: "PRoot 就绪" },
  { id: "local_audio", group: "platform", label: "本机音频" },
  { id: "sandbox", group: "platform", label: "OS 沙箱" },
];

const CAPABILITY_MAP = new Map<string, NodeCapabilityDescriptor>(
  NODE_CAPABILITY_LIST.map((item) => [item.id, item]),
);

const PLATFORM_ONLY_CAPS = new Set<string>(
  NODE_CAPABILITY_LIST.filter((item) => item.group === "platform").map((item) => item.id),
);

const SANDBOX_BACKEND_LABELS: Record<string, string> = {
  "windows-appcontainer": "Windows AppContainer",
  "windows-low-il": "Windows 低权限令牌",
  "linux-bwrap": "Linux Bubblewrap",
  "linux-landlock": "Linux Landlock LSM",
  "macos-seatbelt": "macOS Seatbelt",
  "android-proot": "Android PRoot",
};

/** 模型未填写上下文窗口时的默认窗口（与 docs/specs/contracts.json `agentLimits.defaultContextWindowTokens` 单源对齐）。 */
export const DEFAULT_CONTEXT_WINDOW_TOKENS = 162_000;

/**
 * 解析模型上下文窗口：手填正数时原样返回真实窗口（绝不硬编码截断），未填（<= 0）时回落默认 162K。
 */
export function effectiveContextWindowTokens(nominalTokens?: number | null): number {
  const n = nominalTokens ?? 0;
  return n > 0 ? n : DEFAULT_CONTEXT_WINDOW_TOKENS;
}

/** 将 `/api/v1/info` 下发的 `sandboxBackend` 标识转为人话名称。 */
export function formatSandboxBackendLabel(backend?: string | null): string {
  const key = (backend ?? "").trim().toLowerCase();
  if (!key) return "未检测到沙箱底座";
  return SANDBOX_BACKEND_LABELS[key] ?? backend!.trim();
}

export interface SandboxSwitchState {
  /** 节点是否声明支持 OS 沙箱（含 `capabilities` 含 `"sandbox"` 或非空 `sandboxBackend`）。 */
  supported: boolean;
  /** 节点沙箱底座是否已就绪。 */
  ready: boolean;
  /** 沙箱底座可读名称。 */
  backendLabel: string;
  /** 是否显示沙箱开关区（节点支持，或配置已处于 strict 需允许用户关闭）。 */
  visible: boolean;
  /** 是否允许开启严格沙箱（无沙箱节点禁止切入 strict）。 */
  canEnable: boolean;
  /** 是否允许关闭严格沙箱（永远允许，彻底防止在无沙箱节点上锁死 strict）。 */
  canDisable: boolean;
  /** 布尔开关整体是否应禁用：仅在不支持且当前未开启时禁用；已开启 strict 时必须保持可点击以允许关闭。 */
  switchDisabled: boolean;
  /** 判定目标切换动作是否允许放行。 */
  canChangeTo: (wantStrict: boolean) => boolean;
}

/**
 * 统一解析全局/会话沙箱开关状态（单源供 `GlobalConfigSection` 与 `SessionBindingTab` 共用）：
 * - 在不支持沙箱的节点上禁止新开 `strict`，但若历史配置已处于 `strict`，必须保持可见且可交互以允许用户随时关闭回退 `off`。
 */
export function resolveSandboxSwitchState(
  serverInfo: ServerInfoResponse | null | undefined,
  strictSandboxOn: boolean,
): SandboxSwitchState {
  const supported =
    hasNodeCapability(serverInfo, "sandbox") || Boolean(serverInfo?.sandboxBackend?.trim());
  const ready = Boolean(serverInfo?.sandboxReady);
  const backendLabel = formatSandboxBackendLabel(serverInfo?.sandboxBackend);
  return {
    supported,
    ready,
    backendLabel,
    visible: supported || strictSandboxOn,
    canEnable: supported,
    canDisable: true,
    switchDisabled: !supported && !strictSandboxOn,
    canChangeTo: (wantStrict: boolean) => (wantStrict ? supported : true),
  };
}

/**
 * 判断当前已连接节点是否具备指定能力（纯契约严格匹配，零旧版兜底）：
 * - 未连接节点时：通用核心项保持可见（进入后展示未连接引导），平台插头默认隐藏；
 * - 已连接节点时：严格按 `/api/v1/info` 下发的 `capabilities` 精确匹配。
 */
export function hasNodeCapability(
  serverInfo: ServerInfoResponse | null | undefined,
  capability: NodeCapability | undefined,
): boolean {
  if (!capability) return true;
  if (!serverInfo) return !PLATFORM_ONLY_CAPS.has(capability);
  return Boolean(serverInfo.capabilities?.includes(capability));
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
    if (seen.has(raw)) continue;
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
