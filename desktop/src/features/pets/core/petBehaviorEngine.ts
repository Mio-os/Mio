import type { PetClipId, PetContentInsets, PetFacing } from "./petPackSpec";

export type PetAgentMood = "idle" | "thinking" | "working" | "waiting" | "done" | "error";
export type PetEdge = "left" | "right";

export interface PetBubbleMessage {
  text: string;
  clickable: boolean;
  expiresAtMs: number | null;
}

export interface PetBehaviorSnapshot {
  x: number;
  y: number;
  clipId: PetClipId;
  facing: PetFacing;
  tiltDeg: number;
  scaleX: number;
  scaleY: number;
  peekingEdge: PetEdge | null;
  bubble: PetBubbleMessage | null;
}

interface Bounds {
  minX: number;
  maxX: number;
  minY: number;
  maxY: number;
}

type Mode =
  | { kind: "idle"; untilMs: number }
  | { kind: "walk"; dir: -1 | 1; untilMs: number; manual?: boolean }
  | { kind: "climb"; edge: PetEdge; dirY: -1 | 1; untilMs: number; manual?: boolean }
  | { kind: "peek"; edge: PetEdge }
  | { kind: "drag"; tiltDeg: number }
  | { kind: "fling"; vx: number; vy: number }
  | { kind: "action"; clip: PetClipId; untilMs: number }
  | { kind: "agentBurst"; clip: PetClipId; untilMs: number };

const IDLE_MIN_MS = 2400;
const IDLE_MAX_MS = 5600;
const WALK_MIN_MS = 2200;
const WALK_MAX_MS = 4800;
const CLIMB_MIN_MS = 2000;
const CLIMB_MAX_MS = 4200;

/**
 * 桌宠三层优先级行为状态机 + 2D 物理引擎（1:1 对齐 `client/pets-core/PetBehaviorEngine.kt`）：
 * 1. 物理交互态（最高）：拖拽倾斜、甩抛惯性反弹、自动去空气墙贴边、支持 peek 包半身探头；
 * 2. Agent 实时任务态（中）：thinking / working / waiting / done / error 动作与气泡；
 * 3. 空闲自主漫游态（低）：发呆 / 水平漫步自动翻转 / 有 climb 帧时左右爬墙。
 */
export class PetBehaviorEngine {
  private viewW = 1120;
  private viewH = 740;
  private bottomSafePx = 0;
  private size = 148;
  private autoRoam = true;
  private hasClimbClip = false;
  private hasPeekClip = false;
  private insets: PetContentInsets = { left: 0.12, top: 0.12, right: 0.12, bottom: 0.08 };

  private x = 0;
  private y = 0;
  private facing: PetFacing = "right";
  private scaleX = 1;
  private scaleY = 1;
  private mode: Mode = { kind: "idle", untilMs: 0 };
  private agentMood: PetAgentMood = "idle";
  private bubble: PetBubbleMessage | null = null;
  private lastTickMs = 0;
  private readonly rand: () => number;

  constructor(rand: () => number = Math.random) {
    this.rand = rand;
  }

  private playBounds(): Bounds {
    const padL = this.size * this.insets.left;
    const padR = this.size * this.insets.right;
    const padT = this.size * this.insets.top;
    const padB = this.size * this.insets.bottom;
    const minX = -padL;
    const maxX = Math.max(minX, this.viewW - this.size + padR);
    // 顶部避让 54px 窗口顶栏与五胶囊导航区；移动端额外避让底部悬浮胶囊导航栏
    const minY = Math.max(-padT, 54 - padT);
    const maxY = Math.max(minY, this.viewH - this.bottomSafePx - this.size + padB);
    return { minX, maxX, minY, maxY };
  }

  private clamp(nx: number, ny: number): [number, number] {
    const b = this.playBounds();
    return [Math.max(b.minX, Math.min(b.maxX, nx)), Math.max(b.minY, Math.min(b.maxY, ny))];
  }

  private peekX(edge: PetEdge): number {
    return edge === "left" ? -this.size * 0.42 : this.viewW - this.size * 0.58;
  }

  private randRange(min: number, max: number): number {
    return min + this.rand() * (max - min);
  }

