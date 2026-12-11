import { useCallback, useEffect, useMemo, useRef } from "react";
import { getShellCapabilities } from "@/api/capabilities";
import { getLocalSidecarStatus } from "@/api/localSidecar";
import { DesktopFolderFrame } from "@/designsystem/components/DesktopFolderFrame";
import { ChatPage } from "@/features/chat/ChatPage";
import { ChatTopBarLeftActions, ChatTopBarRightActions } from "@/features/chat/ChatTopBarActions";
import { ChatSidebar } from "@/features/chat/sidebar/ChatSidebar";
import { CreationPage } from "@/features/creation/CreationPage";
import { HomePage } from "@/features/home/HomePage";
import { InAppPetHost } from "@/features/pets/InAppPetHost";
import { PetsPage } from "@/features/pets/PetsPage";
import { SettingsPage } from "@/features/settings/SettingsPage";
import { filterSessionsByWorkspace, useChatStore } from "@/store/chatStore";
import { useNavStore } from "@/store/navStore";
import {
  hadPreviousNodeConnection,
  LOCAL_SIDECAR_NODE_ID,
  useNodeStore,
} from "@/store/nodeStore";
import { usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { useWindowTier } from "./useWindowTier";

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
  const windowMetrics = useWindowTier();
  const isNarrowRef = useRef(windowMetrics.isNarrow);
  isNarrowRef.current = windowMetrics.isNarrow;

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

  const bootedRef = useRef(false);
  useEffect(() => {
    if (bootedRef.current) return;
    bootedRef.current = true;
    useThemeStore.getState().syncDocument();
    usePreferencesStore.getState().syncDocument();
    const prefs = usePreferencesStore.getState();
    if (prefs.startupPage === "home") {
      nav.setActivePage("home");
    }
    if (prefs.autoReconnectLastNode && hadPreviousNodeConnection()) {
      void handleConnect();
    } else if (getShellCapabilities().sidecarSupported) {
      void getLocalSidecarStatus()
        .then((st) => {
          if (st.available) {
            useNodeStore.getState().selectNode(LOCAL_SIDECAR_NODE_ID);
            void handleConnect();
          }
        })
        .catch(() => {});
    }
  }, [handleConnect, nav]);

  useEffect(() => {
    function onKeyDown(e: KeyboardEvent) {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "b") {
        e.preventDefault();
        // 窄窗下锁定侧栏，必须放大窗口后才可展开
        if (isNarrowRef.current) return;
        useChatStore.getState().setSidebarOpen(!useChatStore.getState().sidebarOpen);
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
  const activeWorkspace =
    chat.workspaces.find((w) => w.id === chat.activeWorkspaceId) ?? chat.workspaces[0] ?? null;

  const backToChat = useCallback(() => {
    nav.setActivePage("chat");
  }, [nav]);

  return (
    <DesktopFolderFrame
      activePage={nav.activePage}
      onSelectPage={nav.setActivePage}
      tier={windowMetrics.tier}
      isUltraNarrow={windowMetrics.isUltraNarrow}
      leftSubtitle={activeWorkspace?.name}
      leftSlot={
        nav.activePage === "chat" ? (
          <ChatTopBarLeftActions narrow={windowMetrics.isNarrow} />
        ) : undefined
      }
      rightSlot={
        nav.activePage === "chat" ? (
          <ChatTopBarRightActions connected={connected} narrow={windowMetrics.isNarrow} />
        ) : undefined
      }
    >
      <div className="mio-bg-canvas flex min-h-0 min-w-0 flex-1 overflow-hidden text-[var(--mio-text)]">
        {nav.activePage === "chat" && !windowMetrics.isNarrow && chat.sidebarOpen && (
          <ChatSidebar
            workspaces={chat.workspaces}
            activeWorkspaceId={chat.activeWorkspaceId}
            sessions={scopedSessions}
            activeSessionId={chat.activeSessionId}
            activePage={nav.activePage}
            generatingSessions={chat.generatingSessions}
            connected={connected}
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
            onSelectSession={(id) => {
              void chat.selectSession(node.client, id);
              nav.setActivePage("chat");
            }}
            onRenameSession={(id, title) => void chat.renameSession(node.client, id, title)}
            onTogglePin={(id, pinned) => void chat.togglePinSession(node.client, id, pinned)}
            onDeleteSession={(id) => void chat.deleteSession(node.client, id)}
            onSelectDockPage={nav.toggleDockPage}
          />
        )}

        {nav.activePage === "chat" && <ChatPage connected={connected} />}
        {nav.activePage === "home" && <HomePage onBack={backToChat} />}
        {nav.activePage === "pets" && <PetsPage onBack={backToChat} />}
        {nav.activePage === "creation" && <CreationPage onBack={backToChat} />}
        {nav.activePage === "settings" && (
          <SettingsPage onBack={backToChat} onConnect={() => void handleConnect()} />
        )}
        <InAppPetHost />
      </div>
    </DesktopFolderFrame>
  );
}
