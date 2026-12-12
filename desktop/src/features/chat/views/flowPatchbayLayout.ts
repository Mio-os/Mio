import { FLOW_PORTS, type FlowModuleId, type FlowSignal } from "@/api/flowTypes";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import type { ContextBusSlice } from "@/store/flowTapStore";
import {
  extractSubagentIdFromPort,
  fmtBytes,
  type BuildSceneInput,
  type PatchbayCard,
  type PatchbayPin,
  type PatchbayScene,
} from "./flowMeta";
import { buildFibersAndGuides } from "./flowPatchbayRouter";

export * from "./flowMeta";

const BOARD_W = 1280;
const HEADER_H = 40;
const PIN_H = 28;
const CARD_PAD_B = 10;

const COL1_X = 24;
const COL1_W = 248;
const COL2_X = 366;
const COL2_W = 212;
const COL3_X = 674;
const COL3_W = 248;
const COL4_X = 1014;
const COL4_W = 244;

function rowY(index: number): number {
  return HEADER_H + index * PIN_H + PIN_H / 2;
}

function cardHeight(pinRows: number): number {
  return HEADER_H + Math.max(1, pinRows) * PIN_H + CARD_PAD_B;
}

function fmtSliceMetric(slice?: ContextBusSlice): string | null {
  if (!slice) return null;
  const parts: string[] = [];
  if (slice.count > 0) parts.push(`${slice.count}条`);
  const b = fmtBytes(slice.bytes);
  if (b) parts.push(b);
  return parts.join(" · ") || null;
}

function shortenPortName(port: string): string {
  if (port.startsWith("tool.")) return port.slice(5);
  if (port.startsWith("mcp.")) return port.slice(4);
  return port;
}