  configure(opts: {
    viewW: number;
    viewH: number;
    bottomSafePx?: number;
    size: number;
    autoRoam: boolean;
    hasClimbClip: boolean;
    hasPeekClip: boolean;
    insets: PetContentInsets;
    keepPosition: boolean;
    initialPosition?: { x: number; y: number } | null;
    nowMs: number;
  }) {
    this.viewW = Math.max(240, opts.viewW);
    this.viewH = Math.max(240, opts.viewH);
    this.bottomSafePx = Math.max(0, opts.bottomSafePx ?? 0);
    this.size = Math.max(88, Math.min(240, opts.size));
    this.autoRoam = opts.autoRoam;
    this.hasClimbClip = opts.hasClimbClip;
    this.hasPeekClip = opts.hasPeekClip;
    this.insets = opts.insets;

    if (!opts.keepPosition) {
      if (opts.initialPosition) {
        const [cx, cy] = this.clamp(opts.initialPosition.x, opts.initialPosition.y);
        this.x = cx;
        this.y = cy;
      } else {
        const b = this.playBounds();
        this.x = Math.max(b.minX, b.maxX - 36);
        // 初始落点抬升至右侧悬浮输入舱上方，避免首次召唤直接蹲在输入框正中央
        this.y = Math.max(b.minY, b.maxY - 124);
      }
      this.mode = { kind: "idle", untilMs: opts.nowMs + this.randRange(IDLE_MIN_MS, IDLE_MAX_MS) };
    } else if (this.mode.kind === "peek" && this.hasPeekClip) {
      this.x = this.peekX(this.mode.edge);
      const [, cy] = this.clamp(0, this.y);
      this.y = cy;
    } else {
      const [cx, cy] = this.clamp(this.x, this.y);
      this.x = cx;
      this.y = cy;
      if (this.mode.kind === "peek") {
        this.mode = { kind: "idle", untilMs: opts.nowMs + this.randRange(IDLE_MIN_MS, IDLE_MAX_MS) };
      }
    }
    this.lastTickMs = opts.nowMs;
  }

  setAgentMood(mood: PetAgentMood, bubbleText: string | null, clickable: boolean, nowMs: number) {
    if (bubbleText) {
      const expiresAtMs = mood === "done" || mood === "error" ? nowMs + 6500 : null;
      this.bubble = { text: bubbleText, clickable, expiresAtMs };
    } else if (mood === "idle") {
      // 仅清理无过期的持续态气泡（thinking/working/waiting），保留带过期的 done/error/poke 气泡避免秒闪消失
      if (this.bubble && this.bubble.expiresAtMs === null) {
        this.bubble = null;
      }
    }

    if (mood === "done" || mood === "error") {
      // done/error 属于一次性结算爆发动作，不占用持续态 agentMood，避免爆发结束或拖拽松手后永远卡死在最后一帧
      this.agentMood = "idle";
      if (this.mode.kind !== "drag") {
        this.mode = { kind: "agentBurst", clip: mood, untilMs: nowMs + 2200 };
      }
    } else {
      this.agentMood = mood;
    }
  }

  showBubble(text: string, durationMs: number, nowMs: number, clickable = false) {
    this.bubble = { text, clickable, expiresAtMs: nowMs + durationMs };
  }

  triggerAction(clip: PetClipId, line: string | null, nowMs: number, durationMs = 1500) {
    const b = this.playBounds();
    if (this.mode.kind === "peek" && clip !== "peek") {
      this.x = this.mode.edge === "left" ? b.minX + 18 : b.maxX - 18;
    }
    if (clip === "walk") {
      const dir: -1 | 1 =
        this.x <= b.minX + 36 ? 1 : this.x >= b.maxX - 36 ? -1 : this.facing === "left" ? -1 : 1;
      this.facing = dir > 0 ? "right" : "left";
      this.mode = { kind: "walk", dir, untilMs: nowMs + Math.max(durationMs, 2400), manual: true };
    } else if (clip === "climb" && this.hasClimbClip) {
      const edge: PetEdge = this.x - b.minX <= b.maxX - this.x ? "left" : "right";
      this.x = edge === "left" ? b.minX : b.maxX;
      this.mode = { kind: "climb", edge, dirY: -1, untilMs: nowMs + Math.max(durationMs, 2400), manual: true };
    } else if (clip === "peek" && this.hasPeekClip) {
      const edge: PetEdge = this.x - b.minX <= b.maxX - this.x ? "left" : "right";
      this.x = this.peekX(edge);
      this.facing = edge === "left" ? "right" : "left";
      this.mode = { kind: "peek", edge };
    } else {
      this.mode = { kind: "action", clip, untilMs: nowMs + durationMs };
      if (clip === "poke") {
        this.scaleX = 1.14;
        this.scaleY = 0.88;
      }
    }
    if (line) this.showBubble(line, 3200, nowMs, false);
  }

