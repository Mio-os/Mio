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
  INK_PACK_LIST,
  M3_VARIANT_OPTIONS,
  TextInput,
  THEME_PRESET_LIST,
  type M3SchemeVariant,
  type SavedCustomTheme,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";
import { ThemeSwatchCard } from "./ThemeSwatchCard";

const PRESET_DECKS = THEME_PRESET_LIST.map((preset) => ({
  preset,
  deck: buildPresetSwatchDeck(preset),
}));

interface PreferenceColorEditorProps {
  initialTheme: SavedCustomTheme | null;
  onDone: () => void;
}

/** 原位零模态「新建 / 编辑自定义配色」面板（Google M3 HCT 种子色 + 7 层实体层叠色卡实时预览）。 */
export function PreferenceColorEditor({ initialTheme, onDone }: PreferenceColorEditorProps) {
  const saveCustomColor = useThemeStore((s) => s.saveCustomColor);
  const [name, setName] = useState(initialTheme?.name ?? "");
  const [seedHex, setSeedHex] = useState(initialTheme?.seedHex ?? DEFAULT_CUSTOM_SEED_HEX);
  const [variant, setVariant] = useState<M3SchemeVariant>(initialTheme?.variant ?? "tonal_spot");

  const validHex = /^#[0-9a-fA-F]{6}$/.test(seedHex);
  const previewDeck = useMemo(
    () => buildM3SwatchDeck(validHex ? seedHex : DEFAULT_CUSTOM_SEED_HEX, variant, name),
    [seedHex, validHex, variant, name],
  );

  return (
    <CardGroup bodyClassName="flex flex-col gap-4">
      <DetailPanelHeader
        title={initialTheme ? "编辑配色" : "新建配色"}
        subtitle="基于 Google Material 3 HCT 种子色生成完整明暗语义色板，跨所有 UI 风格共用"
        onBack={onDone}
        backLabel="返回外观"
      />

      <div className="grid grid-cols-1 items-start gap-5 sm:grid-cols-[minmax(0,1fr)_minmax(240px,0.92fr)]">
        <div className="flex flex-col gap-4">
          <FieldLabel label="配色名称">
            <TextInput
              autoFocus
              value={name}
              onChange={(e) => setName(e.target.value)}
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
            saveCustomColor({
              id: initialTheme?.id,
              name,
              seedHex,
              variant,
            });
            onDone();
          }}
          variant="primary"
        >
          {initialTheme ? "保存并应用" : "创建并应用"}
        </Button>
      </div>
    </CardGroup>
  );
}

interface PreferenceColorCardProps {
  onCreateColor: () => void;
  onEditColor: (item: SavedCustomTheme) => void;
}

/**
 * 外观设置第 2 块（外置色彩系统 · 跨所有 UI 风格共用）：
 * - 4 套出厂 7 层实体层叠色卡 + 唯一自建收藏列表「我的配色（N）」；
 * - 底部一行紧凑收纳「文字墨水」（纯色 / 渐变文字），与配色同源归口。
 */
export function PreferenceColorCard({ onCreateColor, onEditColor }: PreferenceColorCardProps) {
  const theme = useThemeStore(
    useShallow((s) => ({
      presetId: s.presetId,
      activeCustomColorId: s.activeCustomColorId,
      savedColorThemes: s.savedColorThemes,
      inkPackId: s.inkPackId,
      selectPresetColor: s.selectPresetColor,
      selectCustomColor: s.selectCustomColor,
      deleteCustomColor: s.deleteCustomColor,
      setInkPackId: s.setInkPackId,
    })),
  );
  const [deleteTarget, setDeleteTarget] = useState<{ id: string; name: string } | null>(null);

  return (
    <>
      <CardGroup title="主题配色" bodyClassName="flex flex-col gap-4">
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
          {PRESET_DECKS.map(({ preset, deck }) => {
            const active = theme.activeCustomColorId === null && preset.id === theme.presetId;
            return (
              <ThemeSwatchCard
                key={preset.id}
                deck={deck}
                active={active}
                onSelect={() => theme.selectPresetColor(preset.id)}
              />
            );
          })}
        </div>

        {/* 全站唯一自定义配色列表 */}
        <div className="flex flex-col gap-3 border-t border-[var(--mio-hairline)] pt-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="text-[12px] font-medium text-[var(--mio-text-muted)]">
              我的配色（{theme.savedColorThemes.length}）
            </span>
            <Button
              variant="secondary"
              size="xs"
              aria-label="新建配色"
              title="新建配色"
              onClick={onCreateColor}
            >
              <AppIcons.Add className="h-3 w-3" />
              <span>新建配色</span>
            </Button>
          </div>

          {theme.savedColorThemes.length === 0 ? (
            <EmptyState className="py-5" />
          ) : (
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
              {theme.savedColorThemes.map((item) => {
                const deck = buildM3SwatchDeck(item.seedHex, item.variant, item.name);
                return (
                  <ThemeSwatchCard
                    key={item.id}
                    deck={deck}
                    active={theme.activeCustomColorId === item.id}
                    onSelect={() => theme.selectCustomColor(item.id)}
                    onEdit={() => onEditColor(item)}
                    editLabel="编辑配色"
                    onDelete={() => setDeleteTarget({ id: item.id, name: item.name })}
                    deleteLabel="删除配色"
                  />
                );
              })}
            </div>
          )}
        </div>

        {/* 文字墨水（归属色彩层，一行紧凑切换） */}
        <div className="flex flex-wrap items-center justify-between gap-2.5 border-t border-[var(--mio-hairline)] pt-3">
          <div>
            <div className="text-[13px] font-medium text-[var(--mio-text)]">文字墨水</div>
            <div className="mt-0.5 text-[11.5px] text-[var(--mio-text-muted)]">
              为标题、指标与正文切换纯色或渐变文字效果
            </div>
          </div>
          <div className="flex flex-wrap gap-1.5">
            {INK_PACK_LIST.map((ink) => {
              const active = theme.inkPackId === ink.id;
              return (
                <button
                  key={ink.id}
                  type="button"
                  aria-pressed={active}
                  onClick={() => theme.setInkPackId(ink.id)}
                  className={`mio-tactile inline-flex cursor-pointer items-center gap-1.5 rounded-full border px-2.5 py-1 text-[12px] ${
                    active
                      ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                      : "border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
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
      </CardGroup>

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除配色？"
        description={deleteTarget ? `确定删除自定义配色「${deleteTarget.name}」？` : undefined}
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={() => {
          if (!deleteTarget) return;
          theme.deleteCustomColor(deleteTarget.id);
          setDeleteTarget(null);
        }}
      />
    </>
  );
}
