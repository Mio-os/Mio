import { useEffect, useRef, useState, type CSSProperties, type ReactNode } from "react";
import { AppIcon } from "../icons/AppIcon";
import { type AppIconName } from "../icons/AppIcons";
import { Z_CLASS } from "../core/layers";
import { Button } from "./Button";
import { EmptyState } from "./EmptyState";
import { MenuDivider } from "./OptionRow";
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

function scrollNearestScrollerToTop(el: HTMLElement | null): void {
  let node: HTMLElement | null = el?.parentElement ?? null;
  while (node) {
    const oy = getComputedStyle(node).overflowY;
    if ((oy === "auto" || oy === "scroll") && node.scrollHeight > node.clientHeight) {
      node.scrollTop = 0;
      return;
    }
    node = node.parentElement;
  }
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
  /** 左小栏宽度（px），默认 244px，宽屏支持边缘拖拽微调、双击复位 */
  leftWidth?: number;
  /** 移动端窄屏排布模式：`drill`（列表↔详情切换，默认）或 `stack`（上下同屏原地切换预览） */
  mobileLayout?: "drill" | "stack";
  /** `mobileLayout="stack"` 时上下顺序：`detail-first`（如桌宠预览在上、切换列表在下）或 `list-first` */
  mobileStackOrder?: "list-first" | "detail-first";
  /** 右侧详情正在异步加载中时保持详情屏不弹回列表 */
  detailPending?: boolean;
  /** 点列表头 `+ 新建/安装` 时是否禁止自动切入详情屏（如触发本地文件选择器） */
  suppressAutoDetailOnCreate?: boolean;
  /** 递增该信号可在移动端 `drill` 模式显式切入详情屏（如异步选文件预检完成后展示预览卡） */
  openDetailSignal?: number;
  /** 列表容器追加样式 */
  listBodyClassName?: string;
  className?: string;
}

