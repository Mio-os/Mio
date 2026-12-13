import { useRef, useState } from "react";
import { useShallow } from "zustand/react/shallow";
import {
  AppIcons,
  CardGroup,
  ConfirmDialog,
  DEFAULT_CUSTOM_SEED_HEX,
  DetailPanelHeader,
  EmptyState,
  FieldLabel,
  GRADIENT_PRESETS,
  IconButton,
  ListRow,
  M3_VARIANT_OPTIONS,
  SegmentedPill,
  Slider,
  SwitchRow,
  THEME_PRESETS,
  previewM3Swatches,
  type ColorMode,
  type M3SchemeVariant,
  type SegmentedOption,
  type SurfaceStyle,
  TextInput,
  Button,
  Surface,
} from "@/designsystem";
import {
  resolveEffectiveBgImage,
  usePreferencesStore,
  type ChatBgMode,
} from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { PreferenceFontPanel } from "./PreferenceFontPanel";

const COLOR_MODE_OPTIONS: readonly SegmentedOption<ColorMode>[] = [
  { value: "system", label: "跟随系统", icon: <AppIcons.System className="h-3.5 w-3.5" /> },
  { value: "light", label: "浅色", icon: <AppIcons.Light className="h-3.5 w-3.5" /> },
  { value: "dark", label: "深色", icon: <AppIcons.Dark className="h-3.5 w-3.5" /> },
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

interface PreferenceVisualPanelProps {
  /** 是否处于右侧原位「创建自定义主题」子视图 */
  creatingTheme: boolean;
  onCreatingThemeChange: (creating: boolean) => void;
}

/**
 * 偏好设置 · 外观分区（1:1 对齐安卓外观页分区结构，零模态弹窗）：
 * 主题配色（新建主题直接在右侧原位切入）+ 聊天背景 + 字体与文字墨水 + 界面动效。
 */
export function PreferenceVisualPanel({
  creatingTheme,
  onCreatingThemeChange,
}: PreferenceVisualPanelProps) {
  const theme = useThemeStore(
    useShallow((s) => ({
      presetId: s.presetId,
      colorMode: s.colorMode,
      resolvedMode: s.resolvedMode,
      surfaceStyle: s.surfaceStyle,
      customSeedHex: s.customSeedHex,
      m3Variant: s.m3Variant,
      savedCustomThemes: s.savedCustomThemes,
      setPresetId: s.setPresetId,
      setColorMode: s.setColorMode,
      setSurfaceStyle: s.setSurfaceStyle,
      setCustomTheme: s.setCustomTheme,
      saveCustomTheme: s.saveCustomTheme,
      deleteCustomTheme: s.deleteCustomTheme,
    })),
  );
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
      avatarSurge: s.avatarSurge,
      update: s.update,
      setLocalWallpaper: s.setLocalWallpaper,
      clearLocalWallpaper: s.clearLocalWallpaper,
    })),
  );

  const [deleteThemeTarget, setDeleteThemeTarget] = useState<{ id: string; name: string } | null>(
    null,
  );
  const [confirmClearBg, setConfirmClearBg] = useState(false);
  const [seedHex, setSeedHex] = useState(theme.customSeedHex ?? DEFAULT_CUSTOM_SEED_HEX);
  const [variant, setVariant] = useState<M3SchemeVariant>(theme.m3Variant);
  const [customName, setCustomName] = useState("");
  const bgFileInputRef = useRef<HTMLInputElement>(null);
  const [bgError, setBgError] = useState<string | null>(null);

  if (creatingTheme) {
    const swatches = previewM3Swatches(seedHex, variant);
    const validHex = /^#[0-9a-fA-F]{6}$/.test(seedHex);
    return (
      <CardGroup bodyClassName="flex flex-col gap-4">
        <DetailPanelHeader
          title="新建自定义主题"
          subtitle="基于 Google Material 3 HCT 种子色实时生成整套明暗色板"
          onBack={() => onCreatingThemeChange(false)}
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
              className="h-10 w-12 cursor-pointer rounded-[10px] border border-[var(--mio-border)] bg-transparent p-0.5"
            />
            <TextInput
              value={seedHex}
              onChange={(e) => setSeedHex(e.target.value)}
              mono className="w-[132px] uppercase"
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
          <Button
            onClick={() => onCreatingThemeChange(false)}
            variant="secondary"
          >
            取消
          </Button>
          <Button
            disabled={!validHex}
            onClick={() => {
              theme.saveCustomTheme(customName, seedHex, variant);
              onCreatingThemeChange(false);
            }}
            variant="primary"
          >
            创建并应用
          </Button>
        </div>
      </CardGroup>
    );
  }

  return (
    <div className="flex flex-col gap-5">
      <CardGroup title="明暗与材质" divided bodyClassName="flex flex-col">
        <div className="flex flex-wrap items-center justify-between gap-3 pb-3">
          <div>
            <div className="text-[13px] font-medium text-[var(--mio-text)]">外观明暗</div>
            <div className="mt-0.5 text-[11.5px] text-[var(--mio-text-muted)]">
              切换浅色、深色或跟随系统自动切换
            </div>
          </div>
          <SegmentedPill
            value={theme.colorMode}
            options={COLOR_MODE_OPTIONS}
            onChange={theme.setColorMode}
            size="sm"
          />
        </div>
        <div className="flex flex-wrap items-center justify-between gap-3 pt-3">
          <div>
            <div className="text-[13px] font-medium text-[var(--mio-text)]">全局表面材质</div>
            <div className="mt-0.5 text-[11.5px] text-[var(--mio-text-muted)]">
              统一控制侧边栏、卡片与聊天气泡的通透质感
            </div>
          </div>
          <SegmentedPill
            value={theme.surfaceStyle}
            options={MATERIAL_OPTIONS}
            onChange={theme.setSurfaceStyle}
            size="sm"
          />
        </div>
      </CardGroup>

      <CardGroup title="主题配色" bodyClassName="flex flex-col gap-4">
        <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-4">
          {PRESET_LIST.map((p) => {
            const active = !theme.customSeedHex && p.id === theme.presetId;
            return (
              <button
                key={p.id}
                type="button"
                onClick={() => theme.setPresetId(p.id)}
                className={`mio-pressable flex cursor-pointer flex-col gap-2.5 rounded-[12px] border px-3.5 py-3 text-left ${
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
          <div className="mb-1 text-[12px] font-medium text-[var(--mio-text-muted)]">
            自定义主题（{theme.savedCustomThemes.length}）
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

      <CardGroup
        title="聊天背景"
        titleAction={
          <SegmentedPill
            value={prefs.bgMode}
            options={BG_MODE_OPTIONS}
            onChange={(v) => prefs.update("bgMode", v)}
            size="sm"
          />
        }
        bodyClassName="flex flex-col gap-4"
      >
        {prefs.bgMode === "solid" && (
          <div className="flex items-center gap-3">
            <input
              type="color"
              aria-label="聊天纯色背景"
              value={prefs.bgSolidColor}
              onChange={(e) => prefs.update("bgSolidColor", e.target.value)}
              className="h-9 w-11 cursor-pointer rounded-[10px] border border-[var(--mio-border)] bg-transparent p-0.5"
            />
            <TextInput
              value={prefs.bgSolidColor}
              onChange={(e) => prefs.update("bgSolidColor", e.target.value)}
              mono className="w-[120px] uppercase"
            />
          </div>
        )}

        {prefs.bgMode === "gradient" && (
          <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
            {GRADIENT_PRESETS.map((g) => {
              const active = prefs.bgGradientId === g.id;
              const isDark = theme.resolvedMode === "dark";
              return (
                <button
                  key={g.id}
                  type="button"
                  onClick={() => prefs.update("bgGradientId", g.id)}
                  className={`mio-pressable flex cursor-pointer flex-col gap-2 rounded-[13px] border p-2.5 text-left ${
                    active ? "border-[var(--mio-accent)]" : "border-[var(--mio-border)]"
                  }`}
                >
                  <div
                    style={{ background: isDark ? g.darkCss : g.lightCss }}
                    className="h-12 w-full rounded-[9px] border border-[var(--mio-swatch-ring)]"
                  />
                  <span className="text-[12.5px] font-medium text-[var(--mio-text)]">{g.label}</span>
                </button>
              );
            })}
          </div>
        )}

        {prefs.bgMode === "image" &&
          (() => {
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
                  <Button
                    onClick={() => bgFileInputRef.current?.click()}
                    variant="primary" className="inline-flex items-center gap-1.5"
                  >
                    <AppIcons.Image className="h-3.5 w-3.5" />
                    <span>选择本地图片</span>
                  </Button>
                  {(prefs.bgLocalObjectUrl || prefs.bgImageUrl.trim()) && (
                    <Button
                      onClick={() => setConfirmClearBg(true)}
                      variant="secondary"
                    >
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
                    <Surface as="span" slot="pill" className="absolute bottom-2 right-2 rounded-full px-2.5 py-0.5 text-[11px] text-[var(--mio-text)]">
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
            );
          })()}
      </CardGroup>

      <PreferenceFontPanel />

      <CardGroup title="界面动效" bodyClassName="flex flex-col gap-3">
        <SwitchRow
          label="消息生成时的头像涌动"
          checked={prefs.avatarSurge}
          onChange={(v) => prefs.update("avatarSurge", v)}
        />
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
    </div>
  );
}
