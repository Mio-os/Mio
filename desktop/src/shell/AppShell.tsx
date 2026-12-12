import { startTransition, useCallback, useEffect, useMemo, useRef, useState } from "react";
import { getShellCapabilities } from "@/api/capabilities";
import { getLocalSidecarStatus } from "@/api/localSidecar";
import { ToastHost } from "@/designsystem";
import { DesktopFolderFrame } from "./DesktopFolderFrame";
import { ChatPage } from "@/features/chat/ChatPage";
import { ChatTopBarLeftActions, ChatTopBarRightActions } from "@/features/chat/ChatTopBarActions";
import { ChatSidebar } from "@/features/chat/sidebar/ChatSidebar";
import { CreationPage } from "@/features/creation/CreationPage";
import { useCreationStore } from "@/features/creation/creationStore";
import { HomePage } from "@/features/home/HomePage";
import { recordAndReadClientActivity } from "@/features/home/clientActivity";
import { InAppPetHost } from "@/features/pets/InAppPetHost";
import { PetsPage } from "@/features/pets/PetsPage";
import { SettingsPage } from "@/features/settings/SettingsPage";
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
  const node = useNodeStore();
  const chat = useChatStore();
  const nav = useNavStore();
  const sidebarWidth = useLayoutStore((s) => s.sidebarWidth);
  const [sidebarResizing, setSidebarResizing] = useState(false);
  const [visitedPages, setVisitedPages] = useState<ReadonlySet<AppPage>>(
    () => new Set<AppPage>(["chat", nav.activePage]),
  );
  const fluid = useWindowFluid();
  const sidebarAllowedRef = useRef(fluid.sidebarAllowed);
  sidebarAllowedRef.current = fluid.sidebarAllowed;

  useEffect(() => {
    setVisitedPages((prev) => {
      if (prev.has(nav.activePage)) return prev;
      const next = new Set(prev);
      next.add(nav.activePage);
      return next;
    });
  }, [nav.activePage]);

  // 同步当前节点 SWR 磁盘底稿：仅在连接中/已连接时水合当前节点快照，断开时立刻清零避免主页残留旧节点用量
  useEffect(() => {
    const hydratedNodeId =
      node.status === "connected" || node.status === "connecting" ? node.activeNodeId : "";
    usePageCacheStore.getState().switchNode(hydratedNodeId);
  }, [node.activeNodeId, node.status]);

  const handleConnect = useCallback(async () => {
    const targetNodeId = useNodeStore.getState().activeNodeId;
    chat.resetForNodeSwitch();
    useCreationStore.getState().resetForNodeSwitch();
    usePageCacheStore.getState().switchNode(targetNodeId);

    await node.connectActiveNode(
      async (client) => {
        await chat.hydrateFromClient(client);
      },
      (env) => {
        chat.handleServerEvent(useNodeStore.getState().client, env, (ms) =>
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
  }, [chat, node]);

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
      nav.setActivePage("home");
    }
    if (prefs.autoReconnectLastNode && hadPreviousNodeConnection()) {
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
  }, [handleConnect, nav]);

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
    if (node.status !== "connected" || !node.client) return;
    const client = node.client;
    const activeNodeId = node.activeNodeId;
    return scheduleIdleWork(() => {
      void usePageCacheStore.getState().ensureUsageStats(client, activeNodeId);
      const sid = useChatStore.getState().activeSessionId;
      if (sid) {
        void usePageCacheStore.getState().ensureSessionInsights(client, activeNodeId, sid);
      }
    }, 1800);
  }, [node.status, node.client, node.activeNodeId]);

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

  // 中窗按比例柔和收窄侧栏（借鉴 Vercel Geist clamp 流体思想），窄窗滑出收合
  const effectiveSidebarWidth = Math.min(
    sidebarWidth,
    Math.max(SIDEBAR_MIN_W, Math.round(fluid.width * 0.24)),
  );
  const sidebarVisible = fluid.sidebarAllowed && chat.sidebarOpen;

  const isChat = nav.activePage === "chat";
  const isHome = nav.activePage === "home";
  const isPets = nav.activePage === "pets";
  const isCreation = nav.activePage === "creation";
  const isSettings = nav.activePage === "settings";

  return (
    <>
      <DesktopFolderFrame
      activePage={nav.activePage}
      onSelectPage={nav.setActivePage}
      onPrefetchPage={handlePrefetchPage}
      fluid={fluid}
      leftSubtitle={activeWorkspace?.name}
      leftSlot={
        isChat ? (
          <ChatTopBarLeftActions
            sidebarAllowed={fluid.sidebarAllowed}
            buttonSize={fluid.buttonSize}
            iconSize={fluid.iconSize}
          />
        ) : undefined
      }
      rightSlot={
        isChat ? (
          <ChatTopBarRightActions
            connected={connected}
            buttonSize={fluid.buttonSize}
            iconSize={fluid.iconSize}
          />
        ) : undefined
      }
    >
      <div className="flex min-h-0 min-w-0 flex-1 overflow-hidden text-[var(--mio-text)]">
        {/* 1. 工作主舞台（含悬浮侧栏 + 对话/实况/轨迹/统计） */}
        <div
          aria-hidden={!isChat}
          className={isChat ? "flex min-h-0 min-w-0 flex-1 overflow-hidden" : "hidden"}
        >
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
              <ChatSidebar
                workspaces={chat.workspaces}
                activeWorkspaceId={chat.activeWorkspaceId}
                sessions={scopedSessions}
                activeSessionId={chat.activeSessionId}
                activePage={nav.activePage}
                generatingSessions={chat.generatingSessions}
                connected={connected}
                widthOverride={effectiveSidebarWidth}
                onResizingChange={setSidebarResizing}
                onSelectWorkspace={(id) => {
                  void chat.selectWorkspace(node.client, id);
                  nav.setActivePage("chat");
                }}
                onCreateWorkspace={async (name, path) => {
                  const err = await chat.createWorkspace(node.client, name, path);
                  if (!err) nav.setActivePage("chat");
                  return err;
                }}
                onRenameWorkspace={(id, name) => void chat.renameWorkspace(node.client, id, name)}
                onUpdateWorkspaceAvatar={(id, avatar) =>
                  void chat.updateWorkspaceAvatar(node.client, id, avatar)
                }
                onDeleteWorkspace={(id) => void chat.deleteWorkspace(node.client, id)}
                onSelectSession={(id) => {
                  void chat.selectSession(node.client, id);
                  nav.setActivePage("chat");
                }}
                onRenameSession={(id, title) => void chat.renameSession(node.client, id, title)}
                onTogglePin={(id, pinned) => void chat.togglePinSession(node.client, id, pinned)}
                onBranchSession={(id) => {
                  void chat.branchSession(node.client, id);
                  nav.setActivePage("chat");
                }}
                onDeleteSession={(id) => void chat.deleteSession(node.client, id)}
                onBatchPinSessions={(ids, pinned) =>
                  void chat.batchPinSessions(node.client, ids, pinned)
                }
                onBatchDeleteSessions={(ids) => void chat.batchDeleteSessions(node.client, ids)}
              />
            </div>
          </div>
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
            <SettingsPage onBack={backToChat} onConnect={() => void handleConnect()} />
          </div>
        )}

      </div>
    </DesktopFolderFrame>
    <InAppPetHost />
    <ToastHost />
    </>
  );
}
