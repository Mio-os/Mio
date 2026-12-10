import { useCallback, useEffect } from "react";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { ComposerBar } from "./composer/ComposerBar";
import { InspectorDrawer } from "./inspector/InspectorDrawer";
import { ChatSidebar } from "./sidebar/ChatSidebar";
import { MessageTimeline } from "./timeline/MessageTimeline";

export function ChatWorkbench() {
  const node = useNodeStore();
  const chat = useChatStore();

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

  // 桌面端快捷键：Ctrl+B 折左栏 / Ctrl+I 折右栏 / Esc 停止当前生成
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

  return (
    <div className="flex h-full w-full overflow-hidden bg-[var(--mio-bg)] text-[var(--mio-text)]">
      {chat.sidebarOpen && (
        <ChatSidebar
          assistants={chat.assistants}
          sessions={chat.sessions}
          selectedAssistantId={chat.selectedAssistantId}
          activeSessionId={chat.activeSessionId}
          generatingSessions={chat.generatingSessions}
          searchQuery={chat.searchQuery}
          connected={connected}
          onSearchChange={chat.setSearchQuery}
          onNewChat={chat.startNewChat}
          onSelectAssistant={(id) => void chat.selectAssistant(node.client, id)}
          onSelectSession={(id) => void chat.selectSession(node.client, id)}
          onRenameSession={(id, title) => void chat.renameSession(node.client, id, title)}
          onTogglePin={(id, pinned) => void chat.togglePinSession(node.client, id, pinned)}
          onDeleteSession={(id) => void chat.deleteSession(node.client, id)}
        />
      )}

      <div className="flex min-w-0 flex-1 flex-col">
        <header
          data-tauri-drag-region
          className="flex h-12 shrink-0 select-none items-center justify-between border-b border-[var(--mio-border)] bg-[var(--mio-surface)] px-3"
        >
          <div className="flex min-w-0 items-center gap-2">
            <IconButton
              label="切换左侧栏 (Ctrl+B)"
              active={chat.sidebarOpen}
              onClick={() => chat.setSidebarOpen(!chat.sidebarOpen)}
            >
              <AppIcons.SidebarToggle className="h-4 w-4" />
            </IconButton>
            <h1 className="m-0 truncate text-[14px] font-semibold">
              {activeSession?.title || "新对话"}
            </h1>
          </div>

          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => chat.setInspectorOpen(true)}
              className="inline-flex h-7 cursor-pointer items-center gap-1.5 rounded-full border border-[var(--mio-border)] bg-[var(--mio-bg)] px-2.5 text-[12px] text-[var(--mio-text)] transition-colors hover:bg-[var(--mio-surface-hover)]"
            >
              {node.previewMode ? (
                <AppIcons.Preview className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
              ) : connected ? (
                <AppIcons.Online className="h-3.5 w-3.5 text-[var(--mio-success)]" />
              ) : (
                <AppIcons.Offline className="h-3.5 w-3.5 text-[var(--mio-text-muted)]" />
              )}
              <span className="max-w-[150px] truncate">
                {node.serverInfo?.name || (node.status === "connecting" ? "连接中…" : "未连接节点")}
              </span>
            </button>

            {!connected && (
              <button
                type="button"
                onClick={() => void handleEnablePreview()}
                className="inline-flex h-7 cursor-pointer items-center gap-1 rounded-full bg-[var(--mio-accent-soft)] px-2.5 text-[12px] font-medium text-[var(--mio-accent)] hover:opacity-90"
              >
                <AppIcons.Preview className="h-3.5 w-3.5" />
                <span>离线预览</span>
              </button>
            )}

            <IconButton
              label="切换右侧节点面板 (Ctrl+I)"
              active={chat.inspectorOpen}
              onClick={() => chat.setInspectorOpen(!chat.inspectorOpen)}
            >
              <AppIcons.InspectorToggle className="h-4 w-4" />
            </IconButton>
          </div>
        </header>

        {chat.bannerError && (
          <div className="flex shrink-0 items-center justify-between gap-2 border-b border-[var(--mio-border)] bg-[var(--mio-danger-soft)] px-4 py-2 text-[12.5px] text-[var(--mio-danger)]">
            <span className="truncate">{chat.bannerError}</span>
            <IconButton label="关闭提示" size="sm" onClick={chat.clearError}>
              <AppIcons.Close className="h-3.5 w-3.5" />
            </IconButton>
          </div>
        )}

        <MessageTimeline
          messages={chat.messages}
          versions={chat.versions}
          liveReply={chat.liveReply}
          loading={chat.loadingTimeline}
          onRegenerate={(id) => void chat.regenerateMessage(node.client, id)}
          onDelete={(id) => void chat.deleteMessage(node.client, id)}
          onSelectVersion={(vid) => void chat.selectVersion(node.client, vid)}
        />

        <ComposerBar
          models={chat.models}
          selectedModelId={chat.selectedModelId}
          generating={isGeneratingCurrent}
          disabled={!connected}
          onSelectModel={chat.setSelectedModelId}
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
