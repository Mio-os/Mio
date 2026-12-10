import { useState } from "react";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { ComposerBar, type ThinkingLevel } from "./composer/ComposerBar";
import { ConfigBoxPopover, type PermissionMode } from "./composer/ConfigBoxPopover";
import { MessageTimeline } from "./timeline/MessageTimeline";

interface ChatPageProps {
  connected: boolean;
  onEnablePreview: () => void;
}

/**
 * 主聊天舞台（悬浮毛玻璃顶栏 + 单轨时间线 + 悬浮输入舱）。
 * 侧边栏与节点抽屉统一归属 `AppShell`，切换四大一级页时本页状态留在 Zustand 中不丢失。
 */
export function ChatPage({ connected, onEnablePreview }: ChatPageProps) {
  const node = useNodeStore();
  const chat = useChatStore();

  const [configOpen, setConfigOpen] = useState(false);
  const [thinkingLevel, setThinkingLevel] = useState<ThinkingLevel>("medium");
  const [permissionMode, setPermissionMode] = useState<PermissionMode>("auto");
  const [autoFollow, setAutoFollow] = useState(true);

  const activeSession = chat.sessions.find((s) => s.id === chat.activeSessionId) ?? null;
  const activeWorkspace =
    chat.workspaces.find((w) => w.id === chat.activeWorkspaceId) ?? chat.workspaces[0] ?? null;
  const isGeneratingCurrent = Boolean(
    chat.activeSessionId && chat.generatingSessions[chat.activeSessionId],
  );

  return (
    <div className="relative z-10 flex min-w-0 flex-1 flex-col">
      <header
        data-tauri-drag-region
        className="pointer-events-none absolute inset-x-0 top-0 z-30 flex h-14 select-none items-center justify-between px-4"
      >
        {/* 左侧悬浮毛玻璃胶囊（侧栏开关 + 当前工作区 / 会话标题） */}
        <div className="mio-pill-surface pointer-events-auto flex max-w-[56%] items-center gap-1 rounded-full px-1.5 py-1">
          <IconButton
            label="切换侧栏 (Ctrl+B)"
            active={chat.sidebarOpen}
            size="sm"
            onClick={() => chat.setSidebarOpen(!chat.sidebarOpen)}
            className="rounded-full"
          >
            <AppIcons.SidebarToggle className="h-[18px] w-[18px]" />
          </IconButton>
          {activeWorkspace && (
            <>
              <span className="hidden shrink-0 text-[12px] font-medium text-[var(--mio-text-muted)] sm:inline">
                {activeWorkspace.name}
              </span>
              <span className="hidden shrink-0 text-[11px] text-[var(--mio-outline)] sm:inline">
                /
              </span>
            </>
          )}
          <span className="truncate pr-2.5 text-[13px] font-semibold text-[var(--mio-text)]">
            {activeSession?.title || "新对话"}
          </span>
        </div>

        {/* 右侧悬浮毛玻璃胶囊（离线预览 · 会话配置与外观盒 · 节点面板 · 新建对话） */}
        <div className="pointer-events-auto flex items-center gap-2">
          {!connected && (
            <button
              type="button"
              onClick={onEnablePreview}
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
                <AppIcons.ConfigBox className="h-[18px] w-[18px]" />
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
              <AppIcons.InspectorToggle className="h-[18px] w-[18px]" />
            </IconButton>

            <IconButton
              label="新建对话"
              size="sm"
              disabled={!connected}
              onClick={chat.startNewChat}
              className="rounded-full"
            >
              <AppIcons.NewChat className="h-[18px] w-[18px]" />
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
  );
}
