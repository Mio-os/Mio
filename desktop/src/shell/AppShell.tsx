import { useCallback, useEffect, useMemo, useRef } from "react";
import { ChatPage } from "@/features/chat/ChatPage";
import { InspectorDrawer } from "@/features/chat/inspector/InspectorDrawer";
import { ChatSidebar } from "@/features/chat/sidebar/ChatSidebar";
import { CreationPage } from "@/features/creation/CreationPage";
import { HomePage } from "@/features/home/HomePage";
import { PetsPage } from "@/features/pets/PetsPage";
import { SettingsPage } from "@/features/settings/SettingsPage";
import { filterSessionsByWorkspace, useChatStore } from "@/store/chatStore";
import { useNavStore } from "@/store/navStore";
import { readLastConnectionMode, useNodeStore } from "@/store/nodeStore";

/**
 * 桌面端顶层外壳（统一左栏 + 五大一级页舞台 + 右侧节点抽屉）：
 * - 左侧栏常驻：顶部工作区切换 + 中部工作区隔离会话列表 + 底部四格主导航 Dock；
 * - 点击任意会话或新建对话自动切回 `ChatPage`；
 * - 主舞台按 `navStore.activePage` 在 `chat / home / pets / creation / settings` 间切换。
 */
export function AppShell() {
  const node = useNodeStore();
  const chat = useChatStore();
  const nav = useNavStore();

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

  const bootedRef = useRef(false);
  useEffect(() => {
    if (bootedRef.current) return;
    bootedRef.current = true;
    const mode = readLastConnectionMode();
    if (mode === "node") {
      void handleConnect();
    } else if (mode === "preview") {
      void handleEnablePreview();
    }
  }, [handleConnect, handleEnablePreview]);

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

  const scopedSessions = useMemo(
    () => filterSessionsByWorkspace(chat.sessions, chat.workspaces, chat.activeWorkspaceId),
    [chat.sessions, chat.workspaces, chat.activeWorkspaceId],
  );

  const connected = node.status === "connected" && node.client !== null;
  const nodeLabel =
    node.serverInfo?.name || (node.status === "connecting" ? "连接中…" : "未连接节点");

  const toggleSidebar = useCallback(() => {
    chat.setSidebarOpen(!chat.sidebarOpen);
  }, [chat]);

  return (
    <div className="mio-bg-canvas flex h-full w-full overflow-hidden text-[var(--mio-text)]">
      {chat.sidebarOpen && (
        <ChatSidebar
          workspaces={chat.workspaces}
          activeWorkspaceId={chat.activeWorkspaceId}
          sessions={scopedSessions}
          activeSessionId={chat.activeSessionId}
          activePage={nav.activePage}
          generatingSessions={chat.generatingSessions}
          connected={connected}
          nodeLabel={nodeLabel}
          previewMode={node.previewMode}
          onSelectWorkspace={(id) => {
            void chat.selectWorkspace(node.client, id);
            nav.setActivePage("chat");
          }}
          onCreateWorkspace={(name, path) => {
            void chat.createWorkspace(node.client, name, path);
            nav.setActivePage("chat");
          }}
          onRenameWorkspace={(id, name) => void chat.renameWorkspace(node.client, id, name)}
          onDeleteWorkspace={(id) => void chat.deleteWorkspace(node.client, id)}
          onNewChat={() => {
            chat.startNewChat();
            nav.setActivePage("chat");
          }}
          onSelectSession={(id) => {
            void chat.selectSession(node.client, id);
            nav.setActivePage("chat");
          }}
          onRenameSession={(id, title) => void chat.renameSession(node.client, id, title)}
          onTogglePin={(id, pinned) => void chat.togglePinSession(node.client, id, pinned)}
          onDeleteSession={(id) => void chat.deleteSession(node.client, id)}
          onOpenNodePanel={() => nav.openSettingsSection("nodes")}
          onSelectDockPage={nav.toggleDockPage}
        />
      )}

      {nav.activePage === "chat" && (
        <ChatPage connected={connected} onEnablePreview={() => void handleEnablePreview()} />
      )}
      {nav.activePage === "home" && (
        <HomePage sidebarOpen={chat.sidebarOpen} onToggleSidebar={toggleSidebar} />
      )}
      {nav.activePage === "pets" && (
        <PetsPage sidebarOpen={chat.sidebarOpen} onToggleSidebar={toggleSidebar} />
      )}
      {nav.activePage === "creation" && (
        <CreationPage sidebarOpen={chat.sidebarOpen} onToggleSidebar={toggleSidebar} />
      )}
      {nav.activePage === "settings" && (
        <SettingsPage
          sidebarOpen={chat.sidebarOpen}
          onToggleSidebar={toggleSidebar}
          onConnect={() => void handleConnect()}
          onEnablePreview={() => void handleEnablePreview()}
        />
      )}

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
