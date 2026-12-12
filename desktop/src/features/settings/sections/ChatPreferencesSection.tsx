import { CardGroup } from "@/designsystem/components/CardGroup";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import {
  usePreferencesStore,
  type AssistantHeaderMode,
} from "@/store/preferencesStore";

export type ChatPrefSubPage = "render" | "display" | "behavior";

const HEADER_MODE_OPTIONS: readonly SegmentedOption<AssistantHeaderMode>[] = [
  { value: "model", label: "模型" },
  { value: "assistant", label: "助手" },
  { value: "hidden", label: "隐藏" },
];

function SwitchRow({
  label,
  checked,
  onChange,
}: {
  label: string;
  checked: boolean;
  onChange: (next: boolean) => void;
}) {
  return (
    <div className="flex items-center justify-between gap-3 py-1">
      <span className="text-[13px] text-[var(--mio-text)]">{label}</span>
      <TactileSwitch checked={checked} onChange={onChange} label={label} />
    </div>
  );
}

/**
 * 聊天偏好子页簇：按左侧树形菜单拆为 内容渲染 / 消息展示 / 交互与动效。
 */
export function ChatPreferencesSection({ subPage }: { subPage: ChatPrefSubPage }) {
  const prefs = usePreferencesStore();

  if (subPage === "render") {
    return (
      <CardGroup title="内容渲染" bodyClassName="flex flex-col gap-3">
        <SwitchRow
          label="Markdown 富文本排版"
          checked={prefs.renderMarkdown}
          onChange={(v) => prefs.update("renderMarkdown", v)}
        />
        <SwitchRow
          label="数学公式渲染（KaTeX）"
          checked={prefs.renderLatex}
          onChange={(v) => prefs.update("renderLatex", v)}
        />
        <SwitchRow
          label="Mermaid 图表渲染"
          checked={prefs.renderMermaid}
          onChange={(v) => prefs.update("renderMermaid", v)}
        />
        <SwitchRow
          label="HTML 片段预览"
          checked={prefs.renderHtml}
          onChange={(v) => prefs.update("renderHtml", v)}
        />
      </CardGroup>
    );
  }

  if (subPage === "display") {
    return (
      <CardGroup title="消息展示" bodyClassName="flex flex-col gap-3">
        <SwitchRow
          label="显示用户头像"
          checked={prefs.showUserAvatar}
          onChange={(v) => prefs.update("showUserAvatar", v)}
        />
        <div className="flex flex-wrap items-center justify-between gap-3 py-1">
          <span className="text-[13px] text-[var(--mio-text)]">助手头标样式</span>
          <SegmentedPill
            value={prefs.assistantHeaderMode}
            options={HEADER_MODE_OPTIONS}
            onChange={(v) => prefs.update("assistantHeaderMode", v)}
            size="sm"
          />
        </div>
        <SwitchRow
          label="消息气泡卡片"
          checked={prefs.showMessageBubble}
          onChange={(v) => prefs.update("showMessageBubble", v)}
        />
        <SwitchRow
          label="显示消息日期与时间"
          checked={prefs.showDateTime}
          onChange={(v) => prefs.update("showDateTime", v)}
        />
        <SwitchRow
          label="显示耗时与 Token 信息"
          checked={prefs.showTokenStats}
          onChange={(v) => prefs.update("showTokenStats", v)}
        />
      </CardGroup>
    );
  }

  return (
    <CardGroup title="交互与动效" bodyClassName="flex flex-col gap-3">
      <SwitchRow
        label="消息生成时的头像涌动"
        checked={prefs.avatarSurge}
        onChange={(v) => prefs.update("avatarSurge", v)}
      />
      <SwitchRow
        label="流式回复自动滚动到底部"
        checked={prefs.autoScroll}
        onChange={(v) => prefs.update("autoScroll", v)}
      />
      <SwitchRow
        label="用户消息置顶显示"
        checked={prefs.pinUserMessage}
        onChange={(v) => prefs.update("pinUserMessage", v)}
      />
      <SwitchRow
        label="消息上下跳转导航按钮"
        checked={prefs.showMessageNav}
        onChange={(v) => prefs.update("showMessageNav", v)}
      />
    </CardGroup>
  );
}
