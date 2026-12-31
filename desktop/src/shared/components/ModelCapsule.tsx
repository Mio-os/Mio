import { AppIcons, ModelBrandIcon, Surface } from "@/designsystem";

export interface ModelCapsuleProps {
  /** 模型展示名称；为空时回落 `noneText` */
  modelName?: string | null;
  /** 用于匹配品牌图标的 wireId */
  wireId?: string | null;
  /** 空值占位（默认「暂无」） */
  noneText?: string;
  className?: string;
}

/** 统一模型紧凑胶囊（对齐安卓 `ModelCapsule.kt`）：左侧品牌图标 + 单行截断模型名；空态显示提供商模型图标。 */
export function ModelCapsule({
  modelName,
  wireId,
  noneText = "暂无",
  className = "",
}: ModelCapsuleProps) {
  const display = modelName?.trim() || wireId?.trim() || "";
  if (!display) {
    return (
      <Surface
        as="span"
        slot="badge"
        radius="pill"
        className={`inline-flex items-center gap-mio-xs px-mio-compact py-mio-2xs text-mio-sm text-[var(--mio-text-muted)] ${className}`.trim()}
      >
        <AppIcons.Model className="h-mio-icon-xs w-mio-icon-xs shrink-0 opacity-80" />
        <span>{noneText}</span>
      </Surface>
    );
  }
  return (
    <Surface
      as="span"
      slot="controlInset"
      radius="pill"
      className={`inline-flex max-w-full items-center gap-mio-xs px-mio-compact py-mio-2xs text-mio-sm font-medium text-[var(--mio-text)] ${className}`.trim()}
    >
      <ModelBrandIcon
        wireId={wireId || display}
        name={display}
        className="h-mio-icon-xs w-mio-icon-xs shrink-0"
      />
      <span className="truncate">{display}</span>
    </Surface>
  );
}
