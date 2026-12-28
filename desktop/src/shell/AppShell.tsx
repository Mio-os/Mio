import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { useShallow } from "zustand/react/shallow";
import { getShellCapabilities, hasNodeCapability } from "@/api/capabilities";
import { getLocalSidecarStatus } from "@/api/localSidecar";
import { isBrowserWebRuntime } from "@/api/webAuth";
import {
  AppIcons,
  hasActiveEscapeLayer,
  IconButton,
  pushEscapeHandler,
  ToastHost,
  Z_CLASS,
} from "@/designsystem";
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
import { runColdStartBootstrap, startStabilityWatchdog } from "@/store/coldStartBootstrap";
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
 * 桌面端顶层外壳（整幅剪裁画布 + 按需首次挂载并热保活五大主舞台 + 启动空闲数据预热与悬停预取）：
 * - 未访问的次级页面延后至首次访问时挂载，避免聊天首屏与滚动期常驻千级离屏 DOM；已访问页面切走不卸载，隐藏时自动暂停动画/轮询；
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
  const chatDrawerSwipeStartRef = useRef<{ x: number; y: number } | null>(null);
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
        // 壁纸同步与会话水合完全并行，避免被 11+ 个聊天/配置接口串行排队拖慢首帧背景展示
        void usePreferencesStore.getState().syncNodeBackground(connectedClient, targetNodeId);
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
    void runColdStartBootstrap();
    recordAndReadClientActivity();
    const prefs = usePreferencesStore.getState();
    if (prefs.startupPage === "home") {
      setActivePage("home");
    }
    const webAuth = useWebAuthStore.getState();
    if (webAuth.phase === "authenticated" && (webAuth.status?.webMode || isBrowserWebRuntime())) {
      const originNodeId = useNodeStore
        .getState()
        .ensureWebOriginNode(webAuth.status?.nodeName);
      usePageCacheStore.getState().switchNode(originNodeId);
      // 先触发 handleConnect() 完成同步 notifyNodeScopeReset，再立刻用锁屏已解码图补种首帧，避免被同步清零
      void handleConnect();
      usePreferencesStore.getState().seedFromLockWallpaper(webAuth.status?.lockWallpaper ?? null);
    } else if (prefs.autoReconnectLastNode && hadPreviousNodeConnection()) {
      usePageCacheStore.getState().switchNode(useNodeStore.getState().activeNodeId);
      void handleConnect();
    } else if (getShellCapabilities().sidecarSupported) {
      void getLocalSidecarStatus()
        .then((st) => {
          if (st.available && useNodeStore.getState().status === "disconnected") {
            useNodeStore.getState().selectNode(LOCAL_SIDECAR_NODE_ID);
            void handleConnect();
          }
        })
        .catch((err) => {
          console.warn("[AppShell] 检测本机内置服务状态失败:", err);
        });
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
    if ((!fluid.isMobile || activePage !== "chat") && mobileSidebarOpen) {
      setMobileSidebarOpen(false);
    }
  }, [fluid.isMobile, activePage, mobileSidebarOpen]);

  useEffect(() => {
    if (!fluid.isMobile || activePage !== "chat" || !mobileSidebarOpen) return;
    return pushEscapeHandler(() => setMobileSidebarOpen(false));
  }, [fluid.isMobile, activePage, mobileSidebarOpen]);

  useEffect(() => {
    const syncOrientation = () => {
      const slot = window.innerHeight > window.innerWidth ? "portrait" : "landscape";
      usePreferencesStore.getState().setViewportSlot(slot);
    };
    syncOrientation();
    window.addEventListener("resize", syncOrientation);
    window.addEventListener("orientationchange", syncOrientation);
    return () => {
      window.removeEventListener("resize", syncOrientation);
      window.removeEventListener("orientationchange", syncOrientation);
    };
  }, []);

  useEffect(() => startStabilityWatchdog(), []);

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
        if (hasActiveEscapeLayer()) return;
        if (useNavStore.getState().activePage !== "chat") return;
        const hasVisibleModal = Array.from(
          document.querySelectorAll('[role="dialog"], [data-mio-modal], .mio-modal-backdrop'),
        ).some((el) => !el.closest('[data-mio-gpu-warmup="true"]'));
        if (hasVisibleModal) return;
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
      widthOverride={fluid.isMobile ? undefined : effectiveSidebarWidth}
      opaque={fluid.isMobile}
      onCloseDrawer={fluid.isMobile ? () => setMobileSidebarOpen(false) : undefined}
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
        useChatStore.getState().renameWorkspace(useNodeStore.getState().client, id, name)
      }
      onUpdateWorkspaceAvatar={(id, avatar) =>
        useChatStore
          .getState()
          .updateWorkspaceAvatar(useNodeStore.getState().client, id, avatar)
      }
      onDeleteWorkspace={(id) =>
        useChatStore.getState().deleteWorkspace(useNodeStore.getState().client, id)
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
      drawerOpen={fluid.isMobile ? mobileSidebarOpen : false}
      onCloseDrawer={() => setMobileSidebarOpen(false)}
      onLockSession={canLockWebSession ? handleLockSession : undefined}
      leftSlot={
        isChat ? (
          fluid.isMobile ? (
            <>
              <IconButton
                label="展开会话列表"
                size="md"
                onClick={() => setMobileSidebarOpen((v) => !v)}
                className="h-8 w-8 rounded-full"
              >
                <AppIcons.SidebarToggle className="h-mio-icon-md w-mio-icon-md" />
              </IconButton>
              <ChatTopBarLeftActions sidebarAllowed={false} buttonSize={32} iconSize={17} />
            </>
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
              <div className="h-full w-full pb-2.5 pl-2.5 pr-1 pt-[calc(var(--mio-top-bar-inset)+var(--mio-space-md))]">
                {chatSidebarElement}
              </div>
            </div>
          )}

          {fluid.isMobile &&
            isChat &&
            mobileSidebarOpen &&
            typeof document !== "undefined" &&
            createPortal(
              <div
                role="dialog"
                aria-modal="true"
                aria-label="会话列表"
                data-testid="mobile-chat-drawer"
                className={`mio-modal-backdrop fixed inset-0 ${Z_CLASS.modal}`}
                onClick={() => setMobileSidebarOpen(false)}
              >
                <div
                  onClick={(e) => e.stopPropagation()}
                  onTouchStart={(e) => {
                    if (!e.currentTarget.contains(e.target as Node) || e.touches.length !== 1) {
                      chatDrawerSwipeStartRef.current = null;
                      return;
                    }
                    const t = e.touches[0];
                    chatDrawerSwipeStartRef.current = t ? { x: t.clientX, y: t.clientY } : null;
                  }}
                  onTouchEnd={(e) => {
                    const start = chatDrawerSwipeStartRef.current;
                    chatDrawerSwipeStartRef.current = null;
                    if (!e.currentTarget.contains(e.target as Node)) return;
                    const t = e.changedTouches[0];
                    if (!start || !t) return;
                    const dx = t.clientX - start.x;
                    const dy = t.clientY - start.y;
                    if (dx < -56 && Math.abs(dx) > Math.abs(dy) * 1.2) {
                      setMobileSidebarOpen(false);
                    }
                  }}
                  onTouchCancel={() => {
                    chatDrawerSwipeStartRef.current = null;
                  }}
                  style={{
                    top: "var(--mio-safe-top)",
                    bottom: "var(--mio-safe-bottom)",
                    left: "var(--mio-safe-left)",
                    maxWidth: "calc(100vw - 56px)",
                  }}
                  className="mio-drawer-in-left absolute flex w-[var(--mio-popover-w-md)] flex-col overflow-hidden"
                >
                  {chatSidebarElement}
                </div>
              </div>,
              document.body,
            )}

          <ChatPage
            connected={connected}
            visible={isChat}
            viewportWidth={fluid.viewportWidth}
            inspectorTier={fluid.inspectorTier}
          />
        </div>

        {/* 2. 主页（首次访问首帧即同步挂载，后续热保活） */}
        {(isHome || visitedPages.has("home")) && (
          <div
            aria-hidden={!isHome}
            className={isHome ? "flex min-h-0 min-w-0 flex-1 overflow-hidden" : "hidden"}
          >
            <HomePage visible={isHome} />
          </div>
        )}

        {/* 3. 伙伴（首次访问首帧即同步挂载，后续热保活，隐藏时自动暂停 Canvas rAF） */}
        {(isPets || visitedPages.has("pets")) && (
          <div
            aria-hidden={!isPets}
            className={isPets ? "flex min-h-0 min-w-0 flex-1 overflow-hidden" : "hidden"}
          >
            <PetsPage visible={isPets} />
          </div>
        )}

        {/* 4. 创作库（首次访问首帧即同步挂载，后续热保活，隐藏时自动暂停任务轮询） */}
        {(isCreation || visitedPages.has("creation")) && (
          <div
            aria-hidden={!isCreation}
            className={isCreation ? "flex min-h-0 min-w-0 flex-1 overflow-hidden" : "hidden"}
          >
            <CreationPage visible={isCreation} />
          </div>
        )}

        {/* 5. 设置（首次访问首帧即同步挂载，后续热保活，切回原地保留左侧目录与滚动位置） */}
        {(isSettings || visitedPages.has("settings")) && (
          <div
            aria-hidden={!isSettings}
            className={isSettings ? "flex min-h-0 min-w-0 flex-1 overflow-hidden" : "hidden"}
          >
            <SettingsPage
              onConnect={() => void handleConnect()}
              viewportWidth={fluid.viewportWidth}
              visible={isSettings}
            />
          </div>
        )}

      </div>
    </ShellFrameHost>
    <InAppPetHost />
    <ToastHost />
    </>
  );
}
