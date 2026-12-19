import { useEffect, useState } from "react";
import type { ThinkingLevelItem } from "@/api/types";
import {
  AppIcons,
  Button,
  IconButton,
  ModalDialog,
  StatusBanner,
} from "@/designsystem";
import { useClientScope } from "@/shared";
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
  onChangeThinking?: (index: number) => void;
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
  const wsKey = (workspaceId || activeWorkspaceId || "default").trim() || "default";
  const draftOverrideCount = Object.keys(draftConfigByWorkspace[wsKey] ?? {}).length;

  useEffect(() => {
    setNotice(null);
    setError(null);
    setResetting(false);
    setPromoting(false);
  }, [openTab, client]);

  function handleStatus(n: string | null, e?: string | null) {
    setNotice(n);
    setError(e ?? null);
  }

  async function handleResetDefault() {
    if (resetting) return;
    if (!activeSessionId) {
      setError(null);
      resetDraftToWorkspaceDefault();
      setNotice("已恢复当前工作区默认配置");
      return;
    }
    const scope = clientScope.begin();
    if (!scope) return;
    setResetting(true);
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
    const scope = clientScope.begin();
    if (!scope) return;
    setPromoting(true);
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
        return { title: "思考档位", icon: AppIcons.Thinking, width: "max-w-[380px]", canReset: false };
      case "tools":
        return { title: "本地工具", icon: AppIcons.Tool, width: "max-w-[600px]", canReset: true };
      case "binding":
        return { title: "绑定", icon: AppIcons.Layers, width: "max-w-[600px]", canReset: true };
      case "compress":
        return {
          title: "上下文压缩",
          icon: AppIcons.ContextCompress,
          width: "max-w-[540px]",
          canReset: true,
        };
      case "memory":
        return {
          title: workspaceName ? `工作区记忆 · ${workspaceName}` : "工作区记忆",
          icon: AppIcons.Memory,
          width: "max-w-[600px]",
          canReset: false,
        };
      case "automation":
        return { title: "本会话自动化", icon: AppIcons.Agent, width: "max-w-[600px]", canReset: false };
      default:
        return null;
    }
  })();

  const HeaderIcon = meta?.icon ?? AppIcons.ConfigBox;

  return (
    <ModalDialog
      open={openTab !== null}
      onClose={() => onChangeTab(null)}
      maxWidthClass={meta?.width ?? "max-w-[580px]"}
    >
      {openTab && meta && (
        <>
          <div className="flex h-[52px] items-center justify-between gap-2 border-b border-[var(--mio-border)]/65 pl-5 pr-3">
            <div className="flex min-w-0 items-center gap-2">
              <HeaderIcon className="h-[18px] w-[18px] shrink-0 text-[var(--mio-accent)]" />
              <span className="truncate text-[14.5px] font-semibold text-[var(--mio-text)]">
                {meta.title}
              </span>
            </div>
            <div className="flex shrink-0 items-center gap-1.5">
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
            <div className="flex flex-col gap-4 p-5">
              {modelName && (
                <div className="truncate text-[12px] text-[var(--mio-text-muted)]">
                  当前模型：<span className="font-medium text-[var(--mio-text)]">{modelName}</span>
                </div>
              )}
              <div className="flex flex-col gap-1.5">
                {thinkingLevels.map((item, idx) => {
                  const active = idx === thinkingIndex;
                  return (
                    <button
                      key={`${item.label}-${idx}`}
                      type="button"
                      onClick={() => onChangeThinking?.(idx)}
                      className={`mio-pressable flex w-full cursor-pointer items-center justify-between rounded-[12px] border px-3.5 py-2.5 text-[13px] transition-colors ${
                        active
                          ? "border-[var(--mio-accent)]/55 bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                          : "border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 text-[var(--mio-text)]"
                      }`}
                    >
                      <span>{item.label}</span>
                      {active && <AppIcons.Copied className="h-4 w-4 text-[var(--mio-accent)]" />}
                    </button>
                  );
                })}
              </div>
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
            <div className="mio-scroll-reserved flex max-h-[72vh] flex-col gap-4 py-4 pl-5 pr-[14px]">
              <StatusBanner error={error} notice={notice} />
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
