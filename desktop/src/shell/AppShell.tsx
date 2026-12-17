import { startTransition, useCallback, useEffect, useMemo, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { useShallow } from "zustand/react/shallow";
import { getShellCapabilities, hasNodeCapability } from "@/api/capabilities";
import { getLocalSidecarStatus } from "@/api/localSidecar";
import { AppIcons, IconButton, ToastHost, Z_CLASS } from "@/designsystem";
import { ShellFrameHost } from "./ShellFrameHost";
import { ChatPage } from "@/features/chat/ChatPage";
import { ChatTopBarLeftActions, ChatTopBarRightActions } from "@/features/chat/ChatTopBarActions";
import { ChatSidebar } from "@/features/chat/sidebar/ChatSidebar";
import { CreationPage } from "@/features/creation/CreationPage";
import { useCreationStore } from "@/features/creation/creationStore";
import { HomePage } from "@/features/home/HomePage";
import { recordAndReadClientActivity } from "@/features/home/clientActivity";
import { InAppPetHost } from "@/features/pets/InAppPetHost";
import { PetsPage } from "@/features/pets/PetsPage";
import { SettingsPage } from "./SettingsPage";
import { filterSessionsByWorkspace, useChatStore } from "@/store/chatStore";
import { SIDEBAR_MIN_W, useLayoutStore } from "@/store/layoutStore";
import { useNavStore, type AppPage } from "@/store/navStore";
import {
  hadPreviousNodeConnection,
  LOCAL_SIDECAR_NODE_ID,
  useNodeStore,
} from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { usePetStore } from "@/store/petStore";
import { usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";
import { useWebAuthStore } from "@/store/webAuthStore";
import { useWindowFluid } from "./useWindowTier";

function scheduleIdleWork(fn: () => void, timeout = 1800): () => void {
  if (typeof window !== "undefined" && typeof window.requestIdleCallback === "function") {
    const id = window.requestIdleCallback(fn, { timeout });
    return () => window.cancelIdleCallback(id);
  }
  const id = window.setTimeout(fn, 260);
  return () => window.clearTimeout(id);
}

/**
 * 桌面端顶层外壳（整幅剪裁画布 + 轻量热保活五大主舞台 + 启动空闲预热与悬停预取）：
 * - 已访问主页面切换时不卸载组件树，隐藏时自动暂停动画/轮询，二次切回 0ms 瞬切；
 * - 启动首屏稳定后自动空闲预热主页统计、桌宠动画包与当前会话日志，消除首次进入顿挫；
 * - 鼠标悬停顶部导航胶囊 55ms 提前预取目标页数据，点击瞬间即刻出图。
 */
export function AppShell() {
  const { activeNodeId, nodeStatus, client, serverInfo } = useNodeStore(
    useShallow((s) => ({
      activeNodeId: s.activeNodeId,
      nodeStatus: s.status,
      client: s.client,
      serverInfo: s.serverInfo,
    })),
  );
  const {
    workspaces,
    activeWorkspaceId,
    sessions,
    activeSessionId,
    generatingSessions,
    sidebarOpen,
  } = useChatStore(
    useShallow((s) => ({
      workspaces: s.workspaces,
      activeWorkspaceId: s.activeWorkspaceId,
      sessions: s.sessions,
      activeSessionId: s.activeSessionId,
      generatingSessions: s.generatingSessions,
      sidebarOpen: s.sidebarOpen,
    })),
  );
  const activePage = useNavStore((s) => s.activePage);
  const setActivePage = useNavStore((s) => s.setActivePage);
  const sidebarWidth = useLayoutStore((s) => s.sidebarWidth);
  const [sidebarResizing, setSidebarResizing] = useState(false);
  const [mobileSidebarOpen, setMobileSidebarOpen] = useState(false);
  const webAuthPhase = useWebAuthStore((s) => s.phase);
  const webAuthRequired = useWebAuthStore((s) => Boolean(s.status?.authRequired));
  const [visitedPages, setVisitedPages] = useState<ReadonlySet<AppPage>>(
    () => new Set<AppPage>(["chat", activePage]),
  );
  const fluid = useWindowFluid();
  const sidebarAllowedRef = useRef(fluid.sidebarAllowed);
  sidebarAllowedRef.current = fluid.sidebarAllowed;

  useEffect(() => {
    if (activePage === "creation" && serverInfo && !hasNodeCapability(serverInfo, "creation")) {
      setActivePage("chat");
    }
  }, [activePage, serverInfo, setActivePage]);

  useEffect(() => {
    setVisitedPages((prev) => {
      if (prev.has(activePage)) return prev;
      const next = new Set(prev);
      next.add(activePage);
      return next;
    });
  }, [activePage]);

  // 同步当前节点 SWR 磁盘底稿：仅在连接中/已连接时水合当前节点快照，断开时立刻清零避免主页残留旧节点用量
  useEffect(() => {
    const hydratedNodeId =
      nodeStatus === "connected" || nodeStatus === "connecting" ? activeNodeId : "";
    usePageCacheStore.getState().switchNode(hydratedNodeId);
  }, [activeNodeId, nodeStatus]);

  const handleConnect = useCallback(async () => {
    const nodeState = useNodeStore.getState();
    const chatState = useChatStore.getState();
    const targetNodeId = nodeState.activeNodeId;
    chatState.resetForNodeSwitch();
    useCreationStore.getState().resetForNodeSwitch();
    usePageCacheStore.getState().switchNode(targetNodeId);

    await nodeState.connectActiveNode(
      async (connectedClient) => {
        await useChatStore.getState().hydrateFromClient(connectedClient);
      },
      (env) => {
        useChatStore.getState().handleServerEvent(useNodeStore.getState().client, env, (ms) =>
          useNodeStore.getState().setHeartbeat(ms),
        );
        const ev = env.event;
        if (
          ev.type === "terminal" ||
          ev.type === "invalidate" ||
          ev.type === "display_stats" ||
          ev.type === "hook_executed"
        ) {
          usePageCacheStore.getState().markUsageStale();
          const targetSid =
            "sessionId" in ev && typeof ev.sessionId === "string"
              ? ev.sessionId
              : useChatStore.getState().activeSessionId;
          usePageCacheStore.getState().markSessionLogsStale(targetSid);
        }
      },
    );
  }, []);

  const bootedRef = useRef(false);
  useEffect(() => {
    if (bootedRef.current) return;
    bootedRef.current = true;
    useThemeStore.getState().syncDocument();
    usePreferencesStore.getState().syncDocument();
    useLayoutStore.getState().syncDocument();
    recordAndReadClientActivity();
    const prefs = usePreferencesStore.getState();
    if (prefs.startupPage === "home") {
      setActivePage("home");
    }
    const webAuth = useWebAuthStore.getState();
    if (webAuth.phase === "authenticated" && webAuth.status?.webMode) {
      const originNodeId = useNodeStore.getState().ensureWebOriginNode(webAuth.status.nodeName);
      usePageCacheStore.getState().switchNode(originNodeId);
      void handleConnect();
    } else if (prefs.autoReconnectLastNode && hadPreviousNodeConnection()) {
      usePageCacheStore.getState().switchNode(useNodeStore.getState().activeNodeId);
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
  }, [handleConnect, setActivePage]);

  const handleLockSession = useCallback(() => {
    setMobileSidebarOpen(false);
    useNodeStore.getState().disconnect();
    useChatStore.getState().resetForNodeSwitch();
    useCreationStore.getState().resetForNodeSwitch();
    usePageCacheStore.getState().switchNode("");
    void useWebAuthStore.getState().lockNow();
  }, []);

  useEffect(() => {
    if (!fluid.isMobile && mobileSidebarOpen) {
      setMobileSidebarOpen(false);
    }
  }, [fluid.isMobile, mobileSidebarOpen]);

  // 启动空闲期错峰预挂其余主舞台（低优先级 startTransition：用户有点击立刻让路，预挂完首次切换 0ms 瞬切）
  useEffect(() => {
    const queue: AppPage[] = ["home", "creation", "settings", "pets"];
    let idx = 0;
    let cancelled = false;
    let cancelIdle: (() => void) | null = null;
    let timer: number | null = null;

    const mountNext = () => {
      if (cancelled || idx >= queue.length) return;
      const target = queue[idx++];
      cancelIdle = scheduleIdleWork(() => {
        if (cancelled) return;
        startTransition(() => {
          setVisitedPages((prev) => {
            if (prev.has(target)) return prev;
            const next = new Set(prev);
            next.add(target);
            return next;
          });
        });
        if (idx < queue.length) {
          timer = window.setTimeout(mountNext, 360);
        }
      }, 2200);
    };

    timer = window.setTimeout(mountNext, 900);
    return () => {
      cancelled = true;
      cancelIdle?.();
      if (timer !== null) window.clearTimeout(timer);
    };
  }, []);

  // 启动空闲期后台预热：桌宠内置包渐进绘制（零主线程卡顿）
  useEffect(() => {
    return scheduleIdleWork(() => {
      void usePetStore.getState().initPacks();
    }, 1500);
  }, []);

  // 节点连上且首屏稳定后，空闲期静默预热主页用量统计与当前会话洞察日志
  useEffect(() => {
    if (nodeStatus !== "connected" || !client) return;
    return scheduleIdleWork(() => {
      void usePageCacheStore.getState().ensureUsageStats(client, activeNodeId);
      const sid = useChatStore.getState().activeSessionId;
      if (sid) {
        void usePageCacheStore.getState().ensureSessionInsights(client, activeNodeId, sid);
      }
    }, 1800);
  }, [nodeStatus, client, activeNodeId]);

  const handlePrefetchPage = useCallback((page: AppPage) => {
    const { client, activeNodeId } = useNodeStore.getState();
    if (page === "home" && client) {
      void usePageCacheStore.getState().ensureUsageStats(client, activeNodeId);
    } else if (page === "pets") {
      void usePetStore.getState().initPacks();
    } else if (page === "creation" && client) {
      void useCreationStore.getState().hydrate(client);
    }
  }, []);

  useEffect(() => {
    function onKeyDown(e: KeyboardEvent) {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "b") {
        e.preventDefault();
        // 窄窗下锁定侧栏，必须放大窗口后才可展开
        if (!sidebarAllowedRef.current) return;
        useChatStore.getState().setSidebarOpen(!useChatStore.getState().sidebarOpen);
      } else if (e.key === "Escape" && !e.defaultPrevented) {
        if (useNavStore.getState().activePage !== "chat") return;
        if (document.querySelector('[role="dialog"], [data-mio-modal], .mio-modal-backdrop')) return;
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
    () => filterSessionsByWorkspace(sessions, workspaces, activeWorkspaceId),
    [sessions, workspaces, activeWorkspaceId],
  );

  const connected = nodeStatus === "connected" && client !== null;
  const activeWorkspace =
    workspaces.find((w) => w.id === activeWorkspaceId) ?? workspaces[0] ?? null;

  // 中窗按比例柔和收窄侧栏（借鉴 Vercel Geist clamp 流体思想），窄窗滑出收合
  const effectiveSidebarWidth = Math.min(
    sidebarWidth,
    Math.max(SIDEBAR_MIN_W, Math.round(fluid.width * 0.24)),
  );
  const sidebarVisible = !fluid.isMobile && fluid.sidebarAllowed && sidebarOpen;
  const canLockWebSession = webAuthPhase === "authenticated" && webAuthRequired;

  const isChat = activePage === "chat";
  const isHome = activePage === "home";
  const isPets = activePage === "pets";
  const isCreation = activePage === "creation";
  const isSettings = activePage === "settings";

  const chatSidebarElement = (
    <ChatSidebar
      workspaces={workspaces}
      activeWorkspaceId={activeWorkspaceId}
      sessions={scopedSessions}
      activeSessionId={activeSessionId}
      activePage={activePage}
      generatingSessions={generatingSessions}
      connected={connected}
      widthOverride={fluid.isMobile ? 280 : effectiveSidebarWidth}
      opaque={fluid.isMobile}
      onResizingChange={setSidebarResizing}
      onSelectWorkspace={(id) => {
        void useChatStore.getState().selectWorkspace(useNodeStore.getState().client, id);
        setActivePage("chat");
        setMobileSidebarOpen(false);
      }}
      onCreateWorkspace={async (name, path) => {
        const err = await useChatStore
          .getState()
          .createWorkspace(useNodeStore.getState().client, name, path);
        if (!err) {
          setActivePage("chat");
          setMobileSidebarOpen(false);
        }
        return err;
      }}
      onRenameWorkspace={(id, name) =>
        void useChatStore.getState().renameWorkspace(useNodeStore.getState().client, id, name)
      }
      onUpdateWorkspaceAvatar={(id, avatar) =>
        void useChatStore
          .getState()
          .updateWorkspaceAvatar(useNodeStore.getState().client, id, avatar)
      }
      onDeleteWorkspace={(id) =>
        void useChatStore.getState().deleteWorkspace(useNodeStore.getState().client, id)
      }
      onSelectSession={(id) => {
        void useChatStore.getState().selectSession(useNodeStore.getState().client, id);
        setActivePage("chat");
        setMobileSidebarOpen(false);
      }}
      onRenameSession={(id, title) =>
        void useChatStore.getState().renameSession(useNodeStore.getState().client, id, title)
      }
      onTogglePin={(id, pinned) =>
        void useChatStore.getState().togglePinSession(useNodeStore.getState().client, id, pinned)
      }
      onBranchSession={(id) => {
        void useChatStore.getState().branchSession(useNodeStore.getState().client, id);
        setActivePage("chat");
        setMobileSidebarOpen(false);
      }}
      onDeleteSession={(id) =>
        void useChatStore.getState().deleteSession(useNodeStore.getState().client, id)
      }
      onBatchPinSessions={(ids, pinned) =>
        void useChatStore
          .getState()
          .batchPinSessions(useNodeStore.getState().client, ids, pinned)
      }
      onBatchDeleteSessions={(ids) =>
        void useChatStore.getState().batchDeleteSessions(useNodeStore.getState().client, ids)
      }
    />
  );

  return (
    <>
      <ShellFrameHost
      activePage={activePage}
      onSelectPage={setActivePage}
      onPrefetchPage={handlePrefetchPage}
      fluid={fluid}
      leftSubtitle={activeWorkspace?.name}
      onLockSession={canLockWebSession ? handleLockSession : undefined}
      leftSlot={
        isChat ? (
          fluid.isMobile ? (
            <IconButton
              label="展开会话列表"
              size="md"
              onClick={() => setMobileSidebarOpen((v) => !v)}
              className="h-8 w-8 rounded-full"
            >
              <AppIcons.SidebarToggle className="h-[18px] w-[18px]" />
            </IconButton>
          ) : (
            <ChatTopBarLeftActions
              sidebarAllowed={fluid.sidebarAllowed}
              buttonSize={fluid.buttonSize}
              iconSize={fluid.iconSize}
            />
          )
        ) : undefined
      }
      rightSlot={
        isChat ? (
          <ChatTopBarRightActions
            connected={connected}
            buttonSize={fluid.isMobile ? 32 : fluid.buttonSize}
            iconSize={fluid.isMobile ? 17 : fluid.iconSize}
          />
        ) : undefined
      }
    >
      <div className="flex min-h-0 min-w-0 flex-1 overflow-hidden text-[var(--mio-text)]">
        {/* 1. 工作主舞台（桌面为常驻可折叠侧栏，移动端为左滑抽屉侧栏） */}
        <div
          aria-hidden={!isChat}
          className={isChat ? "relative flex min-h-0 min-w-0 flex-1 overflow-hidden" : "hidden"}
        >
          {!fluid.isMobile && (
            <div
              aria-hidden={!sidebarVisible}
              style={{
                width: sidebarVisible ? `${effectiveSidebarWidth + 14}px` : "0px",
                opacity: sidebarVisible ? 1 : 0,
                transform: sidebarVisible ? "translateX(0)" : "translateX(-14px)",
              }}
              className={`h-full shrink-0 overflow-hidden ${
                sidebarResizing
                  ? ""
                  : "transition-[width,opacity,transform] duration-250 ease-[cubic-bezier(0.22,1,0.36,1)]"
              } ${sidebarVisible ? "pointer-events-auto" : "pointer-events-none"}`}
            >
              <div className="h-full w-full pb-2.5 pl-2.5 pr-1 pt-[calc(var(--mio-top-bar-inset,54px)+8px)]">
                {chatSidebarElement}
              </div>
            </div>
          )}

          {fluid.isMobile &&
            mobileSidebarOpen &&
            typeof document !== "undefined" &&
            createPortal(
              <div
                data-testid="mobile-chat-drawer"
                className={`mio-modal-backdrop fixed inset-0 ${Z_CLASS.modal}`}
                onClick={() => setMobileSidebarOpen(false)}
              >
                <div
                  onClick={(e) => e.stopPropagation()}
                  style={{
                    top: "max(12px, env(safe-area-inset-top))",
                    bottom: "max(12px, env(safe-area-inset-bottom))",
                  }}
                  className="mio-drawer-in-left absolute left-3 flex w-[min(292px,calc(100vw-32px))] flex-col overflow-hidden"
                >
                  {chatSidebarElement}
                </div>
              </div>,
              document.body,
            )}

          <ChatPage connected={connected} visible={isChat} />
        </div>

        {/* 2. 主页（首次访问后热保活） */}
        {visitedPages.has("home") && (
          <div
            aria-hidden={!isHome}
            className={isHome ? "flex min-h-0 min-w-0 flex-1 overflow-hidden" : "hidden"}
          >
            <HomePage visible={isHome} />
          </div>
        )}

        {/* 3. 伙伴（首次访问后热保活，隐藏时自动暂停 Canvas rAF） */}
        {visitedPages.has("pets") && (
          <div
            aria-hidden={!isPets}
            className={isPets ? "flex min-h-0 min-w-0 flex-1 overflow-hidden" : "hidden"}
          >
            <PetsPage visible={isPets} />
          </div>
        )}

        {/* 4. 创作库（首次访问后热保活，隐藏时自动暂停任务轮询） */}
        {visitedPages.has("creation") && (
          <div
            aria-hidden={!isCreation}
            className={isCreation ? "flex min-h-0 min-w-0 flex-1 overflow-hidden" : "hidden"}
          >
            <CreationPage visible={isCreation} />
          </div>
        )}

        {/* 5. 设置（首次访问后热保活，切回原地保留左侧目录与滚动位置） */}
        {visitedPages.has("settings") && (
          <div
            aria-hidden={!isSettings}
            className={isSettings ? "flex min-h-0 min-w-0 flex-1 overflow-hidden" : "hidden"}
          >
            <SettingsPage onConnect={() => void handleConnect()} viewportWidth={fluid.viewportWidth} />
          </div>
        )}

      </div>
    </ShellFrameHost>
    <InAppPetHost />
    <ToastHost />
    </>
  );
}
