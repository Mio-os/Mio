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
    if (overhangPx <= this.attachBandPx) {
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

registerNodeScopeReset(() => {
  savedScrollMap.clear();
});
