import { useShallow } from "zustand/react/shallow";
import {
  AppIcons,
  Button,
  CardGroup,
  SegmentedPill,
  Slider,
  StatusBanner,
  SwitchRow,
  type ColorMode,
  type SegmentedOption,
} from "@/designsystem";
import { AppUpdateCard } from "./AppUpdateCard";
import { useThemeStore } from "@/store/themeStore";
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
import {
  useEffectiveVisualPrefs,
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

const COLOR_MODE_OPTIONS: readonly SegmentedOption<ColorMode>[] = [
  { value: "system", label: "跟随系统", icon: <AppIcons.System className="h-3.5 w-3.5" /> },
  { value: "light", label: "浅色", icon: <AppIcons.Light className="h-3.5 w-3.5" /> },
  { value: "dark", label: "深色", icon: <AppIcons.Dark className="h-3.5 w-3.5" /> },
];

/** 偏好设置 · 聊天分层：内容渲染 + 消息展示（含头像涌动）+ 聊天交互 */
export function PreferenceChatPanel() {
  const prefs = usePreferencesStore(
    useShallow((s) => ({
      renderMarkdown: s.renderMarkdown,
      renderLatex: s.renderLatex,
      showUserAvatar: s.showUserAvatar,
      avatarSurge: s.avatarSurge,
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
  const { suspensions } = useEffectiveVisualPrefs();
  const chatSuspensionNotice =
    suspensions.suspendAvatarSurge && suspensions.suspendMessageBubble
      ? "当前 UI 风格已暂挂头像涌动与消息气泡卡片效果；你的原始开关配置已保留，切回其他风格后将自动恢复。"
      : suspensions.suspendAvatarSurge
        ? "当前 UI 风格已暂挂消息生成时的头像涌动光环；你的原始开关配置已保留，切回其他风格后将自动恢复。"
        : suspensions.suspendMessageBubble
          ? "当前 UI 风格已暂挂消息气泡卡片外框；你的原始开关配置已保留，切回其他风格后将自动恢复。"
          : null;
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
        {chatSuspensionNotice && (
          <div className="pb-2.5">
            <StatusBanner notice={chatSuspensionNotice} noticeTone="info" />
          </div>
        )}
        <SwitchRow
          label="显示用户头像"
          checked={prefs.showUserAvatar}
          onChange={(v) => prefs.update("showUserAvatar", v)}
          className="pb-2.5 pt-0.5"
        />
        <SwitchRow
          label="消息生成时的头像涌动"
          checked={prefs.avatarSurge}
          onChange={(v) => prefs.update("avatarSurge", v)}
          className="py-2.5"
        />
        <div className="flex flex-wrap items-center justify-between gap-3 py-2.5">
          <span className="text-mio-base font-medium text-[var(--mio-text)]">助手头标样式</span>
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

/** 偏好设置 · 通用与布局分层：颜色模式（对齐安卓通用设置首项）+ 启动行为 + 桌面版面宽距 */
export function PreferenceGeneralLayoutPanel() {
  const theme = useThemeStore(
    useShallow((s) => ({
      colorMode: s.colorMode,
      setColorMode: s.setColorMode,
    })),
  );
  const prefs = usePreferencesStore(
    useShallow((s) => ({
      startupPage: s.startupPage,
      autoReconnectLastNode: s.autoReconnectLastNode,
      update: s.update,
    })),
  );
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
      resetInspectorWidth: s.resetInspectorWidth,
      resetChatColumnWidth: s.resetChatColumnWidth,
      resetPageColumnWidth: s.resetPageColumnWidth,
    })),
  );

  return (
    <div className="flex flex-col gap-5">
      <CardGroup title="通用" divided bodyClassName="flex flex-col">
        <div className="flex flex-wrap items-center justify-between gap-3 pb-3">
          <div>
            <div className="text-mio-base font-medium text-[var(--mio-text)]">颜色模式</div>
            <div className="mt-0.5 text-mio-xs text-[var(--mio-text-muted)]">
              切换浅色、深色或跟随系统外观
            </div>
          </div>
          <SegmentedPill
            value={theme.colorMode}
            options={COLOR_MODE_OPTIONS}
            onChange={theme.setColorMode}
            size="sm"
          />
        </div>
        <div className="flex flex-wrap items-center justify-between gap-3 py-3">
          <div>
            <div className="text-mio-base font-medium text-[var(--mio-text)]">启动默认打开页面</div>
            <div className="mt-0.5 text-mio-xs text-[var(--mio-text-muted)]">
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

      <AppUpdateCard />

      <CardGroup
        title="桌面版面宽距"
        titleAction={
          <Button
            size="xs"
            onClick={() => {
              layout.resetSidebarWidth();
              layout.resetSettingsNavWidth();
              layout.resetInspectorWidth();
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
            <div className="text-mio-base font-medium text-[var(--mio-text)]">会话侧边栏宽度</div>
            <div className="mt-0.5 font-mono text-mio-xs text-[var(--mio-text-muted)]">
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
            <div className="text-mio-base font-medium text-[var(--mio-text)]">设置侧边栏宽度</div>
            <div className="mt-0.5 font-mono text-mio-xs text-[var(--mio-text-muted)]">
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
            <div className="text-mio-base font-medium text-[var(--mio-text)]">聊天内容区最大宽度</div>
            <div className="mt-0.5 font-mono text-mio-xs text-[var(--mio-text-muted)]">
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
            <div className="text-mio-base font-medium text-[var(--mio-text)]">
              设置与总览页内容宽度
            </div>
            <div className="mt-0.5 font-mono text-mio-xs text-[var(--mio-text-muted)]">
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