  beginDrag() {
    this.mode = { kind: "drag", tiltDeg: 0 };
  }

  moveDrag(nx: number, ny: number, dx: number) {
    const b = this.playBounds();
    const extra = this.hasPeekClip ? this.size * 0.45 : 0;
    this.x = Math.max(b.minX - extra, Math.min(b.maxX + extra, nx));
    this.y = Math.max(b.minY, Math.min(b.maxY, ny));
    if (Math.abs(dx) > 1.5) this.facing = dx > 0 ? "right" : "left";
    const tilt = Math.max(-18, Math.min(18, dx * 1.1));
    this.mode = { kind: "drag", tiltDeg: tilt };
  }

  endDrag(vx: number, vy: number, nowMs: number) {
    const b = this.playBounds();
    if (this.hasPeekClip) {
      if (this.x < b.minX - this.size * 0.28) {
        this.x = this.peekX("left");
        this.facing = "right";
        this.mode = { kind: "peek", edge: "left" };
        return;
      }
      if (this.x > b.maxX + this.size * 0.28) {
        this.x = this.peekX("right");
        this.facing = "left";
        this.mode = { kind: "peek", edge: "right" };
        return;
      }
    }
    const speed = Math.hypot(vx, vy);
    if (speed > 560) {
      this.mode = {
        kind: "fling",
        vx: Math.max(-1600, Math.min(1600, vx)),
        vy: Math.max(-1600, Math.min(1600, vy)),
      };
    } else {
      const [cx, cy] = this.clamp(this.x, this.y);
      this.x = cx;
      this.y = cy;
      this.mode = { kind: "idle", untilMs: nowMs + this.randRange(IDLE_MIN_MS, IDLE_MAX_MS) };
    }
  }

