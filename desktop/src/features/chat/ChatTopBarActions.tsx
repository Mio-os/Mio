import { useState } from "react";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { resolveThinkingConfig, useChatStore } from "@/store/chatStore";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { BackgroundCenterPopover } from "./background/BackgroundCenterPopover";
import { ConfigBoxPopover } from "./composer/ConfigBoxPopover";
import { SessionViewPopover } from "./composer/SessionViewPopover";

/**
 * 工作页顶部左侧凸耳操作组（侧栏折叠 + 会话视图：对话 / 实况 / 轨迹 / 统计 / 工作目录）。
 */
export function ChatTopBarLeftActions() {
  const chat = useChatStore();
  const viewMode = useNavStore((s) => s.sessionViewMode);
  const setViewMode = useNavStore((s) => s.setSessionViewMode);
  const openPopover = useNavStore((s) => s.chatTopPopover);
  const setOpenPopover = useNavStore((s) => s.setChatTopPopover);

  const activeWorkspace =
    chat.workspaces.find((w) => w.id === chat.activeWorkspaceId) ?? chat.workspaces[0] ?? null;
  const isGeneratingCurrent = Boolean(
    chat.activeSessionId && chat.generatingSessions[chat.activeSessionId],
  );
  const viewMenuOpen = openPopover === "view";

  return (
    <>
      <IconButton
        label="切换侧栏 (Ctrl+B)"
        size="md"
        onClick={() => chat.setSidebarOpen(!chat.sidebarOpen)}
        className="h-[34px] w-[34px] rounded-full"
      >
        <AppIcons.SidebarToggle className="h-[19px] w-[19px]" />
      </IconButton>

      <div className="relative">
        <IconButton
          label="工作视图（对话 / 实况 / 轨迹 / 统计 / 工作目录）"
          active={viewMenuOpen || viewMode !== "chat"}
          size="md"
          onClick={() => setOpenPopover(viewMenuOpen ? null : "view")}
          className="relative h-[34px] w-[34px] rounded-full"
        >
          <span className="relative inline-flex h-[19px] w-[19px] items-center justify-center">
            <AppIcons.ViewChat
              className={`absolute inset-0 h-[19px] w-[19px] transition-all duration-150 ${
                viewMode === "chat" ? "scale-100 opacity-100" : "scale-75 opacity-0"
              }`}
            />
            <AppIcons.ViewObserver
              className={`absolute inset-0 h-[19px] w-[19px] transition-all duration-150 ${
                viewMode === "observer" ? "scale-100 opacity-100" : "scale-75 opacity-0"
              }`}
            />
            <AppIcons.ViewTrace
              className={`absolute inset-0 h-[19px] w-[19px] transition-all duration-150 ${
                viewMode === "trace" ? "scale-100 opacity-100" : "scale-75 opacity-0"
              }`}
            />
            <AppIcons.ViewStats
              className={`absolute inset-0 h-[19px] w-[19px] transition-all duration-150 ${
                viewMode === "stats" ? "scale-100 opacity-100" : "scale-75 opacity-0"
              }`}
            />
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
          workspacePath={activeWorkspace?.path ?? ""}
        />
      </div>
    </>
  );
}

/**
 * 工作页顶部右侧凸耳操作组（会话配置 + 后台中心 + 新建对话，紧贴窗口三键左侧对称排布）。
 */
export function ChatTopBarRightActions({ connected }: { connected: boolean }) {
  const node = useNodeStore();
  const chat = useChatStore();
  const setViewMode = useNavStore((s) => s.setSessionViewMode);
  const openPopover = useNavStore((s) => s.chatTopPopover);
  const setOpenPopover = useNavStore((s) => s.setChatTopPopover);
  const [bgActiveCount, setBgActiveCount] = useState(0);

  const activeWorkspace =
    chat.workspaces.find((w) => w.id === chat.activeWorkspaceId) ?? chat.workspaces[0] ?? null;
  const activeModel = chat.models.find((m) => m.id === chat.selectedModelId) ?? null;
  const thinkingCfg = resolveThinkingConfig(activeModel, chat.providers);

  const configOpen = openPopover === "config";
  const bgOpen = openPopover === "bg";

  return (
    <>
      <div className="relative">
        <IconButton
          label="会话配置"
          active={configOpen}
          size="md"
          onClick={() => setOpenPopover(configOpen ? null : "config")}
          className="h-[34px] w-[34px] rounded-full"
        >
          <AppIcons.ConfigBox className="h-[19px] w-[19px]" />
        </IconButton>
        <ConfigBoxPopover
          open={configOpen}
          onClose={() => setOpenPopover(null)}
          thinkingLevels={thinkingCfg.levels}
          thinkingIndex={thinkingCfg.selectedIndex}
          onChangeThinking={(idx) => void chat.selectThinkingLevel(node.client, idx)}
          permissionMode={chat.sessionPermission}
          permissionChallengeId={chat.permissionChallengeId}
          onChangePermission={(mode) => void chat.selectPermission(node.client, mode)}
          onConfirmPermission={() => void chat.confirmPermission(node.client)}
          workspaceName={activeWorkspace?.name ?? ""}
        />
      </div>

      <div className="relative">
        <IconButton
          label="后台中心（子代理 / 任务 / 浏览器）"
          active={bgOpen}
          size="md"
          onClick={() => setOpenPopover(bgOpen ? null : "bg")}
          className="relative h-[34px] w-[34px] rounded-full"
        >
          <AppIcons.BackgroundCenter className="h-[19px] w-[19px]" />
          {bgActiveCount > 0 && (
            <span className="absolute right-1 top-0.5 text-[10px] font-bold leading-none text-[var(--mio-accent)]">
              {bgActiveCount}
            </span>
          )}
        </IconButton>
        <BackgroundCenterPopover
          open={bgOpen}
          onClose={() => setOpenPopover(null)}
          sessionId={chat.activeSessionId}
          onOpenSubagent={(sid) => {
            setViewMode("chat");
            void chat.selectSession(node.client, sid);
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
        className="h-[34px] w-[34px] rounded-full"
      >
        <AppIcons.NewChat className="h-[19px] w-[19px]" />
      </IconButton>
    </>
  );
}
