import { useRef, type ReactNode, type RefObject } from "react";
import { resolveStyleKit } from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";
import { PageColumnResizeHandles } from "./PageColumnResizeHandles";

export interface PageStageShellProps {
  children: ReactNode;
  /** 可选额外外层引用（如设置页需要在切分栏时重置滚动位置） */
  scrollRef?: RefObject<HTMLDivElement | null>;
  /** 滚动区顶部避让样式（默认避让 `--mio-top-bar-inset`） */
  scrollMarginTopClassName?: string;
  /** 是否允许内容穿透到顶栏悬浮岛下方（默认跟随当前骨相 `chromeBlurTarget === "live_content"`） */
  bleedUnderTopChrome?: boolean;
  /** 是否启用顶部 14px 滚动羽化遮罩（含吸顶栏的页面可关闭以免遮罩裁切吸顶条上边） */
  topFade?: boolean;
  /** 滚动区外层内边距与滚动样式覆写 */
  scrollClassName?: string;
  /** 居中内容列追加样式（默认 `gap-5`） */
  contentClassName?: string;
  /** 列宽拖拽手柄容器左右内边距样式 */
  resizePadClassName?: string;
  /** 列宽拖拽手柄左右内边距总像素（用于对齐列外缘） */
  resizeHorizontalPadPx?: number;
}

/**
 * 全站标准页面滚动舞台外壳（统一承接 主页 / 创作库 / 伙伴 / 设置工作区）：
 * 一次收口顶部避让 `--mio-top-bar-inset`、预留滚动条防抖、顶部微羽化遮罩、
 * `--mio-page-column` 最大列宽与左右对称拖拽调宽手柄，改一处即联动四大页面。
 */
export function PageStageShell({
  children,
  scrollRef: externalScrollRef,
  scrollMarginTopClassName = "mt-[var(--mio-top-bar-inset)]",
  bleedUnderTopChrome,
  topFade = true,
  scrollClassName = "px-3.5 pb-8 pt-3 sm:pl-7 sm:pr-mio-2xl sm:pt-4",
  contentClassName = "gap-5",
  resizePadClassName = "px-7",
  resizeHorizontalPadPx = 56,
}: PageStageShellProps) {
  const styleKitId = useThemeStore((s) => s.styleKitId);
  const isLiveContent = resolveStyleKit(styleKitId).chromeBlurTarget === "live_content";
  const effectiveBleed = bleedUnderTopChrome ?? isLiveContent;
  const effectiveTopFade = effectiveBleed ? false : topFade;
  const effectiveScrollMarginTop = effectiveBleed ? "" : scrollMarginTopClassName;
  const effectiveScrollClassName = effectiveBleed
    ? `${scrollClassName.replace(/(?:^|\s)(?:[a-z0-9]+:)?pt-[^\s]+/g, " ").replace(/\s+/g, " ").trim()} pt-[calc(var(--mio-top-bar-inset)+var(--mio-space-lg))]`
    : scrollClassName;
  const stageRef = useRef<HTMLDivElement>(null);
  const internalScrollRef = useRef<HTMLDivElement>(null);
  const effectiveScrollRef = externalScrollRef ?? internalScrollRef;

  return (
    <div ref={stageRef} className="relative flex min-h-0 min-w-0 flex-1 flex-col overflow-hidden">
      <div
        ref={effectiveScrollRef}
        className={`mio-scroll-reserved ${effectiveTopFade ? "mio-scroll-top-fade" : ""} ${effectiveScrollMarginTop} min-h-0 min-w-0 flex-1 ${effectiveScrollClassName}`.trim()}
      >
        <div
          className={`mx-auto flex w-full max-w-[var(--mio-page-column)] flex-col ${contentClassName}`.trim()}
        >
          {children}
        </div>
      </div>

      <PageColumnResizeHandles
        stageRef={stageRef}
        scrollElementRef={effectiveScrollRef}
        padClassName={resizePadClassName}
        horizontalPadPx={resizeHorizontalPadPx}
      />
    </div>
  );
}
