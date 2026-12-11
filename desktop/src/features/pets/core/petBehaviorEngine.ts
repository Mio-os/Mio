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
  | { kind: "walk"; dir: -1 | 1; untilMs: number }
  | { kind: "climb"; edge: PetEdge; dirY: -1 | 1; untilMs: number }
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
  private size = 148;
  private autoRoam = true;
  private hasClimbClip = false;
  private hasPeekClip = false;
  private insets: PetContentInsets = { left: 0.12, top: 0.12, right: 0.12, bottom: 0.08 };

  private x = 0;
  private y = 0;
  private facing: PetFacing = "right";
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
    const minY = -padT;
    const maxY = Math.max(minY, this.viewH - this.size + padB);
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
    size: number;
    autoRoam: boolean;
    hasClimbClip: boolean;
    hasPeekClip: boolean;
    insets: PetContentInsets;
    keepPosition: boolean;
    nowMs: number;
  }) {
    this.viewW = Math.max(240, opts.viewW);
    this.viewH = Math.max(240, opts.viewH);
    this.size = Math.max(88, Math.min(240, opts.size));
    this.autoRoam = opts.autoRoam;
    this.hasClimbClip = opts.hasClimbClip;
    this.hasPeekClip = opts.hasPeekClip;
    this.insets = opts.insets;

    if (!opts.keepPosition) {
      const b = this.playBounds();
      this.x = Math.max(b.minX, b.maxX - 36);
      this.y = Math.max(b.minY, b.maxY - 24);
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
    this.agentMood = mood;
    if (bubbleText) {
      const expiresAtMs = mood === "done" || mood === "error" ? nowMs + 6500 : null;
      this.bubble = { text: bubbleText, clickable, expiresAtMs };
    } else if (mood === "idle") {
      this.bubble = null;
    }

    if ((mood === "done" || mood === "error") && this.mode.kind !== "drag") {
      this.mode = { kind: "agentBurst", clip: mood, untilMs: nowMs + 2200 };
    }
  }

  showBubble(text: string, durationMs: number, nowMs: number, clickable = false) {
    this.bubble = { text, clickable, expiresAtMs: nowMs + durationMs };
  }

  triggerAction(clip: PetClipId, line: string | null, nowMs: number, durationMs = 1500) {
    if (this.mode.kind === "peek") {
      const b = this.playBounds();
      this.x = this.mode.edge === "left" ? b.minX + 18 : b.maxX - 18;
    }
    this.mode = { kind: "action", clip, untilMs: nowMs + durationMs };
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
      if (this.x < b.minX - this.size * 0.14) {
        this.x = this.peekX("left");
        this.facing = "right";
        this.mode = { kind: "peek", edge: "left" };
        return;
      }
      if (this.x > b.maxX + this.size * 0.14) {
        this.x = this.peekX("right");
        this.facing = "left";
        this.mode = { kind: "peek", edge: "right" };
        return;
      }
    }
    const speed = Math.hypot(vx, vy);
    if (speed > 260) {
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

    const b = this.playBounds();
    const m = this.mode;

    if (m.kind === "fling") {
      this.x += m.vx * dt;
      this.y += m.vy * dt;
      let vx = m.vx * Math.pow(0.18, dt);
      let vy = m.vy * Math.pow(0.18, dt);
      if (this.x <= b.minX) {
        this.x = b.minX;
        vx = Math.abs(vx) * 0.62;
        this.facing = "right";
      } else if (this.x >= b.maxX) {
        this.x = b.maxX;
        vx = -Math.abs(vx) * 0.62;
        this.facing = "left";
      }
      if (this.y <= b.minY) {
        this.y = b.minY;
        vy = Math.abs(vy) * 0.62;
      } else if (this.y >= b.maxY) {
        this.y = b.maxY;
        vy = -Math.abs(vy) * 0.62;
      }
      if (Math.hypot(vx, vy) < 42) {
        this.mode = { kind: "idle", untilMs: nowMs + this.randRange(IDLE_MIN_MS, IDLE_MAX_MS) };
      } else {
        this.mode = { kind: "fling", vx, vy };
      }
    } else if (m.kind === "action" || m.kind === "agentBurst") {
      if (nowMs >= m.untilMs) {
        this.mode = { kind: "idle", untilMs: nowMs + this.randRange(IDLE_MIN_MS, IDLE_MAX_MS) };
      }
    } else if (m.kind === "walk") {
      if (!this.autoRoam || this.agentMood !== "idle" || nowMs >= m.untilMs) {
        this.mode = { kind: "idle", untilMs: nowMs + this.randRange(IDLE_MIN_MS, IDLE_MAX_MS) };
      } else {
        const speed = Math.max(46, Math.min(105, this.viewW * 0.068));
        this.x += m.dir * speed * dt;
        this.facing = m.dir > 0 ? "right" : "left";
        if (this.x <= b.minX) {
          this.x = b.minX;
          if (this.hasClimbClip && this.rand() < 0.4) {
            this.mode = { kind: "climb", edge: "left", dirY: -1, untilMs: nowMs + this.randRange(CLIMB_MIN_MS, CLIMB_MAX_MS) };
          } else {
            this.mode = { kind: "walk", dir: 1, untilMs: m.untilMs };
          }
        } else if (this.x >= b.maxX) {
          this.x = b.maxX;
          if (this.hasClimbClip && this.rand() < 0.4) {
            this.mode = { kind: "climb", edge: "right", dirY: -1, untilMs: nowMs + this.randRange(CLIMB_MIN_MS, CLIMB_MAX_MS) };
          } else {
            this.mode = { kind: "walk", dir: -1, untilMs: m.untilMs };
          }
        }
      }
    } else if (m.kind === "climb") {
      if (!this.autoRoam || this.agentMood !== "idle" || nowMs >= m.untilMs) {
        this.mode = { kind: "idle", untilMs: nowMs + this.randRange(IDLE_MIN_MS, IDLE_MAX_MS) };
      } else {
        const speedY = 44;
        this.y += m.dirY * speedY * dt;
        if (this.y <= b.minY) {
          this.y = b.minY;
          this.mode = { kind: "climb", edge: m.edge, dirY: 1, untilMs: m.untilMs };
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

    if (m.kind === "drag") {
      clipId = "drag";
      tiltDeg = m.tiltDeg;
    } else if (m.kind === "fling") {
      clipId = "fall";
    } else if (m.kind === "peek") {
      clipId = "peek";
      peekingEdge = m.edge;
    } else if (m.kind === "action" || m.kind === "agentBurst") {
      clipId = m.clip;
    } else if (this.agentMood !== "idle") {
      clipId = this.agentMood;
    } else if (m.kind === "walk") {
      clipId = "walk";
    } else if (m.kind === "climb") {
      clipId = "climb";
    }

    return {
      x: Math.round(this.x),
      y: Math.round(this.y),
      clipId,
      facing: this.facing,
      tiltDeg,
      peekingEdge,
      bubble: this.bubble,
    };
  }
}
