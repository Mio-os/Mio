import type { NodeBackground, NodeBackgroundSlot } from "@/api/configTypes";
import { isBrowserWebRuntime } from "@/api/webAuth";
import {
  DEFAULT_BG_GRADIENT_ID,
  DEFAULT_BG_SOLID_COLOR,
  DEFAULT_CHAT_FONT_SIZE,
  DEFAULT_CHAT_FONT_WEIGHT,
  type InkPackId,
  type PreferenceSuspensions,
} from "@/designsystem";
import { detectViewportSlot } from "./nodeBackgroundSync";
import { safeStorageGet } from "./safeStorage";

export type ChatBgMode = "default" | "solid" | "gradient" | "image";
export type BgImageSource = "local" | "url";
export type BgSourcePolicy = "follow_node" | "local";
export type AssistantHeaderMode = "model" | "assistant" | "hidden";
export type StartupPage = "chat" | "home";

export interface DesktopPreferences {
  bgSourcePolicy: BgSourcePolicy;
  bgMode: ChatBgMode;
  bgSolidColor: string;
  bgGradientId: string;
  bgImageSource: BgImageSource;
  bgImageUrl: string;
  bgLocalName: string;
  bgOpacity: number;
  fontSize: number;
  fontWeight: number;
  renderMarkdown: boolean;
  renderLatex: boolean;
  showUserAvatar: boolean;
  assistantHeaderMode: AssistantHeaderMode;
  showMessageBubble: boolean;
  showDateTime: boolean;
  showTokenStats: boolean;
  avatarSurge: boolean;
  autoScroll: boolean;
  pinUserMessage: boolean;
  showMessageNav: boolean;
  startupPage: StartupPage;
  autoReconnectLastNode: boolean;
}

export const PREFERENCES_STORAGE_KEY = "mio.desktop.preferences.v1";

export const DEFAULT_PREFS: DesktopPreferences = {
  bgSourcePolicy: "follow_node",
  bgMode: "default",
  bgSolidColor: DEFAULT_BG_SOLID_COLOR,
  bgGradientId: DEFAULT_BG_GRADIENT_ID,
  bgImageSource: "local",
  bgImageUrl: "",
  bgLocalName: "",
  bgOpacity: 0.45,
  fontSize: DEFAULT_CHAT_FONT_SIZE,
  fontWeight: DEFAULT_CHAT_FONT_WEIGHT,
  renderMarkdown: true,
  renderLatex: true,
  showUserAvatar: false,
  assistantHeaderMode: "model",
  showMessageBubble: true,
  showDateTime: false,
  showTokenStats: true,
  avatarSurge: true,
  autoScroll: true,
  pinUserMessage: false,
  showMessageNav: false,
  startupPage: "chat",
  autoReconnectLastNode: true,
};

export function loadPreferences(): DesktopPreferences {
  try {
    const raw = safeStorageGet(PREFERENCES_STORAGE_KEY);
    if (!raw) return DEFAULT_PREFS;
    const parsed = JSON.parse(raw) as Partial<DesktopPreferences>;
    // 兼容老用户：此前已选过本机非默认背景且尚未写入 bgSourcePolicy 时，保留其本机覆盖不突兀重置
    const hasLegacyLocalBg =
      parsed.bgSourcePolicy === undefined &&
      !isBrowserWebRuntime() &&
      Boolean(parsed.bgMode && parsed.bgMode !== "default");
    return extractPreferencesData({
      ...DEFAULT_PREFS,
      ...parsed,
      bgSourcePolicy: hasLegacyLocalBg
        ? "local"
        : parsed.bgSourcePolicy === "local"
          ? "local"
          : "follow_node",
    });
  } catch (err) {
    console.warn("[preferencesStore] 读取本地偏好失败，回退默认配置:", err);
    return DEFAULT_PREFS;
  }
}

export interface EffectiveBackgroundView {
  bgMode: ChatBgMode;
  bgSolidColor: string;
  bgGradientId: string;
  bgOpacity: number;
  activeImageUrl: string;
  isNodeManaged: boolean;
}

