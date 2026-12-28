import { useEffect, useRef, useState } from "react";
import { useShallow } from "zustand/react/shallow";
import type { NodeBackground, NodeBackgroundPatch, NodeBackgroundSlot } from "@/api/configTypes";
import { isBrowserWebRuntime } from "@/api/webAuth";
import {
  AppIcons,
  Button,
  CardGroup,
  ConfirmDialog,
  DEFAULT_BG_SOLID_COLOR,
  GRADIENT_PRESETS,
  ImageWithFallback,
  SegmentedPill,
  Slider,
  StatusBanner,
  Surface,
  TextInput,
  type SegmentedOption,
} from "@/designsystem";
import { useNodeStore } from "@/store/nodeStore";
import {
  resolveEffectiveBgImage,
  usePreferencesStore,
  useStyleSuspensions,
  type BgSourcePolicy,
  type ChatBgMode,
} from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { NodeWallpaperSlots } from "./NodeWallpaperSlots";

const BG_MODE_OPTIONS: readonly SegmentedOption<ChatBgMode>[] = [
  { value: "default", label: "跟随配色" },
  { value: "solid", label: "纯色" },
  { value: "gradient", label: "渐变" },
  { value: "image", label: "图片" },
];

const SOURCE_POLICY_OPTIONS: readonly SegmentedOption<BgSourcePolicy>[] = [
  { value: "follow_node", label: "跟随节点（云端同步）" },
  { value: "local", label: "仅本机覆盖" },
];

const FALLBACK_NODE_BG: NodeBackground = {
  mode: "solid",
  solidColor: "",
  gradientId: "aurora",
  imageOpacity: 0.32,
  showOnLockScreen: false,
  hasLandscape: false,
  landscapeVersion: "",
  hasPortrait: false,
  portraitVersion: "",
  updatedAt: 0,
};

const MAX_WALLPAPER_BYTES = 16 * 1024 * 1024;
const ALLOWED_WALLPAPER_MIMES = new Set(["image/png", "image/jpeg", "image/webp", "image/gif"]);
const ALLOWED_WALLPAPER_EXT_RE = /\.(png|jpe?g|webp|gif)$/i;
const HEX6_RE = /^#[0-9a-fA-F]{6}$/;

function validateWallpaperFile(file: File): string | null {
  if (file.size <= 0) return "所选图片文件为空";
  if (file.size > MAX_WALLPAPER_BYTES) return "图片体积超过 16 MiB 上限，请压缩后再试";
  const mime = file.type.trim().toLowerCase();
  if (mime) {
    if (!ALLOWED_WALLPAPER_MIMES.has(mime)) {
      return "仅支持 PNG / JPEG / WebP / GIF 位图图片，不支持 SVG 或非图片文件";
    }
  } else if (!ALLOWED_WALLPAPER_EXT_RE.test(file.name)) {
    return "仅支持 PNG / JPEG / WebP / GIF 格式图片";
  }
  return null;
}

function nodeBgToUiMode(nb: NodeBackground): ChatBgMode {
  if (nb.mode === "image") return "image";
  if (nb.mode === "gradient") return "gradient";
  return nb.solidColor.trim() ? "solid" : "default";
}

