import { FLOW_PORTS, isTerminalFlowPhase, type FlowSignal } from "@/api/flowTypes";
import { buildFlowEdgeKey, type FlowEdgeRecord } from "@/store/flowTapStore";
import {
  extractSubagentIdFromPort,
  type FiberTone,
  type PatchbayCard,
  type PatchbayFiber,
} from "./flowMeta";

interface PinAnchor {
  cardId: string;
  pinId: string;
  x: number;
  y: number;
  side: "left" | "right";
}

export function resolveFiberTone(sig: FlowSignal): FiberTone {
  if (sig.phase === "error" || sig.phase === "deny") return "danger";
  if (sig.phase === "wait") return "wait";
  if (
    sig.fromPort === FLOW_PORTS.LLM_THINKING ||
    sig.toPort === FLOW_PORTS.CLIENT_THINKING ||
    sig.subTarget === "thinking_stream" ||
    sig.toPort === FLOW_PORTS.BUS_MEMORY ||
    sig.from === "memory"
  ) {
    return "thinking";
  }
  if (
    sig.from === "subagent" ||
    sig.to === "subagent" ||
    Boolean(sig.parentSessionId) ||
    sig.toPort === FLOW_PORTS.BUS_KNOWLEDGE ||
    sig.from === "knowledge"
  ) {
    return "subagent";
  }
  if (
    sig.fromPort === FLOW_PORTS.LLM_COMMIT ||
    sig.toPort === FLOW_PORTS.STORAGE_MESSAGES ||
    sig.toPort === FLOW_PORTS.BUS_SKILLS
  ) {
    return "success";
  }
  if (
    sig.fromPort === FLOW_PORTS.LLM_TOOL_CALL ||
    sig.fromPort === FLOW_PORTS.TOOLS_EXEC ||
    sig.toPort === FLOW_PORTS.BUS_TOOLS ||
    sig.toPort === FLOW_PORTS.BUS_TOOL_RESULT
  ) {
    return "accent";
  }
  return "active";
}

export function computeFiberPath(
  sx: number,
  sy: number,
  sSide: "left" | "right",
  ex: number,
  ey: number,
  eSide: "left" | "right",
  fromCardId: string,
  toCardId: string,
): string {
  if (sSide === eSide && Math.abs(sx - ex) < 28) {
    const bend = sSide === "right" ? 44 : -44;
    return `M ${sx} ${sy} C ${sx + bend} ${sy}, ${ex + bend} ${ey}, ${ex} ${ey}`;
  }
  if (fromCardId === "card_ingress" && toCardId === "card_storage_sink") {
    return `M ${sx} ${sy} C ${sx + 90} 8, ${ex - 90} 8, ${ex} ${ey}`;
  }
  if (sSide === "right" && eSide === "left" && ex >= sx) {
    const dx = Math.max(46, (ex - sx) * 0.48);
    return `M ${sx} ${sy} C ${sx + dx} ${sy}, ${ex - dx} ${ey}, ${ex} ${ey}`;
  }
  if (sSide === "left" && eSide === "right" && sx > ex) {
    const dx = Math.max(40, (sx - ex) * 0.45);
    return `M ${sx} ${sy} C ${sx - dx} ${sy + 14}, ${ex + dx} ${ey + 14}, ${ex} ${ey}`;
  }
  const dirS = sSide === "right" ? 64 : -64;
  const dirE = eSide === "right" ? 64 : -64;
  return `M ${sx} ${sy} C ${sx + dirS} ${sy}, ${ex + dirE} ${ey}, ${ex} ${ey}`;
}

const GUIDE_PAIRS: readonly [string, string][] = [
  [FLOW_PORTS.INBOX_TURN, FLOW_PORTS.BUS_ASSEMBLE],
  [FLOW_PORTS.STORAGE_PRESET, FLOW_PORTS.BUS_PRESET],
  [FLOW_PORTS.STORAGE_HISTORY, FLOW_PORTS.BUS_HISTORY],
  [FLOW_PORTS.STORAGE_SKILLS, FLOW_PORTS.BUS_SKILLS],
  [FLOW_PORTS.MEMORY_RECALL, FLOW_PORTS.BUS_MEMORY],
  [FLOW_PORTS.KNOWLEDGE_SEARCH, FLOW_PORTS.BUS_KNOWLEDGE],
  [FLOW_PORTS.TOOLS_CATALOG, FLOW_PORTS.BUS_TOOLS],
  [FLOW_PORTS.TOOLS_RESULT, FLOW_PORTS.BUS_TOOL_RESULT],
  [FLOW_PORTS.BUS_OUT, FLOW_PORTS.LLM_REQUEST],
  [FLOW_PORTS.BUS_OUT, FLOW_PORTS.COMPACTION_FOLD],
  [FLOW_PORTS.LLM_THINKING, FLOW_PORTS.CLIENT_THINKING],
  [FLOW_PORTS.LLM_REPLY, FLOW_PORTS.CLIENT_REPLY],
  [FLOW_PORTS.LLM_COMMIT, FLOW_PORTS.STORAGE_MESSAGES],
  [FLOW_PORTS.LLM_TOOL_CALL, FLOW_PORTS.TOOLS_DISPATCH],
];

