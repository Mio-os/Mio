import { useEffect, useRef, useState } from "react";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import {
  M3_VARIANT_OPTIONS,
  previewM3Swatches,
  type M3SchemeVariant,
} from "@/designsystem/theme/m3Generator";
import {
  THEME_PRESETS,
  type ColorMode,
  type SurfaceStyle,
} from "@/designsystem/theme/presets";
import {
  FONT_FAMILY_PRESETS,
  FONT_WEIGHT_OPTIONS,
  GRADIENT_PRESETS,
  resolveEffectiveBgImage,
  usePreferencesStore,
  type ChatBgMode,
} from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS } from "./SocketGuard";

export type AppearanceSubPage = "theme" | "surface" | "background" | "font";

interface AppearanceSectionProps {
  subPage: AppearanceSubPage;
  createSignal: number;
}

const COLOR_MODE_OPTIONS: readonly SegmentedOption<ColorMode>[] = [
  { value: "light", label: "浅色", icon: <AppIcons.Light className="h-3.5 w-3.5" /> },
  { value: "dark", label: "深色", icon: <AppIcons.Dark className="h-3.5 w-3.5" /> },
  { value: "system", label: "跟随系统", icon: <AppIcons.System className="h-3.5 w-3.5" /> },
];

const MATERIAL_OPTIONS: readonly SegmentedOption<SurfaceStyle>[] = [
  { value: "glass", label: "毛玻璃" },
  { value: "grain", label: "细颗粒" },
  { value: "clean", label: "纯色" },
];

const BG_MODE_OPTIONS: readonly SegmentedOption<ChatBgMode>[] = [
  { value: "default", label: "主题默认" },
  { value: "solid", label: "纯色" },
  { value: "gradient", label: "渐变" },
  { value: "image", label: "图片" },
];

const PRESET_LIST = Object.values(THEME_PRESETS);

/**
 * 外观子页簇：按左侧树形菜单拆为 4 个专注子页（主题配色 / 明暗与材质 / 聊天背景 / 字体排版）。
 * 主题配色页通过右上角 `+` 弹窗创建 Google M3 自定义主题，创建后呈整齐列表卡展示。
 */
