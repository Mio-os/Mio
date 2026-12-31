import { Component, type ErrorInfo, type ReactNode } from "react";
import { AppIcons } from "../icons/AppIcons";
import { Button } from "./Button";
import { Surface } from "./Surface";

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
    const body = (
      <>
        <Surface
          as="span"
          slot="snackbarError"
          radius="pill"
          className="inline-flex h-mio-control-lg w-mio-control-lg items-center justify-center text-[var(--mio-danger)]"
        >
          <AppIcons.Permission className="h-mio-icon-lg w-mio-icon-lg" />
        </Surface>
        <div className="text-mio-md font-semibold text-[var(--mio-text)]">页面渲染发生异常</div>
        <Surface
          slot="dialogInset"
          radius="sm"
          className="max-w-[var(--mio-dialog-w-md)] break-all px-mio-compact py-mio-sm font-mono text-mio-sm text-[var(--mio-text-muted)]"
        >
          {error.message || String(error)}
        </Surface>
        <Button variant="primary" size="sm" pill onClick={this.handleReset}>
          <AppIcons.Refresh className="h-mio-icon-xs w-mio-icon-xs" />
          <span>重试</span>
        </Button>
      </>
    );

    if (compact) {
      return (
        <Surface
          slot="card"
          radius="lg"
          className="flex flex-col items-center justify-center gap-mio-compact p-mio-2xl text-center"
        >
          {body}
        </Surface>
      );
    }

    return (
      <Surface
        slot="dialogSurface"
        radius="none"
        className="flex h-full w-full flex-col items-center justify-center gap-mio-compact p-mio-2xl text-center text-[var(--mio-text)]"
      >
        {body}
      </Surface>
    );
  }
}
