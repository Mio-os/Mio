import { useEffect, useState, type ReactNode } from "react";
import { useStylePackMotion } from "../theme/stylePackContext";

export interface ContentRevealProps {
  visible: boolean;
  /** 收起动画结束后是否卸载重内容（对齐安卓 `ContentReveal(releaseWhenClosed)`）。 */
  releaseWhenClosed?: boolean;
  className?: string;
  innerClassName?: string;
  children: ReactNode;
}

const COLLAPSE_CLEANUP_MS = 260;

/**
 * 公共平滑高度揭示容器（对齐安卓 `client:contentui/ContentReveal.kt`）：
 * - 顶边钉死，展开从首行向下平滑揭示（零单帧硬塞 DOM 突跳）；
 * - 展开稳态后自动放开 `overflow`（允许内部焦点环/气泡正常露出），收起期自动裁剪；
 * - 支持 `releaseWhenClosed` 在收起结束后释放深层 DOM，兼顾性能与顺滑手感；
 * - 在 `paradigm === "instant"` 或 `data-motion-mode="instant"` 下同步直达稳态/立即卸载，零 rAF 与定时器停滞。
 */
export function ContentReveal({
  visible,
  releaseWhenClosed = false,
  className = "",
  innerClassName = "",
  children,
}: ContentRevealProps) {
  const motion = useStylePackMotion();
  const [rendered, setRendered] = useState(visible);
  const [openVisual, setOpenVisual] = useState(visible);
  const [settledOpen, setSettledOpen] = useState(visible);

  useEffect(() => {
    const isInstant =
      motion.paradigm === "instant" ||
      (typeof document !== "undefined" &&
        document.documentElement.dataset.motionMode === "instant");

    if (visible) {
      setRendered(true);
      if (isInstant) {
        setOpenVisual(true);
        setSettledOpen(true);
        return;
      }
      setSettledOpen(false);
      // 双帧确保刚挂载的 0fr → 1fr 过渡能被浏览器平滑插值（即使初始未渲染也能顺滑展开）
      let raf2 = 0;
      const raf1 = window.requestAnimationFrame(() => {
        raf2 = window.requestAnimationFrame(() => {
          setOpenVisual(true);
        });
      });
      const settleTimer = window.setTimeout(() => setSettledOpen(true), COLLAPSE_CLEANUP_MS);
      return () => {
        window.cancelAnimationFrame(raf1);
        if (raf2) window.cancelAnimationFrame(raf2);
        window.clearTimeout(settleTimer);
      };
    }

    setSettledOpen(false);
    setOpenVisual(false);
    if (!releaseWhenClosed) return;
    if (isInstant) {
      setRendered(false);
      return;
    }
    const timer = window.setTimeout(() => {
      setRendered(false);
    }, COLLAPSE_CLEANUP_MS);
    return () => window.clearTimeout(timer);
  }, [visible, releaseWhenClosed, motion.paradigm]);

  if (!rendered && !visible) {
    return null;
  }

  return (
    <div
      data-reveal-open={openVisual ? "true" : "false"}
      aria-hidden={!visible}
      inert={!visible || undefined}
      onTransitionEnd={(e) => {
        if (e.target !== e.currentTarget || e.propertyName !== "grid-template-rows") return;
        if (visible) {
          setSettledOpen(true);
        } else if (releaseWhenClosed) {
          setRendered(false);
        }
      }}
      className={`grid transition-[grid-template-rows,opacity,visibility] duration-mio-normal ease-mio-out ${
        openVisual
          ? "visible grid-rows-[1fr] opacity-100"
          : "invisible pointer-events-none grid-rows-[0fr] opacity-0"
      } ${className}`}
    >
      <div className={`min-h-0 ${settledOpen ? "overflow-visible" : "overflow-hidden"} ${innerClassName}`}>
        {children}
      </div>
    </div>
  );
}
