import { useState } from "react";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { resolveThinkingConfig, useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { GRADIENT_PRESETS, usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { BackgroundCenterPopover } from "./background/BackgroundCenterPopover";
import { ComposerBar } from "./composer/ComposerBar";
import { ConfigBoxPopover } from "./composer/ConfigBoxPopover";
import { SessionViewPopover, type SessionViewMode } from "./composer/SessionViewPopover";
import { MessageTimeline } from "./timeline/MessageTimeline";
import { SessionObserverView } from "./views/SessionObserverView";
import { SessionStatsView } from "./views/SessionStatsView";
import { SessionTraceView } from "./views/SessionTraceView";

interface ChatPageProps {
  connected: boolean;
}

/**
 * 主聊天舞台（1:1 还原安卓 `ChatTopBar` 极简留白构图）：
 * - 左上双图标胶囊：侧栏菜单 + 会话视图切换（对话 / 轨迹 / 统计 / 工作目录）；
 * - 中间整段留空，绝不堆标题或状态噪音；
 * - 右上三图标胶囊：会话配置盒 + 后台中心（子代理/后台任务/浏览器） + 新建会话。
 */
export function ChatPage({ connected }: ChatPageProps) {
  const node = useNodeStore();
  const chat = useChatStore();
  const prefs = usePreferencesStore();
  const colorMode = useThemeStore((s) => s.colorMode);

  const [viewMode, setViewMode] = useState<SessionViewMode>("chat");
  const [viewMenuOpen, setViewMenuOpen] = useState(false);
  const [configOpen, setConfigOpen] = useState(false);
  const [bgOpen, setBgOpen] = useState(false);
  const [bgActiveCount, setBgActiveCount] = useState(0);

  const activeWorkspace =
    chat.workspaces.find((w) => w.id === chat.activeWorkspaceId) ?? chat.workspaces[0] ?? null;
  const activeModel = chat.models.find((m) => m.id === chat.selectedModelId) ?? null;
  const thinkingCfg = resolveThinkingConfig(activeModel, chat.providers);
  const isGeneratingCurrent = Boolean(
    chat.activeSessionId && chat.generatingSessions[chat.activeSessionId],
  );

  const isDark =
    colorMode === "dark" ||
    (colorMode === "system" && window.matchMedia("(prefers-color-scheme: dark)").matches);
  const activeGradient =
    GRADIENT_PRESETS.find((g) => g.id === prefs.bgGradientId) ?? GRADIENT_PRESETS[0];

  const customBgStyle =
    prefs.bgMode === "solid"
      ? { background: prefs.bgSolidColor }
      : prefs.bgMode === "gradient"
        ? { background: isDark ? activeGradient.darkCss : activeGradient.lightCss }
        : undefined;

  return (
    <div style={customBgStyle} className="relative z-10 flex min-w-0 flex-1 flex-col overflow-hidden">
      {prefs.bgMode === "image" && prefs.bgImageUrl.trim() && (
        <div
          aria-hidden="true"
          style={{
            backgroundImage: `url(${prefs.bgImageUrl.trim()})`,
            opacity: prefs.bgOpacity,
          }}
          className="pointer-events-none absolute inset-0 -z-10 bg-cover bg-center"
        />
      )}
      <header
        data-tauri-drag-region
        className="pointer-events-none absolute inset-x-0 top-0 z-30 flex h-14 select-none items-center justify-between px-4"
      >
        {/* 左上双图标悬浮胶囊：侧栏开关 + 会话视图（对话 / 轨迹 / 统计 / 工作目录） */}
        <div className="mio-pill-surface pointer-events-auto relative flex items-center gap-0.5 rounded-full p-1">
          <IconButton
            label="切换侧栏 (Ctrl+B)"
            size="md"
            onClick={() => chat.setSidebarOpen(!chat.sidebarOpen)}
            className="rounded-full"
          >
            <AppIcons.SidebarToggle className="h-5 w-5" />
          </IconButton>

          <div className="relative">
            <IconButton
              label="工作视图（对话 / 实况 / 轨迹 / 统计 / 工作目录）"
              active={viewMenuOpen || viewMode !== "chat"}
              size="md"
              onClick={() => {
                setConfigOpen(false);
                setBgOpen(false);
                setViewMenuOpen((v) => !v);
              }}
              className="relative rounded-full"
            >
              <span className="relative inline-flex h-5 w-5 items-center justify-center">
                <AppIcons.ViewChat
                  className={`absolute inset-0 h-5 w-5 transition-all duration-150 ${
                    viewMode === "chat" ? "scale-100 opacity-100" : "scale-75 opacity-0"
                  }`}
                />
                <AppIcons.ViewObserver
                  className={`absolute inset-0 h-5 w-5 transition-all duration-150 ${
                    viewMode === "observer" ? "scale-100 opacity-100" : "scale-75 opacity-0"
                  }`}
                />
                <AppIcons.ViewTrace
                  className={`absolute inset-0 h-5 w-5 transition-all duration-150 ${
                    viewMode === "trace" ? "scale-100 opacity-100" : "scale-75 opacity-0"
                  }`}
                />
                <AppIcons.ViewStats
                  className={`absolute inset-0 h-5 w-5 transition-all duration-150 ${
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
              onClose={() => setViewMenuOpen(false)}
              view={viewMode}
              onSelectView={setViewMode}
              workspacePath={activeWorkspace?.path ?? ""}
            />
          </div>
        </div>

        {/* 右上三图标悬浮胶囊：会话逻辑配置盒 + 后台中心（子代理/任务/浏览器） + 新建会话 */}
        <div className="mio-pill-surface pointer-events-auto relative flex items-center gap-0.5 rounded-full p-1">
          <div className="relative">
            <IconButton
              label="会话配置"
              active={configOpen}
              size="md"
              onClick={() => {
                setViewMenuOpen(false);
                setBgOpen(false);
                setConfigOpen((v) => !v);
              }}
              className="rounded-full"
            >
              <AppIcons.ConfigBox className="h-5 w-5" />
            </IconButton>
            <ConfigBoxPopover
              open={configOpen}
              onClose={() => setConfigOpen(false)}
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
              onClick={() => {
                setViewMenuOpen(false);
                setConfigOpen(false);
                setBgOpen((v) => !v);
              }}
              className="relative rounded-full"
            >
              <AppIcons.BackgroundCenter className="h-5 w-5" />
              {bgActiveCount > 0 && (
                <span className="absolute right-1 top-0.5 text-[10px] font-bold leading-none text-[var(--mio-accent)]">
                  {bgActiveCount}
                </span>
              )}
            </IconButton>
            <BackgroundCenterPopover
              open={bgOpen}
              onClose={() => setBgOpen(false)}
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
              setViewMode("chat");
              chat.startNewChat();
            }}
            className="rounded-full"
          >
            <AppIcons.NewChat className="h-5 w-5" />
          </IconButton>
        </div>
      </header>

      {chat.bannerError && (
        <div className="mx-auto mt-16 flex w-[calc(100%-48px)] max-w-[var(--mio-chat-column)] shrink-0 items-center justify-between gap-2 rounded-[12px] border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)] px-3.5 py-2 text-[12.5px] text-[var(--mio-danger)]">
          <span className="truncate">{chat.bannerError}</span>
          <IconButton label="关闭提示" size="sm" onClick={chat.clearError}>
            <AppIcons.Close className="h-3.5 w-3.5" />
          </IconButton>
        </div>
      )}

      {viewMode === "chat" && (
        <>
          <MessageTimeline
            messages={chat.messages}
            models={chat.models}
            versions={chat.versions}
            liveReply={chat.liveReply}
            loading={chat.loadingTimeline}
            autoFollow={prefs.autoScroll}
            onRegenerate={(id) => void chat.regenerateMessage(node.client, id)}
            onDelete={(id) => void chat.deleteMessage(node.client, id)}
            onSelectVersion={(vid) => void chat.selectVersion(node.client, vid)}
            onA2uiAction={(actionText) => void chat.sendMessage(node.client, actionText)}
          />

          <ComposerBar
            models={chat.models}
            selectedModelId={chat.selectedModelId}
            thinkingLevels={thinkingCfg.levels}
            thinkingIndex={thinkingCfg.selectedIndex}
            generating={isGeneratingCurrent}
            disabled={!connected}
            onSelectModel={(id) => void chat.selectModel(node.client, id)}
            onSelectThinking={(idx) => void chat.selectThinkingLevel(node.client, idx)}
            onSend={(text) => chat.sendMessage(node.client, text)}
            onStop={() => chat.stopCurrent(node.client)}
          />
        </>
      )}

      {viewMode === "observer" && (
        <SessionObserverView
          sessionId={chat.activeSessionId}
          messages={chat.messages}
          liveReply={chat.liveReply}
          activeModel={activeModel}
          permissionMode={chat.sessionPermission}
          onOpenSubagent={(sid) => {
            setViewMode("chat");
            void chat.selectSession(node.client, sid);
          }}
        />
      )}
      {viewMode === "trace" && <SessionTraceView sessionId={chat.activeSessionId} />}
      {viewMode === "stats" && (
        <SessionStatsView
          sessionId={chat.activeSessionId}
          messages={chat.messages}
          activeModel={activeModel}
        />
      )}
    </div>
  );
}
