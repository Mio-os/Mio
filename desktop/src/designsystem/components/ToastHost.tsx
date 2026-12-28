import { useEffect, useState } from "react";
import { createPortal } from "react-dom";
import { AppIcons } from "../icons/AppIcons";
import { Z_CLASS } from "../theme/layers";
import { IconButton } from "./IconButton";

export type ToastTone = "info" | "success" | "error";

export interface ToastItem {
  id: number;
  message: string;
  tone: ToastTone;
}

type Listener = (items: ToastItem[]) => void;

let seq = 0;
let queue: ToastItem[] = [];
const listeners = new Set<Listener>();

function emit() {
  const snap = [...queue];
  for (const fn of listeners) fn(snap);
}

/**
 * 全局轻量提示总线（对齐安卓 `AppSnackbarState`）：
 * 最多保留 3 条顶部居中提示，成功提示 2.4s 自动消隐，错误提示 4.5s 自动消隐，支持点击即消。
 */
export function showToast(message: string, tone: ToastTone = "info", durationMs?: number) {
  const clean = message.trim();
  if (!clean) return;
  const id = ++seq;
  queue = [...queue.slice(-2), { id, message: clean, tone }];
  emit();
  const ttl = durationMs ?? (tone === "error" ? 4500 : 2400);
  if (typeof window !== "undefined") {
    window.setTimeout(() => dismissToast(id), ttl);
  }
}

export function dismissToast(id: number) {
  const next = queue.filter((t) => t.id !== id);
  if (next.length === queue.length) return;
  queue = next;
  emit();
}

/** 挂在 `shell/AppShell` 根层的全局顶部居中通知宿主。 */
export function ToastHost() {
  const [items, setItems] = useState<ToastItem[]>(queue);

  useEffect(() => {
    listeners.add(setItems);
    return () => {
      listeners.delete(setItems);
    };
  }, []);

  if (items.length === 0 || typeof document === "undefined") return null;

  return createPortal(
    <div
      data-no-drag
      aria-live="polite"
      className={`pointer-events-none fixed inset-x-0 top-[calc(max(var(--mio-top-bar-inset),calc(var(--mio-safe-top)+var(--mio-control-h-lg)))+var(--mio-space-md))] ${Z_CLASS.toast} flex flex-col items-center gap-2 px-4`}
    >
      {items.map((item) => {
        const toneCls =
          item.tone === "error"
            ? "border-[var(--mio-danger)]/40 text-[var(--mio-danger)]"
            : item.tone === "success"
              ? "border-[var(--mio-accent)]/40 text-[var(--mio-text)]"
              : "text-[var(--mio-text)]";
        return (
          <div
            key={item.id}
            data-mio-toast={item.tone}
            onClick={() => dismissToast(item.id)}
            className={`mio-slot-float mio-pop-in pointer-events-auto flex max-w-[var(--mio-dialog-w-md)] cursor-pointer items-center gap-2 rounded-[var(--mio-radius-xl)] border-mio-hairline py-2 pl-4 pr-2 text-left text-mio-sm font-medium ${toneCls}`}
          >
            {item.tone === "success" && (
              <AppIcons.Copied className="h-3.5 w-3.5 shrink-0 text-[var(--mio-accent)]" />
            )}
            {item.tone === "error" && (
              <AppIcons.Close className="h-3.5 w-3.5 shrink-0 text-[var(--mio-danger)]" />
            )}
            <span className="line-clamp-3 min-w-0 flex-1 break-words">{item.message}</span>
            <IconButton
              label="关闭通知"
              size="sm"
              shape="circle"
              className="h-6 w-6 text-current opacity-70 hover:opacity-100"
              onClick={(e) => {
                e.stopPropagation();
                dismissToast(item.id);
              }}
            >
              <AppIcons.Close className="h-3.5 w-3.5" />
            </IconButton>
          </div>
        );
      })}
    </div>,
    document.body,
  );
}
