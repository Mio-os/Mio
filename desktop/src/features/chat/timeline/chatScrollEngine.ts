import { registerNodeScopeReset } from "@/store/nodeScopeReset";

/** 对齐安卓 FollowState 滞回带：用户向上离底 > 28px 脱跟，滑回 <= 12px 静默复跟。 */
export const DISENGAGE_THRESHOLD_PX = 28;
export const REENGAGE_THRESHOLD_PX = 12;
export const SETTLE_OVERHANG_PX = 1.5;

export type FollowStatus =
  | { kind: "following" }
  | {
      kind: "detached";
      /** 显式阅读态（选字 / 切版本 / 摘要 / A2UI / 预览）：布局收缩也不自动复跟。 */
      explicit: boolean;
      /** 刚点开思考/工具卡、卡片尚未撑破视口前为 true，防止点击首帧 overhang<=1px 被立刻复跟。 */
      awaitingGrowth: boolean;
    };

/**
 * 1:1 移植安卓 `feature/chat/message/FollowState.kt`：
 * 跟随是用户意图，内容自身增高绝不能改写意图；手动展开与显式阅读必须在布局变化前先挂免拽牌。
 */
export class FollowState {
  private _status: FollowStatus;
  private readonly detachBandPx: number;
  private readonly attachBandPx: number;

  constructor(
    initialFollowing = true,
    detachBandPx = DISENGAGE_THRESHOLD_PX,
    attachBandPx = REENGAGE_THRESHOLD_PX,
  ) {
    this._status = initialFollowing
      ? { kind: "following" }
      : { kind: "detached", explicit: false, awaitingGrowth: false };
    this.detachBandPx = detachBandPx;
    this.attachBandPx = attachBandPx;
  }

  get status(): FollowStatus {
    return this._status;
  }

  get isFollowing(): boolean {
    return this._status.kind === "following";
  }

  get isExplicitReading(): boolean {
    return this._status.kind === "detached" && this._status.explicit;
  }

  /** 显式阅读入口（切版本 / 划词选字 / 摘要 / A2UI / 预览 / 编辑）：锁定不自动拽底。 */
  holdRead(): boolean {
    const changed = !this.isExplicitReading;
    this._status = { kind: "detached", explicit: true, awaitingGrowth: false };
    return changed;
  }

  /** 手动展开思考/工具卡前同步暂停跟底，让正向列表自然向下生长、标题行纹丝不动。 */
  pauseForExpansion(): boolean {
    if (!this.isFollowing) return false;
    this._status = { kind: "detached", explicit: false, awaitingGrowth: true };
    return true;
  }

  /** 手动收起思考/工具卡：若非显式阅读且底边已落回视口底带内（包括短会话未溢出场景），静默复跟。 */
  onManualCollapse(overhangPx: number): boolean {
    if (this._status.kind !== "detached" || this._status.explicit) return false;
    if (overhangPx <= SETTLE_OVERHANG_PX) {
      this._status = { kind: "following" };
      return true;
    }
    return false;
  }

  /** 布局尺寸变化回调（仅观察尾距，非显式阅读在收起缩回底带后静默复跟，绝不补滚跳动）。 */
  onLayout(overhangPx: number): boolean {
    if (this._status.kind !== "detached") return false;
    if (this._status.explicit) return false;
    if (this._status.awaitingGrowth) {
      if (overhangPx > SETTLE_OVERHANG_PX) {
        this._status = { kind: "detached", explicit: false, awaitingGrowth: false };
      }
      return false;
    }
    if (overhangPx <= SETTLE_OVERHANG_PX) {
      this._status = { kind: "following" };
      return true;
    }
    return false;
  }

  /** 真实用户滚动（滚轮 / 拖滚动条 / 触摸滑动）才允许改变意图。 */
  onUserScroll(overhangPx: number, away: boolean): boolean {
    const prevFollowing = this.isFollowing;
    if (!away && overhangPx <= this.attachBandPx) {
      this._status = { kind: "following" };
    } else if (away && overhangPx > this.detachBandPx) {
      this._status = { kind: "detached", explicit: false, awaitingGrowth: false };
    }
    return prevFollowing !== this.isFollowing;
  }

