import { useRef, useState } from "react";
import { useShallow } from "zustand/react/shallow";
import {
  AppIcons,
  Button,
  CardGroup,
  ConfirmDialog,
  GRADIENT_PRESETS,
  ImageWithFallback,
  SegmentedPill,
  Slider,
  Surface,
  TextInput,
  type SegmentedOption,
} from "@/designsystem";
import {
  resolveEffectiveBgImage,
  usePreferencesStore,
  type ChatBgMode,
} from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";

const BG_MODE_OPTIONS: readonly SegmentedOption<ChatBgMode>[] = [
  { value: "default", label: "跟随配色" },
  { value: "solid", label: "纯色" },
  { value: "gradient", label: "渐变" },
  { value: "image", label: "图片" },
];

/** 外观设置 · 聊天背景卡片（默认收拢为紧凑单行，仅切换纯色/渐变/图片时展开详情控件）。 */
export function PreferenceBackgroundCard() {
  const resolvedMode = useThemeStore((s) => s.resolvedMode);
  const prefs = usePreferencesStore(
    useShallow((s) => ({
      bgMode: s.bgMode,
      bgSolidColor: s.bgSolidColor,
      bgGradientId: s.bgGradientId,
      bgImageSource: s.bgImageSource,
      bgImageUrl: s.bgImageUrl,
      bgLocalName: s.bgLocalName,
      bgLocalObjectUrl: s.bgLocalObjectUrl,
      bgOpacity: s.bgOpacity,
      update: s.update,
      setLocalWallpaper: s.setLocalWallpaper,
      clearLocalWallpaper: s.clearLocalWallpaper,
    })),
  );

  const [confirmClearBg, setConfirmClearBg] = useState(false);
  const [bgError, setBgError] = useState<string | null>(null);
  const bgFileInputRef = useRef<HTMLInputElement>(null);
  const activePreview = prefs.bgMode === "image" ? resolveEffectiveBgImage(prefs) : "";

  return (
    <>
      <CardGroup title="聊天背景" bodyClassName="flex flex-col gap-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <div className="text-[13px] font-medium text-[var(--mio-text)]">背景画布</div>
            <div className="mt-0.5 text-[11.5px] text-[var(--mio-text-muted)]">
              独立于 UI 风格保存，切风格不会清空你的私人壁纸
            </div>
          </div>
          <SegmentedPill
            value={prefs.bgMode}
            options={BG_MODE_OPTIONS}
            onChange={(v) => prefs.update("bgMode", v)}
            size="sm"
          />
        </div>

        {prefs.bgMode === "solid" && (
          <div className="flex items-center gap-3 border-t border-[var(--mio-hairline)] pt-3.5">
            <input
              type="color"
              aria-label="聊天纯色背景"
              value={prefs.bgSolidColor}
              onChange={(e) => prefs.update("bgSolidColor", e.target.value)}
              className="h-9 w-11 cursor-pointer rounded-[var(--mio-radius-sm)] border border-[var(--mio-border)] bg-transparent p-0.5"
            />
            <TextInput
              value={prefs.bgSolidColor}
              onChange={(e) => prefs.update("bgSolidColor", e.target.value)}
              mono
              className="w-[120px] uppercase"
            />
          </div>
        )}

        {prefs.bgMode === "gradient" && (
          <div className="grid grid-cols-2 gap-3 border-t border-[var(--mio-hairline)] pt-3.5 sm:grid-cols-4">
            {GRADIENT_PRESETS.map((g) => {
              const active = prefs.bgGradientId === g.id;
              const isDark = resolvedMode === "dark";
              return (
                <button
                  key={g.id}
                  type="button"
                  onClick={() => prefs.update("bgGradientId", g.id)}
                  className={`mio-pressable flex cursor-pointer flex-col gap-2 rounded-[var(--mio-radius-md)] border p-2.5 text-left ${
                    active ? "border-[var(--mio-accent)]" : "border-[var(--mio-border)]"
                  }`}
                >
                  <div
                    style={{ background: isDark ? g.darkCss : g.lightCss }}
                    className="h-12 w-full rounded-[var(--mio-radius-sm)] border border-[var(--mio-swatch-ring)]"
                  />
                  <span className="text-[12.5px] font-medium text-[var(--mio-text)]">
                    {g.label}
                  </span>
                </button>
              );
            })}
          </div>
        )}

        {prefs.bgMode === "image" && (
          <div className="flex flex-col gap-3.5 border-t border-[var(--mio-hairline)] pt-3.5">
            <input
              ref={bgFileInputRef}
              type="file"
              accept="image/*"
              className="hidden"
              onChange={(e) => {
                const file = e.target.files?.[0];
                e.target.value = "";
                if (!file) return;
                setBgError(null);
                void prefs.setLocalWallpaper(file).catch((err) => {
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
                <span className="truncate text-[12px] text-[var(--mio-text-muted)]">
                  已选：{prefs.bgLocalName}
                </span>
              )}
            </div>

            {bgError && (
              <div className="rounded-[var(--mio-radius-sm)] border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)] px-3 py-1.5 text-[12px] text-[var(--mio-danger)]">
                {bgError}
              </div>
            )}

            {activePreview && (
              <div className="relative h-28 w-full overflow-hidden rounded-[var(--mio-radius-md)] border border-[var(--mio-border)] bg-[var(--mio-bg)]">
                <ImageWithFallback
                  src={activePreview}
                  alt="当前背景预览"
                  style={{ opacity: prefs.bgOpacity }}
                  className="h-full w-full object-cover"
                  fallback={
                    <div className="flex h-full w-full flex-col items-center justify-center gap-1.5 px-3 text-center text-[12px] text-[var(--mio-text-muted)]">
                      <AppIcons.Image className="h-5 w-5 opacity-50" />
                      <span>图片加载或解码失败</span>
                    </div>
                  }
                />
                <Surface
                  as="span"
                  slot="pill"
                  radius="pill"
                  className="absolute bottom-2 right-2 px-2.5 py-0.5 text-[11px] text-[var(--mio-text)]"
                >
                  {prefs.bgImageSource === "local" && prefs.bgLocalObjectUrl
                    ? "本地壁纸"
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

            <div className="flex items-center justify-between gap-3 text-[12.5px]">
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
                className="w-44"
              />
            </div>
          </div>
        )}
      </CardGroup>

      <ConfirmDialog
        open={confirmClearBg}
        title="清除背景图片？"
        description="确定清除当前已选的本地壁纸与图片链接？"
        confirmLabel="清除"
        danger
        onClose={() => setConfirmClearBg(false)}
        onConfirm={() => {
          setConfirmClearBg(false);
          setBgError(null);
          void prefs.clearLocalWallpaper();
          prefs.update("bgImageUrl", "");
        }}
      />
    </>
  );
}
