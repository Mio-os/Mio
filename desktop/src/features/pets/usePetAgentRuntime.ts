import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useShallow } from "zustand/react/shallow";
import { getShellCapabilities } from "@/api/capabilities";
import { speakMessageText } from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { syncDesktopOverlayWindow, usePetStore } from "@/store/petStore";
import type { PetAgentMood } from "./core/petBehaviorEngine";

export interface PetTaskSummary {
  sessionId: string | null;
  sessionTitle: string;
  mood: PetAgentMood;
  statusText: string;
  latestReply: string;
  toolSteps: string[];
  pendingApprovalCount: number;
  pendingQuestionCount: number;
  isRunning: boolean;
}

export interface PetAgentSignal {
  mood: PetAgentMood;
  bubbleText: string | null;
  clickable: boolean;
  seq: number;
}

export const PET_TERMINAL_SIGNAL_DWELL_MS = 6500;

export function extractReplyPreview(
  parts: { type: string; content?: string }[],
  maxLen = 48,
): string {
  const txt = parts
    .filter((p) => p.type === "text" && p.content)
    .map((p) => p.content!.trim())
    .join(" ")
    .replace(/\s+/g, " ")
    .trim();
  return txt.length > maxLen ? `${txt.slice(0, maxLen)}…` : txt;
}

/**
 * 桌宠双宿主统一运行时桥（对齐安卓前后台单宿主互斥交接）：
 * - 精准解析绑定目标（active / 固定会话 / 固定角色卡），杜绝非当前会话消息串台；
 * - 完整覆盖 6 态（idle / thinking / working / waiting / done / error）并提取任务浮卡摘要；
 * - 双开时严格执行单宿主互斥（主窗聚焦显示应用内、失焦/最小化交接系统桌面悬浮窗）；
 * - 同步推送最新情绪/气泡至 Windows 独立悬浮窗，监听其主动关闭与点击回主窗事件。
 */