  /** 显式回底（点击回底按钮 / 发送新消息且自动滚动开启）：立即复跟。 */
  follow(): boolean {
    const changed = !this.isFollowing;
    this._status = { kind: "following" };
    return changed;
  }

  /** 脱离跟底（恢复历史中段 / 自动滚动关闭）。 */
  startDetached(): boolean {
    const cur = this._status;
    const changed = cur.kind === "following" || cur.explicit || cur.awaitingGrowth;
    this._status = { kind: "detached", explicit: false, awaitingGrowth: false };
    return changed;
  }
}

/** 按会话保存的滚动读位（对齐安卓 `SavedScroll.kt` / `SavedScrollStore.kt`）。 */
export type SavedScrollPosition =
  | { kind: "bottom" }
  | { kind: "anchor"; messageId: string; offsetPx: number };

const MAX_SAVED_SESSIONS = 64;
const savedScrollMap = new Map<string, SavedScrollPosition>();

export function readSavedScroll(sessionId: string | null | undefined): SavedScrollPosition | null {
  if (!sessionId) return null;
  return savedScrollMap.get(sessionId) ?? null;
}

export function writeSavedScroll(
  sessionId: string | null | undefined,
  pos: SavedScrollPosition,
): void {
  if (!sessionId) return;
  if (savedScrollMap.has(sessionId)) {
    savedScrollMap.delete(sessionId);
  }
  savedScrollMap.set(sessionId, pos);
  if (savedScrollMap.size > MAX_SAVED_SESSIONS) {
    const oldest = savedScrollMap.keys().next().value;
    if (oldest) savedScrollMap.delete(oldest);
  }
}

export function clearAllSavedScrolls(): void {
  savedScrollMap.clear();
}

export const SAVED_BOTTOM_BAND_PX = 8;
export const SCROLL_END_SAFETY_MS = 220;

export function getOverhangPx(el: HTMLElement): number {
  return Math.max(0, el.scrollHeight - el.scrollTop - el.clientHeight);
}