  tick(nowMs: number): PetBehaviorSnapshot {
    const dt = Math.min(0.06, Math.max(0.001, (nowMs - (this.lastTickMs || nowMs)) / 1000));
    this.lastTickMs = nowMs;

    if (this.bubble?.expiresAtMs && nowMs >= this.bubble.expiresAtMs) {
      this.bubble = null;
    }

    // 柔和回弹挤压形变至 (1, 1)
    const relax = Math.min(1, dt * 10);
    this.scaleX += (1 - this.scaleX) * relax;
    this.scaleY += (1 - this.scaleY) * relax;

    const b = this.playBounds();
    const m = this.mode;

    if (m.kind === "fling") {
      const gravity = 820;
      let vx = m.vx * Math.pow(0.28, dt);
      let vy = (m.vy + gravity * dt) * Math.pow(0.72, dt);
      this.x += vx * dt;
      this.y += vy * dt;
      if (this.x <= b.minX) {
        this.x = b.minX;
        vx = Math.abs(vx) * 0.58;
        this.facing = "right";
        this.scaleX = 0.88;
        this.scaleY = 1.12;
      } else if (this.x >= b.maxX) {
        this.x = b.maxX;
        vx = -Math.abs(vx) * 0.58;
        this.facing = "left";
        this.scaleX = 0.88;
        this.scaleY = 1.12;
      }
      if (this.y <= b.minY) {
        this.y = b.minY;
        vy = Math.abs(vy) * 0.52;
        this.scaleX = 1.12;
        this.scaleY = 0.88;
      } else if (this.y >= b.maxY) {
        this.y = b.maxY;
        if (Math.abs(vy) > 130) {
          vy = -Math.abs(vy) * 0.44;
          this.scaleX = 1.18;
          this.scaleY = 0.84;
        } else {
          vy = 0;
          vx *= 0.72;
        }
      }
      if (Math.hypot(vx, vy) < 38 && this.y >= b.maxY - 2) {
        this.y = b.maxY;
        this.mode = { kind: "idle", untilMs: nowMs + this.randRange(IDLE_MIN_MS, IDLE_MAX_MS) };
      } else {
        this.mode = { kind: "fling", vx, vy };
      }
    } else if (m.kind === "action" || m.kind === "agentBurst") {
      if (nowMs >= m.untilMs) {
        this.mode = { kind: "idle", untilMs: nowMs + this.randRange(IDLE_MIN_MS, IDLE_MAX_MS) };
      }
    } else if (m.kind === "walk") {
      if ((!m.manual && (!this.autoRoam || this.agentMood !== "idle")) || nowMs >= m.untilMs) {
        this.mode = { kind: "idle", untilMs: nowMs + this.randRange(IDLE_MIN_MS, IDLE_MAX_MS) };
      } else {
        const speed = Math.max(46, Math.min(105, this.viewW * 0.068));
        this.x += m.dir * speed * dt;
        this.facing = m.dir > 0 ? "right" : "left";
        if (this.x <= b.minX) {
          this.x = b.minX;
          if (!m.manual && this.hasClimbClip && this.rand() < 0.4) {
            this.mode = { kind: "climb", edge: "left", dirY: -1, untilMs: nowMs + this.randRange(CLIMB_MIN_MS, CLIMB_MAX_MS) };
          } else {
            this.mode = { kind: "walk", dir: 1, untilMs: m.untilMs, manual: m.manual };
          }
        } else if (this.x >= b.maxX) {
          this.x = b.maxX;
          if (!m.manual && this.hasClimbClip && this.rand() < 0.4) {
            this.mode = { kind: "climb", edge: "right", dirY: -1, untilMs: nowMs + this.randRange(CLIMB_MIN_MS, CLIMB_MAX_MS) };
          } else {
            this.mode = { kind: "walk", dir: -1, untilMs: m.untilMs, manual: m.manual };
          }
        }
      }
    } else if (m.kind === "climb") {
      if ((!m.manual && (!this.autoRoam || this.agentMood !== "idle")) || nowMs >= m.untilMs) {
        this.mode = { kind: "idle", untilMs: nowMs + this.randRange(IDLE_MIN_MS, IDLE_MAX_MS) };
      } else {
        const speedY = 44;
        this.y += m.dirY * speedY * dt;
        if (this.y <= b.minY) {
          this.y = b.minY;
          this.mode = { kind: "climb", edge: m.edge, dirY: 1, untilMs: m.untilMs, manual: m.manual };
        } else if (this.y >= b.maxY) {
          this.y = b.maxY;
          this.mode = { kind: "idle", untilMs: nowMs + this.randRange(IDLE_MIN_MS, IDLE_MAX_MS) };
        }
      }
    } else if (m.kind === "idle") {
      if (this.autoRoam && this.agentMood === "idle" && nowMs >= m.untilMs) {
        const dir: -1 | 1 = this.x <= b.minX + 40 ? 1 : this.x >= b.maxX - 40 ? -1 : this.rand() < 0.5 ? -1 : 1;
        this.mode = { kind: "walk", dir, untilMs: nowMs + this.randRange(WALK_MIN_MS, WALK_MAX_MS) };
      }
    }

    return this.snapshot();
  }

  snapshot(): PetBehaviorSnapshot {
    const m = this.mode;
    let clipId: PetClipId = "idle";
    let tiltDeg = 0;
    let peekingEdge: PetEdge | null = null;

    switch (m.kind) {
      case "drag":
        clipId = "drag";
        tiltDeg = m.tiltDeg;
        break;
      case "fling":
        clipId = "fall";
        break;
      case "peek":
        clipId = "peek";
        peekingEdge = m.edge;
        break;
      case "action":
      case "agentBurst":
        clipId = m.clip;
        break;
      case "walk":
      case "climb":
        clipId = this.agentMood !== "idle" ? this.agentMood : m.kind;
        break;
      default:
        if (this.agentMood !== "idle") clipId = this.agentMood;
        break;
    }

    return {
      x: Math.round(this.x),
      y: Math.round(this.y),
      clipId,
      facing: this.facing,
      tiltDeg,
      scaleX: Number(this.scaleX.toFixed(3)),
      scaleY: Number(this.scaleY.toFixed(3)),
      peekingEdge,
      bubble: this.bubble,
    };
  }
}