export function buildPatchbayScene(input: BuildSceneInput): PatchbayScene {
  const {
    activeFlows,
    edgeHistory,
    contextBreakdown,
    modules,
    subagents,
    nowMs,
    activeModelName,
    messageCount,
  } = input;

  const allSignals: FlowSignal[] = [
    ...Object.values(edgeHistory).map((r) => r.lastSignal),
    ...activeFlows,
  ];

  // 1. 动态收集实际触发的具体工具针脚与子代理分支
  const toolPortMap = new Map<
    string,
    { label: string; moduleId: FlowModuleId; lastTs: number; bytes: number | null }
  >();
  const subagentOrder: string[] = [];
  const subagentSeen = new Set<string>();
  const subagentActivity = new Map<string, number>();

  const registerSubagent = (id: string | null) => {
    if (!id) return;
    if (!subagentSeen.has(id)) {
      subagentSeen.add(id);
      subagentOrder.push(id);
    }
    subagentActivity.set(id, (subagentActivity.get(id) ?? 0) + 1);
  };

  for (const sig of allSignals) {
    if (sig.to === "subagent") registerSubagent(extractSubagentIdFromPort(sig.toPort) || sig.subTarget || null);
    if (sig.from === "subagent") registerSubagent(extractSubagentIdFromPort(sig.fromPort) || sig.subTarget || null);
    if (sig.parentSessionId && sig.sessionId && sig.sessionId !== sig.parentSessionId) {
      registerSubagent(sig.sessionId);
    }
    const isToolExec =
      sig.to === "runtime" ||
      (sig.from === "tools" && Boolean(sig.toPort?.startsWith("tool.") || sig.toPort?.startsWith("mcp.")));
    if (isToolExec) {
      const key = sig.toPort?.trim() || (sig.subTarget ? `tool.${sig.subTarget.trim()}` : "tool.runtime");
      const existing = toolPortMap.get(key);
      if (!existing || (sig.ts || 0) >= existing.lastTs) {
        const mod: FlowModuleId =
          sig.to === "memory" ? "memory" : sig.to === "knowledge" ? "knowledge" : "runtime";
        toolPortMap.set(key, {
          label: shortenPortName(key),
          moduleId: mod,
          lastTs: sig.ts || 0,
          bytes: sig.bytes ?? existing?.bytes ?? null,
        });
      }
    }
  }

  const dynamicToolPins = [...toolPortMap.entries()]
    .sort((a, b) => b[1].lastTs - a[1].lastTs)
    .slice(0, 8);

  const totalContextBytes = Object.values(contextBreakdown).reduce(
    (sum, s) => sum + (s?.bytes ?? 0),
    0,
  );

  // 2. 四列神经总线卡片排布
  const cards: PatchbayCard[] = [
    {
      id: "card_ingress",
      kind: "standard",
      title: "用户入队",
      subtitle: "发送受理与队列调度",
      Icon: AppIcons.Send,
      moduleIds: ["client", "inbox"],
      x: COL1_X,
      y: 22,
      width: COL1_W,
      height: cardHeight(2),
      pins: [
        { id: FLOW_PORTS.CLIENT_SEND, label: "用户输入发送", side: "right", offsetY: rowY(0), tone: "active", moduleId: "client" },
        { id: FLOW_PORTS.INBOX_TURN, label: "受理入队推入", side: "right", offsetY: rowY(1), tone: "active", moduleId: "inbox" },
      ],
      activeCount: 0,
      waitCount: 0,
      errorCount: 0,
      totalHits: modules.inbox.totalCount,
    },
    {
      id: "card_sources_store",
      kind: "standard",
      title: "预设 · 历史 · 技能",
      subtitle: "本地持久化上下文源",
      Icon: AppIcons.Preset,
      moduleIds: ["storage"],
      x: COL1_X,
      y: 146,
      width: COL1_W,
      height: cardHeight(3),
      pins: [
        { id: FLOW_PORTS.STORAGE_PRESET, label: "预设与角色卡", side: "right", offsetY: rowY(0), tone: "accent", metric: fmtSliceMetric(contextBreakdown.preset), moduleId: "storage" },
        { id: FLOW_PORTS.STORAGE_HISTORY, label: "历史对话链", side: "right", offsetY: rowY(1), tone: "active", metric: fmtSliceMetric(contextBreakdown.history), moduleId: "storage" },
        { id: FLOW_PORTS.STORAGE_SKILLS, label: "技能目录", side: "right", offsetY: rowY(2), tone: "success", metric: fmtSliceMetric(contextBreakdown.skills), moduleId: "storage" },
      ],
      activeCount: 0,
      waitCount: 0,
      errorCount: 0,
      totalHits: modules.storage.totalCount,
    },
    {
      id: "card_sources_rag",
      kind: "standard",
      title: "记忆与知识库",
      subtitle: "长期回忆与混合 RAG",
      Icon: AppIcons.Memory,
      moduleIds: ["memory", "knowledge"],
      x: COL1_X,
      y: 298,
      width: COL1_W,
      height: cardHeight(2),
      pins: [
        { id: FLOW_PORTS.MEMORY_RECALL, label: "长期记忆召回", side: "right", offsetY: rowY(0), tone: "thinking", metric: fmtSliceMetric(contextBreakdown.memory), moduleId: "memory" },
        { id: FLOW_PORTS.KNOWLEDGE_SEARCH, label: "知识库检索", side: "right", offsetY: rowY(1), tone: "subagent", metric: fmtSliceMetric(contextBreakdown.knowledge), moduleId: "knowledge" },
      ],
      activeCount: 0,
      waitCount: 0,
      errorCount: 0,
      totalHits: modules.memory.totalCount + modules.knowledge.totalCount,
    },
    {
      id: "card_sources_tools",
      kind: "standard",
      title: "工具声明与回灌",
      subtitle: "Schema 注册与结果注入",
      Icon: AppIcons.Tool,
      moduleIds: ["tools"],
      x: COL1_X,
      y: 422,
      width: COL1_W,
      height: cardHeight(2),
      pins: [
        { id: FLOW_PORTS.TOOLS_CATALOG, label: "活跃工具声明", side: "right", offsetY: rowY(0), tone: "accent", metric: fmtSliceMetric(contextBreakdown.tools), moduleId: "tools" },
        { id: FLOW_PORTS.TOOLS_RESULT, label: "工具结果回灌", side: "right", offsetY: rowY(1), tone: "accent", metric: fmtSliceMetric(contextBreakdown.tool_result), moduleId: "tools" },
      ],
      activeCount: 0,
      waitCount: 0,
      errorCount: 0,
      totalHits: modules.tools.totalCount,
    },
    {
      id: "card_context_bus",
      kind: "bus",
      title: "中央上下文总线",
      subtitle: "Shared Context Bus",
      Icon: AppIcons.Layers,
      moduleIds: ["prompt"],
      x: COL2_X,
      y: 22,
      width: COL2_W,
      height: 506,
      badge: fmtBytes(totalContextBytes),
      pins: [
        { id: FLOW_PORTS.BUS_ASSEMBLE, label: "入口组装", side: "left", offsetY: 74, tone: "active", moduleId: "prompt" },
        { id: FLOW_PORTS.BUS_PRESET, label: "预设注入", side: "left", offsetY: 162, tone: "accent", metric: fmtBytes(contextBreakdown.preset?.bytes), moduleId: "prompt" },
        { id: FLOW_PORTS.BUS_HISTORY, label: "历史对话", side: "left", offsetY: 196, tone: "active", metric: fmtBytes(contextBreakdown.history?.bytes), moduleId: "prompt" },
        { id: FLOW_PORTS.BUS_SKILLS, label: "技能目录", side: "left", offsetY: 230, tone: "success", metric: fmtBytes(contextBreakdown.skills?.bytes), moduleId: "prompt" },
        { id: FLOW_PORTS.BUS_MEMORY, label: "长期记忆", side: "left", offsetY: 316, tone: "thinking", metric: fmtBytes(contextBreakdown.memory?.bytes), moduleId: "prompt" },
        { id: FLOW_PORTS.BUS_KNOWLEDGE, label: "知识检索", side: "left", offsetY: 350, tone: "subagent", metric: fmtBytes(contextBreakdown.knowledge?.bytes), moduleId: "prompt" },
        { id: FLOW_PORTS.BUS_TOOLS, label: "工具声明", side: "left", offsetY: 438, tone: "accent", metric: fmtBytes(contextBreakdown.tools?.bytes), moduleId: "prompt" },
        { id: FLOW_PORTS.BUS_TOOL_RESULT, label: "结果回灌", side: "left", offsetY: 472, tone: "accent", metric: fmtBytes(contextBreakdown.tool_result?.bytes), moduleId: "prompt" },
        { id: FLOW_PORTS.BUS_OUT, label: "合成请求输出", side: "right", offsetY: 112, tone: "active", moduleId: "prompt" },
      ],
      activeCount: 0,
      waitCount: 0,
      errorCount: 0,
      totalHits: modules.prompt.totalCount,
    },
  ];

  const llmY = 22;
  const toolsY = llmY + cardHeight(4) + 18;
  const guardY = toolsY + cardHeight(3) + 18;

  cards.push(
    {
      id: "card_llm",
      kind: "standard",
      title: "模型推理引擎",
      subtitle: activeModelName || "思考流 · 正文流 · 工具决策",
      Icon: AppIcons.Thinking,
      moduleIds: ["llm"],
      x: COL3_X,
      y: llmY,
      width: COL3_W,
      height: cardHeight(4),
      pins: [
        { id: FLOW_PORTS.LLM_REQUEST, label: "入站请求", side: "left", offsetY: rowY(0), tone: "active", moduleId: "llm" },
        { id: FLOW_PORTS.LLM_THINKING, label: "思考流轨", side: "right", offsetY: rowY(0), tone: "thinking", moduleId: "llm" },
        { id: FLOW_PORTS.LLM_REPLY, label: "正文流轨", side: "right", offsetY: rowY(1), tone: "active", moduleId: "llm" },
        { id: FLOW_PORTS.LLM_COMMIT, label: "消息落库", side: "right", offsetY: rowY(2), tone: "success", moduleId: "llm" },
        { id: FLOW_PORTS.LLM_TOOL_CALL, label: "工具调用决策", side: "right", offsetY: rowY(3), tone: "accent", moduleId: "llm" },
      ],
      activeCount: 0,
      waitCount: 0,
      errorCount: 0,
      totalHits: modules.llm.totalCount,
    },
    {
      id: "card_tools",
      kind: "standard",
      title: "工具调度中心",
      subtitle: "工具派发 · 门禁送审 · 回执",
      Icon: AppIcons.Tool,
      moduleIds: ["tools"],
      x: COL3_X,
      y: toolsY,
      width: COL3_W,
      height: cardHeight(3),
      pins: [
        { id: FLOW_PORTS.TOOLS_DISPATCH, label: "接收工具调用", side: "right", offsetY: rowY(0), tone: "accent", moduleId: "tools" },
        { id: FLOW_PORTS.TOOLS_EXEC, label: "派发执行舱", side: "right", offsetY: rowY(1), tone: "accent", moduleId: "tools" },
        { id: FLOW_PORTS.TOOLS_SUBAGENT_RESULT, label: "子代理回执", side: "right", offsetY: rowY(2), tone: "subagent", moduleId: "tools" },
        { id: "tools.guard_out", label: "送审门禁", side: "left", offsetY: rowY(2), tone: "wait", moduleId: "tools" },
      ],
      activeCount: 0,
      waitCount: 0,
      errorCount: 0,
      totalHits: modules.tools.totalCount,
    },
    {
      id: "card_guard",
      kind: "standard",
      title: "压缩与风控门禁",
      subtitle: "折叠 · 审批 · 权限 · 钩子",
      Icon: AppIcons.Permission,
      moduleIds: ["compaction", "guard"],
      x: COL3_X,
      y: guardY,
      width: COL3_W,
      height: cardHeight(4),
      pins: [
        { id: FLOW_PORTS.COMPACTION_FOLD, label: "上下文压缩", side: "left", offsetY: rowY(0), tone: "accent", moduleId: "compaction" },
        { id: FLOW_PORTS.GUARD_APPROVAL, label: "人工审批拦截", side: "left", offsetY: rowY(1), tone: "wait", moduleId: "guard" },
        { id: FLOW_PORTS.GUARD_PERMISSION, label: "权限边界校验", side: "left", offsetY: rowY(2), tone: "wait", moduleId: "guard" },
        { id: FLOW_PORTS.GUARD_HOOK, label: "钩子管线校验", side: "left", offsetY: rowY(3), tone: "active", moduleId: "guard" },
      ],
      activeCount: 0,
      waitCount: 0,
      errorCount: 0,
      totalHits: modules.guard.totalCount + modules.compaction.totalCount,
    },
  );

  // Col 4: 双轨输出 + 落库 + 动态执行舱 + 动态子代理分支
  const thinkingRec = Object.values(edgeHistory).find(
    (e) => e.toPort === FLOW_PORTS.CLIENT_THINKING || e.subTarget === "thinking_stream",
  );
  const replyRec = Object.values(edgeHistory).find(
    (e) => e.toPort === FLOW_PORTS.CLIENT_REPLY || e.subTarget === "text_stream",
  );
  const storageY = 22 + cardHeight(2) + 16;
  const runtimeY = storageY + cardHeight(1) + 16;
  const runtimePins: PatchbayPin[] =
    dynamicToolPins.length > 0
      ? dynamicToolPins.map(([portKey, info], idx) => ({
          id: portKey,
          label: info.label,
          side: "left",
          offsetY: rowY(idx),
          tone: info.moduleId === "memory" ? "thinking" : info.moduleId === "knowledge" ? "subagent" : "accent",
          metric: fmtBytes(info.bytes),
          moduleId: info.moduleId,
        }))
      : [{ id: "runtime.idle", label: "待命 · 触发工具后动态生长", side: "left", offsetY: rowY(0), tone: "muted", moduleId: "runtime" }];
  const runtimeHeight = cardHeight(runtimePins.length);

  cards.push(
    {
      id: "card_client_out",
      kind: "standard",
      title: "客户端双轨渲染",
      subtitle: "思考与正文实时呈现",
      Icon: AppIcons.Chat,
      moduleIds: ["client"],
      x: COL4_X,
      y: 22,
      width: COL4_W,
      height: cardHeight(2),
      pins: [
        { id: FLOW_PORTS.CLIENT_THINKING, label: "思考过程流", side: "left", offsetY: rowY(0), tone: "thinking", metric: fmtBytes(thinkingRec?.lastSignal.bytes), moduleId: "client" },
        { id: FLOW_PORTS.CLIENT_REPLY, label: "正文回复流", side: "left", offsetY: rowY(1), tone: "active", metric: fmtBytes(replyRec?.lastSignal.bytes), moduleId: "client" },
      ],
      activeCount: 0,
      waitCount: 0,
      errorCount: 0,
      totalHits: modules.client.totalCount,
    },
    {
      id: "card_storage_sink",
      kind: "standard",
      title: "持久落库",
      subtitle: messageCount > 0 ? `mio.db · ${messageCount} 条消息` : "mio.db 会话归档",
      Icon: AppIcons.Storage,
      moduleIds: ["storage"],
      x: COL4_X,
      y: storageY,
      width: COL4_W,
      height: cardHeight(1),
      pins: [{ id: FLOW_PORTS.STORAGE_MESSAGES, label: "消息与快照写入", side: "left", offsetY: rowY(0), tone: "success", moduleId: "storage" }],
      activeCount: 0,
      waitCount: 0,
      errorCount: 0,
      totalHits: modules.storage.totalCount,
    },
    {
      id: "card_runtime",
      kind: "runtime",
      title: "执行舱",
      subtitle: dynamicToolPins.length > 0 ? `已挂载 ${toolPortMap.size} 枚活跃工具针脚` : "Shell / 文件 / 浏览器 / MCP",
      Icon: AppIcons.Terminal,
      moduleIds: ["runtime"],
      x: COL4_X,
      y: runtimeY,
      width: COL4_W,
      height: runtimeHeight,
      pins: runtimePins,
      activeCount: 0,
      waitCount: 0,
      errorCount: 0,
      totalHits: modules.runtime.totalCount,
    },
  );

  let cursorY = runtimeY + runtimeHeight + 16;
  const subagentNameMap = new Map(subagents.map((s) => [s.id, s.title || "子代理"]));
  subagentOrder.slice(0, 6).forEach((agentId, idx) => {
    const h = cardHeight(1);
    cards.push({
      id: `card_subagent_${agentId}`,
      kind: "subagent",
      title: subagentNameMap.get(agentId) || `子代理 #${idx + 1}`,
      subtitle: `分支 #${idx + 1} · ${subagentActivity.get(agentId) ?? 1} 条脉冲`,
      Icon: AppIcons.Agent,
      moduleIds: ["subagent"],
      x: COL4_X,
      y: cursorY,
      width: COL4_W,
      height: h,
      subagentId: agentId,
      subagentIndex: idx + 1,
      pins: [{ id: `subagent.${agentId}`, label: "委派执行与回执", side: "left", offsetY: rowY(0), tone: "subagent", moduleId: "subagent" }],
      activeCount: 0,
      waitCount: 0,
      errorCount: 0,
      totalHits: subagentActivity.get(agentId) ?? 1,
    });
    cursorY += h + 12;
  });

  const { fibers, guidePaths } = buildFibersAndGuides({
    cards,
    activeFlows,
    edgeHistory,
    subagentOrder,
    nowMs,
  });

  const maxBottom = cards.reduce((m, c) => Math.max(m, c.y + c.height), 540);
  return {
    width: BOARD_W,
    height: Math.max(560, maxBottom + 26),
    cards,
    fibers,
    guidePaths,
    totalContextBytes,
  };
}