function escapeAttrValue(val: string): string {
  if (typeof CSS !== "undefined" && typeof CSS.escape === "function") {
    return CSS.escape(val);
  }
  return val.replace(/["\\]/g, "\\$&");
}

export function findMessageRow(container: HTMLElement, messageId: string): HTMLElement | null {
  // 优先逆序直扫直接子行（不钻入气泡内 Shiki/KaTeX/Markdown 庞大 DOM 子树），避免 ResizeObserver 每帧 O(DOM节点数) 遍历。
  const children = container.children;
  for (let i = children.length - 1; i >= 0; i--) {
    const child = children[i] as HTMLElement;
    if (child.dataset?.messageId === messageId) return child;
  }
  if (children.length === 1) {
    const inner = children[0].children;
    for (let i = inner.length - 1; i >= 0; i--) {
      const row = inner[i] as HTMLElement;
      if (row.dataset?.messageId === messageId) return row;
    }
  }
  return container.querySelector<HTMLElement>(`[data-message-id="${escapeAttrValue(messageId)}"]`);
}

export function scrollContainerTo(el: HTMLElement, top: number, behavior: ScrollBehavior): void {
  if (typeof el.scrollTo === "function") {
    el.scrollTo({ top, behavior });
  } else {
    el.scrollTop = top;
  }
}

/**
 * 在滚动稳定（`scrollend` / 220ms 防抖安全网 / 卸载切换收尾）时采样当前视口锚点并落盘；
 * 若传入 `allowedMessageIds`，则仅当 DOM 行归属该会话时写入，杜绝切会话瞬态串写。
 */
export function recordSessionScrollFor(
  targetSessionId: string | null,
  el: HTMLElement,
  allowedMessageIds?: ReadonlySet<string>,
): void {
  if (!targetSessionId || el.clientHeight === 0) return;
  if (getOverhangPx(el) <= SAVED_BOTTOM_BAND_PX) {
    if (allowedMessageIds) {
      const firstRow = el.querySelector<HTMLElement>("[data-message-id]");
      const firstId = firstRow?.dataset.messageId;
      if (!firstId || !allowedMessageIds.has(firstId)) return;
    }
    writeSavedScroll(targetSessionId, { kind: "bottom" });
    return;
  }
  const rows = el.querySelectorAll<HTMLElement>("[data-message-id]");
  const containerTop = el.getBoundingClientRect().top;
  for (const row of rows) {
    const rect = row.getBoundingClientRect();
    if (rect.bottom > containerTop + 8) {
      const mid = row.dataset.messageId;
      if (mid && (!allowedMessageIds || allowedMessageIds.has(mid))) {
        writeSavedScroll(targetSessionId, {
          kind: "anchor",
          messageId: mid,
          offsetPx: Math.round(containerTop - rect.top),
        });
      }
      return;
    }
  }
}

/**
 * 滚动锚点落盘调度器（原生 `scrollend` + 220ms 防抖安全网 + 全路径统一会话所有权守卫）：
 * - 活跃滚动期间零 `querySelectorAll` / `getBoundingClientRect`；
 * - 每次 `scroll` 标记脏态并重置 220ms 安全网定时器；原生 `scrollend` 触发时立即取消定时器并冲刷一次；
 * - 任意冲刷入口（`scrollend` / 安全网定时器 / 节点卸载 / 切会话 / 隐藏页签）均强校验 `dirty` 与 `ownedMessageIds`。
 */
export class ScrollAnchorTracker {
  private committedSessionId: string | null;
  private ownedSessionId: string | null = null;
  private ownedMessageIds: ReadonlySet<string> = new Set();
  private dirty = false;
  private safetyTimerId: number | null = null;
  private attachedEl: HTMLDivElement | null = null;
  private scrollEndHandler: (() => void) | null = null;

  constructor(initialSessionId: string | null) {
    this.committedSessionId = initialSessionId;
  }

  clearTimer(): void {
    if (this.safetyTimerId !== null) {
      window.clearTimeout(this.safetyTimerId);
      this.safetyTimerId = null;
    }
  }

  markDirty(): void {
    this.dirty = true;
    this.clearTimer();
    this.safetyTimerId = window.setTimeout(() => {
      this.safetyTimerId = null;
      this.flush();
    }, SCROLL_END_SAFETY_MS);
  }

  beginSession(sessionId: string | null): () => void {
    this.committedSessionId = sessionId;
    this.clearTimer();
    this.dirty = false;
    return () => {
      this.flush(this.attachedEl, sessionId);
    };
  }

  syncOwnedMessages(
    sessionId: string | null,
    loading: boolean,
    messageIds: readonly string[],
  ): void {
    if (loading || sessionId !== this.committedSessionId) return;
    this.ownedSessionId = sessionId;
    this.ownedMessageIds = new Set(messageIds);
  }

  attachElement(node: HTMLDivElement | null): void {
    if (this.attachedEl && this.attachedEl !== node) {
      this.flush(this.attachedEl);
      if (this.scrollEndHandler) {
        this.attachedEl.removeEventListener("scrollend", this.scrollEndHandler);
      }
      this.attachedEl = null;
      this.scrollEndHandler = null;
    }
    if (node && this.attachedEl !== node) {
      const handler = () => {
        this.flush(node);
      };
      node.addEventListener("scrollend", handler, { passive: true });
      this.attachedEl = node;
      this.scrollEndHandler = handler;
    }
  }

  flush(
    el: HTMLElement | null = this.attachedEl,
    targetSessionId: string | null = this.committedSessionId,
  ): void {
    this.clearTimer();
    if (!this.dirty) return;
    this.dirty = false;
    if (!el || !targetSessionId) return;
    if (this.ownedSessionId !== targetSessionId || this.ownedMessageIds.size === 0) return;
    recordSessionScrollFor(targetSessionId, el, this.ownedMessageIds);
  }

  dispose(): void {
    this.flush();
    if (this.attachedEl && this.scrollEndHandler) {
      this.attachedEl.removeEventListener("scrollend", this.scrollEndHandler);
    }
    this.attachedEl = null;
    this.scrollEndHandler = null;
  }
}

registerNodeScopeReset(() => {
  savedScrollMap.clear();
});
