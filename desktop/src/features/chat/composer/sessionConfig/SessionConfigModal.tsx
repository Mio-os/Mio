import { useEffect, useRef, useState } from "react";
import type { ThinkingLevelItem } from "@/api/types";
import {
  AppIcons,
  Button,
  IconButton,
  ModalDialog,
  StatusBanner,
} from "@/designsystem";
import { ModelCapsule, ThinkingLevelSelector, useClientScope } from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { SessionAutomationTab } from "./SessionAutomationTab";
import { SessionBindingTab } from "./SessionBindingTab";
import { SessionCompressTab } from "./SessionCompressTab";
import { SessionMemoryTab } from "./SessionMemoryTab";
import { SessionToolsTab } from "./SessionToolsTab";

export type SessionConfigTab =
  | "thinking"
  | "tools"
  | "binding"
  | "compress"
  | "memory"
  | "automation";

interface SessionConfigModalProps {
  openTab: SessionConfigTab | null;
  onChangeTab: (tab: SessionConfigTab | null) => void;
  workspaceId: string;
  workspaceName: string;
  modelName?: string;
  thinkingLevels?: ThinkingLevelItem[];
  thinkingIndex?: number;
  onChangeThinking?: (index: number) => Promise<boolean> | void;
}

/**
 * 配置盒单项独立弹窗（1:1 对齐安卓 `ThinkingLevelDialog` + `SessionConfigScreen` 独立单页）：
 * 点哪一项只打开那一项自己的独立界面，绝不混拼多页签集合弹窗。
 */
