/** 置顶时超长用户消息最多露出的底部高度（px），把主屏空间完整留给下方 AI 回复（对齐安卓 `TopStageMaxPeekDp = 120.dp`）。 */
export const TOP_STAGE_MAX_PEEK_PX = 120;

export interface TopStageLayoutSnapshot {
  viewportHeightPx: number;
  bottomPaddingPx: number;
  anchorTopPx: number | null;
  anchorNaturalHeightPx: number;
  lastRowTopPx: number | null;
  lastRowNaturalHeightPx: number;
  lastRowIsAnchor: boolean;
  overhangPx: number;
}

/**
 * 1:1 移植安卓 `feature/chat/message/TopStageAnchor.kt`：
 * 实现「发送后用户消息置顶 → 下方动态撑出一屏舞台让回复生长 → 回复撑满一屏后按 `autoScroll` 交棒」的 2×2 行为矩阵。
 * - `minHeight` 直接作用在最后一条消息容器上，流式吐字与思考展开/收起同帧生效，收起绝不塌底；
 * - 兼容乐观用户消息（`optimistic-*`）无缝升格为真实落库消息 ID，零闪烁、零掉底。
 */
export class TopStageAnchor {
  messageId: string | null = null;
  lastRowMinHeightPx = 0;
  programmaticScrolling = false;
  pinned = false;
  anchorNaturalHeightPx = 0;
  anchorOffsetPx = 0;
  lastRowNaturalHeightPx = 0;

  private cachedOtherHeightPx: number | null = null;
  private cachedStageHeightPx = 0;

  get isActive(): boolean {
    return this.messageId !== null || this.lastRowMinHeightPx > 0;
  }

  /** 开启新一轮置顶：给足一整屏舞台高度，确保容器有足够滚动行程把新发用户消息顶到视口顶边。 */
  beginPin(targetMessageId: string, stageHeightPx: number): void {
    if (targetMessageId !== this.messageId) {
      this.anchorNaturalHeightPx = 0;
    }
    const stage = Math.max(0, Math.round(stageHeightPx));
    this.messageId = targetMessageId;
    this.anchorOffsetPx = 0;
    this.cachedOtherHeightPx = null;
    this.cachedStageHeightPx = stage;
    this.lastRowNaturalHeightPx = 0;
    this.pinned = false;
    this.programmaticScrolling = true;
    this.lastRowMinHeightPx = stage;
  }

  /** 乐观用户消息升格为真实落库 ID 时原位承接，不丢失舞台高度与置顶态。 */
  adoptMessageId(nextMessageId: string): void {
    if (this.messageId && this.messageId !== nextMessageId) {
      this.messageId = nextMessageId;
    }
  }

  computeAnchorOffset(fallbackHeightPx: number, peekMaxPx = TOP_STAGE_MAX_PEEK_PX): number {
    if (peekMaxPx <= 0) {
      this.anchorOffsetPx = 0;
      return 0;
    }
    const measured = this.anchorNaturalHeightPx > 0 ? this.anchorNaturalHeightPx : fallbackHeightPx;
    const next = Math.max(0, Math.round(measured - peekMaxPx));
    this.anchorOffsetPx = next;
    return next;
  }

  /** 布局期同帧解析末行最小高度：锚点自身成末行时撑满整屏，回复入列后立即扣除锚点到末行的距离。 */
  minHeightForLastRow(lastRowMessageId: string | null): number {
    if (!this.isActive) return 0;
    if (!lastRowMessageId) return this.lastRowMinHeightPx;
    const neededHeight = Math.max(0, this.cachedStageHeightPx + this.anchorOffsetPx);
    if (lastRowMessageId === this.messageId) {
      return neededHeight > 0 ? neededHeight : this.lastRowMinHeightPx;
    }
    if (this.cachedOtherHeightPx !== null && neededHeight > 0) {
      return Math.max(0, neededHeight - this.cachedOtherHeightPx);
    }
    return this.lastRowMinHeightPx;
  }

  finishProgrammaticScroll(targetMessageId: string, userInterrupted: boolean): void {
    this.programmaticScrolling = false;
    if (!userInterrupted && this.messageId === targetMessageId) {
      this.pinned = true;
    }
  }

  /** 用户手动滑动/阅读打断：立即放权绝不抢回顶线，但保留 `lastRowMinHeightPx` 防止折叠塌陷。 */
  unpin(): void {
    if (this.programmaticScrolling) return;
    this.pinned = false;
  }

  /** 切会话 / 关掉置顶开关：彻底清场。 */
  clear(): void {
    this.messageId = null;
    this.lastRowMinHeightPx = 0;
    this.programmaticScrolling = false;
    this.pinned = false;
    this.anchorNaturalHeightPx = 0;
    this.anchorOffsetPx = 0;
    this.lastRowNaturalHeightPx = 0;
    this.cachedOtherHeightPx = null;
    this.cachedStageHeightPx = 0;
  }

  /** 当前是否仍处于舞台未满屏保护期（阻止流式首块被 `use-stick-to-bottom` 提前拽底）。 */
  holdsTailInStage(overhangPx: number): boolean {
    if (this.programmaticScrolling) return true;
    if (!this.pinned) return false;
    if (this.lastRowNaturalHeightPx > 0 && this.lastRowNaturalHeightPx <= this.lastRowMinHeightPx) {
      return true;
    }
    return overhangPx <= 1.5;
  }

  /** 刷新几何并判溢出：返回 `lastRowMinHeightPx` 是否变化（需要同步到 DOM 样式）。 */
  onLayout(snap: TopStageLayoutSnapshot): { minHeightChanged: boolean; overflowed: boolean } {
    if (!this.isActive) return { minHeightChanged: false, overflowed: false };
    const prevMin = this.lastRowMinHeightPx;
    const stageHeight = Math.max(0, Math.round(snap.viewportHeightPx - snap.bottomPaddingPx));
    this.cachedStageHeightPx = stageHeight;
    if (snap.anchorNaturalHeightPx > 0) {
      this.anchorNaturalHeightPx = Math.round(snap.anchorNaturalHeightPx);
    }
    if (snap.lastRowNaturalHeightPx > 0) {
      this.lastRowNaturalHeightPx = Math.round(snap.lastRowNaturalHeightPx);
    }

    const desiredOffset = this.computeAnchorOffset(snap.anchorNaturalHeightPx);
    const neededHeight = stageHeight + desiredOffset;

    if (snap.lastRowIsAnchor) {
      this.lastRowMinHeightPx = neededHeight;
    } else {
      if (snap.anchorTopPx !== null && snap.lastRowTopPx !== null) {
        const other = Math.max(0, Math.round(snap.lastRowTopPx - snap.anchorTopPx));
        this.cachedOtherHeightPx = other;
        this.lastRowMinHeightPx = Math.max(0, neededHeight - other);
      } else if (this.cachedOtherHeightPx !== null) {
        this.lastRowMinHeightPx = Math.max(0, neededHeight - this.cachedOtherHeightPx);
      }
    }

    let overflowed = false;
    if (this.pinned && !this.programmaticScrolling) {
      const genuinelyOverflowed =
        snap.overhangPx > 1.5 &&
        (this.lastRowNaturalHeightPx === 0 ||
          this.lastRowNaturalHeightPx > this.lastRowMinHeightPx + 1);
      if (genuinelyOverflowed) {
        this.pinned = false;
        overflowed = true;
      }
    }

    return {
      minHeightChanged: prevMin !== this.lastRowMinHeightPx,
      overflowed,
    };
  }
}
