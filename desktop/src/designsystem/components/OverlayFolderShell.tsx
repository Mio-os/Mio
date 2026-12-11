import type { ReactNode } from "react";
import { AppIcons } from "@/designsystem/icons/AppIcons";

export interface FolderTroughTab<T extends string> {
  value: T;
  label: string;
  icon?: ReactNode;
  badge?: number;
}

interface FolderTroughTabsProps<T extends string> {
  value: T;
  options: readonly FolderTroughTab<T>[];
  onChange: (next: T) => void;
}

/**
 * 文件夹顶栏右侧凹槽专用的大圆角胶囊切换组：
 * 选中态走 Mio 主题强调色，未选中态柔和融入凹槽，全程无刺眼悬停闪色。
 */
export function FolderTroughTabs<T extends string>({
  value,
  options,
  onChange,
}: FolderTroughTabsProps<T>) {
  return (
    <div className="flex items-center gap-2 overflow-x-auto py-0.5">
      {options.map((opt) => {
        const active = opt.value === value;
        return (
          <button
            key={opt.value}
            type="button"
            onClick={() => onChange(opt.value)}
            style={
              active
                ? {
                    boxShadow:
                      "0 6px 18px -8px color-mix(in srgb, var(--mio-accent) 65%, transparent)",
                  }
                : undefined
            }
            className={`mio-tactile inline-flex h-[38px] shrink-0 cursor-pointer select-none items-center gap-2 rounded-full px-4 text-[13px] transition-colors ${
              active
                ? "bg-[var(--mio-accent)] font-medium text-[var(--mio-accent-fg)]"
                : "bg-[color-mix(in_srgb,var(--mio-folder-sheet)_78%,transparent)] text-[var(--mio-text-muted)]"
            }`}
          >
            {opt.icon && <span className="shrink-0">{opt.icon}</span>}
            <span>{opt.label}</span>
            {typeof opt.badge === "number" && opt.badge > 0 && (
              <span
                className={`rounded-full px-1.5 py-0.5 font-mono text-[10.5px] leading-none ${
                  active
                    ? "bg-black/15 text-current"
                    : "bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]"
                }`}
              >
                {opt.badge}
              </span>
            )}
          </button>
        );
      })}
    </div>
  );
}

interface OverlayFolderShellProps {
  title: string;
  subtitle?: string;
  onBack: () => void;
  troughRight?: ReactNode;
  children: ReactNode;
}

/**
 * 全屏覆盖二级页公共底座（文件夹凸耳 + 同心圆形返回凹槽 + S 曲线反圆角过渡）。
 * 全程采用 Mio 主题语义变量（`--mio-folder-trough` / `--mio-folder-sheet`），
 * 自动适配亮暗模式与任意 M3 自定义主题，并保留 Tauri 顶部拖拽区。
 */
export function OverlayFolderShell({
  title,
  subtitle,
  onBack,
  troughRight,
  children,
}: OverlayFolderShellProps) {
  return (
    <div className="flex min-h-0 min-w-0 flex-1 flex-col overflow-hidden bg-[var(--mio-folder-trough)] px-3 pb-2.5 pt-2.5">
      {/* 顶部文件夹耳标与右侧凹槽栏（整条空白处保留 Tauri 窗口拖拽能力） */}
      <header
        data-tauri-drag-region
        className="relative z-10 flex h-[52px] shrink-0 select-none items-end justify-between gap-4"
      >
        {/* 左侧：圆形返回钮 + 同心圆弧凹槽 + 文件夹凸耳标题 + 柔顺 S 曲线过渡 */}
        <div className="relative flex h-[52px] shrink-0 items-stretch">
          <button
            type="button"
            onClick={onBack}
            aria-label="返回聊天"
            title="返回聊天"
            style={{ boxShadow: "var(--mio-shadow-card)" }}
            className="mio-tactile absolute left-[2px] top-[2px] z-20 inline-flex h-[38px] w-[38px] cursor-pointer items-center justify-center rounded-full bg-[var(--mio-folder-sheet)] text-[var(--mio-text)]"
          >
            <AppIcons.Back className="h-[19px] w-[19px]" />
          </button>

          {/* 左侧同心圆弧过渡（严格 5px 均匀气隙环绕返回圆钮，底部 1px 延伸防高分屏发丝缝） */}
          <svg
            aria-hidden="true"
            width="60"
            height="53"
            viewBox="0 0 60 53"
            className="-mb-[1px] shrink-0"
          >
            <path
              d="M 0 53 L 0 49 Q 0 45 6 45 L 21 45 A 24 24 0 0 0 45 21 L 45 15 A 15 15 0 0 1 60 0 L 60 53 Z"
              fill="var(--mio-folder-sheet)"
            />
          </svg>

          {/* 凸耳主体：自动贴合标题长度，顶部保留拖拽区 */}
          <div
            data-tauri-drag-region
            className="-mb-[1px] -ml-[1px] flex h-[53px] items-center gap-2.5 bg-[var(--mio-folder-sheet)] pl-2.5 pr-4"
          >
            <h1 className="m-0 whitespace-nowrap text-[20px] font-semibold tracking-tight text-[var(--mio-text)]">
              {title}
            </h1>
            {subtitle && (
              <span className="max-w-[180px] truncate text-[12px] text-[var(--mio-text-muted)]">
                {subtitle}
              </span>
            )}
          </div>

          {/* 右侧有机 S 曲线肩部（上下水平切线 C1 连续，无棱角） */}
          <svg
            aria-hidden="true"
            width="60"
            height="53"
            viewBox="0 0 60 53"
            className="-mb-[1px] -ml-[1px] shrink-0"
          >
            <path
              d="M 0 0 C 28 0, 26 52, 60 52 L 60 53 L 0 53 Z"
              fill="var(--mio-folder-sheet)"
            />
          </svg>
        </div>

        {/* 右侧凹槽操作胶囊区 */}
        {troughRight && (
          <div className="flex min-w-0 items-center pb-[9px] pr-2">{troughRight}</div>
        )}
      </header>

      {/* 文件夹卡纸正文区（无缝承接耳标，右上与底部大圆角收口，自带柔光接触影） */}
      <div
        style={{ boxShadow: "var(--mio-shadow-card)" }}
        className="relative flex min-h-0 flex-1 flex-col overflow-hidden rounded-b-[20px] rounded-tr-[24px] bg-[var(--mio-folder-sheet)]"
      >
        {children}
      </div>
    </div>
  );
}
