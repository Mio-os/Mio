import { useShallow } from "zustand/react/shallow";
import {
  Button,
  CardGroup,
  SegmentedPill,
  Slider,
  SwitchRow,
  type SegmentedOption,
} from "@/designsystem";
import {
  CHAT_COLUMN_MAX_W,
  CHAT_COLUMN_MIN_W,
  PAGE_COLUMN_MAX_W,
  PAGE_COLUMN_MIN_W,
  SETTINGS_NAV_MAX_W,
  SETTINGS_NAV_MIN_W,
  SIDEBAR_MAX_W,
  SIDEBAR_MIN_W,
  useLayoutStore,
} from "@/store/layoutStore";
import { useNavStore } from "@/store/navStore";
import {
  usePreferencesStore,
  type AssistantHeaderMode,
  type StartupPage,
} from "@/store/preferencesStore";

const HEADER_MODE_OPTIONS: readonly SegmentedOption<AssistantHeaderMode>[] = [
  { value: "model", label: "模型" },
  { value: "assistant", label: "助手" },
  { value: "hidden", label: "隐藏" },
];

const STARTUP_PAGE_OPTIONS: readonly SegmentedOption<StartupPage>[] = [
  { value: "chat", label: "主聊天" },
  { value: "home", label: "主页" },
];

/** 偏好设置 · 聊天分层：内容渲染 + 消息展示 + 聊天交互（统一发丝分隔线，清晰可扫读） */
export function PreferenceChatPanel() {
  const prefs = usePreferencesStore(
    useShallow((s) => ({
      renderMarkdown: s.renderMarkdown,
      renderLatex: s.renderLatex,
      showUserAvatar: s.showUserAvatar,
      assistantHeaderMode: s.assistantHeaderMode,
      showMessageBubble: s.showMessageBubble,
      showDateTime: s.showDateTime,
      showTokenStats: s.showTokenStats,
      autoScroll: s.autoScroll,
      pinUserMessage: s.pinUserMessage,
      showMessageNav: s.showMessageNav,
      update: s.update,
    })),
  );
  return (
    <div className="flex flex-col gap-5">
      <CardGroup title="内容渲染" divided bodyClassName="flex flex-col">
        <SwitchRow
          label="Markdown 富文本排版"
          checked={prefs.renderMarkdown}
          onChange={(v) => prefs.update("renderMarkdown", v)}
          className="pb-2.5 pt-0.5"
        />
        <SwitchRow
          label="数学公式渲染（KaTeX）"
          checked={prefs.renderLatex}
          onChange={(v) => prefs.update("renderLatex", v)}
          className="pb-0.5 pt-2.5"
        />
      </CardGroup>

      <CardGroup title="消息展示" divided bodyClassName="flex flex-col">
        <SwitchRow
          label="显示用户头像"
          checked={prefs.showUserAvatar}
          onChange={(v) => prefs.update("showUserAvatar", v)}
          className="pb-2.5 pt-0.5"
        />
        <div className="flex flex-wrap items-center justify-between gap-3 py-2.5">
          <span className="text-[13px] font-medium text-[var(--mio-text)]">助手头标样式</span>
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
          className="py-2.5"
        />
        <SwitchRow
          label="显示消息日期与时间"
          checked={prefs.showDateTime}
          onChange={(v) => prefs.update("showDateTime", v)}
          className="py-2.5"
        />
        <SwitchRow
          label="显示耗时与 Token 信息"
          checked={prefs.showTokenStats}
          onChange={(v) => prefs.update("showTokenStats", v)}
          className="pb-0.5 pt-2.5"
        />
      </CardGroup>

      <CardGroup title="聊天交互" divided bodyClassName="flex flex-col">
        <SwitchRow
          label="流式回复自动滚动到底部"
          checked={prefs.autoScroll}
          onChange={(v) => prefs.update("autoScroll", v)}
          className="pb-2.5 pt-0.5"
        />
        <SwitchRow
          label="用户消息置顶显示"
          checked={prefs.pinUserMessage}
          onChange={(v) => prefs.update("pinUserMessage", v)}
          className="py-2.5"
        />
        <SwitchRow
          label="消息上下跳转导航按钮"
          checked={prefs.showMessageNav}
          onChange={(v) => prefs.update("showMessageNav", v)}
          className="pb-0.5 pt-2.5"
        />
      </CardGroup>
    </div>
  );
}

