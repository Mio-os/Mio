import { useCallback, useEffect, useState } from "react";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { ComposerBar, type ThinkingLevel } from "./composer/ComposerBar";
import { ConfigBoxPopover, type PermissionMode } from "./composer/ConfigBoxPopover";
import { InspectorDrawer } from "./inspector/InspectorDrawer";
import { ChatSidebar } from "./sidebar/ChatSidebar";
import { MessageTimeline } from "./timeline/MessageTimeline";

export function ChatWorkbench() {
  const node = useNodeStore();
  const chat = useChatStore();

  const [configOpen, setConfigOpen] = useState(false);
  const [thinkingLevel, setThinkingLevel] = useState<ThinkingLevel>("medium");
  const [permissionMode, setPermissionMode] = useState<PermissionMode>("auto");
  const [autoFollow, setAutoFollow] = useState(true);

  const handleConnect = useCallback(async () => {
    chat.resetForNodeSwitch();
    await node.connectActiveNode(
      async (client) => {
        await chat.hydrateFromClient(client);
      },
      (env) => {
        chat.handleServerEvent(useNodeStore.getState().client, env, (ms) =>
          useNodeStore.getState().setHeartbeat(ms),
        );
      },
    );
  }, [chat, node]);

  const handleEnablePreview = useCallback(async () => {
    chat.resetForNodeSwitch();
    await node.enablePreviewMode(
      async (client) => {
        await chat.hydrateFromClient(client);
      },
      (env) => {
        chat.handleServerEvent(useNodeStore.getState().client, env, (ms) =>
          useNodeStore.getState().setHeartbeat(ms),
        );
      },
    );
  }, [chat, node]);

  useEffect(() => {
    function onKeyDown(e: KeyboardEvent) {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "b") {
        e.preventDefault();
        useChatStore.getState().setSidebarOpen(!useChatStore.getState().sidebarOpen);
      } else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "i") {
        e.preventDefault();
        useChatStore.getState().setInspectorOpen(!useChatStore.getState().inspectorOpen);
      } else if (e.key === "Escape") {
        const s = useChatStore.getState();
        if (s.activeSessionId && s.generatingSessions[s.activeSessionId]) {
          void s.stopCurrent(useNodeStore.getState().client);
        }
      }
    }
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, []);

  const activeSession = chat.sessions.find((s) => s.id === chat.activeSessionId) ?? null;
  const isGeneratingCurrent = Boolean(
    chat.activeSessionId && chat.generatingSessions[chat.activeSessionId],
  );
  const connected = node.status === "connected" && node.client !== null;
  const nodeLabel =
    node.serverInfo?.name || (node.status === "connecting" ? "连接中…" : "未连接节点");

  return (
    <div className="mio-bg-canvas flex h-full w-full overflow-hidden text-[var(--mio-text)]">
      {chat.sidebarOpen && (
        <ChatSidebar
          assistants={chat.assistants}
          sessions={chat.sessions}
          selectedAssistantId={chat.selectedAssistantId}
          activeSessionId={chat.activeSessionId}
          generatingSessions={chat.generatingSessions}
          searchQuery={chat.searchQuery}
          connected={connected}
          nodeLabel={nodeLabel}
          previewMode={node.previewMode}
          onSearchChange={chat.setSearchQuery}
          onNewChat={chat.startNewChat}
          onSelectAssistant={(id) => void chat.selectAssistant(node.client, id)}
          onSelectSession={(id) => void chat.selectSession(node.client, id)}
          onRenameSession={(id, title) => void chat.renameSession(node.client, id, title)}
          onTogglePin={(id, pinned) => void chat.togglePinSession(node.client, id, pinned)}
          onDeleteSession={(id) => void chat.deleteSession(node.client, id)}
          onOpenNodePanel={() => chat.setInspectorOpen(true)}
        />
      )}

      {/* 主聊天舞台：悬浮毛玻璃顶栏 + 通透时间线 + 悬浮输入舱 */}
      <div className="relative z-10 flex min-w-0 flex-1 flex-col">
        <header
          data-tauri-drag-region
          className="pointer-events-none absolute inset-x-0 top-0 z-30 flex h-14 select-none items-center justify-between px-4"
        >
          {/* 左侧悬浮毛玻璃胶囊（抽屉开关 + 当前会话标题） */}
          <div className="mio-pill-surface pointer-events-auto flex max-w-[50%] items-center gap-1 rounded-full px-1.5 py-1">
            <IconButton
              label="切换侧栏 (Ctrl+B)"
              active={chat.sidebarOpen}
              size="sm"
              onClick={() => chat.setSidebarOpen(!chat.sidebarOpen)}
              className="rounded-full"
            >
              <AppIcons.SidebarToggle className="h-4 w-4" />
            </IconButton>
            <span className="truncate pr-2.5 text-[13px] font-semibold text-[var(--mio-text)]">
              {activeSession?.title || "新对话"}
            </span>
          </div>

          {/* 右侧悬浮毛玻璃三联胶囊（会话配置与外观盒 · 离线预览 · 节点面板 · 新建） */}
          <div className="pointer-events-auto flex items-center gap-2">
            {!connected && (
              <button
                type="button"
                onClick={() => void handleEnablePreview()}
                style={{
                  boxShadow:
                    "inset 0 1px 0 rgba(255,255,255,0.3), 0 4px 12px -3px color-mix(in srgb, var(--mio-accent) 50%, transparent)",
                }}
                className="mio-tactile inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-full bg-[var(--mio-accent)] px-3.5 text-[12.5px] font-medium text-[var(--mio-accent-fg)]"
              >
                <AppIcons.Preview className="h-3.5 w-3.5" />
                <span>离线预览</span>
              </button>
            )}

            <div className="mio-pill-surface relative flex items-center gap-0.5 rounded-full px-1.5 py-1">
              <div className="relative">
                <IconButton
                  label="会话配置与主题外观"
                  active={configOpen}
                  size="sm"
                  onClick={() => setConfigOpen((v) => !v)}
                  className="rounded-full"
                >
                  <AppIcons.ConfigBox className="h-4 w-4" />
                </IconButton>
                <ConfigBoxPopover
                  open={configOpen}
                  onClose={() => setConfigOpen(false)}
                  permissionMode={permissionMode}
                  onChangePermission={setPermissionMode}
                  autoFollow={autoFollow}
                  onChangeAutoFollow={setAutoFollow}
                />
              </div>

              <IconButton
                label="节点与连接状态 (Ctrl+I)"
                active={chat.inspectorOpen}
                size="sm"
                onClick={() => chat.setInspectorOpen(!chat.inspectorOpen)}
                className="rounded-full"
              >
                <AppIcons.InspectorToggle className="h-4 w-4" />
              </IconButton>

              <IconButton
                label="新建对话"
                size="sm"
                disabled={!connected}
                onClick={chat.startNewChat}
                className="rounded-full"
              >
                <AppIcons.NewChat className="h-4 w-4" />
              </IconButton>
            </div>
          </div>
        </header>

        {chat.bannerError && (
          <div className="mx-auto mt-16 flex w-[calc(100%-48px)] max-w-[820px] shrink-0 items-center justify-between gap-2 rounded-[12px] border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)] px-3.5 py-2 text-[12.5px] text-[var(--mio-danger)]">
            <span className="truncate">{chat.bannerError}</span>
            <IconButton label="关闭提示" size="sm" onClick={chat.clearError}>
              <AppIcons.Close className="h-3.5 w-3.5" />
            </IconButton>
          </div>
        )}

        <MessageTimeline
          messages={chat.messages}
          models={chat.models}
          versions={chat.versions}
          liveReply={chat.liveReply}
          loading={chat.loadingTimeline}
          autoFollow={autoFollow}
          onRegenerate={(id) => void chat.regenerateMessage(node.client, id)}
          onDelete={(id) => void chat.deleteMessage(node.client, id)}
          onSelectVersion={(vid) => void chat.selectVersion(node.client, vid)}
          onA2uiAction={(actionText) => void chat.sendMessage(node.client, actionText)}
        />

        <ComposerBar
          models={chat.models}
          selectedModelId={chat.selectedModelId}
          thinkingLevel={thinkingLevel}
          generating={isGeneratingCurrent}
          disabled={!connected}
          onSelectModel={chat.setSelectedModelId}
          onSelectThinking={setThinkingLevel}
          onSend={(text) => chat.sendMessage(node.client, text)}
          onStop={() => chat.stopCurrent(node.client)}
        />
      </div>

      {chat.inspectorOpen && (
        <InspectorDrawer
          nodes={node.nodes}
          activeNodeId={node.activeNodeId}
          previewMode={node.previewMode}
          status={node.status}
          error={node.error}
          serverInfo={node.serverInfo}
          lastHeartbeatMs={node.lastHeartbeatMs}
          providerCount={chat.providers.length}
          modelCount={chat.models.length}
          sessionCount={chat.sessions.length}
          onSelectNode={node.selectNode}
          onUpsertNode={node.upsertNode}
          onRemoveNode={node.removeNode}
          onConnect={() => void handleConnect()}
          onEnablePreview={() => void handleEnablePreview()}
          onClose={() => chat.setInspectorOpen(false)}
        />
      )}
    </div>
  );
}