/**
 * 全站唯一标准主从双栏骨架（对齐 Linear / macOS Settings 双栏范式）：
 * - 列表为空且无新建/详情内容时，自动收拢为单一完整空态卡片（图标徽标 + 居中「暂无」+ 可选新建 CTA），
 *   彻底杜绝左右两个空盒子对瞪与底边一高一矮的问题；
 * - 列表为空但正在新建第一条记录时，自动隐藏左侧空盒，让新建表单干净铺满主工作区；
 * - 宽屏左右双栏（支持边缘拖拽调宽）；窄屏支持 `drill`（列表↔详情，行尾操作按钮绝不误跳详情）与 `stack`（上下同屏即时切换）。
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
  mobileLayout = "drill",
  mobileStackOrder = "list-first",
  detailPending = false,
  suppressAutoDetailOnCreate = false,
  openDetailSignal = 0,
  listBodyClassName,
  className,
}: MasterDetailLayoutProps) {
  const rootRef = useRef<HTMLDivElement>(null);
  const [customLeftWidth, setCustomLeftWidth] = useState<number | null>(null);
  const [mobilePane, setMobilePane] = useState<"list" | "detail">("list");
  const isNarrow = useIsNarrowMasterDetail();
  const createAction = useSettingsCreateAction();
  const pendingCreateRef = useRef(false);
  const lastOpenDetailSignalRef = useRef(openDetailSignal);

  useEffect(() => {
    setCustomLeftWidth(null);
  }, [leftWidth]);

  const hasDetail = detailContent !== null && detailContent !== undefined && detailContent !== false;

  useEffect(() => {
    if (hasDetail) {
      pendingCreateRef.current = false;
      return;
    }
    if (mobilePane === "detail" && !detailPending && !pendingCreateRef.current) {
      setMobilePane("list");
    }
  }, [hasDetail, detailPending, mobilePane]);

  useEffect(() => {
    if (openDetailSignal > lastOpenDetailSignalRef.current) {
      if (isNarrow && mobileLayout === "drill") {
        setMobilePane("detail");
        scrollNearestScrollerToTop(rootRef.current);
      }
    }
    lastOpenDetailSignalRef.current = openDetailSignal;
  }, [openDetailSignal, isNarrow, mobileLayout]);

  const openMobileDetail = () => {
    setMobilePane("detail");
    scrollNearestScrollerToTop(rootRef.current);
  };

  const openMobileList = () => {
    pendingCreateRef.current = false;
    setMobilePane("list");
    scrollNearestScrollerToTop(rootRef.current);
  };

  const triggerCreate = () => {
    if (isNarrow && mobileLayout === "drill" && !suppressAutoDetailOnCreate) {
      pendingCreateRef.current = true;
      openMobileDetail();
    }
    createAction?.onClick();
  };

  if (listEmpty && !listTop) {
    if (!hasDetail) {
      const mergedEmptyAction =
        emptyAction || createAction ? (
          <div className="flex flex-wrap items-center justify-center gap-2">
            {emptyAction}
            {createAction && (
              <Button variant="primary" onClick={triggerCreate}>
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
          className={`flex min-h-[calc(var(--mio-touch-min)*6)] w-full flex-col overflow-hidden ${className ?? ""}`.trim()}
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
  const isMobileDrill = isNarrow && mobileLayout === "drill";
  const isMobileStack = isNarrow && mobileLayout === "stack";
  const showListPane = !isMobileDrill || (!hasDetail && !detailPending) || mobilePane === "list";
  const showDetailPane = !isMobileDrill || ((hasDetail || detailPending) && mobilePane === "detail");

  const listOrderClass =
    isMobileStack && mobileStackOrder === "detail-first" ? "order-2 md:order-1" : "order-1";
  const detailOrderClass =
    isMobileStack && mobileStackOrder === "detail-first" ? "order-1 md:order-2" : "order-2";

  return (
    <div
      ref={rootRef}
      style={style}
      className={`grid grid-cols-1 items-start gap-4 md:grid-cols-[var(--mio-md-left)_minmax(0,1fr)] ${className ?? ""}`}
    >
      {showListPane && (
        <div className={`relative min-w-0 md:sticky md:top-[var(--mio-settings-sticky-top,0px)] ${listOrderClass}`}>
          <Surface as="section" slot="card" radius="lg" className="flex min-w-0 flex-col overflow-hidden">
            <div className="flex min-h-mio-touch items-center justify-between gap-2 px-3.5 py-2">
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
            <MenuDivider className="my-0" />
            {listTop && (
              <>
                <div className="px-2.5 py-2">{listTop}</div>
                <MenuDivider className="my-0" />
              </>
            )}
            <div
              onClick={(e) => {
                if (!isMobileDrill) return;
                const target = e.target as HTMLElement | null;
                if (!target) return;
                if (target.closest("[data-list-trailing='true']")) return;
                if (target.closest("[data-list-row='true'], button, [role='button']")) {
                  openMobileDetail();
                }
              }}
              className={`mio-scroll-hidden flex flex-col gap-0.5 p-2 md:max-h-[calc(100dvh-var(--mio-top-bar-inset)-var(--mio-touch-min)*4-var(--mio-settings-sticky-top,0px))] md:overflow-y-auto ${listBodyClassName ?? ""}`}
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
        <div className={`min-w-0 ${detailOrderClass}`}>
          {isMobileDrill && (hasDetail || detailPending) && (
            <div className={`sticky top-[var(--mio-settings-sticky-top,0px)] ${Z_CLASS.content} mb-2.5 flex items-center py-0.5`}>
              <Button
                surfaceSlot="pill"
                pill
                onClick={openMobileList}
                className="h-mio-control-md px-3.5 text-mio-sm font-medium text-[var(--mio-text)]"
              >
                <AppIcon name="Back" size="xs" className="h-3.5 w-3.5" />
                <span>返回{listTitle}</span>
              </Button>
            </div>
          )}
          {hasDetail ? (
            detailContent
          ) : (
            <Surface as="section" slot="card" radius="lg" className="flex min-h-[calc(var(--mio-touch-min)*6)] w-full flex-col overflow-hidden">
              <EmptyState size="panel" icon={emptyIcon} label={emptyLabel} />
            </Surface>
          )}
        </div>
      )}
    </div>
  );
}
