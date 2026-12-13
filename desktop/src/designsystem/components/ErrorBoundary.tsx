import { Component, type ErrorInfo, type ReactNode } from "react";
import { AppIcons } from "../icons/AppIcons";

interface ErrorBoundaryProps {
  /** 传入作用域键（如当前设置页 ID），切换页签时自动重置异常态。 */
  resetKey?: string;
  /** 紧凑模式用于嵌入子页卡片；默认用于根级兜底防全屏纯色崩溃。 */
  compact?: boolean;
  children: ReactNode;
}

interface ErrorBoundaryState {
  error: Error | null;
}

/**
 * 统一 React 渲染异常边界：捕获任意子组件渲染异常，避免单个子页故障导致整窗变纯色不可交互。
 */
export class ErrorBoundary extends Component<ErrorBoundaryProps, ErrorBoundaryState> {
  state: ErrorBoundaryState = { error: null };

  static getDerivedStateFromError(error: Error): ErrorBoundaryState {
    return { error };
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    console.error("[Mio ErrorBoundary]", error, info.componentStack);
  }

  componentDidUpdate(prevProps: ErrorBoundaryProps) {
    if (this.state.error && prevProps.resetKey !== this.props.resetKey) {
      this.setState({ error: null });
    }
  }

  private handleReset = () => {
    this.setState({ error: null });
  };

  render() {
    const { error } = this.state;
    if (!error) return this.props.children;

    const { compact } = this.props;
    return (
      <div
        className={`flex flex-col items-center justify-center gap-3 text-center ${
          compact
            ? "mio-slot-card rounded-[var(--mio-radius-lg)] border-[var(--mio-danger)]/30 p-8"
            : "h-full w-full bg-[var(--mio-bg)] p-8 text-[var(--mio-text)]"
        }`}
      >
        <div className="inline-flex h-11 w-11 items-center justify-center rounded-full bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]">
          <AppIcons.Permission className="h-5 w-5" />
        </div>
        <div className="text-[14.5px] font-semibold text-[var(--mio-text)]">页面渲染发生异常</div>
        <div className="max-w-[460px] break-all rounded-[var(--mio-radius-sm)] bg-[var(--mio-surface-container)] px-3 py-2 font-mono text-[12px] text-[var(--mio-text-muted)]">
          {error.message || String(error)}
        </div>
        <button
          type="button"
          onClick={this.handleReset}
          className="mio-tactile inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-full bg-[var(--mio-accent)] px-4 text-[12.5px] font-medium text-[var(--mio-accent-fg)]"
        >
          <AppIcons.Refresh className="h-3.5 w-3.5" />
          <span>重试</span>
        </button>
      </div>
    );
  }
}