export interface EffectiveVisualPrefsInput {
  readonly background: EffectiveBackgroundView;
  readonly inkPackId: InkPackId;
  readonly avatarSurge: boolean;
  readonly showMessageBubble: boolean;
  readonly colorTransitionMs: number;
}

export interface EffectiveVisualPrefs {
  readonly background: EffectiveBackgroundView;
  readonly inkPackId: InkPackId;
  readonly avatarSurge: boolean;
  readonly showMessageBubble: boolean;
  readonly colorTransitionMs: number;
  readonly suspensions: PreferenceSuspensions;
}

export interface EffectiveMessageVisualPrefs {
  readonly avatarSurge: boolean;
  readonly showMessageBubble: boolean;
}

export function applyWallpaperSuspension(
  background: EffectiveBackgroundView,
  suspendWallpaper: boolean,
): EffectiveBackgroundView {
  return suspendWallpaper
    ? { ...background, bgMode: "default", activeImageUrl: "" }
    : background;
}

export function applyMessageVisualSuspensions(
  raw: EffectiveMessageVisualPrefs,
  suspensions: Pick<PreferenceSuspensions, "suspendAvatarSurge" | "suspendMessageBubble">,
): EffectiveMessageVisualPrefs {
  return {
    avatarSurge: suspensions.suspendAvatarSurge ? false : raw.avatarSurge,
    showMessageBubble: suspensions.suspendMessageBubble ? false : raw.showMessageBubble,
  };
}

/**
 * 唯一权威非破坏性外置特效暂挂解析器：
 * 按当前激活 `StylePack.suspensions` 计算运行时有效视觉偏好，绝不修改用户持久化的原始偏好值。
 */
export function resolveEffectiveVisualPrefs(
  raw: EffectiveVisualPrefsInput,
  suspensions: PreferenceSuspensions,
): EffectiveVisualPrefs {
  const safeTransitionMs =
    typeof raw.colorTransitionMs === "number" && Number.isFinite(raw.colorTransitionMs)
      ? Math.max(0, Math.round(raw.colorTransitionMs))
      : 220;
  const messagePrefs = applyMessageVisualSuspensions(
    { avatarSurge: raw.avatarSurge, showMessageBubble: raw.showMessageBubble },
    suspensions,
  );

  return {
    background: applyWallpaperSuspension(raw.background, suspensions.suspendWallpaper),
    inkPackId: suspensions.suspendInkPack ? "standard" : raw.inkPackId,
    avatarSurge: messagePrefs.avatarSurge,
    showMessageBubble: messagePrefs.showMessageBubble,
    colorTransitionMs: suspensions.suspendColorTransition ? 0 : safeTransitionMs,
    suspensions,
  };
}

export function resolveEffectiveBgImage(state: {
  bgImageSource: BgImageSource;
  bgLocalObjectUrl: string;
  bgImageUrl: string;
}): string {
  if (state.bgImageSource === "local" && state.bgLocalObjectUrl) {
    return state.bgLocalObjectUrl;
  }
  if (state.bgImageSource === "url" && state.bgImageUrl.trim()) {
    return state.bgImageUrl.trim();
  }
  return state.bgLocalObjectUrl || state.bgImageUrl.trim();
}