/**
 * 将活跃流与持久历史记录路由为精确针脚到针脚的贝塞尔光纤，并同步回写卡片与针脚状态。
 */
export function buildFibersAndGuides(params: {
  cards: PatchbayCard[];
  activeFlows: FlowSignal[];
  edgeHistory: Record<string, FlowEdgeRecord>;
  subagentOrder: string[];
  nowMs: number;
}): { fibers: PatchbayFiber[]; guidePaths: string[] } {
  const { cards, activeFlows, edgeHistory, subagentOrder, nowMs } = params;
  const pinIndex = new Map<string, PinAnchor>();
  const cardMap = new Map<string, PatchbayCard>();

  for (const card of cards) {
    cardMap.set(card.id, card);
    for (const pin of card.pins) {
      pinIndex.set(pin.id, {
        cardId: card.id,
        pinId: pin.id,
        x: pin.side === "left" ? card.x : card.x + card.width,
        y: card.y + pin.offsetY,
        side: pin.side,
      });
    }
  }

  function resolveAnchor(
    mod: string,
    port: string | null | undefined,
    role: "from" | "to",
    sig: FlowSignal,
  ): PinAnchor | null {
    const cleanPort = port?.trim();
    if (role === "from" && mod === "tools" && sig.to === "guard") {
      return pinIndex.get("tools.guard_out") ?? null;
    }
    if (cleanPort && pinIndex.has(cleanPort)) return pinIndex.get(cleanPort)!;

    if (mod === "subagent") {
      const id = extractSubagentIdFromPort(cleanPort) || sig.subTarget || subagentOrder[0];
      if (id && pinIndex.has(`subagent.${id}`)) return pinIndex.get(`subagent.${id}`)!;
    }

    if (role === "to" && (mod === "runtime" || (sig.from === "tools" && cleanPort?.startsWith("tool.")))) {
      const fallbackKey = sig.subTarget ? `tool.${sig.subTarget.trim()}` : "runtime.idle";
      const direct = pinIndex.get(fallbackKey) ?? pinIndex.get("runtime.idle");
      if (direct) return direct;
      const firstPin = cardMap.get("card_runtime")?.pins[0];
      return firstPin ? (pinIndex.get(firstPin.id) ?? null) : null;
    }

    switch (mod) {
      case "client":
        return role === "from"
          ? pinIndex.get(FLOW_PORTS.CLIENT_SEND) ?? null
          : sig.subTarget === "thinking_stream"
            ? pinIndex.get(FLOW_PORTS.CLIENT_THINKING) ?? null
            : pinIndex.get(FLOW_PORTS.CLIENT_REPLY) ?? null;
      case "inbox":
        return pinIndex.get(FLOW_PORTS.INBOX_TURN) ?? null;
      case "prompt":
        return role === "from"
          ? pinIndex.get(FLOW_PORTS.BUS_OUT) ?? null
          : pinIndex.get(FLOW_PORTS.BUS_ASSEMBLE) ?? null;
      case "memory":
        return pinIndex.get(FLOW_PORTS.MEMORY_RECALL) ?? null;
      case "knowledge":
        return pinIndex.get(FLOW_PORTS.KNOWLEDGE_SEARCH) ?? null;
      case "compaction":
        return pinIndex.get(FLOW_PORTS.COMPACTION_FOLD) ?? null;
      case "guard":
        return sig.subTarget === "approval"
          ? pinIndex.get(FLOW_PORTS.GUARD_APPROVAL) ?? null
          : sig.subTarget === "hook"
            ? pinIndex.get(FLOW_PORTS.GUARD_HOOK) ?? null
            : pinIndex.get(FLOW_PORTS.GUARD_PERMISSION) ?? null;
      case "llm":
        return role === "from"
          ? sig.to === "tools"
            ? pinIndex.get(FLOW_PORTS.LLM_TOOL_CALL) ?? null
            : sig.to === "storage"
              ? pinIndex.get(FLOW_PORTS.LLM_COMMIT) ?? null
              : pinIndex.get(FLOW_PORTS.LLM_REPLY) ?? null
          : pinIndex.get(FLOW_PORTS.LLM_REQUEST) ?? null;
      case "tools":
        if (role === "from") {
          return sig.to === "prompt"
            ? pinIndex.get(FLOW_PORTS.TOOLS_RESULT) ?? null
            : pinIndex.get(FLOW_PORTS.TOOLS_EXEC) ?? null;
        }
        return sig.from === "subagent"
          ? pinIndex.get(FLOW_PORTS.TOOLS_SUBAGENT_RESULT) ?? null
          : pinIndex.get(FLOW_PORTS.TOOLS_DISPATCH) ?? null;
      case "storage":
        return role === "from"
          ? pinIndex.get(FLOW_PORTS.STORAGE_HISTORY) ?? null
          : pinIndex.get(FLOW_PORTS.STORAGE_MESSAGES) ?? null;
      default:
        return null;
    }
  }

  const activeByEdge = new Map<string, FlowSignal>();
  for (const sig of activeFlows) {
    const key = buildFlowEdgeKey(sig);
    const prev = activeByEdge.get(key);
    if (!prev || sig.phase === "wait" || (sig.ts || 0) >= (prev.ts || 0)) {
      activeByEdge.set(key, sig);
    }
  }

  const allEdgeKeys = new Set<string>([...Object.keys(edgeHistory), ...activeByEdge.keys()]);
  const fibers: PatchbayFiber[] = [];

  for (const edgeKey of allEdgeKeys) {
    const activeSig = activeByEdge.get(edgeKey);
    const rec = edgeHistory[edgeKey];
    const sig = activeSig ?? rec?.lastSignal;
    if (!sig) continue;

    const fromAnchor = resolveAnchor(sig.from, sig.fromPort, "from", sig);
    const toAnchor = resolveAnchor(sig.to, sig.toPort, "to", sig);
    if (!fromAnchor || !toAnchor) continue;
    if (fromAnchor.cardId === toAnchor.cardId) {
      const card = cardMap.get(fromAnchor.cardId);
      if (card && activeSig) card.activeCount += 1;
      continue;
    }

    const isActive = Boolean(activeSig && !isTerminalFlowPhase(activeSig.phase));
    const isWait = Boolean(activeSig?.phase === "wait");
    const isFlare = !isActive && Boolean(rec && rec.justEndedUntil > nowMs);
    const state: PatchbayFiber["state"] = isWait
      ? "wait"
      : isActive
        ? "active"
        : isFlare
          ? "flare"
          : "history";

    fibers.push({
      edgeKey,
      d: computeFiberPath(
        fromAnchor.x,
        fromAnchor.y,
        fromAnchor.side,
        toAnchor.x,
        toAnchor.y,
        toAnchor.side,
        fromAnchor.cardId,
        toAnchor.cardId,
      ),
      sx: fromAnchor.x,
      sy: fromAnchor.y,
      ex: toAnchor.x,
      ey: toAnchor.y,
      fromCardId: fromAnchor.cardId,
      toCardId: toAnchor.cardId,
      fromPinId: fromAnchor.pinId,
      toPinId: toAnchor.pinId,
      fromModule: sig.from,
      toModule: sig.to,
      tone: resolveFiberTone(sig),
      state,
      fastStream: sig.phase === "stream" || Boolean(sig.bytes && sig.bytes > 2048),
      hitCount: Math.max(1, rec?.hitCount ?? 1),
      label: sig.label || `${sig.from} → ${sig.to}`,
      signal: sig,
    });

    for (const anchor of [fromAnchor, toAnchor]) {
      const card = cardMap.get(anchor.cardId);
      if (!card) continue;
      if (isWait) card.waitCount += 1;
      else if (isActive) card.activeCount += 1;
      if (sig.phase === "error" || sig.phase === "deny") card.errorCount += 1;
      const pin = card.pins.find((p) => p.id === anchor.pinId);
      if (pin) {
        pin.hasTraffic = true;
        if (isActive || isWait || isFlare) pin.active = true;
      }
    }
  }

  const zOrder: Record<PatchbayFiber["state"], number> = {
    history: 0,
    flare: 1,
    active: 2,
    wait: 3,
  };
  fibers.sort((a, b) => zOrder[a.state] - zOrder[b.state]);

  const guidePaths: string[] = [];
  for (const [fp, tp] of GUIDE_PAIRS) {
    const a = pinIndex.get(fp);
    const b = pinIndex.get(tp);
    if (a && b) {
      guidePaths.push(computeFiberPath(a.x, a.y, a.side, b.x, b.y, b.side, a.cardId, b.cardId));
    }
  }

  return { fibers, guidePaths };
}
