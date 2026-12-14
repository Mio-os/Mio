import { useState } from "react";
import { useShallow } from "zustand/react/shallow";
import {
  AppIcons,
  Button,
  CardGroup,
  ConfirmDialog,
  DEFAULT_CUSTOM_SEED_HEX,
  DetailPanelHeader,
  EmptyState,
  FieldLabel,
  IconButton,
  ListRow,
  M3_VARIANT_OPTIONS,
  previewM3Swatches,
  TextInput,
  THEME_PRESETS,
  type M3SchemeVariant,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";

const PRESET_LIST = Object.values(THEME_PRESETS);

interface PreferenceThemeCreatePanelProps {
  onDone: () => void;
}

/** 原位零模态「新建自定义主题」子视图（基于 Google Material 3 HCT 种子色）。 */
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

  const swatches = previewM3Swatches(seedHex, variant);
  const validHex = /^#[0-9a-fA-F]{6}$/.test(seedHex);

  return (
    <CardGroup bodyClassName="flex flex-col gap-4">
      <DetailPanelHeader
        title="新建自定义主题"
        subtitle="基于 Google Material 3 HCT 种子色实时生成整套明暗色板"
        onBack={onDone}
        backLabel="返回外观"
      />

      <FieldLabel label="主题名称">
        <TextInput
          autoFocus
          value={customName}
          onChange={(e) => setCustomName(e.target.value)}
          placeholder="如：海盐蓝 / 绯樱（可选）"
        />
      </FieldLabel>

      <div className="flex flex-col gap-2">
        <span className="text-[12px] text-[var(--mio-text-muted)]">种子颜色（Google M3 HCT）</span>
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
          <div className="flex items-center gap-1.5">
            {swatches.map((hex, i) => (
              <span
                key={i}
                style={{ backgroundColor: hex }}
                className="h-5 w-5 rounded-full border border-[var(--mio-swatch-ring)]"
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

/** 外观设置第 3 层：内置 4 套主题配色 + 已保存自定义 M3 主题（新建入口就近置于自定义主题标题旁）。 */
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
        <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-4">
          {PRESET_LIST.map((p) => {
            const active = !theme.customSeedHex && p.id === theme.presetId;
            return (
              <button
                key={p.id}
                type="button"
                onClick={() => theme.setPresetId(p.id)}
                className={`mio-pressable flex cursor-pointer flex-col gap-2.5 rounded-[var(--mio-radius-md)] border px-3.5 py-3 text-left ${
                  active
                    ? "border-[var(--mio-accent)]/70 bg-[var(--mio-accent-soft)]/50"
                    : "border-[var(--mio-hairline)] bg-[var(--mio-field-bg)]"
                }`}
              >
                <div className="flex items-center justify-between">
                  <div className="flex items-center gap-1">
                    {p.swatches.map((hex, i) => (
                      <span
                        key={i}
                        style={{ backgroundColor: hex }}
                        className="h-3.5 w-3.5 rounded-full border border-[var(--mio-swatch-ring)]"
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

        <div className="flex flex-col gap-1 border-t border-[var(--mio-hairline)] pt-3">
          <div className="mb-1 flex flex-wrap items-center justify-between gap-2">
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
            theme.savedCustomThemes.map((item) => {
              const active =
                theme.customSeedHex?.toUpperCase() === item.seedHex.toUpperCase() &&
                theme.m3Variant === item.variant;
              const sw = previewM3Swatches(item.seedHex, item.variant);
              const variantLabel =
                M3_VARIANT_OPTIONS.find((v) => v.value === item.variant)?.label ?? item.variant;
              return (
                <ListRow
                  key={item.id}
                  appearance="grouped"
                  active={active}
                  stopTrailingPropagation
                  onClick={() => theme.setCustomTheme(item.seedHex, item.variant)}
                  leading={
                    <div className="flex items-center gap-1">
                      {sw.map((hex, i) => (
                        <span
                          key={i}
                          style={{ backgroundColor: hex }}
                          className="h-4 w-4 rounded-full border border-[var(--mio-swatch-ring)]"
                        />
                      ))}
                    </div>
                  }
                  title={item.name}
                  subtitle={
                    <span className="font-mono">
                      {item.seedHex.toUpperCase()} · {variantLabel}
                    </span>
                  }
                  trailing={
                    <>
                      {active && <AppIcons.Copied className="h-4 w-4 text-[var(--mio-accent)]" />}
                      <IconButton
                        label="删除自定义主题"
                        size="sm"
                        danger
                        onClick={() => setDeleteThemeTarget({ id: item.id, name: item.name })}
                      >
                        <AppIcons.Delete className="h-3.5 w-3.5" />
                      </IconButton>
                    </>
                  }
                />
              );
            })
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