export function resolveEffectiveBgView(state: {
  bgSourcePolicy: BgSourcePolicy;
  bgMode: ChatBgMode;
  bgSolidColor: string;
  bgGradientId: string;
  bgImageSource: BgImageSource;
  bgLocalObjectUrl: string;
  bgImageUrl: string;
  bgOpacity: number;
  nodeBg: NodeBackground | null;
  nodeBgLandscapeUrl: string;
  nodeBgPortraitUrl: string;
  viewportSlot: NodeBackgroundSlot;
}): EffectiveBackgroundView {
  const forceNode = isBrowserWebRuntime();
  if (forceNode && state.nodeBg === null) {
    return {
      bgMode: "default",
      bgSolidColor: state.bgSolidColor,
      bgGradientId: state.bgGradientId,
      bgOpacity: state.bgOpacity,
      activeImageUrl: "",
      isNodeManaged: true,
    };
  }
  const useNode = (forceNode || state.bgSourcePolicy === "follow_node") && state.nodeBg !== null;
  if (useNode && state.nodeBg) {
    const nb = state.nodeBg;
    const mode: ChatBgMode =
      nb.mode === "image"
        ? "image"
        : nb.mode === "gradient"
          ? "gradient"
          : nb.solidColor.trim()
            ? "solid"
            : "default";
    const activeImageUrl =
      mode === "image"
        ? state.viewportSlot === "portrait"
          ? state.nodeBgPortraitUrl || state.nodeBgLandscapeUrl
          : state.nodeBgLandscapeUrl || state.nodeBgPortraitUrl
        : "";
    return {
      bgMode: mode,
      bgSolidColor: nb.solidColor.trim() || state.bgSolidColor,
      bgGradientId: nb.gradientId || state.bgGradientId,
      bgOpacity: nb.imageOpacity,
      activeImageUrl,
      isNodeManaged: true,
    };
  }
  const activeImageUrl =
    state.bgMode === "image"
      ? resolveEffectiveBgImage({
          bgImageSource: state.bgImageSource,
          bgLocalObjectUrl: state.bgLocalObjectUrl,
          bgImageUrl: state.bgImageUrl,
        })
      : "";
  return {
    bgMode: state.bgMode,
    bgSolidColor: state.bgSolidColor,
    bgGradientId: state.bgGradientId,
    bgOpacity: state.bgOpacity,
    activeImageUrl,
    isNodeManaged: false,
  };
}

export function applyPreferencesToDocument(
  prefs: DesktopPreferences,
  bgLocalObjectUrl = "",
  nodeSlice?: {
    nodeBg: NodeBackground | null;
    nodeBgLandscapeUrl: string;
    nodeBgPortraitUrl: string;
    viewportSlot: NodeBackgroundSlot;
  },
  suspendWallpaper = false,
) {
  const root = document.documentElement;
  // 1 包 1 字体：--mio-chat-font-family 由 stylePackApplier.ts 跟随当前 StylePack 派发，此处仅派发阅读字号与字重
  root.style.setProperty("--mio-chat-font-size", `${prefs.fontSize}px`);
  root.style.setProperty("--mio-chat-font-weight", String(prefs.fontWeight));
  const resolved = applyWallpaperSuspension(
    resolveEffectiveBgView({
      ...prefs,
      bgLocalObjectUrl,
      nodeBg: nodeSlice?.nodeBg ?? null,
      nodeBgLandscapeUrl: nodeSlice?.nodeBgLandscapeUrl ?? "",
      nodeBgPortraitUrl: nodeSlice?.nodeBgPortraitUrl ?? "",
      viewportSlot: nodeSlice?.viewportSlot ?? detectViewportSlot(),
    }),
    suspendWallpaper,
  );
  const hasRichBg =
    resolved.bgMode === "gradient" ||
    (resolved.bgMode === "image" && Boolean(resolved.activeImageUrl));
  root.dataset.richBg = hasRichBg ? "true" : "false";
}

export function extractPreferencesData(s: DesktopPreferences): DesktopPreferences {
  return {
    bgSourcePolicy: s.bgSourcePolicy,
    bgMode: s.bgMode,
    bgSolidColor: s.bgSolidColor,
    bgGradientId: s.bgGradientId,
    bgImageSource: s.bgImageSource,
    bgImageUrl: s.bgImageUrl,
    bgLocalName: s.bgLocalName,
    bgOpacity: s.bgOpacity,
    fontSize: s.fontSize,
    fontWeight: s.fontWeight,
    renderMarkdown: s.renderMarkdown,
    renderLatex: s.renderLatex,
    showUserAvatar: s.showUserAvatar,
    assistantHeaderMode: s.assistantHeaderMode,
    showMessageBubble: s.showMessageBubble,
    showDateTime: s.showDateTime,
    showTokenStats: s.showTokenStats,
    avatarSurge: s.avatarSurge,
    autoScroll: s.autoScroll,
    pinUserMessage: s.pinUserMessage,
    showMessageNav: s.showMessageNav,
    startupPage: s.startupPage,
    autoReconnectLastNode: s.autoReconnectLastNode,
  };
}
