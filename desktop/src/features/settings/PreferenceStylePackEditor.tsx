import { useMemo, useState, type CSSProperties } from "react";
import {
  buildUiStylePreviewCssVars,
  buildUiStyleSwatchDeck,
  Button,
  CardGroup,
  DEFAULT_CUSTOM_SEED_HEX,
  DetailPanelHeader,
  FieldLabel,
  INK_PACK_LIST,
  M3_VARIANT_OPTIONS,
  normalizeUiStylePack,
  SegmentedPill,
  Slider,
  STYLE_KIT_LIST,
  Surface,
  SURFACE_BASE_KIND_OPTIONS,
  TextInput,
  THEME_PRESET_LIST,
  type M3SchemeVariant,
  type SegmentedOption,
  type SurfaceBaseKind,
  type ThemePresetId,
  type UiStylePack,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";
import { ThemeSwatchCard } from "./ThemeSwatchCard";

type ColorSourceKind = "preset" | "m3";

const COLOR_SOURCE_OPTIONS: readonly SegmentedOption<ColorSourceKind>[] = [
  { value: "preset", label: "内置色板" },
  { value: "m3", label: "M3 种子色" },
];

const BASE_KIND_OPTIONS: readonly SegmentedOption<SurfaceBaseKind>[] = SURFACE_BASE_KIND_OPTIONS;

interface PreferenceStylePackEditorProps {
  initialPack: UiStylePack;
  isEditing: boolean;
  onCancel: () => void;
  onSave: (pack: UiStylePack) => void;
}

/**
 * 原位零模态统一「风格工坊」（新建 / 编辑 `UiStylePack`）：
 * 将配色、表面材质、文字墨水与界面形态收口到同一工坊内，提供实时双预览（真实引擎合成气泡 + 7 层实体色卡）。
 */
export function PreferenceStylePackEditor({
  initialPack,
  isEditing,
  onCancel,
  onSave,
}: PreferenceStylePackEditorProps) {
  const isDark = useThemeStore((s) => s.resolvedMode === "dark");

  const [draft, setDraft] = useState<UiStylePack>(() =>
    normalizeUiStylePack({ ...initialPack, builtIn: false }),
  );
  const [seedInput, setSeedInput] = useState<string>(() =>
    initialPack.color.kind === "m3" ? initialPack.color.seedHex : DEFAULT_CUSTOM_SEED_HEX,
  );
  const [m3Variant, setM3Variant] = useState<M3SchemeVariant>(() =>
    initialPack.color.kind === "m3" ? initialPack.color.variant : "tonal_spot",
  );
  const [presetId, setPresetId] = useState<ThemePresetId>(() =>
    initialPack.color.kind === "preset" ? initialPack.color.presetId : "claude",
  );

  const validSeedHex = /^#[0-9a-fA-F]{6}$/.test(seedInput);
  const colorKind: ColorSourceKind = draft.color.kind;

  const effectiveDraft = useMemo<UiStylePack>(() => {
    const color =
      colorKind === "m3"
        ? {
            kind: "m3" as const,
            seedHex: validSeedHex ? seedInput.toUpperCase() : DEFAULT_CUSTOM_SEED_HEX,
            variant: m3Variant,
          }
        : { kind: "preset" as const, presetId };
    return normalizeUiStylePack({
      ...draft,
      name: draft.name.trim() || (colorKind === "m3" ? seedInput.toUpperCase() : "自定义风格"),
      label: undefined,
      color,
      builtIn: false,
    });
  }, [draft, colorKind, validSeedHex, seedInput, m3Variant, presetId]);

  const previewStyle = useMemo(
    () => buildUiStylePreviewCssVars(effectiveDraft, isDark) as CSSProperties,
    [effectiveDraft, isDark],
  );
  const previewDeck = useMemo(() => buildUiStyleSwatchDeck(effectiveDraft), [effectiveDraft]);
  const hasGradientInk = effectiveDraft.inkPackId !== "standard";

  const headingInkStyle: CSSProperties = hasGradientInk
    ? {
        backgroundImage: "var(--mio-preview-heading-bg)",
        WebkitBackgroundClip: "text",
        backgroundClip: "text",
        WebkitTextFillColor: "transparent",
      }
    : { color: "var(--mio-preview-heading-color)" };

  function handleColorSourceChange(nextKind: ColorSourceKind) {
    if (nextKind === "m3") {
      const hex = validSeedHex ? seedInput.toUpperCase() : DEFAULT_CUSTOM_SEED_HEX;
      setDraft((prev) => ({ ...prev, color: { kind: "m3", seedHex: hex, variant: m3Variant } }));
    } else {
      setDraft((prev) => ({ ...prev, color: { kind: "preset", presetId } }));
    }
  }

  function handleBaseKindChange(nextKind: SurfaceBaseKind) {
    setDraft((prev) => ({
      ...prev,
      surface: {
        ...prev.surface,
        baseKind: nextKind,
        blurPx: nextKind === "glass" ? (prev.surface.blurPx > 0 ? prev.surface.blurPx : 20) : 0,
        grainOpacity:
          nextKind === "grain"
            ? prev.surface.grainOpacity > 0
              ? prev.surface.grainOpacity
              : 0.032
            : 0,
        opacity:
          nextKind === "solid"
            ? Math.max(prev.surface.opacity, 0.92)
            : nextKind === "grain"
              ? Math.max(prev.surface.opacity, 0.88)
              : Math.min(prev.surface.opacity, 0.85),
      },
    }));
  }

  return (
    <CardGroup bodyClassName="flex flex-col gap-5">
      <DetailPanelHeader
        title={isEditing ? "编辑 UI 风格" : "新建 UI 风格"}
        subtitle="一站调校色彩、表面材质、文字墨水与界面形态，保存为可一键切换的整套风格包"
        onBack={onCancel}
        backLabel="返回外观"
      />

      {/* 实时双预览：左为真实合成画布/气泡/墨水效果，右为 7 层实体层叠色卡 */}
      <div className="grid grid-cols-1 items-stretch gap-4 lg:grid-cols-[minmax(0,1.25fr)_minmax(210px,0.75fr)]">
        <div
          style={previewStyle}
          data-testid="style-pack-live-preview"
          className="mio-bg-canvas relative flex flex-col justify-between gap-3 overflow-hidden rounded-[var(--mio-radius-lg)] border border-[var(--mio-border)] p-4"
        >
          <div className="relative z-10 flex items-baseline justify-between gap-2">
            <span style={headingInkStyle} className="text-[14px] font-semibold">
              {effectiveDraft.name}
            </span>
            <span className="font-mono text-[11px] text-[var(--mio-text-muted)]">
              {Math.round(effectiveDraft.surface.opacity * 100)}% · {effectiveDraft.surface.blurPx}px
            </span>
          </div>

          <div className="relative z-10 flex flex-col gap-2.5">
            <div className="flex justify-end">
              <Surface
                slot="userBubble"
                radius="md"
                className="max-w-[78%] px-3.5 py-2 text-[12.5px] text-[var(--mio-user-bubble-fg)]"
              >
                这套风格在明暗模式下层次如何？
              </Surface>
            </div>
            <Surface
              slot="assistantBubble"
              radius="md"
              className="flex max-w-[90%] flex-col gap-2 px-3.5 py-2.5 text-[12.5px] text-[var(--mio-text)]"
            >
              <span>色彩、表面材质与文字墨水同步生效，内嵌代码槽始终零模糊保持清晰：</span>
              <Surface
                slot="codeBlock"
                radius="sm"
                className="px-2.5 py-1.5 font-mono text-[11.5px] text-[var(--mio-text-muted)]"
              >
                {effectiveDraft.surface.baseKind} · opacity{" "}
                {Math.round(effectiveDraft.surface.opacity * 100)}% · border{" "}
                {Math.round(effectiveDraft.surface.borderOpacity * 100)}%
              </Surface>
            </Surface>
          </div>
        </div>

        <ThemeSwatchCard deck={previewDeck} active />
      </div>

      {/* 1. 风格名称 */}
      <FieldLabel label="风格名称">
        <TextInput
          autoFocus
          value={draft.name}
          onChange={(e) => setDraft((prev) => ({ ...prev, name: e.target.value }))}
          placeholder="如：海盐琉璃 / 宣纸青岚"
        />
      </FieldLabel>

      {/* 2. 主题色彩 */}
      <div className="flex flex-col gap-3 border-t border-[var(--mio-hairline)] pt-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <span className="text-[13px] font-medium text-[var(--mio-text)]">主题配色</span>
          <SegmentedPill
            value={colorKind}
            options={COLOR_SOURCE_OPTIONS}
            onChange={handleColorSourceChange}
            size="sm"
          />
        </div>

        {colorKind === "preset" ? (
          <div className="flex flex-wrap gap-2">
            {THEME_PRESET_LIST.map((p) => {
              const active = presetId === p.id;
              return (
                <button
                  key={p.id}
                  type="button"
                  onClick={() => {
                    setPresetId(p.id);
                    setDraft((prev) => ({ ...prev, color: { kind: "preset", presetId: p.id } }));
                  }}
                  className={`mio-tactile inline-flex cursor-pointer items-center gap-2 rounded-full border px-3 py-1.5 text-[12.5px] ${
                    active
                      ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                      : "border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] text-[var(--mio-text)]"
                  }`}
                >
                  <span className="flex items-center gap-1">
                    {p.swatches.slice(0, 3).map((hex, i) => (
                      <span
                        key={i}
                        style={{ backgroundColor: hex }}
                        className="h-3 w-3 rounded-full border border-[var(--mio-swatch-ring)]"
                      />
                    ))}
                  </span>
                  <span>{p.label}</span>
                </button>
              );
            })}
          </div>
        ) : (
          <div className="flex flex-col gap-3">
            <div className="flex flex-wrap items-center gap-3">
              <input
                type="color"
                aria-label="选择主题种子色"
                value={validSeedHex ? seedInput : DEFAULT_CUSTOM_SEED_HEX}
                onChange={(e) => {
                  const hex = e.target.value.toUpperCase();
                  setSeedInput(hex);
                  setDraft((prev) => ({
                    ...prev,
                    color: { kind: "m3", seedHex: hex, variant: m3Variant },
                  }));
                }}
                className="h-10 w-12 cursor-pointer rounded-[var(--mio-radius-sm)] border border-[var(--mio-border)] bg-transparent p-0.5"
              />
              <TextInput
                value={seedInput}
                onChange={(e) => {
                  const nextVal = e.target.value;
                  setSeedInput(nextVal);
                  if (/^#[0-9a-fA-F]{6}$/.test(nextVal)) {
                    setDraft((prev) => ({
                      ...prev,
                      color: { kind: "m3", seedHex: nextVal.toUpperCase(), variant: m3Variant },
                    }));
                  }
                }}
                mono
                className="w-[132px] uppercase"
              />
            </div>

            <div className="flex flex-wrap gap-1.5">
              {M3_VARIANT_OPTIONS.map((opt) => {
                const active = m3Variant === opt.value;
                return (
                  <button
                    key={opt.value}
                    type="button"
                    onClick={() => {
                      setM3Variant(opt.value);
                      const hex = validSeedHex ? seedInput.toUpperCase() : DEFAULT_CUSTOM_SEED_HEX;
                      setDraft((prev) => ({
                        ...prev,
                        color: { kind: "m3", seedHex: hex, variant: opt.value },
                      }));
                    }}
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
        )}
      </div>

      {/* 3. 表面材质 */}
      <div className="flex flex-col gap-3 border-t border-[var(--mio-hairline)] pt-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <span className="text-[13px] font-medium text-[var(--mio-text)]">表面材质</span>
          <SegmentedPill
            value={draft.surface.baseKind}
            options={BASE_KIND_OPTIONS}
            onChange={handleBaseKindChange}
            size="sm"
          />
        </div>

        <div className="flex items-center justify-between gap-3 text-[12.5px]">
          <span className="text-[var(--mio-text-muted)]">
            表面不透明度：{Math.round(draft.surface.opacity * 100)}%
          </span>
          <Slider
            label="表面不透明度"
            min={0.45}
            max={1}
            step={0.01}
            value={draft.surface.opacity}
            onChange={(val) =>
              setDraft((prev) => ({ ...prev, surface: { ...prev.surface, opacity: val } }))
            }
            className="w-48"
          />
        </div>

        {draft.surface.baseKind === "glass" && (
          <div className="flex items-center justify-between gap-3 text-[12.5px]">
            <span className="text-[var(--mio-text-muted)]">
              高斯模糊强度：{draft.surface.blurPx} px
            </span>
            <Slider
              label="高斯模糊强度"
              min={4}
              max={32}
              step={1}
              value={draft.surface.blurPx}
              onChange={(val) =>
                setDraft((prev) => ({
                  ...prev,
                  surface: { ...prev.surface, blurPx: Math.round(val) },
                }))
              }
              className="w-48"
            />
          </div>
        )}

        {draft.surface.baseKind === "grain" && (
          <div className="flex items-center justify-between gap-3 text-[12.5px]">
            <span className="text-[var(--mio-text-muted)]">
              纸纹颗粒强度：{(draft.surface.grainOpacity * 100).toFixed(1)}%
            </span>
            <Slider
              label="纸纹颗粒强度"
              min={0.01}
              max={0.08}
              step={0.002}
              value={draft.surface.grainOpacity}
              onChange={(val) =>
                setDraft((prev) => ({ ...prev, surface: { ...prev.surface, grainOpacity: val } }))
              }
              className="w-48"
            />
          </div>
        )}

        <div className="flex items-center justify-between gap-3 text-[12.5px]">
          <span className="text-[var(--mio-text-muted)]">
            发丝描边强度：{Math.round(draft.surface.borderOpacity * 100)}%
          </span>
          <Slider
            label="发丝描边强度"
            min={0}
            max={1}
            step={0.05}
            value={draft.surface.borderOpacity}
            onChange={(val) =>
              setDraft((prev) => ({ ...prev, surface: { ...prev.surface, borderOpacity: val } }))
            }
            className="w-48"
          />
        </div>
      </div>

      {/* 4. 文字墨水与界面形态 */}
      <div className="flex flex-col gap-3 border-t border-[var(--mio-hairline)] pt-4">
        <div className="flex flex-wrap items-center justify-between gap-2.5">
          <span className="text-[13px] font-medium text-[var(--mio-text)]">文字墨水</span>
          <div className="flex flex-wrap gap-1.5">
            {INK_PACK_LIST.map((ink) => {
              const active = draft.inkPackId === ink.id;
              return (
                <button
                  key={ink.id}
                  type="button"
                  onClick={() => setDraft((prev) => ({ ...prev, inkPackId: ink.id }))}
                  className={`mio-tactile inline-flex cursor-pointer items-center gap-1.5 rounded-full border px-3 py-1 text-[12px] ${
                    active
                      ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                      : "border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] text-[var(--mio-text-muted)]"
                  }`}
                >
                  <span
                    aria-hidden="true"
                    style={{ background: ink.previewCss }}
                    className="h-2 w-4 rounded-full"
                  />
                  <span>{ink.label}</span>
                </button>
              );
            })}
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-2.5">
          <span className="text-[13px] font-medium text-[var(--mio-text)]">界面形态</span>
          <div className="flex flex-wrap gap-1.5">
            {STYLE_KIT_LIST.map((kit) => {
              const active = draft.styleKitId === kit.id;
              return (
                <button
                  key={kit.id}
                  type="button"
                  onClick={() => setDraft((prev) => ({ ...prev, styleKitId: kit.id }))}
                  className={`mio-tactile cursor-pointer rounded-full border px-3 py-1 text-[12px] ${
                    active
                      ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                      : "border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] text-[var(--mio-text-muted)]"
                  }`}
                >
                  {kit.label}
                </button>
              );
            })}
          </div>
        </div>
      </div>

      <div className="flex justify-end gap-2 border-t border-[var(--mio-hairline)] pt-3">
        <Button onClick={onCancel} variant="secondary">
          取消
        </Button>
        <Button
          disabled={colorKind === "m3" && !validSeedHex}
          onClick={() => onSave(effectiveDraft)}
          variant="primary"
        >
          保存并应用
        </Button>
      </div>
    </CardGroup>
  );
}