export function usePetAgentRuntime() {
  const pet = usePetStore(
    useShallow((s) => ({
      running: s.running,
      inAppEnabled: s.inAppEnabled,
      desktopOverlayEnabled: s.desktopOverlayEnabled,
      selectedPackId: s.selectedPackId,
      sizePx: s.sizePx,
      autoRoam: s.autoRoam,
      speechBubble: s.speechBubble,
      ttsAutoRead: s.ttsAutoRead,
      bindKind: s.bindKind,
      bindId: s.bindId,
    })),
  );
  const chat = useChatStore(
    useShallow((s) => ({
      sessions: s.sessions,
      activeSessionId: s.activeSessionId,
      activeWorkspaceId: s.activeWorkspaceId,
      selectedModelId: s.selectedModelId,
      assistants: s.assistants,
      generatingSessions: s.generatingSessions,
      approvalsBySession: s.approvalsBySession,
      questionsBySession: s.questionsBySession,
      liveView: s.liveView,
      liveReply: s.liveReply,
      messages: s.messages,
      bannerError: s.bannerError,
      selectSession: s.selectSession,
      sendMessage: s.sendMessage,
    })),
  );
  const client = useNodeStore((s) => s.client);
  const setActivePage = useNavStore((s) => s.setActivePage);
  const shellCaps = getShellCapabilities();

  const [mainFocused, setMainFocused] = useState<boolean>(() =>
    typeof document === "undefined" ? true : !document.hidden && document.hasFocus(),
  );
  const [signal, setSignal] = useState<PetAgentSignal>({
    mood: "idle",
    bubbleText: null,
    clickable: false,
    seq: 0,
  });

  const prevRunningRef = useRef(false);
  const lastSpokenRef = useRef("");
  const lastLiveReplyTextRef = useRef("");
  const dwellTimerRef = useRef<number | null>(null);
  const dwellUntilRef = useRef(0);

  const clearTerminalDwell = useCallback(() => {
    if (dwellTimerRef.current !== null) {
      window.clearTimeout(dwellTimerRef.current);
      dwellTimerRef.current = null;
    }
    dwellUntilRef.current = 0;
  }, []);

  useEffect(() => clearTerminalDwell, [clearTerminalDwell]);

  // 监听主窗口焦点与最小化状态，驱动单宿主前后台互斥交接
  useEffect(() => {
    const syncFocus = () => {
      setMainFocused(!document.hidden && document.hasFocus());
    };
    window.addEventListener("focus", syncFocus);
    window.addEventListener("blur", syncFocus);
    document.addEventListener("visibilitychange", syncFocus);
    return () => {
      window.removeEventListener("focus", syncFocus);
      window.removeEventListener("blur", syncFocus);
      document.removeEventListener("visibilitychange", syncFocus);
    };
  }, []);

  // 精准解析绑定会话，固定绑定不回退到无关 activeSessionId
  const targetSid = useMemo<string | null>(() => {
    if (pet.bindKind === "session") {
      return pet.bindId || null;
    }
    if (pet.bindKind === "assistant") {
      if (!pet.bindId) return null;
      const active = chat.sessions.find((s) => s.id === chat.activeSessionId);
      if (active && active.assistantId === pet.bindId) return active.id;
      const matched = chat.sessions.find((s) => s.assistantId === pet.bindId);
      return matched?.id ?? null;
    }
    return chat.activeSessionId;
  }, [pet.bindKind, pet.bindId, chat.sessions, chat.activeSessionId]);

  const targetSession = useMemo(
    () => (targetSid ? chat.sessions.find((s) => s.id === targetSid) ?? null : null),
    [chat.sessions, targetSid],
  );
  const isActiveSession = Boolean(targetSid && targetSid === chat.activeSessionId);
  const isRunning = Boolean(targetSid && chat.generatingSessions[targetSid]);

  const pendingApprovalCount = useMemo(() => {
    if (!targetSid) return 0;
    const direct = chat.approvalsBySession[targetSid]?.length ?? 0;
    if (direct > 0) return direct;
    if (isActiveSession && chat.liveView?.awaitingConfirmation) return 1;
    return 0;
  }, [targetSid, chat.approvalsBySession, isActiveSession, chat.liveView?.awaitingConfirmation]);

  const pendingQuestionCount = useMemo(() => {
    if (!targetSid) return 0;
    return chat.questionsBySession[targetSid]?.length ?? 0;
  }, [targetSid, chat.questionsBySession]);

  const liveParts =
    chat.liveReply && targetSid && chat.liveReply.sessionId === targetSid
      ? chat.liveReply.parts
      : null;

  const toolSteps = useMemo(() => {
    if (liveParts && liveParts.length > 0) {
      return liveParts
        .filter((p) => p.type === "tool")
        .map((p) => (p.type === "tool" ? p.name : ""))
        .filter(Boolean)
        .slice(-5);
    }
    if (!isActiveSession) return [];
    const lastAssistant = [...chat.messages].reverse().find((m) => m.role === "Assistant");
    if (!lastAssistant) return [];
    return lastAssistant.parts
      .filter((p) => p.type === "tool")
      .map((p) => (p.type === "tool" ? p.name : ""))
      .filter(Boolean)
      .slice(-5);
  }, [liveParts, isActiveSession, chat.messages]);

  const latestReply = useMemo(() => {
    if (liveParts && liveParts.length > 0) {
      const liveText = extractReplyPreview(liveParts, 140);
      if (liveText) return liveText;
    }
    if (!isActiveSession) return "";
    const lastAssistant = [...chat.messages].reverse().find((m) => m.role === "Assistant");
    return lastAssistant ? extractReplyPreview(lastAssistant.parts, 140) : "";
  }, [liveParts, isActiveSession, chat.messages]);

  useEffect(() => {
    lastLiveReplyTextRef.current = "";
    clearTerminalDwell();
  }, [targetSid, clearTerminalDwell]);

  useEffect(() => {
    if (!liveParts || liveParts.length === 0) return;
    const text = extractReplyPreview(liveParts, 48);
    if (text) lastLiveReplyTextRef.current = text;
  }, [liveParts]);

  // 驱动 6 态情绪信号（含 waiting 待确认态、done/error 滞留保护与可选 TTS 自动播报）
  useEffect(() => {
    if (!pet.running) {
      prevRunningRef.current = false;
      clearTerminalDwell();
      setSignal((prev) =>
        prev.mood === "idle" && prev.bubbleText === null
          ? prev
          : { mood: "idle", bubbleText: null, clickable: false, seq: prev.seq + 1 },
      );
      return;
    }

    if (pendingApprovalCount > 0 || pendingQuestionCount > 0) {
      prevRunningRef.current = true;
      clearTerminalDwell();
      const text =
        pendingApprovalCount > 0
          ? `有 ${pendingApprovalCount} 项工具调用等你确认…`
          : `有 ${pendingQuestionCount} 个问题等你回答…`;
      setSignal((prev) =>
        prev.mood === "waiting" && prev.bubbleText === text
          ? prev
          : { mood: "waiting", bubbleText: text, clickable: true, seq: prev.seq + 1 },
      );
      return;
    }

    if (isRunning) {
      prevRunningRef.current = true;
      clearTerminalDwell();
      let mood: PetAgentMood = "working";
      let text = isActiveSession ? "回复中…" : "后台会话处理中…";
      if (liveParts && liveParts.length > 0) {
        const lastPart = liveParts[liveParts.length - 1];
        if (lastPart.type === "thinking") {
          mood = "thinking";
          text = "思考中…";
        } else if (lastPart.type === "tool") {
          mood = "working";
          text = `调用 ${lastPart.name}…`;
        }
      } else if (isActiveSession) {
        mood = "thinking";
        text = "思考中…";
      }
      setSignal((prev) =>
        prev.mood === mood && prev.bubbleText === text
          ? prev
          : { mood, bubbleText: text, clickable: true, seq: prev.seq + 1 },
      );
      return;
    }

    if (prevRunningRef.current) {
      prevRunningRef.current = false;
      clearTerminalDwell();
      dwellUntilRef.current = Date.now() + PET_TERMINAL_SIGNAL_DWELL_MS;
      dwellTimerRef.current = window.setTimeout(() => {
        dwellTimerRef.current = null;
        dwellUntilRef.current = 0;
        setSignal((prev) =>
          prev.mood === "done" || prev.mood === "error"
            ? { mood: "idle", bubbleText: null, clickable: false, seq: prev.seq + 1 }
            : prev,
        );
      }, PET_TERMINAL_SIGNAL_DWELL_MS);
      if (isActiveSession && chat.bannerError) {
        const errText = chat.bannerError.slice(0, 44);
        setSignal((prev) => ({
          mood: "error",
          bubbleText: errText,
          clickable: true,
          seq: prev.seq + 1,
        }));
      } else {
        const committedSummary = isActiveSession
          ? extractReplyPreview(
              [...chat.messages].reverse().find((m) => m.role === "Assistant")?.parts ?? [],
              48,
            )
          : "后台任务已完成";
        const summary = isActiveSession
          ? committedSummary || lastLiveReplyTextRef.current
          : committedSummary;
        lastLiveReplyTextRef.current = "";
        const bubbleText = summary || "搞定啦！";
        setSignal((prev) => ({
          mood: "done",
          bubbleText,
          clickable: true,
          seq: prev.seq + 1,
        }));
        if (pet.ttsAutoRead && client && summary && summary !== lastSpokenRef.current) {
          lastSpokenRef.current = summary;
          void speakMessageText(client, summary).catch(() => {});
        }
      }
      return;
    }

    // 后续 chat.messages 刷新在滞留期内不得将 done/error 信号过早抹回 idle
    if (dwellUntilRef.current > Date.now()) {
      return;
    }

    setSignal((prev) =>
      prev.mood === "idle" && prev.bubbleText === null
        ? prev
        : { mood: "idle", bubbleText: null, clickable: false, seq: prev.seq + 1 },
    );
  }, [
    pet.running,
    pet.ttsAutoRead,
    isRunning,
    isActiveSession,
    pendingApprovalCount,
    pendingQuestionCount,
    liveParts,
    chat.bannerError,
    chat.messages,
    client,
    clearTerminalDwell,
  ]);

  // 单宿主互斥交接：双开时主窗在前台只显应用内，失焦/最小化自动切系统悬浮窗
  const overlaySupported = shellCaps.desktopPetOverlay;
  const showInApp =
    pet.running && pet.inAppEnabled && (!pet.desktopOverlayEnabled || !overlaySupported || mainFocused);
  const showOverlay =
    pet.running && pet.desktopOverlayEnabled && overlaySupported && (!pet.inAppEnabled || !mainFocused);

  const sessionTitle = useMemo(() => {
    if (targetSession) return targetSession.title || "未命名对话";
    if (pet.bindKind === "assistant" && pet.bindId) {
      const a = chat.assistants.find((item) => item.id === pet.bindId);
      return a ? `角色卡 · ${a.name}` : "指定角色卡";
    }
    if (pet.bindKind === "session" && !pet.bindId) return "未选择绑定会话";
    return "当前对话";
  }, [targetSession, pet.bindKind, pet.bindId, chat.assistants]);

  const latestOverlayPayload = useMemo(
    () => ({
      packId: pet.selectedPackId,
      sizePx: pet.sizePx,
      autoRoam: pet.autoRoam,
      speechBubble: pet.speechBubble,
      mood: signal.mood,
      bubbleText: signal.bubbleText,
      clickable: signal.clickable,
      sessionTitle,
    }),
    [pet.selectedPackId, pet.sizePx, pet.autoRoam, pet.speechBubble, signal, sessionTitle],
  );
  const overlaySyncRef = useRef({ showOverlay, payload: latestOverlayPayload });
  overlaySyncRef.current = { showOverlay, payload: latestOverlayPayload };

  // 同步 Windows 独立悬浮窗显隐与最新状态
  useEffect(() => {
    if (!overlaySupported) return;
    if (!pet.running || !pet.desktopOverlayEnabled) {
      void syncDesktopOverlayWindow("close");
      return;
    }
    if (!showOverlay) {
      void syncDesktopOverlayWindow("hide");
      return;
    }
    void syncDesktopOverlayWindow("open", latestOverlayPayload);
  }, [overlaySupported, pet.running, pet.desktopOverlayEnabled, showOverlay, latestOverlayPayload]);

  const targetSidRef = useRef(targetSid);
  targetSidRef.current = targetSid;

  // 监听独立悬浮窗就绪握手、主动关闭与点击回主窗事件（挂一次、卸载带 disposed 守卫）
  useEffect(() => {
    if (!getShellCapabilities().isTauri) return;
    let disposed = false;
    const unlisteners: Array<() => void> = [];
    void import("@tauri-apps/api/event")
      .then(async ({ listen }) => {
        const pairs = await Promise.all([
          listen("mio-pet-overlay-closed", () => {
            usePetStore.getState().handleOverlayClosedByUser();
          }),
          listen("mio-pet-overlay-focus-chat", () => {
            const sid = targetSidRef.current;
            const curClient = useNodeStore.getState().client;
            const curChat = useChatStore.getState();
            if (sid && curClient && sid !== curChat.activeSessionId) {
              void curChat.selectSession(curClient, sid);
            }
            useNavStore.getState().setActivePage("chat");
          }),
          listen("mio-pet-overlay-ready", () => {
            const cur = overlaySyncRef.current;
            if (cur.showOverlay) {
              void syncDesktopOverlayWindow("open", cur.payload);
            }
          }),
        ]);
        if (disposed) {
          for (const fn of pairs) fn();
          return;
        }
        unlisteners.push(...pairs);
      })
      .catch(() => {});
    return () => {
      disposed = true;
      for (const fn of unlisteners) fn();
    };
  }, []);

  const openBoundChat = useCallback(() => {
    if (targetSid && client && targetSid !== chat.activeSessionId) {
      void chat.selectSession(client, targetSid);
    }
    setActivePage("chat");
  }, [targetSid, client, chat, setActivePage]);

  const sendQuickTask = useCallback(
    async (rawText: string): Promise<string | null> => {
      const text = rawText.trim();
      if (!text) return null;
      if (!client) return "请先在「设置 → 服务器节点」中连接节点";
      if (pet.bindKind === "session" && !pet.bindId) {
        return "请先在伙伴配置中选择要绑定的会话";
      }
      if (pet.bindKind === "assistant" && !pet.bindId) {
        return "请先在伙伴配置中选择要绑定的角色卡";
      }
      try {
        if (targetSid) {
          if (targetSid !== chat.activeSessionId) {
            await chat.selectSession(client, targetSid);
            if (useNodeStore.getState().client !== client) return "节点已切换，请重试";
          }
          await chat.sendMessage(client, text);
          return null;
        }
        if (pet.bindKind === "assistant" && pet.bindId) {
          const created = await client.createSession(
            chat.activeWorkspaceId ?? undefined,
            chat.selectedModelId,
          );
          if (useNodeStore.getState().client !== client) return "节点已切换，请重试";
          await client.setSessionAssistant(created.id, pet.bindId);
          if (useNodeStore.getState().client !== client) return "节点已切换，请重试";
          await chat.selectSession(client, created.id);
          if (useNodeStore.getState().client !== client) return "节点已切换，请重试";
          await chat.sendMessage(client, text);
          return null;
        }
        await chat.sendMessage(client, text);
        return null;
      } catch (err) {
        return err instanceof Error ? err.message : String(err);
      }
    },
    [client, pet.bindKind, pet.bindId, targetSid, chat],
  );

  const stopBoundTask = useCallback(async () => {
    if (!client || !targetSid) return;
    try {
      await client.stopSession(targetSid);
    } catch {
      // 忽略已结束任务
    }
  }, [client, targetSid]);

  const taskSummary: PetTaskSummary = {
    sessionId: targetSid,
    sessionTitle,
    mood: signal.mood,
    statusText:
      signal.bubbleText ??
      (isRunning ? "任务执行中…" : pendingApprovalCount > 0 ? "等待确认…" : "当前空闲待命"),
    latestReply,
    toolSteps,
    pendingApprovalCount,
    pendingQuestionCount,
    isRunning,
  };

  return {
    showInApp,
    showOverlay,
    targetSid,
    signal,
    taskSummary,
    openBoundChat,
    sendQuickTask,
    stopBoundTask,
  };
}
