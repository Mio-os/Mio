import { useEffect, useState } from "react";
import { useStylePackComposite } from "../core/stylePackContext";

export type ToastTone = "info" | "success" | "error";

export interface ToastItem {
  id: number;
  message: string;
  tone: ToastTone;
}

export interface ToastHostSlotProps {
  items: readonly ToastItem[];
  onDismiss: (id: number) => void;
}

type Listener = (items: ToastItem[]) => void;

let seq = 0;
let queue: ToastItem[] = [];
const timers = new Map<number, number>();
const listeners = new Set<Listener>();

function emit() {
  const snap = [...queue];
  for (const fn of listeners) fn(snap);
}

/**
 * 全局轻量提示总线（对齐安卓 `AppSnackbarState`）：
 * 最多保留 3 条提示，成功提示 2.4s 自动消隐，错误提示 4.5s 自动消隐，支持点击即消；
 * 队列与定时器严格保留在 L2A 无头层，切包仅切换视觉渲染槽 `StylePack.composites.ToastHost`。
 */
export function showToast(message: string, tone: ToastTone = "info", durationMs?: number) {
  const clean = message.trim();
  if (!clean) return;
  const id = ++seq;
  const evicted = queue.length >= 3 ? queue.slice(0, queue.length - 2) : [];
  for (const item of evicted) {
    const timer = timers.get(item.id);
    if (timer !== undefined && typeof window !== "undefined") {
      window.clearTimeout(timer);
      timers.delete(item.id);
    }
  }
  queue = [...queue.slice(-2), { id, message: clean, tone }];
  emit();
  const ttl = durationMs ?? (tone === "error" ? 4500 : 2400);
  if (typeof window !== "undefined") {
    const timer = window.setTimeout(() => {
      timers.delete(id);
      dismissToast(id);
    }, ttl);
    timers.set(id, timer);
  }
}

export function dismissToast(id: number) {
  const timer = timers.get(id);
  if (timer !== undefined && typeof window !== "undefined") {
    window.clearTimeout(timer);
    timers.delete(id);
  }
  const next = queue.filter((t) => t.id !== id);
  if (next.length === queue.length) return;
  queue = next;
  emit();
}

/** 挂在 `shell/AppShell` 根层的全局通知宿主纯派发门面（直调当前激活 `StylePack.composites.ToastHost`，切包不丢队列）。 */
export function ToastHost() {
  const [items, setItems] = useState<ToastItem[]>(() => [...queue]);
  const Impl = useStylePackComposite("ToastHost");

  useEffect(() => {
    setItems([...queue]);
    listeners.add(setItems);
    return () => {
      listeners.delete(setItems);
    };
  }, []);

  return <Impl items={items} onDismiss={dismissToast} />;
}