export function SessionConfigModal({
  openTab,
  onChangeTab,
  workspaceId,
  workspaceName,
  modelName = "",
  thinkingLevels = [],
  thinkingIndex = 0,
  onChangeThinking,
}: SessionConfigModalProps) {
  const client = useNodeStore((s) => s.client);
  const clientScope = useClientScope(client);
  const activeSessionId = useChatStore((s) => s.activeSessionId);
  const activeWorkspaceId = useChatStore((s) => s.activeWorkspaceId);
  const draftConfigByWorkspace = useChatStore((s) => s.draftConfigByWorkspace);
  const resetSessionConfig = useChatStore((s) => s.resetSessionConfig);
  const promoteDraftToWorkspaceDefault = useChatStore((s) => s.promoteDraftToWorkspaceDefault);
  const resetDraftToWorkspaceDefault = useChatStore((s) => s.resetDraftToWorkspaceDefault);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [resetting, setResetting] = useState(false);
  const [promoting, setPromoting] = useState(false);
  const modalOpSeqRef = useRef(0);
  const wsKey = (workspaceId || activeWorkspaceId || "default").trim() || "default";
  const draftOverrideCount = Object.keys(draftConfigByWorkspace[wsKey] ?? {}).length;

  useEffect(() => {
    modalOpSeqRef.current += 1;
    clientScope.invalidateChannel("modalOp");
    setNotice(null);
    setError(null);
    setResetting(false);
    setPromoting(false);
    return () => {
      modalOpSeqRef.current += 1;
      clientScope.invalidateChannel("modalOp");
    };
  }, [openTab, client, clientScope]);

  function handleStatus(n: string | null, e?: string | null) {
    setNotice(n);
    setError(e ?? null);
  }

  async function handleSelectThinking(idx: number) {
    if (!onChangeThinking) return;
    const seq = ++modalOpSeqRef.current;
    const scope = clientScope.beginChannel("modalOp");
    setError(null);
    const result = await onChangeThinking(idx);
    if (modalOpSeqRef.current !== seq) return;
    if (scope && !scope.isCurrent()) return;
    if (result === false) {
      setError(useChatStore.getState().bannerError || "更新思考档位失败");
    }
  }

  async function handleResetDefault() {
    if (resetting) return;
    if (!activeSessionId) {
      setError(null);
      resetDraftToWorkspaceDefault();
      setNotice("已恢复当前工作区默认配置");
      return;
    }
    const scope = clientScope.beginChannel("modalOp");
    if (!scope) {
      setNotice(null);
      setError("当前未连接到服务器节点，无法恢复工作区默认配置");
      return;
    }
    setResetting(true);
    setNotice(null);
    setError(null);
    try {
      const res = await resetSessionConfig(scope.client);
      scope.apply(() => {
        if (res) setNotice("已恢复当前工作区默认配置");
        else setError(useChatStore.getState().bannerError || "恢复工作区默认配置失败");
      });
    } finally {
      scope.apply(() => setResetting(false));
    }
  }

  async function handlePromoteWorkspaceDefault() {
    if (activeSessionId || promoting || draftOverrideCount === 0) return;
    const scope = clientScope.beginChannel("modalOp");
    if (!scope) {
      setNotice(null);
      setError("当前未连接到服务器节点，无法设为工作区默认");
      return;
    }
    setPromoting(true);
    setNotice(null);
    setError(null);
    try {
      const ok = await promoteDraftToWorkspaceDefault(scope.client);
      scope.apply(() => {
        if (ok) setNotice("已设为当前工作区默认配置");
        else setError(useChatStore.getState().bannerError || "设为工作区默认失败");
      });
    } finally {
      scope.apply(() => setPromoting(false));
    }
  }

  const meta = (() => {
    switch (openTab) {
      case "thinking":
        return { title: "思考档位", icon: AppIcons.Thinking, width: "max-w-[var(--mio-dialog-w-sm)]", canReset: false };
      case "tools":
        return { title: "本地工具", icon: AppIcons.Tool, width: "max-w-[var(--mio-dialog-w-lg)]", canReset: true };
      case "binding":
        return { title: "绑定", icon: AppIcons.Layers, width: "max-w-[var(--mio-dialog-w-lg)]", canReset: true };
      case "compress":
        return {
          title: "上下文压缩",
          icon: AppIcons.ContextCompress,
          width: "max-w-[var(--mio-dialog-w-lg)]",
          canReset: true,
        };
      case "memory":
        return {
          title: workspaceName ? `工作区记忆 · ${workspaceName}` : "工作区记忆",
          icon: AppIcons.Memory,
          width: "max-w-[var(--mio-dialog-w-lg)]",
          canReset: false,
        };
      case "automation":
        return { title: "本会话自动化", icon: AppIcons.Agent, width: "max-w-[var(--mio-dialog-w-lg)]", canReset: false };
      default:
        return null;
    }
  })();

  const HeaderIcon = meta?.icon ?? AppIcons.ConfigBox;

  return (
    <ModalDialog
      open={openTab !== null}
      onClose={() => onChangeTab(null)}
      maxWidthClass={meta?.width ?? "max-w-[var(--mio-dialog-w-lg)]"}
    >
      {openTab && meta && (
        <>
          <div className="flex min-h-[52px] shrink-0 flex-wrap items-center justify-between gap-2 border-b-mio-hairline border-[var(--mio-border)]/65 py-2 pl-4 pr-3 sm:pl-5">
            <div className="flex min-w-0 items-center gap-2">
              <HeaderIcon className="h-mio-icon-md w-mio-icon-md shrink-0 text-[var(--mio-accent)]" />
              <span className="truncate text-mio-md font-semibold text-[var(--mio-text)]">
                {meta.title}
              </span>
            </div>
            <div className="flex max-w-full flex-wrap items-center gap-1.5">
              {meta.canReset && !activeSessionId && draftOverrideCount > 0 && (
                <Button
                  disabled={promoting}
                  onClick={() => void handlePromoteWorkspaceDefault()}
                  variant="primary"
                >
                  {promoting ? "保存中…" : "设为工作区默认"}
                </Button>
              )}
              {meta.canReset && (activeSessionId || draftOverrideCount > 0) && (
                <Button
                  disabled={resetting}
                  onClick={() => void handleResetDefault()}
                  variant="secondary"
                >
                  {resetting ? "重置中…" : "恢复默认"}
                </Button>
              )}
              <IconButton label="关闭" size="sm" onClick={() => onChangeTab(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
          </div>

          {openTab === "thinking" ? (
            <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto p-5">
              <StatusBanner error={error} notice={notice} onDismiss={() => handleStatus(null, null)} />
              {modelName && (
                <div className="flex items-center gap-2 text-mio-sm text-[var(--mio-text-muted)]">
                  <span className="shrink-0">当前模型</span>
                  <ModelCapsule modelName={modelName} />
                </div>
              )}
              <ThinkingLevelSelector
                levels={thinkingLevels}
                selectedIndex={thinkingIndex}
                onSelect={(idx) => void handleSelectThinking(idx)}
              />
              <div className="flex justify-end">
                <Button
                  onClick={() => onChangeTab(null)}
                  variant="primary"
                >
                  完成
                </Button>
              </div>
            </div>
          ) : (
            <div className="mio-scroll-reserved flex min-h-0 flex-1 flex-col gap-4 py-4 pl-5 pr-mio-lg">
              <StatusBanner error={error} notice={notice} onDismiss={() => handleStatus(null, null)} />
              {openTab === "tools" && <SessionToolsTab onStatus={handleStatus} />}
              {openTab === "binding" && <SessionBindingTab onStatus={handleStatus} />}
              {openTab === "compress" && <SessionCompressTab onStatus={handleStatus} />}
              {openTab === "memory" && (
                <SessionMemoryTab
                  workspaceId={workspaceId}
                  workspaceName={workspaceName}
                  onStatus={handleStatus}
                />
              )}
              {openTab === "automation" && <SessionAutomationTab onStatus={handleStatus} />}
            </div>
          )}
        </>
      )}
    </ModalDialog>
  );
}
