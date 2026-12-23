import { useEffect, useState, type CSSProperties, type ReactNode } from "react";
import { AppIcon } from "../icons/AppIcon";
import { type AppIconName } from "../icons/AppIcons";
import { Button } from "./Button";
import { EmptyState } from "./EmptyState";
import { ResizeHandle } from "./ResizeHandle";
import { useSettingsCreateAction } from "./SettingsActionContext";
import { Surface } from "./Surface";

const MD_LEFT_MIN_W = 176;
const MD_LEFT_MAX_W = 400;

function useIsNarrowMasterDetail(): boolean {
  const [narrow, setNarrow] = useState(() => {
    if (typeof window === "undefined" || typeof window.matchMedia !== "function") {
      return false;
    }
    return window.matchMedia("(max-width: 767px)").matches;
  });

  useEffect(() => {
    if (typeof window === "undefined" || typeof window.matchMedia !== "function") return;
    const mq = window.matchMedia("(max-width: 767px)");
    const onChange = () => setNarrow(mq.matches);
    onChange();
    mq.addEventListener("change", onChange);
    return () => mq.removeEventListener("change", onChange);
  }, []);

  return narrow;
}

function compactCreateLabel(label: string): string {
  if (label.startsWith("安装")) return "安装";
  return "新建";
}

export interface MasterDetailLayoutProps {
  /** 左小栏顶部标题（内嵌于左栏顶条，与右侧 `DetailPanelHeader` 顶部基线严格平齐） */
  listTitle: string;
  /** 左小栏标题右侧可选操作（如刷新或计数角标） */
  listTitleAction?: ReactNode;
  /** 左小栏顶部可选筛选/搜索区 */
  listTop?: ReactNode;
  /** 左小栏列表条目；为空时自动显示全站居中 `<EmptyState />` */
  listContent: ReactNode;
  /** 明确声明左小栏是否为空（true 且无右侧内容时自动收拢为单块画布空态，杜绝左右双「暂无」） */
  listEmpty?: boolean;
  /** 右侧主工作区内容；传入 null/undefined 表示当前未选中或未处于新建态 */
  detailContent?: ReactNode;
  /** 面板级空态中心图标（原版 Mio 矢量） */
  emptyIcon?: AppIconName;
  /** 面板级空态主文案，默认「暂无」 */
  emptyLabel?: string;
  /** 面板级空态下方可选克制次级操作或状态胶囊 */
  emptyAction?: ReactNode;
  /** 左小栏宽度（px），默认 244px，宽屏支持边缘拖拽微调、双击复位，窄屏自动单列上下排布 */
  leftWidth?: number;
  /** 列表容器追加样式 */
  listBodyClassName?: string;
  className?: string;
}

/**
 * 全站唯一标准主从双栏骨架（对齐 Linear / macOS Settings 双栏范式）：
 * - 列表为空且无新建/详情内容时，自动收拢为单一完整空态卡片（图标徽标 + 居中「暂无」+ 可选新建 CTA），
 *   彻底杜绝左右两个空盒子对瞪与底边一高一矮的问题；
 * - 列表为空但正在新建第一条记录时，自动隐藏左侧空盒，让新建表单干净铺满主工作区；
 * - 列表非空时左侧固定窄栏 sticky 展示可选项（支持边缘拖拽调宽 + 双击复位 + 顶条快捷新建），右侧原位承接详情/编辑表单。
 */
