import { useState } from "react";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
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
  usePreferencesStore,
  type ChatBgMode,
} from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { FIELD_CLS, GHOST_BTN_CLS, PRIMARY_BTN_CLS } from "./SocketGuard";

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
 * 设置分区：外观与字体（4 套 Mio 预设 + Google M3 自定义取色器 + 聊天背景 + 字体排版）。
 */
export function AppearanceSection() {
  const theme = useThemeStore();
  const prefs = usePreferencesStore();

  const [seedInput, setSeedInput] = useState(theme.customSeedHex ?? "#4F6DF5");
  const [customName, setCustomName] = useState("");
  const previewSwatches = previewM3Swatches(seedInput, theme.m3Variant);

  function applySeed(hex: string, variant?: M3SchemeVariant) {
    setSeedInput(hex);
    if (/^#[0-9a-fA-F]{6}$/.test(hex)) {
      theme.setCustomTheme(hex, variant ?? theme.m3Variant);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      {/* 1. Mio 预设与自定义 Material 3 主题 */}
      <EntityCard className="flex flex-col gap-4">
        <div className="flex items-center justify-between">
          <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">主题配色</span>
          {theme.customSeedHex && (
            <span className="rounded-full bg-[var(--mio-accent-soft)] px-2.5 py-0.5 text-[11px] font-medium text-[var(--mio-accent-soft-fg)]">
              M3 自定义 · {theme.customSeedHex.toUpperCase()}
            </span>
          )}
        </div>

        <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-4">
          {PRESET_LIST.map((p) => {
            const active = !theme.customSeedHex && p.id === theme.presetId;
            return (
              <button
                key={p.id}
                type="button"
                onClick={() => theme.setPresetId(p.id)}
                className={`mio-tactile flex cursor-pointer flex-col gap-2 rounded-[13px] border px-3 py-2.5 text-left ${
                  active
                    ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/55"
                    : "border-[var(--mio-border)] bg-[var(--mio-surface-container)]/50"
                }`}
              >
                <div className="flex items-center gap-1">
                  {p.swatches.map((hex, i) => (
                    <span
                      key={i}
                      style={{ backgroundColor: hex }}
                      className="h-3.5 w-3.5 rounded-full border border-black/10"
                    />
                  ))}
                </div>
                <span className="text-[12.5px] font-medium text-[var(--mio-text)]">{p.label}</span>
              </button>
            );
          })}
        </div>

        <div className="h-px bg-[var(--mio-border)]/70" />

        {/* Google Material 3 HCT 自定义色彩选择器 */}
        <div className="flex flex-col gap-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="text-[13px] font-medium text-[var(--mio-text)]">
              Material 3 自定义主题
            </span>
            <div className="flex flex-wrap items-center gap-1">
              {M3_VARIANT_OPTIONS.map((opt) => {
                const active = theme.m3Variant === opt.value;
                return (
                  <button
                    key={opt.value}
                    type="button"
                    onClick={() => {
                      theme.setM3Variant(opt.value);
                      if (theme.customSeedHex) theme.setCustomTheme(theme.customSeedHex, opt.value);
                    }}
                    className={`mio-tactile cursor-pointer rounded-full px-2.5 py-1 text-[11.5px] ${
                      active
                        ? "bg-[var(--mio-accent-soft)] font-medium text-[var(--mio-accent-soft-fg)]"
                        : "text-[var(--mio-text-muted)]"
                    }`}
                  >
                    {opt.label}
                  </button>
                );
              })}
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2.5">
            <input
              type="color"
              aria-label="选择主题种子色"
              value={/^#[0-9a-fA-F]{6}$/.test(seedInput) ? seedInput : "#4F6DF5"}
              onChange={(e) => applySeed(e.target.value)}
              className="h-9 w-11 cursor-pointer rounded-[10px] border border-[var(--mio-border)] bg-transparent p-0.5"
            />
            <input
              value={seedInput}
              onChange={(e) => applySeed(e.target.value)}
              placeholder="#4F6DF5"
              className={`${FIELD_CLS} w-[108px] font-mono uppercase`}
            />
            <div className="flex items-center gap-1 px-1">
              {previewSwatches.map((hex, i) => (
                <span
                  key={i}
                  style={{ backgroundColor: hex }}
                  className="h-4 w-4 rounded-full border border-black/10"
                />
              ))}
            </div>
            <input
              value={customName}
              onChange={(e) => setCustomName(e.target.value)}
              placeholder="主题名称（可选）"
              className={`${FIELD_CLS} min-w-[130px] flex-1`}
            />
            <button
              type="button"
              onClick={() => {
                if (/^#[0-9a-fA-F]{6}$/.test(seedInput)) {
                  theme.saveCustomTheme(customName, seedInput, theme.m3Variant);
                  setCustomName("");
                }
              }}
              className={PRIMARY_BTN_CLS}
            >
              保存并应用
            </button>
          </div>

          {theme.savedCustomThemes.length > 0 && (
            <div className="flex flex-wrap gap-2 pt-0.5">
              {theme.savedCustomThemes.map((item) => {
                const active =
                  theme.customSeedHex?.toUpperCase() === item.seedHex.toUpperCase() &&
                  theme.m3Variant === item.variant;
                const sw = previewM3Swatches(item.seedHex, item.variant);
                return (
                  <div
                    key={item.id}
                    className={`flex items-center gap-2 rounded-full border px-3 py-1 text-[12px] ${
                      active
                        ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/50 text-[var(--mio-accent-soft-fg)]"
                        : "border-[var(--mio-border)] bg-[var(--mio-surface-container)]/50 text-[var(--mio-text)]"
                    }`}
                  >
                    <button
                      type="button"
                      onClick={() => applySeed(item.seedHex, item.variant)}
                      className="flex cursor-pointer items-center gap-1.5"
                    >
                      <span
                        style={{ backgroundColor: sw[0] }}
                        className="h-3 w-3 rounded-full border border-black/10"
                      />
                      <span>{item.name}</span>
                    </button>
                    <IconButton
                      label="删除自定义主题"
                      size="sm"
                      danger
                      onClick={() => theme.deleteCustomTheme(item.id)}
                      className="h-5 w-5"
                    >
                      <AppIcons.Close className="h-3 w-3" />
                    </IconButton>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </EntityCard>

      {/* 2. 色彩模式与界面材质 */}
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

      {/* 3. 聊天背景 */}
      <EntityCard className="flex flex-col gap-3.5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">聊天背景</span>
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
          <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-4">
            {GRADIENT_PRESETS.map((g) => {
              const active = prefs.bgGradientId === g.id;
              const isDark = document.documentElement.dataset.mode === "dark";
              return (
                <button
                  key={g.id}
                  type="button"
                  onClick={() => prefs.update("bgGradientId", g.id)}
                  className={`mio-tactile flex cursor-pointer flex-col gap-2 rounded-[12px] border p-2 text-left ${
                    active ? "border-[var(--mio-accent)]" : "border-[var(--mio-border)]"
                  }`}
                >
                  <div
                    style={{ background: isDark ? g.darkCss : g.lightCss }}
                    className="h-10 w-full rounded-[8px] border border-black/5"
                  />
                  <span className="text-[12px] font-medium text-[var(--mio-text)]">{g.label}</span>
                </button>
              );
            })}
          </div>
        )}

        {prefs.bgMode === "image" && (
          <div className="flex flex-col gap-3">
            <input
              value={prefs.bgImageUrl}
              onChange={(e) => prefs.update("bgImageUrl", e.target.value)}
              placeholder="输入背景图片 URL（https://... 或 data:image/...）"
              className={FIELD_CLS}
            />
            <div className="flex items-center justify-between gap-3 text-[12.5px]">
              <span className="text-[var(--mio-text-muted)]">
                背景不透明度：{Math.round(prefs.bgOpacity * 100)}%
              </span>
              <input
                type="range"
                min={0.08}
                max={0.85}
                step={0.02}
                value={prefs.bgOpacity}
                onChange={(e) => prefs.update("bgOpacity", Number(e.target.value))}
                className="w-44 accent-[var(--mio-accent)]"
              />
            </div>
          </div>
        )}
      </EntityCard>

      {/* 4. 字体设置 */}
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
                  className={`mio-tactile cursor-pointer rounded-[10px] border px-3 py-1.5 text-[12.5px] ${
                    active
                      ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/60 font-medium text-[var(--mio-accent-soft-fg)]"
                      : "border-[var(--mio-border)] bg-[var(--mio-surface-container)]/45 text-[var(--mio-text)]"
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
                  className={`mio-tactile cursor-pointer rounded-[10px] border px-3 py-1.5 text-[12px] ${
                    active
                      ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/60 font-medium text-[var(--mio-accent-soft-fg)]"
                      : "border-[var(--mio-border)] bg-[var(--mio-surface-container)]/45 text-[var(--mio-text)]"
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
          className="rounded-[12px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/45 px-4 py-3 text-[var(--mio-text)]"
        >
          Mio 桌面端排版预览 · The quick brown fox jumps over 0123456789.
        </div>
      </EntityCard>
    </div>
  );
}