export function AppearanceSection({ subPage, createSignal }: AppearanceSectionProps) {
  const theme = useThemeStore();
  const prefs = usePreferencesStore();

  const [createOpen, setCreateOpen] = useState(false);
  const [seedHex, setSeedHex] = useState("#4F6DF5");
  const [variant, setVariant] = useState<M3SchemeVariant>("tonal_spot");
  const [customName, setCustomName] = useState("");
  const lastSignalRef = useRef(createSignal);
  const bgFileInputRef = useRef<HTMLInputElement>(null);
  const [bgError, setBgError] = useState<string | null>(null);

  useEffect(() => {
    if (subPage === "theme" && createSignal > lastSignalRef.current) {
      setSeedHex(theme.customSeedHex ?? "#4F6DF5");
      setVariant(theme.m3Variant);
      setCustomName("");
      setCreateOpen(true);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal, subPage, theme.customSeedHex, theme.m3Variant]);

  if (subPage === "theme") {
    const swatches = previewM3Swatches(seedHex, variant);
    return (
      <div className="flex flex-col gap-5">
        <EntityCard className="flex flex-col gap-3.5">
          <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">内置预设</div>
          <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
            {PRESET_LIST.map((p) => {
              const active = !theme.customSeedHex && p.id === theme.presetId;
              return (
                <button
                  key={p.id}
                  type="button"
                  onClick={() => theme.setPresetId(p.id)}
                  className={`mio-tactile flex cursor-pointer flex-col gap-2.5 rounded-[14px] border px-3.5 py-3 text-left ${
                    active
                      ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/55"
                      : "border-[var(--mio-border)]/80 bg-[var(--mio-surface-container)]/40"
                  }`}
                >
                  <div className="flex items-center justify-between">
                    <div className="flex items-center gap-1">
                      {p.swatches.map((hex, i) => (
                        <span
                          key={i}
                          style={{ backgroundColor: hex }}
                          className="h-3.5 w-3.5 rounded-full border border-black/10"
                        />
                      ))}
                    </div>
                    {active && <AppIcons.Copied className="h-3.5 w-3.5 text-[var(--mio-accent)]" />}
                  </div>
                  <span className="text-[13px] font-medium text-[var(--mio-text)]">{p.label}</span>
                </button>
              );
            })}
          </div>
        </EntityCard>

        <EntityCard className="flex flex-col gap-3">
          <div className="flex items-center justify-between">
            <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">
              自定义主题（{theme.savedCustomThemes.length}）
            </span>
          </div>

          {theme.savedCustomThemes.length === 0 ? (
            <EmptyState className="py-8" />
          ) : (
            <div className="flex flex-col gap-2">
              {theme.savedCustomThemes.map((item) => {
                const active =
                  theme.customSeedHex?.toUpperCase() === item.seedHex.toUpperCase() &&
                  theme.m3Variant === item.variant;
                const sw = previewM3Swatches(item.seedHex, item.variant);
                const variantLabel =
                  M3_VARIANT_OPTIONS.find((v) => v.value === item.variant)?.label ?? item.variant;
                return (
                  <div
                    key={item.id}
                    onClick={() => theme.setCustomTheme(item.seedHex, item.variant)}
                    className={`mio-tactile flex cursor-pointer items-center justify-between gap-3 rounded-[14px] border px-3.5 py-3 ${
                      active
                        ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/45"
                        : "border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35"
                    }`}
                  >
                    <div className="flex min-w-0 items-center gap-3">
                      <div className="flex items-center gap-1">
                        {sw.map((hex, i) => (
                          <span
                            key={i}
                            style={{ backgroundColor: hex }}
                            className="h-4 w-4 rounded-full border border-black/10"
                          />
                        ))}
                      </div>
                      <div className="min-w-0">
                        <div className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                          {item.name}
                        </div>
                        <div className="font-mono text-[11px] text-[var(--mio-text-muted)]">
                          {item.seedHex.toUpperCase()} · {variantLabel}
                        </div>
                      </div>
                    </div>

                    <div className="flex shrink-0 items-center gap-1.5" onClick={(e) => e.stopPropagation()}>
                      {active && <AppIcons.Copied className="h-4 w-4 text-[var(--mio-accent)]" />}
                      <IconButton
                        label="删除自定义主题"
                        size="sm"
                        danger
                        onClick={() => theme.deleteCustomTheme(item.id)}
                      >
                        <AppIcons.Delete className="h-3.5 w-3.5" />
                      </IconButton>
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </EntityCard>

        <ModalDialog open={createOpen} onClose={() => setCreateOpen(false)} maxWidthClass="max-w-[440px]">
          <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
            <span className="text-[15px] font-semibold text-[var(--mio-text)]">新建自定义主题</span>
            <IconButton label="关闭" size="sm" onClick={() => setCreateOpen(false)}>
              <AppIcons.Close className="h-4 w-4" />
            </IconButton>
          </div>
          <div className="flex flex-col gap-4 p-5">
            <FieldLabel label="主题名称">
              <input
                value={customName}
                onChange={(e) => setCustomName(e.target.value)}
                placeholder="如：海盐蓝 / 绯樱（可选）"
                className={FIELD_CLS}
              />
            </FieldLabel>

            <div className="flex flex-col gap-2">
              <span className="text-[12px] text-[var(--mio-text-muted)]">种子颜色（Google M3 HCT）</span>
              <div className="flex items-center gap-3">
                <input
                  type="color"
                  aria-label="选择主题种子色"
                  value={/^#[0-9a-fA-F]{6}$/.test(seedHex) ? seedHex : "#4F6DF5"}
                  onChange={(e) => setSeedHex(e.target.value.toUpperCase())}
                  className="h-10 w-12 cursor-pointer rounded-[10px] border border-[var(--mio-border)] bg-transparent p-0.5"
                />
                <input
                  value={seedHex}
                  onChange={(e) => setSeedHex(e.target.value)}
                  className={`${FIELD_CLS} w-[120px] font-mono uppercase`}
                />
                <div className="flex items-center gap-1.5">
                  {swatches.map((hex, i) => (
                    <span
                      key={i}
                      style={{ backgroundColor: hex }}
                      className="h-5 w-5 rounded-full border border-black/10"
                    />
                  ))}
                </div>
              </div>
            </div>

            <div className="flex flex-col gap-2">
              <span className="text-[12px] text-[var(--mio-text-muted)]">色彩方案</span>
              <div className="flex flex-wrap gap-1.5">
                {M3_VARIANT_OPTIONS.map((opt) => {
                  const active = variant === opt.value;
                  return (
                    <button
                      key={opt.value}
                      type="button"
                      onClick={() => setVariant(opt.value)}
                      className={`mio-tactile cursor-pointer rounded-full border px-3 py-1 text-[12px] ${
                        active
                          ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                          : "border-[var(--mio-border)] text-[var(--mio-text-muted)]"
                      }`}
                    >
                      {opt.label}
                    </button>
                  );
                })}
              </div>
            </div>

            <div className="flex justify-end gap-2 pt-1">
              <button type="button" onClick={() => setCreateOpen(false)} className={GHOST_BTN_CLS}>
                取消
              </button>
              <button
                type="button"
                disabled={!/^#[0-9a-fA-F]{6}$/.test(seedHex)}
                onClick={() => {
                  theme.saveCustomTheme(customName, seedHex, variant);
                  setCreateOpen(false);
                }}
                className={PRIMARY_BTN_CLS}
              >
                创建并应用
              </button>
            </div>
          </div>
        </ModalDialog>
      </div>
    );
  }

  if (subPage === "surface") {
    return (
      <EntityCard className="flex flex-col gap-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <span className="text-[13.5px] font-medium text-[var(--mio-text)]">色彩模式</span>
          <SegmentedPill
            value={theme.colorMode}
            options={COLOR_MODE_OPTIONS}
            onChange={theme.setColorMode}
            size="md"
          />
        </div>
        <div className="h-px bg-[var(--mio-border)]/70" />
        <div className="flex flex-wrap items-center justify-between gap-3">
          <span className="text-[13.5px] font-medium text-[var(--mio-text)]">界面材质</span>
          <SegmentedPill
            value={theme.surfaceStyle}
            options={MATERIAL_OPTIONS}
            onChange={theme.setSurfaceStyle}
            size="md"
          />
        </div>
      </EntityCard>
    );
  }

  if (subPage === "background") {
    return (
      <EntityCard className="flex flex-col gap-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">背景类型</span>
          <SegmentedPill
            value={prefs.bgMode}
            options={BG_MODE_OPTIONS}
            onChange={(v) => prefs.update("bgMode", v)}
            size="sm"
          />
        </div>

        {prefs.bgMode === "solid" && (
          <div className="flex items-center gap-3">
            <input
              type="color"
              aria-label="聊天纯色背景"
              value={prefs.bgSolidColor}
              onChange={(e) => prefs.update("bgSolidColor", e.target.value)}
              className="h-9 w-11 cursor-pointer rounded-[10px] border border-[var(--mio-border)] bg-transparent p-0.5"
            />
            <input
              value={prefs.bgSolidColor}
              onChange={(e) => prefs.update("bgSolidColor", e.target.value)}
              className={`${FIELD_CLS} w-[120px] font-mono uppercase`}
            />
          </div>
        )}

        {prefs.bgMode === "gradient" && (
          <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
            {GRADIENT_PRESETS.map((g) => {
              const active = prefs.bgGradientId === g.id;
              const isDark = document.documentElement.dataset.mode === "dark";
              return (
                <button
                  key={g.id}
                  type="button"
                  onClick={() => prefs.update("bgGradientId", g.id)}
                  className={`mio-tactile flex cursor-pointer flex-col gap-2 rounded-[13px] border p-2.5 text-left ${
                    active ? "border-[var(--mio-accent)]" : "border-[var(--mio-border)]"
                  }`}
                >
                  <div
                    style={{ background: isDark ? g.darkCss : g.lightCss }}
                    className="h-12 w-full rounded-[9px] border border-black/5"
                  />
                  <span className="text-[12.5px] font-medium text-[var(--mio-text)]">{g.label}</span>
                </button>
              );
            })}
          </div>
        )}

        {prefs.bgMode === "image" && (() => {
          const activePreview = resolveEffectiveBgImage(prefs);
          return (
            <div className="flex flex-col gap-3.5">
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
                <button
                  type="button"
                  onClick={() => bgFileInputRef.current?.click()}
                  className={`${PRIMARY_BTN_CLS} inline-flex items-center gap-1.5`}
                >
                  <AppIcons.Image className="h-3.5 w-3.5" />
                  <span>选择本地图片</span>
                </button>
                {(prefs.bgLocalObjectUrl || prefs.bgImageUrl.trim()) && (
                  <button
                    type="button"
                    onClick={() => {
                      setBgError(null);
                      void prefs.clearLocalWallpaper();
                      prefs.update("bgImageUrl", "");
                    }}
                    className={GHOST_BTN_CLS}
                  >
                    清除图片
                  </button>
                )}
                {prefs.bgImageSource === "local" && prefs.bgLocalName && (
                  <span className="truncate text-[12px] text-[var(--mio-text-muted)]">
                    已选：{prefs.bgLocalName}
                  </span>
                )}
              </div>

              {bgError && (
                <div className="rounded-[10px] border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)] px-3 py-1.5 text-[12px] text-[var(--mio-danger)]">
                  {bgError}
                </div>
              )}

              {activePreview && (
                <div className="relative h-28 w-full overflow-hidden rounded-[13px] border border-[var(--mio-border)] bg-[var(--mio-bg)]">
                  <img
                    src={activePreview}
                    alt="当前背景预览"
                    style={{ opacity: prefs.bgOpacity }}
                    className="h-full w-full object-cover"
                  />
                  <span className="mio-pill-surface absolute bottom-2 right-2 rounded-full px-2.5 py-0.5 text-[11px] text-[var(--mio-text)]">
                    {prefs.bgImageSource === "local" && prefs.bgLocalObjectUrl ? "本地壁纸" : "网络图片"}
                  </span>
                </div>
              )}

              <input
                value={prefs.bgImageUrl}
                onChange={(e) => {
                  const val = e.target.value;
                  prefs.update("bgImageUrl", val);
                  if (val.trim()) prefs.update("bgImageSource", "url");
                }}
                placeholder="或填入图片链接（https://...）"
                className={FIELD_CLS}
              />

              <div className="flex items-center justify-between gap-3 text-[12.5px]">
                <span className="text-[var(--mio-text-muted)]">
                  背景不透明度：{Math.round(prefs.bgOpacity * 100)}%
                </span>
                <input
                  type="range"
                  min={0.1}
                  max={1}
                  step={0.02}
                  value={prefs.bgOpacity}
                  onChange={(e) => prefs.update("bgOpacity", Number(e.target.value))}
                  className="w-44 accent-[var(--mio-accent)]"
                />
              </div>
            </div>
          );
        })()}
      </EntityCard>
    );
  }

  return (
    <EntityCard className="flex flex-col gap-4">
      <div className="flex items-center justify-between">
        <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">字体设置</span>
        <button
          type="button"
          onClick={() => {
            prefs.update("fontFamilyId", "system");
            prefs.update("fontSize", 14.5);
            prefs.update("fontWeight", 400);
          }}
          className={GHOST_BTN_CLS}
        >
          恢复默认
        </button>
      </div>

      <div className="flex flex-col gap-2">
        <span className="text-[12px] text-[var(--mio-text-muted)]">字体家族</span>
        <div className="flex flex-wrap gap-2">
          {FONT_FAMILY_PRESETS.map((f) => {
            const active = prefs.fontFamilyId === f.id;
            return (
              <button
                key={f.id}
                type="button"
                style={{ fontFamily: f.css }}
                onClick={() => prefs.update("fontFamilyId", f.id)}
                className={`mio-tactile cursor-pointer rounded-[11px] border px-3 py-1.5 text-[12.5px] ${
                  active
                    ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/60 font-medium text-[var(--mio-accent-soft-fg)]"
                    : "border-[var(--mio-border)] bg-[var(--mio-surface-container)]/40 text-[var(--mio-text)]"
                }`}
              >
                {f.label}
              </button>
            );
          })}
        </div>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-3">
        <span className="text-[13px] text-[var(--mio-text)]">
          字号大小：<span className="font-mono">{prefs.fontSize}px</span>
        </span>
        <input
          type="range"
          min={12}
          max={22}
          step={0.5}
          value={prefs.fontSize}
          onChange={(e) => prefs.update("fontSize", Number(e.target.value))}
          className="w-52 accent-[var(--mio-accent)]"
        />
      </div>

      <div className="flex flex-col gap-2">
        <span className="text-[12px] text-[var(--mio-text-muted)]">字体粗细</span>
        <div className="flex flex-wrap gap-2">
          {FONT_WEIGHT_OPTIONS.map((w) => {
            const active = prefs.fontWeight === w.value;
            return (
              <button
                key={w.value}
                type="button"
                onClick={() => prefs.update("fontWeight", w.value)}
                className={`mio-tactile cursor-pointer rounded-[11px] border px-3 py-1.5 text-[12px] ${
                  active
                    ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/60 font-medium text-[var(--mio-accent-soft-fg)]"
                    : "border-[var(--mio-border)] bg-[var(--mio-surface-container)]/40 text-[var(--mio-text)]"
                }`}
              >
                {w.label}
              </button>
            );
          })}
        </div>
      </div>

      <div
        style={{
          fontFamily: "var(--mio-chat-font-family)",
          fontSize: "var(--mio-chat-font-size)",
          fontWeight: "var(--mio-chat-font-weight)" as never,
        }}
        className="rounded-[12px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/40 px-4 py-3 text-[var(--mio-text)]"
      >
        Mio 桌面端排版预览 · The quick brown fox jumps over 0123456789.
      </div>
    </EntityCard>
  );
}