export function MasterDetailLayout({
  listTitle,
  listTitleAction,
  listTop,
  listContent,
  listEmpty = false,
  detailContent,
  emptyIcon,
  emptyLabel,
  emptyAction,
  leftWidth = 244,
  listBodyClassName,
  className,
}: MasterDetailLayoutProps) {
  const [customLeftWidth, setCustomLeftWidth] = useState<number | null>(null);
  const [mobilePane, setMobilePane] = useState<"list" | "detail">("list");
  const isNarrow = useIsNarrowMasterDetail();
  const createAction = useSettingsCreateAction();

  useEffect(() => {
    setCustomLeftWidth(null);
  }, [leftWidth]);

  const hasDetail = detailContent !== null && detailContent !== undefined && detailContent !== false;

  useEffect(() => {
    if (!hasDetail && mobilePane === "detail") {
      setMobilePane("list");
    }
  }, [hasDetail, mobilePane]);

  const triggerCreate = () => {
    createAction?.onClick();
    if (isNarrow) setMobilePane("detail");
  };

  if (listEmpty && !listTop) {
    if (!hasDetail) {
      const mergedEmptyAction =
        emptyAction || createAction ? (
          <div className="flex flex-wrap items-center justify-center gap-2">
            {emptyAction}
            {createAction && (
              <Button variant="primary" onClick={createAction.onClick}>
                <AppIcon name="Add" size="xs" />
                <span>{createAction.label}</span>
              </Button>
            )}
          </div>
        ) : undefined;

      return (
        <Surface
          as="section"
          slot="card"
          radius="lg"
          className={`flex min-h-[260px] w-full flex-col overflow-hidden ${className ?? ""}`.trim()}
        >
          <EmptyState
            size="panel"
            icon={emptyIcon}
            label={emptyLabel}
            action={mergedEmptyAction}
          />
        </Surface>
      );
    }
    return <div className={`min-w-0 ${className ?? ""}`.trim()}>{detailContent}</div>;
  }

  const effectiveLeftWidth = customLeftWidth ?? leftWidth;
  const style = { "--mio-md-left": `${effectiveLeftWidth}px` } as CSSProperties;
  const showListPane = !isNarrow || !hasDetail || mobilePane === "list";
  const showDetailPane = !isNarrow || (hasDetail && mobilePane === "detail");

  return (
    <div
      style={style}
      className={`grid grid-cols-1 items-start gap-4 md:grid-cols-[var(--mio-md-left)_minmax(0,1fr)] ${className ?? ""}`}
    >
      {showListPane && (
        <div className="relative min-w-0 md:sticky md:top-[var(--mio-settings-sticky-top,0px)]">
          <Surface as="section" slot="card" radius="lg" className="flex min-w-0 flex-col overflow-hidden">
            <div className="flex min-h-mio-touch items-center justify-between gap-2 border-b border-[var(--mio-hairline)] px-3.5 py-2">
              <h3 className="m-0 truncate text-mio-sm font-semibold tracking-[0.01em] text-[var(--mio-text)]">
                {listTitle}
              </h3>
              {(listTitleAction || createAction) && (
                <div className="flex shrink-0 items-center gap-1.5">
                  {listTitleAction}
                  {createAction && (
                    <Button
                      variant="primary"
                      size="xs"
                      aria-label={createAction.label}
                      title={createAction.label}
                      onClick={triggerCreate}
                    >
                      <AppIcon name="Add" size="xs" className="h-3 w-3" />
                      <span>{compactCreateLabel(createAction.label)}</span>
                    </Button>
                  )}
                </div>
              )}
            </div>
            {listTop && (
              <div className="border-b border-[var(--mio-hairline)] px-2.5 py-2">{listTop}</div>
            )}
            <div
              onClickCapture={(e) => {
                if (!isNarrow) return;
                const target = e.target as HTMLElement | null;
                if (target?.closest("button, [role='button']")) {
                  setMobilePane("detail");
                }
              }}
              className={`mio-scroll-hidden flex max-h-[calc(100vh-220px-var(--mio-settings-sticky-top,0px))] flex-col gap-0.5 overflow-y-auto p-2 ${listBodyClassName ?? ""}`}
            >
              {listEmpty ? <EmptyState className="py-10" /> : listContent}
            </div>
          </Surface>
          <div className="hidden md:block">
            <ResizeHandle
              side="right"
              label="拖拽调整列表栏宽度（双击复位）"
              onResize={(dx) =>
                setCustomLeftWidth((prev) =>
                  Math.max(MD_LEFT_MIN_W, Math.min(MD_LEFT_MAX_W, Math.round((prev ?? leftWidth) + dx))),
                )
              }
              onReset={() => setCustomLeftWidth(null)}
            />
          </div>
        </div>
      )}

      {showDetailPane && (
        <div className="min-w-0">
          {isNarrow && hasDetail && (
            <div className="mb-2.5 flex items-center">
              <Surface
                as="button"
                type="button"
                slot="pill"
                radius="pill"
                onClick={() => setMobilePane("list")}
                className="mio-tactile inline-flex h-8 cursor-pointer items-center gap-1.5 px-3 text-mio-sm font-medium text-[var(--mio-text)]"
              >
                <AppIcon name="Back" size="xs" className="h-3.5 w-3.5" />
                <span>返回{listTitle}</span>
              </Surface>
            </div>
          )}
          {hasDetail ? (
            detailContent
          ) : (
            <Surface as="section" slot="card" radius="lg" className="flex min-h-[260px] w-full flex-col overflow-hidden">
              <EmptyState size="panel" icon={emptyIcon} label={emptyLabel} />
            </Surface>
          )}
        </div>
      )}
    </div>
  );
}