/** 外观设置 · 聊天背景卡片（支持云端节点双槽同步 + 原生端可选本机按节点覆盖）。 */
export function PreferenceBackgroundCard() {
  const resolvedMode = useThemeStore((s) => s.resolvedMode);
  const suspendsWallpaper = useStyleSuspensions().suspendWallpaper;
  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const isWeb = isBrowserWebRuntime();

  const prefs = usePreferencesStore(
    useShallow((s) => ({
      bgSourcePolicy: s.bgSourcePolicy,
      bgMode: s.bgMode,
      bgSolidColor: s.bgSolidColor,
      bgGradientId: s.bgGradientId,
      bgImageSource: s.bgImageSource,
      bgImageUrl: s.bgImageUrl,
      bgLocalName: s.bgLocalName,
      bgLocalObjectUrl: s.bgLocalObjectUrl,
      bgOpacity: s.bgOpacity,
      nodeBg: s.nodeBg,
      nodeBgSyncing: s.nodeBgSyncing,
      nodeBgLandscapeUrl: s.nodeBgLandscapeUrl,
      nodeBgPortraitUrl: s.nodeBgPortraitUrl,
      update: s.update,
      setLocalWallpaper: s.setLocalWallpaper,
      clearLocalWallpaper: s.clearLocalWallpaper,
      syncNodeBackground: s.syncNodeBackground,
      updateNodeBackground: s.updateNodeBackground,
      uploadNodeWallpaper: s.uploadNodeWallpaper,
      deleteNodeWallpaper: s.deleteNodeWallpaper,
    })),
  );

  const [confirmClearBg, setConfirmClearBg] = useState(false);
  const [busyCount, setBusyCount] = useState(0);
  const [bgError, setBgError] = useState<string | null>(null);
  const [solidDraft, setSolidDraft] = useState<string | null>(null);
  const [opacityDraft, setOpacityDraft] = useState<number | null>(null);
  const bgFileInputRef = useRef<HTMLInputElement>(null);
  const opacityTimerRef = useRef<number | null>(null);
  const solidTimerRef = useRef<number | null>(null);
  const nodeEpochRef = useRef(0);
  const opacitySeqRef = useRef(0);
  const busy = busyCount > 0;

  function cancelSolidTimer() {
    if (solidTimerRef.current !== null) {
      window.clearTimeout(solidTimerRef.current);
      solidTimerRef.current = null;
    }
  }

  useEffect(() => {
    nodeEpochRef.current += 1;
    opacitySeqRef.current += 1;
    setBusyCount(0);
    setBgError(null);
    setSolidDraft(null);
    setOpacityDraft(null);
    setConfirmClearBg(false);
    if (opacityTimerRef.current !== null) {
      window.clearTimeout(opacityTimerRef.current);
      opacityTimerRef.current = null;
    }
    cancelSolidTimer();
  }, [activeNodeId, client]);

  useEffect(() => {
    return () => {
      if (opacityTimerRef.current !== null) window.clearTimeout(opacityTimerRef.current);
      if (solidTimerRef.current !== null) window.clearTimeout(solidTimerRef.current);
    };
  }, []);

  const manageNode = isWeb || prefs.bgSourcePolicy === "follow_node";
  const effectiveNodeBg = prefs.nodeBg ?? FALLBACK_NODE_BG;
  const activeUiMode: ChatBgMode = manageNode ? nodeBgToUiMode(effectiveNodeBg) : prefs.bgMode;
  const activeSolidColor = manageNode
    ? effectiveNodeBg.solidColor.trim() || DEFAULT_BG_SOLID_COLOR
    : prefs.bgSolidColor;
  const activeGradientId = manageNode ? effectiveNodeBg.gradientId : prefs.bgGradientId;
  const localPreview = prefs.bgMode === "image" ? resolveEffectiveBgImage(prefs) : "";

  useEffect(() => {
    if (manageNode && client && !prefs.nodeBg) {
      void prefs.syncNodeBackground(client, activeNodeId);
    }
  }, [manageNode, client, prefs.nodeBg, prefs.syncNodeBackground, activeNodeId]);

  async function patchNode(patch: NodeBackgroundPatch) {
    if (!client) {
      setBgError("尚未连接到节点，请先连接后再修改云端背景");
      return;
    }
    const epoch = nodeEpochRef.current;
    setBgError(null);
    setBusyCount((c) => c + 1);
    try {
      await prefs.updateNodeBackground(client, patch);
    } catch (err) {
      if (nodeEpochRef.current === epoch) {
        setBgError(err instanceof Error ? err.message : String(err));
      }
    } finally {
      if (nodeEpochRef.current === epoch) {
        setBusyCount((c) => Math.max(0, c - 1));
      }
    }
  }

  function scheduleNodeSolidPatch(hex: string) {
    setSolidDraft(hex);
    cancelSolidTimer();
    const epoch = nodeEpochRef.current;
    solidTimerRef.current = window.setTimeout(() => {
      solidTimerRef.current = null;
      if (nodeEpochRef.current !== epoch) return;
      setSolidDraft(null);
      void patchNode({ mode: "solid", solidColor: hex });
    }, 150);
  }

  function scheduleNodeOpacityPatch(val: number) {
    setOpacityDraft(val);
    const seq = ++opacitySeqRef.current;
    if (opacityTimerRef.current !== null) window.clearTimeout(opacityTimerRef.current);
    const epoch = nodeEpochRef.current;
    opacityTimerRef.current = window.setTimeout(() => {
      opacityTimerRef.current = null;
      if (nodeEpochRef.current !== epoch) return;
      void patchNode({ imageOpacity: val }).finally(() => {
        if (opacitySeqRef.current === seq && opacityTimerRef.current === null) {
          setOpacityDraft(null);
        }
      });
    }, 150);
  }

  async function handleNodeUpload(slot: NodeBackgroundSlot, file: File) {
    if (!client) {
      setBgError("尚未连接到节点，无法上传云端壁纸");
      return;
    }
    const invalidReason = validateWallpaperFile(file);
    if (invalidReason) {
      setBgError(invalidReason);
      return;
    }
    const epoch = nodeEpochRef.current;
    setBgError(null);
    setBusyCount((c) => c + 1);
    try {
      await prefs.uploadNodeWallpaper(client, slot, file);
    } catch (err) {
      if (nodeEpochRef.current === epoch) {
        setBgError(err instanceof Error ? err.message : String(err));
      }
    } finally {
      if (nodeEpochRef.current === epoch) {
        setBusyCount((c) => Math.max(0, c - 1));
      }
    }
  }

  async function handleNodeDelete(slot: NodeBackgroundSlot) {
    if (!client) {
      setBgError("尚未连接到节点，无法删除云端壁纸");
      return;
    }
    const epoch = nodeEpochRef.current;
    setBgError(null);
    setBusyCount((c) => c + 1);
    try {
      await prefs.deleteNodeWallpaper(client, slot);
    } catch (err) {
      if (nodeEpochRef.current === epoch) {
        setBgError(err instanceof Error ? err.message : String(err));
      }
    } finally {
      if (nodeEpochRef.current === epoch) {
        setBusyCount((c) => Math.max(0, c - 1));
      }
    }
  }

  function handleModeChange(next: ChatBgMode) {
    cancelSolidTimer();
    setSolidDraft(null);
    if (!manageNode) {
      prefs.update("bgMode", next);
      return;
    }
    if (next === "default") {
      void patchNode({ mode: "solid", solidColor: "" });
    } else if (next === "solid") {
      void patchNode({ mode: "solid", solidColor: activeSolidColor || DEFAULT_BG_SOLID_COLOR });
    } else {
      void patchNode({ mode: next });
    }
  }

  return (
    <>
      <CardGroup title="聊天背景" bodyClassName="flex flex-col gap-4">
        {suspendsWallpaper && (
          <StatusBanner
            notice="当前 UI 风格已暂挂自定义背景展示；你保存的壁纸与配置完好无损，切回其他 UI 风格后将自动恢复。"
            noticeTone="info"
          />
        )}
        {!isWeb && (
          <div className="flex flex-wrap items-center justify-between gap-3 border-b-mio-hairline border-[var(--mio-hairline)] pb-3.5">
            <div>
              <div className="text-mio-base font-medium text-[var(--mio-text)]">背景来源</div>
              <div className="mt-0.5 text-mio-xs text-[var(--mio-text-muted)]">
                默认跟随当前所连节点的云端背景，也可按节点独立覆盖为本机图片
              </div>
            </div>
            <SegmentedPill
              value={prefs.bgSourcePolicy}
              options={SOURCE_POLICY_OPTIONS}
              onChange={(v) => {
                setBgError(null);
                prefs.update("bgSourcePolicy", v);
              }}
              size="sm"
            />
          </div>
        )}

        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <div className="text-mio-base font-medium text-[var(--mio-text)]">
              {manageNode ? "云端节点背景画布" : "本机覆盖背景画布"}
            </div>
            <div className="mt-0.5 text-mio-xs text-[var(--mio-text-muted)]">
              {manageNode
                ? "保存在当前节点服务端，电脑与手机浏览器登录后自动同步"
                : "仅存放在本机当前节点缓存中，切 UI 风格不会清空"}
            </div>
          </div>
          <SegmentedPill
            value={activeUiMode}
            options={BG_MODE_OPTIONS}
            onChange={handleModeChange}
            size="sm"
          />
        </div>

        <StatusBanner error={bgError} onDismiss={() => setBgError(null)} />

        {activeUiMode === "solid" && (
          <div className="flex items-center gap-3 border-t-mio-hairline border-[var(--mio-hairline)] pt-3.5">
            <input
              type="color"
              aria-label="聊天纯色背景"
              value={
                HEX6_RE.test((manageNode ? (solidDraft ?? activeSolidColor) : activeSolidColor).trim())
                  ? (manageNode ? (solidDraft ?? activeSolidColor) : activeSolidColor).trim()
                  : DEFAULT_BG_SOLID_COLOR
              }
              onChange={(e) => {
                const v = e.target.value;
                if (manageNode) {
                  scheduleNodeSolidPatch(v);
                } else {
                  prefs.update("bgSolidColor", v);
                }
              }}
              className="h-9 w-11 cursor-pointer rounded-[var(--mio-radius-sm)] border-mio-hairline border-[var(--mio-border)] bg-transparent p-0.5"
            />
            <TextInput
              value={manageNode ? (solidDraft ?? activeSolidColor) : activeSolidColor}
              onChange={(e) => {
                const v = e.target.value;
                if (manageNode) {
                  cancelSolidTimer();
                  setSolidDraft(v);
                  if (/^#[0-9a-fA-F]{6}$/.test(v.trim())) {
                    setSolidDraft(null);
                    void patchNode({ mode: "solid", solidColor: v.trim() });
                  }
                } else {
                  prefs.update("bgSolidColor", v);
                }
              }}
              onBlur={() => {
                if (manageNode && solidDraft !== null) {
                  if (/^#[0-9a-fA-F]{6}$/.test(solidDraft.trim())) {
                    void patchNode({ mode: "solid", solidColor: solidDraft.trim() });
                  }
                  setSolidDraft(null);
                }
              }}
              mono
              className="w-[120px] uppercase"
            />
          </div>
        )}

        {activeUiMode === "gradient" && (
          <div className="grid grid-cols-2 gap-3 border-t-mio-hairline border-[var(--mio-hairline)] pt-3.5 sm:grid-cols-4">
            {GRADIENT_PRESETS.map((g) => {
              const active = activeGradientId === g.id;
              const isDark = resolvedMode === "dark";
              return (
                <Button
                  key={g.id}
                  variant="ghost"
                  pressFeedback="pressable"
                  onClick={() => {
                    if (manageNode) {
                      void patchNode({ mode: "gradient", gradientId: g.id });
                    } else {
                      prefs.update("bgGradientId", g.id);
                    }
                  }}
                  className={`flex h-auto flex-col items-stretch justify-start gap-2 rounded-[var(--mio-radius-md)] border-mio-hairline p-2.5 text-left ${
                    active ? "border-[var(--mio-accent)]" : "border-[var(--mio-border)]"
                  }`}
                >
                  <div
                    style={{ background: isDark ? g.darkCss : g.lightCss }}
                    className="h-12 w-full rounded-[var(--mio-radius-sm)] border-mio-hairline border-[var(--mio-swatch-ring)]"
                  />
                  <span className="text-mio-sm font-medium text-[var(--mio-text)]">
                    {g.label}
                  </span>
                </Button>
              );
            })}
          </div>
        )}

        {activeUiMode === "image" && manageNode && (
          <NodeWallpaperSlots
            nodeBg={effectiveNodeBg}
            landscapeUrl={prefs.nodeBgLandscapeUrl}
            portraitUrl={prefs.nodeBgPortraitUrl}
            opacityValue={opacityDraft ?? effectiveNodeBg.imageOpacity}
            syncing={prefs.nodeBgSyncing}
            busy={busy || !client}
            onUpload={(slot, file) => void handleNodeUpload(slot, file)}
            onDelete={(slot) => void handleNodeDelete(slot)}
            onRetrySync={() => {
              if (client) void prefs.syncNodeBackground(client, activeNodeId);
            }}
            onOpacityChange={scheduleNodeOpacityPatch}
            onToggleLockScreen={(show) => void patchNode({ showOnLockScreen: show })}
          />
        )}

        {activeUiMode === "image" && !manageNode && (
          <div className="flex flex-col gap-3.5 border-t-mio-hairline border-[var(--mio-hairline)] pt-3.5">
            <input
              ref={bgFileInputRef}
              type="file"
              accept="image/png,image/jpeg,image/webp,image/gif"
              className="hidden"
              onChange={(e) => {
                const file = e.target.files?.[0];
                e.target.value = "";
                if (!file) return;
                const invalidReason = validateWallpaperFile(file);
                if (invalidReason) {
                  setBgError(invalidReason);
                  return;
                }
                setBgError(null);
                void prefs.setLocalWallpaper(file, activeNodeId).catch((err) => {
                  setBgError(err instanceof Error ? err.message : String(err));
                });
              }}
            />
            <div className="flex flex-wrap items-center gap-2">
              <Button
                onClick={() => bgFileInputRef.current?.click()}
                variant="primary"
                className="inline-flex items-center gap-1.5"
              >
                <AppIcons.Image className="h-3.5 w-3.5" />
                <span>选择本地图片</span>
              </Button>
              {(prefs.bgLocalObjectUrl || prefs.bgImageUrl.trim()) && (
                <Button onClick={() => setConfirmClearBg(true)} variant="secondary">
                  清除图片
                </Button>
              )}
              {prefs.bgImageSource === "local" && prefs.bgLocalName && (
                <span className="truncate text-mio-sm text-[var(--mio-text-muted)]">
                  已选：{prefs.bgLocalName}
                </span>
              )}
            </div>

            {localPreview && (
              <div className="relative h-28 w-full overflow-hidden rounded-[var(--mio-radius-md)] border-mio-hairline border-[var(--mio-border)] bg-[var(--mio-bg)]">
                <ImageWithFallback
                  src={localPreview}
                  alt="当前背景预览"
                  style={{ opacity: prefs.bgOpacity }}
                  className="h-full w-full object-cover"
                  fallback={
                    <div className="flex h-full w-full flex-col items-center justify-center gap-1.5 px-3 text-center text-mio-sm text-[var(--mio-text-muted)]">
                      <AppIcons.Image className="h-5 w-5 opacity-50" />
                      <span>图片加载或解码失败</span>
                    </div>
                  }
                />
                <Surface
                  as="span"
                  slot="pill"
                  radius="pill"
                  className="absolute bottom-2 right-2 px-2.5 py-0.5 text-mio-xs text-[var(--mio-text)]"
                >
                  {prefs.bgImageSource === "local" && prefs.bgLocalObjectUrl
                    ? "本机覆盖壁纸"
                    : "网络图片"}
                </Surface>
              </div>
            )}

            <TextInput
              value={prefs.bgImageUrl}
              onChange={(e) => {
                const val = e.target.value;
                prefs.update("bgImageUrl", val);
                if (val.trim()) prefs.update("bgImageSource", "url");
              }}
              placeholder="或填入图片链接（https://...）"
            />

            <div className="flex flex-wrap items-center justify-between gap-2 text-mio-sm">
              <span className="text-[var(--mio-text-muted)]">
                背景不透明度：{Math.round(prefs.bgOpacity * 100)}%
              </span>
              <Slider
                label="背景不透明度"
                min={0.1}
                max={1}
                step={0.02}
                value={prefs.bgOpacity}
                onChange={(val) => prefs.update("bgOpacity", val)}
                className="w-44 max-w-full"
              />
            </div>
          </div>
        )}
      </CardGroup>

      <ConfirmDialog
        open={confirmClearBg}
        title="清除本机背景图片？"
        description="确定清除当前节点已选的本机壁纸与图片链接？"
        confirmLabel="清除"
        danger
        onClose={() => setConfirmClearBg(false)}
        onConfirm={() => {
          setConfirmClearBg(false);
          setBgError(null);
          void prefs.clearLocalWallpaper(activeNodeId);
          prefs.update("bgImageUrl", "");
        }}
      />
    </>
  );
}
