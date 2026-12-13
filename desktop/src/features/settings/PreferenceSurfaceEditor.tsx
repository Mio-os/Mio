import { useMemo, useState, type CSSProperties } from "react";
import { useShallow } from "zustand/react/shallow";
import {
  buildComposedSlotCssVars,
  buildSurfaceMaterialPack,
  Button,
  CardGroup,
  composeSurfacePack,
  DetailPanelHeader,
  FieldLabel,
  normalizeSurfacePackRecipe,
  resolveStyleKit,
  SegmentedPill,
  Slider,
  Surface,
  SURFACE_BASE_KIND_OPTIONS,
  TextInput,
  type SegmentedOption,
  type SurfaceBaseKind,
  type SurfacePackRecipe,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";

const BASE_KIND_OPTIONS: readonly SegmentedOption<SurfaceBaseKind>[] = SURFACE_BASE_KIND_OPTIONS;

interface PreferenceSurfaceEditorProps {
  initialRecipe: SurfacePackRecipe;
  isEditing: boolean;
  onCancel: () => void;
  onSave: (recipe: SurfacePackRecipe) => void;
}

/**
 * 原位零模态「新建 / 编辑自定义材质包」工作台：
 * 实时预览卡直接复用 `buildSurfaceMaterialPack` × `composeSurfacePack` 真实合成结果，
 * 仅展示对当前基底真实生效的光学滑条（杜绝死控件）。
 */
export function PreferenceSurfaceEditor({
  initialRecipe,
  isEditing,
  onCancel,
  onSave,
}: PreferenceSurfaceEditorProps) {
  const theme = useThemeStore(
    useShallow((s) => ({
      styleKitId: s.styleKitId,
      resolvedMode: s.resolvedMode,
    })),
  );
  const [draft, setDraft] = useState<SurfacePackRecipe>(() =>
    normalizeSurfacePackRecipe({ ...initialRecipe, builtIn: false }),
  );

  const previewStyle = useMemo(() => {
    const isDark = theme.resolvedMode === "dark";
    const kit = resolveStyleKit(theme.styleKitId);
    const composed = composeSurfacePack(buildSurfaceMaterialPack(draft, isDark), kit);
    return buildComposedSlotCssVars(composed) as CSSProperties;
  }, [draft, theme.resolvedMode, theme.styleKitId]);

  function handleBaseKindChange(nextKind: SurfaceBaseKind) {
    setDraft((prev) => ({
      ...prev,
      baseKind: nextKind,
      blurPx: nextKind === "glass" ? (prev.blurPx > 0 ? prev.blurPx : 20) : 0,
      grainOpacity:
        nextKind === "grain" ? (prev.grainOpacity > 0 ? prev.grainOpacity : 0.032) : 0,
      opacity:
        nextKind === "solid"
          ? Math.max(prev.opacity, 0.92)
          : nextKind === "grain"
            ? Math.max(prev.opacity, 0.88)
            : Math.min(prev.opacity, 0.85),
    }));
  }

  return (
    <CardGroup bodyClassName="flex flex-col gap-4">
      <DetailPanelHeader
        title={isEditing ? "编辑自定义材质包" : "新建自定义材质包"}
        subtitle="与内置材质包共享同一套配方引擎，内嵌代码块与思考区自动锁定零模糊"
        onBack={onCancel}
        backLabel="返回外观"
      />

      {/* 实时预览区：挂真实合成 CSS 变量，随滑条即时反映在气泡、卡片与内嵌槽上 */}
      <div
        style={previewStyle}
        data-testid="surface-pack-live-preview"
        className="mio-bg-canvas relative overflow-hidden rounded-[var(--mio-radius-lg)] border border-[var(--mio-border)] p-4"
      >
        <div className="relative z-10 flex flex-col gap-2.5">
          <div className="flex justify-end">
            <Surface
              slot="userBubble"
              radius="md"
              className="max-w-[78%] px-3.5 py-2 text-[12.5px] text-[var(--mio-user-bubble-fg)]"
            >
              帮我看看这套材质在不同背景下的层次感
            </Surface>
          </div>
          <Surface
            slot="assistantBubble"
            radius="md"
            className="flex max-w-[88%] flex-col gap-2 px-3.5 py-2.5 text-[12.5px] text-[var(--mio-text)]"
          >
            <span>主气泡走当前材质配方，内嵌槽自动零模糊保持阅读清晰：</span>
            <Surface
              slot="codeBlock"
              radius="sm"
              className="px-2.5 py-1.5 font-mono text-[11.5px] text-[var(--mio-text-muted)]"
            >
              opacity: {Math.round(draft.opacity * 100)}% · blur: {draft.blurPx}px · border:{" "}
              {Math.round(draft.borderOpacity * 100)}%
            </Surface>
          </Surface>
        </div>
      </div>

      <FieldLabel label="材质包名称">
        <TextInput
          autoFocus
          value={draft.name}
          onChange={(e) => setDraft((prev) => ({ ...prev, name: e.target.value }))}
          placeholder="如：轻透冰雾 / 宣纸微粒"
        />
      </FieldLabel>

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <div className="text-[13px] font-medium text-[var(--mio-text)]">基底类型</div>
          <div className="mt-0.5 text-[11.5px] text-[var(--mio-text-muted)]">
            决定光学通透、细颗粒噪点或纯色实底渲染路径
          </div>
        </div>
        <SegmentedPill
          value={draft.baseKind}
          options={BASE_KIND_OPTIONS}
          onChange={handleBaseKindChange}
          size="sm"
        />
      </div>

      <div className="flex flex-col gap-3 border-t border-[var(--mio-hairline)] pt-3">
        <div className="flex items-center justify-between gap-3 text-[12.5px]">
          <span className="text-[var(--mio-text-muted)]">
            表面不透明度：{Math.round(draft.opacity * 100)}%
          </span>
          <Slider
            label="表面不透明度"
            min={0.45}
            max={1}
            step={0.01}
            value={draft.opacity}
            onChange={(val) => setDraft((prev) => ({ ...prev, opacity: val }))}
            className="w-48"
          />
        </div>

        {draft.baseKind === "glass" && (
          <div className="flex items-center justify-between gap-3 text-[12.5px]">
            <span className="text-[var(--mio-text-muted)]">高斯模糊强度：{draft.blurPx} px</span>
            <Slider
              label="高斯模糊强度"
              min={4}
              max={32}
              step={1}
              value={draft.blurPx}
              onChange={(val) => setDraft((prev) => ({ ...prev, blurPx: Math.round(val) }))}
              className="w-48"
            />
          </div>
        )}

        {draft.baseKind === "grain" && (
          <div className="flex items-center justify-between gap-3 text-[12.5px]">
            <span className="text-[var(--mio-text-muted)]">
              纸纹颗粒强度：{(draft.grainOpacity * 100).toFixed(1)}%
            </span>
            <Slider
              label="纸纹颗粒强度"
              min={0.01}
              max={0.08}
              step={0.002}
              value={draft.grainOpacity}
              onChange={(val) => setDraft((prev) => ({ ...prev, grainOpacity: val }))}
              className="w-48"
            />
          </div>
        )}

        <div className="flex items-center justify-between gap-3 text-[12.5px]">
          <span className="text-[var(--mio-text-muted)]">
            发丝描边强度：{Math.round(draft.borderOpacity * 100)}%
          </span>
          <Slider
            label="发丝描边强度"
            min={0}
            max={1}
            step={0.05}
            value={draft.borderOpacity}
            onChange={(val) => setDraft((prev) => ({ ...prev, borderOpacity: val }))}
            className="w-48"
          />
        </div>
      </div>

      <div className="flex justify-end gap-2 border-t border-[var(--mio-hairline)] pt-3">
        <Button onClick={onCancel} variant="secondary">
          取消
        </Button>
        <Button
          onClick={() => onSave(normalizeSurfacePackRecipe({ ...draft, builtIn: false }))}
          variant="primary"
        >
          保存并应用
        </Button>
      </div>
    </CardGroup>
  );
}
