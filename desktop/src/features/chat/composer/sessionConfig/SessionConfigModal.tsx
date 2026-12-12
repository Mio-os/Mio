import { useEffect, useState } from "react";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { StatusBanner } from "@/features/settings/sections/SocketGuard";
import { SessionAutomationTab } from "./SessionAutomationTab";
import { SessionBindingTab } from "./SessionBindingTab";
import { SessionCompressTab } from "./SessionCompressTab";
import { SessionMemoryTab } from "./SessionMemoryTab";
import { SessionToolsTab } from "./SessionToolsTab";

export type SessionConfigTab = "tools" | "binding" | "compress" | "memory" | "automation";

const TABS: readonly SegmentedOption<SessionConfigTab>[] = [
  { value: "tools", label: "本地工具" },
  { value: "binding", label: "绑定" },
  { value: "compress", label: "上下文压缩" },
  { value: "memory", label: "工作区记忆" },
  { value: "automation", label: "自动化" },
];

interface SessionConfigModalProps {
  openTab: SessionConfigTab | null;
  onChangeTab: (tab: SessionConfigTab | null) => void;
  workspaceId: string;
  workspaceName: string;
}

/**
 * 当前会话与工作区配置弹层：
 * 与全局设置完全解耦，所有变更直接作用于当前会话/工作区，严禁跳去全局设置页。
 */
export function SessionConfigModal({
  openTab,
  onChangeTab,
  workspaceId,
  workspaceName,
}: SessionConfigModalProps) {
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    setNotice(null);
    setError(null);
  }, [openTab]);

  function handleStatus(n: string | null, e?: string | null) {
    setNotice(n);
    setError(e ?? null);
  }

  return (
    <ModalDialog
      open={openTab !== null}
      onClose={() => onChangeTab(null)}
      maxWidthClass="max-w-[660px]"
    >
      {openTab && (
        <>
          <div className="flex flex-col gap-2.5 border-b border-[var(--mio-border)]/65 px-5 pb-3.5 pt-3.5">
            <div className="flex items-center justify-between gap-2">
              <span className="text-[14.5px] font-semibold text-[var(--mio-text)]">
                会话与工作区配置
              </span>
              <IconButton label="关闭" size="sm" onClick={() => onChangeTab(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div>
              <SegmentedPill
                value={openTab}
                options={TABS}
                onChange={(t) => onChangeTab(t)}
                size="sm"
              />
            </div>
          </div>

          <div className="flex max-h-[70vh] flex-col gap-4 overflow-y-auto px-5 py-4">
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
        </>
      )}
    </ModalDialog>
  );
}
