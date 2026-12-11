import { useState } from "react";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { resolveThinkingConfig, useChatStore } from "@/store/chatStore";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePreferencesStore } from "@/store/preferencesStore";
import { ComposerBar } from "./composer/ComposerBar";
import { MessageTimeline } from "./timeline/MessageTimeline";
import { SessionObserverView } from "./views/SessionObserverView";
import { SessionStatsView } from "./views/SessionStatsView";
import { SessionTraceView } from "./views/SessionTraceView";

interface ChatPageProps {
  connected: boolean;
}

/**
 * 工作主舞台（底层画布由外壳 Layer 0 统一剪裁承载，此处纯粹透明承接消息流与底部真悬浮毛玻璃输入舱）。
 */
export function ChatPage({ connected }: ChatPageProps) {
  const node = useNodeStore();
  const chat = useChatStore();
  const prefs = usePreferencesStore();
  const viewMode = useNavStore((s) => s.sessionViewMode);
  const setViewMode = useNavStore((s) => s.setSessionViewMode);
  const [composerHeight, setComposerHeight] = useState(128);

  const activeModel = chat.models.find((m) => m.id === chat.selectedModelId) ?? null;
  const thinkingCfg = resolveThinkingConfig(activeModel, chat.providers);
  const isGeneratingCurrent = Boolean(
    chat.activeSessionId && chat.generatingSessions[chat.activeSessionId],
  );

  return (
    <div className="relative z-10 flex min-w-0 flex-1 flex-col overflow-hidden">

      {chat.bannerError && (
        <div className="mio-glass pointer-events-auto absolute left-1/2 top-3 z-30 flex w-[calc(100%-32px)] max-w-[var(--mio-chat-column)] -translate-x-1/2 items-center justify-between gap-2 rounded-[14px] border border-[var(--mio-danger)]/30 bg-[var(--mio-danger-soft)]/90 px-3.5 py-2 text-[12.5px] text-[var(--mio-danger)]">
          <span className="truncate">{chat.bannerError}</span>
          <IconButton label="关闭提示" size="sm" onClick={chat.clearError}>
            <AppIcons.Close className="h-3.5 w-3.5" />
          </IconButton>
        </div>
      )}

      {viewMode === "chat" && (
        <div className="relative min-h-0 flex-1 overflow-hidden">
          <MessageTimeline
            messages={chat.messages}
            models={chat.models}
            versions={chat.versions}
            liveReply={chat.liveReply}
            loading={chat.loadingTimeline}
            autoFollow={prefs.autoScroll}
            bottomInset={composerHeight + 24}
            onRegenerate={(id) => void chat.regenerateMessage(node.client, id)}
            onDelete={(id) => void chat.deleteMessage(node.client, id)}
            onSelectVersion={(vid) => void chat.selectVersion(node.client, vid)}
            onA2uiAction={(actionText) => void chat.sendMessage(node.client, actionText)}
          />

          <ComposerBar
            models={chat.models}
            selectedModelId={chat.selectedModelId}
            thinkingLevels={thinkingCfg.levels}
            thinkingIndex={thinkingCfg.selectedIndex}
            generating={isGeneratingCurrent}
            disabled={!connected}
            onHeightChange={setComposerHeight}
            onSelectModel={(id) => void chat.selectModel(node.client, id)}
            onSelectThinking={(idx) => void chat.selectThinkingLevel(node.client, idx)}
            onSend={(text) => chat.sendMessage(node.client, text)}
            onStop={() => chat.stopCurrent(node.client)}
          />
        </div>
      )}

      {viewMode === "observer" && (
        <SessionObserverView
          sessionId={chat.activeSessionId}
          messages={chat.messages}
          liveReply={chat.liveReply}
          activeModel={activeModel}
          permissionMode={chat.sessionPermission}
          onOpenSubagent={(sid) => {
            setViewMode("chat");
            void chat.selectSession(node.client, sid);
          }}
        />
      )}
      {viewMode === "trace" && <SessionTraceView sessionId={chat.activeSessionId} />}
      {viewMode === "stats" && (
        <SessionStatsView
          sessionId={chat.activeSessionId}
          messages={chat.messages}
          activeModel={activeModel}
        />
      )}
    </div>
  );
}
