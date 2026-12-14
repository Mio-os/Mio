import { useMemo, useState } from "react";
import { useShallow } from "zustand/react/shallow";
import {
  AppIcons,
  buildM3SwatchDeck,
  buildPresetSwatchDeck,
  Button,
  CardGroup,
  ConfirmDialog,
  DEFAULT_CUSTOM_SEED_HEX,
  DetailPanelHeader,
  EmptyState,
  FieldLabel,
  M3_VARIANT_OPTIONS,
  TextInput,
  THEME_PRESETS,
  type M3SchemeVariant,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";
import { ThemeSwatchCard } from "./ThemeSwatchCard";

const PRESET_DECKS = Object.values(THEME_PRESETS).map((preset) => ({
  preset,
  deck: buildPresetSwatchDeck(preset),
}));

interface PreferenceThemeCreatePanelProps {
  onDone: () => void;
}

/** 原位零模态「新建自定义主题」子视图（基于 Google Material 3 HCT 种子色 + 7 层色卡实时预览）。 */
export function PreferenceThemeCreatePanel({ onDone }: PreferenceThemeCreatePanelProps) {
  const theme = useThemeStore(
    useShallow((s) => ({
      customSeedHex: s.customSeedHex,
      m3Variant: s.m3Variant,
      saveCustomTheme: s.saveCustomTheme,
    })),
  );
  const [seedHex, setSeedHex] = useState(theme.customSeedHex ?? DEFAULT_CUSTOM_SEED_HEX);
  const [variant, setVariant] = useState<M3SchemeVariant>(theme.m3Variant);
  const [customName, setCustomName] = useState("");

  const validHex = /^#[0-9a-fA-F]{6}$/.test(seedHex);
  const previewDeck = useMemo(
    () => buildM3SwatchDeck(validHex ? seedHex : DEFAULT_CUSTOM_SEED_HEX, variant, customName),
    [seedHex, validHex, variant, customName],
  );

  return (
    <CardGroup bodyClassName="flex flex-col gap-4">
      <DetailPanelHeader
        title="新建自定义主题"
        subtitle="基于 Google Material 3 HCT 种子色实时生成整套明暗色板"
        onBack={onDone}
        backLabel="返回外观"
      />

      <div className="grid grid-cols-1 items-start gap-5 sm:grid-cols-[minmax(0,1fr)_minmax(240px,0.92fr)]">
        <div className="flex flex-col gap-4">
          <FieldLabel label="主题名称">
            <TextInput
              autoFocus
              value={customName}
              onChange={(e) => setCustomName(e.target.value)}
              placeholder="如：Holst / 海盐蓝（可选）"
            />
          </FieldLabel>

          <div className="flex flex-col gap-2">
            <span className="text-[12px] text-[var(--mio-text-muted)]">
              种子颜色（Google M3 HCT）
            </span>
            <div className="flex flex-wrap items-center gap-3">
              <input
                type="color"
                aria-label="选择主题种子色"
                value={validHex ? seedHex : DEFAULT_CUSTOM_SEED_HEX}
                onChange={(e) => setSeedHex(e.target.value.toUpperCase())}
                className="h-10 w-12 cursor-pointer rounded-[var(--mio-radius-sm)] border border-[var(--mio-border)] bg-transparent p-0.5"
              />
              <TextInput
                value={seedHex}
                onChange={(e) => setSeedHex(e.target.value)}
                mono
                className="w-[132px] uppercase"
              />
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
        </div>

        <ThemeSwatchCard deck={previewDeck} active />
      </div>

      <div className="flex justify-end gap-2 border-t border-[var(--mio-hairline)] pt-3">
        <Button onClick={onDone} variant="secondary">
          取消
        </Button>
        <Button
          disabled={!validHex}
          onClick={() => {
            theme.saveCustomTheme(customName, seedHex, variant);
            onDone();
          }}
          variant="primary"
        >
          创建并应用
        </Button>
      </div>
    </CardGroup>
  );
}

interface PreferenceThemeCardProps {
  onCreateTheme: () => void;
}

/** 外观设置第 3 层：内置 4 套 7 层实体层叠色卡（50/50 双列）+ 已保存自定义 M3 主题。 */
export function PreferenceThemeCard({ onCreateTheme }: PreferenceThemeCardProps) {
  const theme = useThemeStore(
    useShallow((s) => ({
      presetId: s.presetId,
      customSeedHex: s.customSeedHex,
      m3Variant: s.m3Variant,
      savedCustomThemes: s.savedCustomThemes,
      setPresetId: s.setPresetId,
      setCustomTheme: s.setCustomTheme,
      deleteCustomTheme: s.deleteCustomTheme,
    })),
  );
  const [deleteThemeTarget, setDeleteThemeTarget] = useState<{ id: string; name: string } | null>(
    null,
  );

  return (
    <>
      <CardGroup title="主题配色" bodyClassName="flex flex-col gap-4">
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          {PRESET_DECKS.map(({ preset, deck }) => {
            const active = !theme.customSeedHex && preset.id === theme.presetId;
            return (
              <ThemeSwatchCard
                key={preset.id}
                deck={deck}
                active={active}
                onSelect={() => theme.setPresetId(preset.id)}
              />
            );
          })}
        </div>

        <div className="flex flex-col gap-3 border-t border-[var(--mio-hairline)] pt-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="text-[12px] font-medium text-[var(--mio-text-muted)]">
              自定义主题（{theme.savedCustomThemes.length}）
            </span>
            <Button
              variant="secondary"
              size="xs"
              aria-label="新建自定义主题"
              title="新建自定义主题"
              onClick={onCreateTheme}
            >
              <AppIcons.Add className="h-3 w-3" />
              <span>新建主题</span>
            </Button>
          </div>
          {theme.savedCustomThemes.length === 0 ? (
            <EmptyState className="py-5" />
          ) : (
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
              {theme.savedCustomThemes.map((item) => {
                const active =
                  theme.customSeedHex?.toUpperCase() === item.seedHex.toUpperCase() &&
                  theme.m3Variant === item.variant;
                const deck = buildM3SwatchDeck(item.seedHex, item.variant, item.name);
                return (
                  <ThemeSwatchCard
                    key={item.id}
                    deck={deck}
                    active={active}
                    onSelect={() => theme.setCustomTheme(item.seedHex, item.variant)}
                    onDelete={() => setDeleteThemeTarget({ id: item.id, name: item.name })}
                  />
                );
              })}
            </div>
          )}
        </div>
      </CardGroup>

      <ConfirmDialog
        open={deleteThemeTarget !== null}
        title="删除自定义主题？"
        description={
          deleteThemeTarget ? `确定删除自定义主题「${deleteThemeTarget.name}」？` : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteThemeTarget(null)}
        onConfirm={() => {
          if (!deleteThemeTarget) return;
          theme.deleteCustomTheme(deleteThemeTarget.id);
          setDeleteThemeTarget(null);
        }}
      />
    </>
  );
}
