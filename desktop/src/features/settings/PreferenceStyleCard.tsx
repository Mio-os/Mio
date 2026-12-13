import { useState } from "react";
import { useShallow } from "zustand/react/shallow";
import {
  AppIcons,
  Badge,
  BUILTIN_SURFACE_RECIPES,
  Button,
  CardGroup,
  ConfirmDialog,
  EmptyState,
  IconButton,
  isBuiltinSurfacePackId,
  ListRow,
  resolveSurfacePackRecipe,
  SegmentedPill,
  STYLE_KIT_LIST,
  SURFACE_BASE_KIND_OPTIONS,
  type BuiltinSurfacePackId,
  type ColorMode,
  type SegmentedOption,
  type SurfacePackRecipe,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";

const COLOR_MODE_OPTIONS: readonly SegmentedOption<ColorMode>[] = [
  { value: "system", label: "跟随系统", icon: <AppIcons.System className="h-3.5 w-3.5" /> },
  { value: "light", label: "浅色", icon: <AppIcons.Light className="h-3.5 w-3.5" /> },
  { value: "dark", label: "深色", icon: <AppIcons.Dark className="h-3.5 w-3.5" /> },
];

const BUILTIN_PACK_OPTIONS: readonly SegmentedOption<BuiltinSurfacePackId>[] =
  BUILTIN_SURFACE_RECIPES.map((pack) => ({
    value: pack.id as BuiltinSurfacePackId,
    label: pack.name,
  }));

function describeRecipe(recipe: SurfacePackRecipe): string {
  const kindLabel =
    SURFACE_BASE_KIND_OPTIONS.find((k) => k.value === recipe.baseKind)?.label ?? recipe.baseKind;
  const parts = [kindLabel, `不透明度 ${Math.round(recipe.opacity * 100)}%`];
  if (recipe.baseKind === "glass") parts.push(`模糊 ${recipe.blurPx}px`);
  if (recipe.baseKind === "grain") parts.push(`颗粒 ${(recipe.grainOpacity * 100).toFixed(1)}%`);
  parts.push(`描边 ${Math.round(recipe.borderOpacity * 100)}%`);
  return parts.join(" · ");
}

interface PreferenceStyleCardProps {
  onCreateSurfacePack: (template: SurfacePackRecipe) => void;
  onEditSurfacePack: (recipe: SurfacePackRecipe) => void;
}

/**
 * 外观设置第 1、2 层独立入口：
 * - 界面风格（骨相）：控制窗口外壳形态、圆角刻度、动效与空间光影拓扑；
 * - 表面材质包（面料）与外观明暗：内置 3 包与自定义包共用同一份标准配方数据，支持一键复制改版、新建、编辑与删除。
 */
export function PreferenceStyleCard({
  onCreateSurfacePack,
  onEditSurfacePack,
}: PreferenceStyleCardProps) {
  const theme = useThemeStore(
    useShallow((s) => ({
      styleKitId: s.styleKitId,
      surfacePackId: s.surfacePackId,
      savedCustomSurfacePacks: s.savedCustomSurfacePacks,
      colorMode: s.colorMode,
      setStyleKitId: s.setStyleKitId,
      setSurfacePackId: s.setSurfacePackId,
      deleteCustomSurfacePack: s.deleteCustomSurfacePack,
      setColorMode: s.setColorMode,
    })),
  );
  const [deleteTarget, setDeleteTarget] = useState<{ id: string; name: string } | null>(null);

  const activeRecipe = resolveSurfacePackRecipe(theme.surfacePackId, theme.savedCustomSurfacePacks);
  const activeBuiltinId: BuiltinSurfacePackId | "" = isBuiltinSurfacePackId(theme.surfacePackId)
    ? theme.surfacePackId
    : "";

  return (
    <div className="flex flex-col gap-5">
      <CardGroup title="界面风格" bodyClassName="flex flex-col gap-2.5">
        <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
          {STYLE_KIT_LIST.map((kit) => {
            const active = kit.id === theme.styleKitId;
            return (
              <button
                key={kit.id}
                type="button"
                aria-pressed={active}
                onClick={() => theme.setStyleKitId(kit.id)}
                className={`mio-pressable flex cursor-pointer flex-col gap-2 rounded-[var(--mio-radius-md)] border px-3.5 py-3 text-left ${
                  active
                    ? "border-[var(--mio-accent)]/70 bg-[var(--mio-accent-soft)]/50"
                    : "border-[var(--mio-hairline)] bg-[var(--mio-field-bg)]"
                }`}
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="text-[13px] font-medium text-[var(--mio-text)]">
                    {kit.label}
                  </span>
                  {active && (
                    <Badge tone="accent" size="xs">
                      当前启用
                    </Badge>
                  )}
                </div>
                <div className="text-[11.5px] leading-relaxed text-[var(--mio-text-muted)]">
                  {kit.description}
                </div>
                <div className="flex flex-wrap items-center gap-1.5 pt-0.5">
                  <Badge tone="outline" size="xs">
                    顶栏 {kit.chrome.topBarHeightPx}px
                  </Badge>
                  <Badge tone="outline" size="xs">
                    主圆角 {kit.radii.lg}px
                  </Badge>
                  <Badge tone="outline" size="xs">
                    动效 {kit.motion.pressDurationMs}ms
                  </Badge>
                </div>
              </button>
            );
          })}
        </div>
      </CardGroup>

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

        <div className="flex flex-col gap-3 pt-3">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <div className="text-[13px] font-medium text-[var(--mio-text)]">表面材质包</div>
              <div className="mt-0.5 text-[11.5px] text-[var(--mio-text-muted)]">
                内置包与自定义包共用同一套配方模型，独立控制通透、颗粒与描边
              </div>
            </div>
            <SegmentedPill
              value={activeBuiltinId as BuiltinSurfacePackId}
              options={BUILTIN_PACK_OPTIONS}
              onChange={theme.setSurfacePackId}
              size="sm"
            />
          </div>

          <div className="flex flex-col gap-1 border-t border-[var(--mio-hairline)] pt-3">
            <div className="mb-1 flex flex-wrap items-center justify-between gap-2">
              <span className="text-[12px] font-medium text-[var(--mio-text-muted)]">
                自定义材质包（{theme.savedCustomSurfacePacks.length}）
              </span>
              <Button
                variant="secondary"
                size="xs"
                onClick={() =>
                  onCreateSurfacePack({
                    ...activeRecipe,
                    id: "",
                    name: `${activeRecipe.name} · 改版`,
                    builtIn: false,
                  })
                }
              >
                <AppIcons.Add className="h-3 w-3" />
                <span>新建材质包</span>
              </Button>
            </div>

            {theme.savedCustomSurfacePacks.length === 0 ? (
              <EmptyState className="py-4" />
            ) : (
              theme.savedCustomSurfacePacks.map((pack) => {
                const active = pack.id === theme.surfacePackId;
                return (
                  <ListRow
                    key={pack.id}
                    appearance="grouped"
                    active={active}
                    stopTrailingPropagation
                    onClick={() => theme.setSurfacePackId(pack.id)}
                    title={pack.name}
                    subtitle={describeRecipe(pack)}
                    trailing={
                      <>
                        {active && <AppIcons.Copied className="h-4 w-4 text-[var(--mio-accent)]" />}
                        <IconButton
                          label="编辑自定义材质包"
                          size="sm"
                          onClick={() => onEditSurfacePack(pack)}
                        >
                          <AppIcons.Edit className="h-3.5 w-3.5" />
                        </IconButton>
                        <IconButton
                          label="删除自定义材质包"
                          size="sm"
                          danger
                          onClick={() => setDeleteTarget({ id: pack.id, name: pack.name })}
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
        </div>
      </CardGroup>

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除自定义材质包？"
        description={
          deleteTarget ? `确定删除自定义材质包「${deleteTarget.name}」？` : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={() => {
          if (!deleteTarget) return;
          theme.deleteCustomSurfacePack(deleteTarget.id);
          setDeleteTarget(null);
        }}
      />
    </div>
  );
}