/** 偏好设置 · 布局分层：侧边栏与聊天正文宽距 */
export function PreferenceLayoutPanel() {
  const layout = useLayoutStore(
    useShallow((s) => ({
      sidebarWidth: s.sidebarWidth,
      settingsNavWidth: s.settingsNavWidth,
      chatColumnWidth: s.chatColumnWidth,
      pageColumnWidth: s.pageColumnWidth,
      setSidebarWidth: s.setSidebarWidth,
      setSettingsNavWidth: s.setSettingsNavWidth,
      setChatColumnWidth: s.setChatColumnWidth,
      setPageColumnWidth: s.setPageColumnWidth,
      resetSidebarWidth: s.resetSidebarWidth,
      resetSettingsNavWidth: s.resetSettingsNavWidth,
      resetChatColumnWidth: s.resetChatColumnWidth,
      resetPageColumnWidth: s.resetPageColumnWidth,
    })),
  );

  return (
    <div className="flex flex-col gap-5">
      <CardGroup
        title="桌面版面宽距"
        titleAction={
          <Button
            onClick={() => {
              layout.resetSidebarWidth();
              layout.resetSettingsNavWidth();
              layout.resetChatColumnWidth();
              layout.resetPageColumnWidth();
            }}
            variant="secondary"
          >
            恢复默认宽距
          </Button>
        }
        divided
        bodyClassName="flex flex-col"
      >
        <div className="flex flex-wrap items-center justify-between gap-3 pb-3">
          <div>
            <div className="text-[13px] font-medium text-[var(--mio-text)]">会话侧边栏宽度</div>
            <div className="mt-0.5 font-mono text-[11.5px] text-[var(--mio-text-muted)]">
              {layout.sidebarWidth}px
            </div>
          </div>
          <Slider
            label="会话侧边栏宽度"
            min={SIDEBAR_MIN_W}
            max={SIDEBAR_MAX_W}
            step={4}
            value={layout.sidebarWidth}
            onChange={layout.setSidebarWidth}
          />
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3 py-3">
          <div>
            <div className="text-[13px] font-medium text-[var(--mio-text)]">设置侧边栏宽度</div>
            <div className="mt-0.5 font-mono text-[11.5px] text-[var(--mio-text-muted)]">
              {layout.settingsNavWidth}px
            </div>
          </div>
          <Slider
            label="设置侧边栏宽度"
            min={SETTINGS_NAV_MIN_W}
            max={SETTINGS_NAV_MAX_W}
            step={4}
            value={layout.settingsNavWidth}
            onChange={layout.setSettingsNavWidth}
          />
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3 py-3">
          <div>
            <div className="text-[13px] font-medium text-[var(--mio-text)]">聊天内容区最大宽度</div>
            <div className="mt-0.5 font-mono text-[11.5px] text-[var(--mio-text-muted)]">
              {layout.chatColumnWidth ? `${layout.chatColumnWidth}px` : "自适应"}
            </div>
          </div>
          <Slider
            label="聊天内容区最大宽度"
            min={CHAT_COLUMN_MIN_W}
            max={Math.min(CHAT_COLUMN_MAX_W, 1440)}
            step={20}
            value={layout.chatColumnWidth ?? 860}
            onChange={layout.setChatColumnWidth}
          />
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3 pt-3">
          <div>
            <div className="text-[13px] font-medium text-[var(--mio-text)]">
              设置与总览页内容宽度
            </div>
            <div className="mt-0.5 font-mono text-[11.5px] text-[var(--mio-text-muted)]">
              {layout.pageColumnWidth ? `${layout.pageColumnWidth}px` : "自适应"}
            </div>
          </div>
          <Slider
            label="设置与总览页内容宽度"
            min={PAGE_COLUMN_MIN_W}
            max={Math.min(PAGE_COLUMN_MAX_W, 1680)}
            step={20}
            value={layout.pageColumnWidth ?? 1280}
            onChange={layout.setPageColumnWidth}
          />
        </div>
      </CardGroup>
    </div>
  );
}

/** 偏好设置 · 通用分层：桌面应用级启动行为 */
export function PreferenceGeneralPanel() {
  const prefs = usePreferencesStore(
    useShallow((s) => ({
      startupPage: s.startupPage,
      autoReconnectLastNode: s.autoReconnectLastNode,
      update: s.update,
    })),
  );
  return (
    <CardGroup title="启动逻辑" divided bodyClassName="flex flex-col">
      <div className="flex flex-wrap items-center justify-between gap-3 pb-3">
        <div>
          <div className="text-[13px] font-medium text-[var(--mio-text)]">启动默认打开页面</div>
          <div className="mt-0.5 text-[11.5px] text-[var(--mio-text-muted)]">
            冷启动桌面端时进入的首屏视图
          </div>
        </div>
        <SegmentedPill
          value={prefs.startupPage}
          options={STARTUP_PAGE_OPTIONS}
          onChange={(v) => prefs.update("startupPage", v)}
          size="sm"
        />
      </div>
      <SwitchRow
        label="启动时自动连接上次节点"
        checked={prefs.autoReconnectLastNode}
        onChange={(v) => prefs.update("autoReconnectLastNode", v)}
        className="pt-2.5"
      />
    </CardGroup>
  );
}

/** 偏好设置 · 调试分层：快捷进入诊断视图与本地界面复位 */
export function PreferenceDebugPanel() {
  const setSettingsSection = useNavStore((s) => s.setSettingsSection);
  const layout = useLayoutStore(
    useShallow((s) => ({
      resetSidebarWidth: s.resetSidebarWidth,
      resetSettingsNavWidth: s.resetSettingsNavWidth,
      resetInspectorWidth: s.resetInspectorWidth,
      resetChatColumnWidth: s.resetChatColumnWidth,
      resetPageColumnWidth: s.resetPageColumnWidth,
    })),
  );
  return (
    <CardGroup title="调试与复位" divided bodyClassName="flex flex-col">
      <div className="flex flex-wrap items-center justify-between gap-3 pb-3">
        <span className="text-[13px] font-medium text-[var(--mio-text)]">网络请求抓包流水</span>
        <Button
          onClick={() => setSettingsSection("netcapture")}
          variant="secondary"
        >
          打开网络抓包
        </Button>
      </div>
      <div className="flex flex-wrap items-center justify-between gap-3 py-3">
        <span className="text-[13px] font-medium text-[var(--mio-text)]">内核运行日志与崩溃诊断</span>
        <Button
          onClick={() => setSettingsSection("logs")}
          variant="secondary"
        >
          打开运行日志
        </Button>
      </div>
      <div className="flex flex-wrap items-center justify-between gap-3 pt-3">
        <span className="text-[13px] font-medium text-[var(--mio-text)]">
          重置本机侧边栏与列宽布局缓存
        </span>
        <Button
          onClick={() => {
            layout.resetSidebarWidth();
            layout.resetSettingsNavWidth();
            layout.resetInspectorWidth();
            layout.resetChatColumnWidth();
            layout.resetPageColumnWidth();
          }}
          variant="secondary"
        >
          一键恢复默认
        </Button>
      </div>
    </CardGroup>
  );
}
