import { useState, type ImgHTMLAttributes, type ReactNode } from "react";

export interface ImageWithFallbackProps
  extends Omit<ImgHTMLAttributes<HTMLImageElement>, "src"> {
  /** 图片地址；为空或触发加载/解码失败时立刻卸载 `<img>` 并展示 `fallback`。 */
  src?: string | null;
  /** 图片地址为空或发生错误时的可读兜底 UI。 */
  fallback: ReactNode;
  /** 额外重置键（例如弹窗重新打开时的 `open` 标记），变化时自动清空先前的失败状态。 */
  resetKey?: string | number | boolean;
}

/**
 * 统一图片兜底原语（纯 `@/designsystem` 组件，零业务依赖）：
 * - 任一图片因 HTTP 异常或损坏字节解码失败触发 `onError` 时，立刻卸载损坏 `<img>`，杜绝原生破图图标滞留；
 * - 当 `src` 或 `resetKey` 变化（如切换图片源或重新打开预览弹窗）时在渲染期同步复位错误态并重挂 `<img>`；
 * - 严禁使用挂载期 `useEffect` 清空错误态，避免覆盖 `data:` URI 首帧在 passive effect 前触发的 `onError`。
 */
export function ImageWithFallback({
  src,
  fallback,
  resetKey,
  onError,
  alt = "",
  ...imgProps
}: ImageWithFallbackProps) {
  const cleanSrc = src?.trim() || "";
  const attemptKey = `${cleanSrc}\0${String(resetKey ?? "")}`;
  const [state, setState] = useState<{ attemptKey: string; failed: boolean }>({
    attemptKey,
    failed: false,
  });

  if (state.attemptKey !== attemptKey) {
    setState({ attemptKey, failed: false });
  }

  const hasFailed = state.attemptKey === attemptKey && state.failed;

  if (!cleanSrc || hasFailed) {
    return <>{fallback}</>;
  }

  return (
    <img
      key={attemptKey}
      {...imgProps}
      src={cleanSrc}
      alt={alt}
      onError={(e) => {
        setState((prev) =>
          prev.attemptKey === attemptKey ? { attemptKey, failed: true } : prev,
        );
        onError?.(e);
      }}
    />
  );
}
