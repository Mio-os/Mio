import { useEffect, useState } from "react";
import { useShallow } from "zustand/react/shallow";
import { AppIcons, IconButton, showToast } from "@/designsystem";
import { isCanonicalLocalToolGroup, useClientScope } from "@/shared";
import {
  findActiveSession,
  resolveEffectivePermission,
  resolveEffectiveSessionConfig,
  resolveThinkingConfig,
  useChatStore,
} from "@/store/chatStore";
import { SESSION_VIEW_ROUTES, useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { BackgroundCenterPopover } from "./background/BackgroundCenterPopover";
import { ConfigBoxPopover } from "./composer/ConfigBoxPopover";
import {
  SessionConfigModal,
  type SessionConfigTab,
} from "./composer/sessionConfig/SessionConfigModal";
import { SessionViewPopover } from "./composer/SessionViewPopover";

/**
 * 工作页顶部左侧凸耳操作组（侧栏折叠钮随窄窗阈值丝滑收缩淡出，绝不硬切跳变；会话视图全程跟随流体尺寸）。
 */
export function ChatTopBarLeftActions({
  sidebarAllowed = true,
  buttonSize = 34,
  iconSize = 19,
}: {
  sidebarAllowed?: boolean;
  buttonSize?: number;
  iconSize?: number;
}) {
  const chat = useChatStore(
    useShallow((s) => ({
      activeSessionId: s.activeSessionId,
      sessions: s.sessions,
      activeSubagents: s.activeSubagents,
      viewedSubagent: s.viewedSubagent,
      globalConfig: s.globalConfig,
      workspaceConfigs: s.workspaceConfigs,
      draftConfigByWorkspace: s.draftConfigByWorkspace,
      activeWorkspaceId: s.activeWorkspaceId,
      workspaces: s.workspaces,
      generatingSessions: s.generatingSessions,
      sidebarOpen: s.sidebarOpen,
      setSidebarOpen: s.setSidebarOpen,
    })),
  );
  const viewMode = useNavStore((s) => s.sessionViewMode);
  const setViewMode = useNavStore((s) => s.setSessionViewMode);
  const openPopover = useNavStore((s) => s.chatTopPopover);
  const setOpenPopover = useNavStore((s) => s.setChatTopPopover);

  const effectiveCfg = resolveEffectiveSessionConfig(chat);
  const resolvedWorkspaceId = effectiveCfg.workspaceId || chat.activeWorkspaceId || "";
  const activeWorkspace =
    chat.workspaces.find((w) => w.id === resolvedWorkspaceId) ?? chat.workspaces[0] ?? null;
  const resolvedWorkspacePath = activeWorkspace?.path || effectiveCfg.workspaceCwd || "";
  const isGeneratingCurrent = Boolean(
    chat.activeSessionId && chat.generatingSessions[chat.activeSessionId],
  );
  const viewMenuOpen = openPopover === "view";
  const btnStyle = { width: `${buttonSize}px`, height: `${buttonSize}px` };
  const icoStyle = { width: `${iconSize}px`, height: `${iconSize}px` };

  return (
    <>
      <div
        aria-hidden={!sidebarAllowed}
        style={{
          width: sidebarAllowed ? `${buttonSize}px` : "0px",
          opacity: sidebarAllowed ? 1 : 0,
          transform: sidebarAllowed ? "scale(1)" : "scale(0.76)",
          marginRight: sidebarAllowed ? "0px" : "-4px",
        }}
        className={`shrink-0 overflow-hidden transition-[width,opacity,transform,margin] duration-220 ease-[cubic-bezier(0.22,1,0.36,1)] ${
          sidebarAllowed ? "pointer-events-auto" : "pointer-events-none"
        }`}
      >
        <IconButton
          label="切换侧栏 (Ctrl+B)"
          size="md"
          disabled={!sidebarAllowed}
          onClick={() => chat.setSidebarOpen(!chat.sidebarOpen)}
          style={btnStyle}
          className="rounded-full"
        >
          <AppIcons.SidebarToggle style={icoStyle} />
        </IconButton>
      </div>

      <div className="relative">
        <IconButton
          label="工作视图（对话 / 实况 / 轨迹 / 统计 / 工作目录）"
          active={viewMenuOpen || viewMode !== "chat"}
          size="md"
          onMouseEnter={() => {
            const { client, activeNodeId } = useNodeStore.getState();
            const sid = useChatStore.getState().activeSessionId;
            if (client && sid) {
              void usePageCacheStore.getState().ensureSessionInsights(client, activeNodeId, sid);
            }
          }}
          onClick={() => {
            const nextOpen = !viewMenuOpen;
            setOpenPopover(nextOpen ? "view" : null);
            if (nextOpen) {
              const { client, activeNodeId } = useNodeStore.getState();
              const sid = useChatStore.getState().activeSessionId;
              if (client && sid) {
                void usePageCacheStore
                  .getState()
                  .ensureSessionInsights(client, activeNodeId, sid, {
                    includeSubagents: true,
                    includeNet: true,
                  });
              }
            }
          }}
          style={btnStyle}
          className="relative rounded-full"
        >
          <span style={icoStyle} className="relative inline-flex items-center justify-center">
            {SESSION_VIEW_ROUTES.map((item) => {
              const Icon = AppIcons[item.icon];
              return (
                <Icon
                  key={item.id}
                  style={icoStyle}
                  className={`absolute inset-0 transition-all duration-150 ${
                    viewMode === item.id ? "scale-100 opacity-100" : "scale-75 opacity-0"
                  }`}
                />
              );
            })}
          </span>
          {isGeneratingCurrent && (
            <span className="absolute right-1.5 top-1.5 h-1.5 w-1.5 animate-pulse rounded-full bg-[var(--mio-accent)]" />
          )}
        </IconButton>

        <SessionViewPopover
          open={viewMenuOpen}
          onClose={() => setOpenPopover(null)}
          view={viewMode}
          onSelectView={setViewMode}
          workspacePath={resolvedWorkspacePath}
        />
      </div>
    </>
  );
}

/**
 * 工作页顶部右侧凸耳操作组（会话配置 + 后台中心 + 新建对话，全程随窗口宽度连续微调尺寸）。
 */
export function ChatTopBarRightActions({
  connected,
  buttonSize = 34,
  iconSize = 19,
}: {
  connected: boolean;
  buttonSize?: number;
  iconSize?: number;
}) {
  const client = useNodeStore((s) => s.client);
  const chat = useChatStore(
    useShallow((s) => ({
      activeSessionId: s.activeSessionId,
      sessions: s.sessions,
      activeSubagents: s.activeSubagents,
      viewedSubagent: s.viewedSubagent,
      globalConfig: s.globalConfig,
      workspaceConfigs: s.workspaceConfigs,
      draftConfigByWorkspace: s.draftConfigByWorkspace,
      draftPermissionByWorkspace: s.draftPermissionByWorkspace,
      activeWorkspaceId: s.activeWorkspaceId,
      workspaces: s.workspaces,
      models: s.models,
      selectedModelId: s.selectedModelId,
      providers: s.providers,
      assistants: s.assistants,
      sessionPermission: s.sessionPermission,
      permissionChallengeId: s.permissionChallengeId,
      compressSession: s.compressSession,
      selectPermission: s.selectPermission,
      confirmPermission: s.confirmPermission,
      cancelPermission: s.cancelPermission,
      selectThinkingLevel: s.selectThinkingLevel,
      selectSession: s.selectSession,
      startNewChat: s.startNewChat,
    })),
  );
  const setViewMode = useNavStore((s) => s.setSessionViewMode);
  const openPopover = useNavStore((s) => s.chatTopPopover);
  const setOpenPopover = useNavStore((s) => s.setChatTopPopover);
  const [bgActiveCount, setBgActiveCount] = useState(0);
  const [sessionConfigTab, setSessionConfigTab] = useState<SessionConfigTab | null>(null);
  const [compressing, setCompressing] = useState(false);
  const scope = useClientScope(client);

  useEffect(() => {
    scope.invalidateChannel("compress");
    setCompressing(false);
  }, [client, chat.activeSessionId, scope]);

  const activeSession = findActiveSession(chat);
  const effectiveCfg = resolveEffectiveSessionConfig(chat);
  const resolvedWorkspaceId = effectiveCfg.workspaceId || chat.activeWorkspaceId || "";
  const activeWorkspace =
    chat.workspaces.find((w) => w.id === resolvedWorkspaceId) ?? chat.workspaces[0] ?? null;
  const activeModel = chat.models.find((m) => m.id === chat.selectedModelId) ?? null;
  const thinkingCfg = resolveThinkingConfig(activeModel, chat.providers);
  const thinkingLabel =
    thinkingCfg.levels[thinkingCfg.selectedIndex]?.label ??
    thinkingCfg.levels[0]?.label ??
    "关闭";
  const enabledLocalToolCount = (effectiveCfg.localTools ?? []).filter(
    isCanonicalLocalToolGroup,
  ).length;
  const activeAssistantId = activeSession
    ? activeSession.assistantId || ""
    : effectiveCfg.defaultAssistantId || "";
  const boundAssistant = activeAssistantId
    ? chat.assistants.find((a) => a.id === activeAssistantId)?.name?.trim()
    : undefined;
  const hasPreset = Boolean(effectiveCfg.presetId?.trim());
  const hasOtherBinding = Boolean(
    (effectiveCfg.regexGroupIds?.length ?? 0) > 0 ||
      effectiveCfg.knowledgeBaseId?.trim() ||
      effectiveCfg.workenvId?.trim() ||
      effectiveCfg.imageModelId?.trim() ||
      effectiveCfg.advancedImageProfileId?.trim() ||
      effectiveCfg.videoProfileId?.trim() ||
      effectiveCfg.compressModelId?.trim(),
  );
  const bindingSummary =
    [boundAssistant || null, hasPreset ? "已绑定预设" : null]
      .filter(Boolean)
      .join(" · ") || (hasOtherBinding ? "已绑定" : "未绑定");

  async function handleCompressNow() {
    if (compressing) return;
    if (!chat.activeSessionId) {
      showToast("当前尚无历史对话可压缩", "info");
      return;
    }
    const run = scope.beginChannel("compress");
    if (!run) {
      showToast("当前未连接到服务器节点，无法执行上下文压缩", "error");
      return;
    }
    setCompressing(true);
    try {
      const res = await chat.compressSession(run.client);
      if (!run.isCurrent()) return;
      if (res) {
        if (res.foldedCount > 0) {
          showToast(`上下文压缩完成：已折叠 ${res.foldedCount} 条消息`, "success");
        } else if ((res.prunedCalls ?? 0) > 0 || (res.freedTokens ?? 0) > 0) {
          showToast(
            `预压缩完成：已遮蔽 ${res.prunedCalls ?? 0} 条工具结果，释放约 ${(res.freedTokens ?? 0).toLocaleString()} token`,
            "success",
          );
        } else {
          showToast(res.reason || "当前上下文未达压缩阈值", "info");
        }
      }
    } finally {
      run.apply(() => setCompressing(false));
    }
  }

  const configOpen = openPopover === "config";
  const bgOpen = openPopover === "bg";
  const btnStyle = { width: `${buttonSize}px`, height: `${buttonSize}px` };
  const icoStyle = { width: `${iconSize}px`, height: `${iconSize}px` };

  return (
    <>
      <div className="relative">
        <IconButton
          label="会话与工作区配置"
          active={configOpen || sessionConfigTab !== null}
          size="md"
          onClick={() => setOpenPopover(configOpen ? null : "config")}
          style={btnStyle}
          className="rounded-full"
        >
          <AppIcons.ConfigBox style={icoStyle} />
        </IconButton>
        <ConfigBoxPopover
          open={configOpen}
          onClose={() => setOpenPopover(null)}
          hasActiveSession={Boolean(chat.activeSessionId)}
          thinkingLabel={thinkingLabel}
          enabledLocalToolCount={enabledLocalToolCount}
          permissionMode={resolveEffectivePermission(chat)}
          permissionChallengeId={chat.permissionChallengeId}
          onChangePermission={(mode) => void chat.selectPermission(client, mode)}
          onConfirmPermission={() => void chat.confirmPermission(client)}
          onCancelPermission={() => void chat.cancelPermission(client)}
          workspaceName={activeWorkspace?.name ?? ""}
          bindingSummary={bindingSummary}
          compressing={compressing}
          onOpenSessionTab={setSessionConfigTab}
          onCompressNow={() => void handleCompressNow()}
        />
      </div>

      <SessionConfigModal
        openTab={sessionConfigTab}
        onChangeTab={setSessionConfigTab}
        workspaceId={activeWorkspace?.id || "default"}
        workspaceName={activeWorkspace?.name ?? ""}
        modelName={activeModel ? activeModel.name || activeModel.wireId : ""}
        thinkingLevels={thinkingCfg.levels}
        thinkingIndex={thinkingCfg.selectedIndex}
        onChangeThinking={(idx) => chat.selectThinkingLevel(client, idx)}
      />

      <div className="relative">
        <IconButton
          label="后台中心（子代理 / 任务 / 浏览器）"
          active={bgOpen}
          size="md"
          onClick={() => setOpenPopover(bgOpen ? null : "bg")}
          style={btnStyle}
          className="relative rounded-full"
        >
          <AppIcons.BackgroundCenter style={icoStyle} />
          {bgActiveCount > 0 && (
            <span className="absolute right-1 top-0.5 text-mio-2xs font-bold leading-none text-[var(--mio-accent)]">
              {bgActiveCount}
            </span>
          )}
        </IconButton>
        <BackgroundCenterPopover
          open={bgOpen}
          onClose={() => setOpenPopover(null)}
          sessionId={chat.activeSessionId}
          onOpenSubagent={(sub) => {
            setViewMode("chat");
            void chat.selectSession(client, sub.id, sub);
          }}
          onOpenSessionId={(sid) => {
            setViewMode("chat");
            void chat.selectSession(client, sid);
          }}
          onActiveCountChange={setBgActiveCount}
        />
      </div>

      <IconButton
        label="新建对话"
        size="md"
        disabled={!connected}
        onClick={() => {
          setOpenPopover(null);
          setViewMode("chat");
          chat.startNewChat();
        }}
        style={btnStyle}
        className="rounded-full"
      >
        <AppIcons.NewChat style={icoStyle} />
      </IconButton>
    </>
  );
}
