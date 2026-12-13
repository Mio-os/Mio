import { CardGroup, GHOST_BTN_CLS, SegmentedPill, SwitchRow, type SegmentedOption } from "@/designsystem";
import type { SurfaceStyle } from "@/designsystem/theme/presets";
import {
  CHAT_COLUMN_MAX_W,
  CHAT_COLUMN_MIN_W,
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
import { useThemeStore } from "@/store/themeStore";

const HEADER_MODE_OPTIONS: readonly SegmentedOption<AssistantHeaderMode>[] = [
  { value: "model", label: "模型" },
  { value: "assistant", label: "助手" },
  { value: "hidden", label: "隐藏" },
];

const MATERIAL_OPTIONS: readonly SegmentedOption<SurfaceStyle>[] = [
  { value: "glass", label: "毛玻璃" },
  { value: "grain", label: "细颗粒" },
  { value: "clean", label: "纯色" },
];

const STARTUP_PAGE_OPTIONS: readonly SegmentedOption<StartupPage>[] = [
  { value: "chat", label: "主聊天" },
  { value: "home", label: "主页" },
];

/** 偏好设置 · 聊天分层：内容渲染 + 消息展示 + 聊天交互 */
export function PreferenceChatPanel() {
  const prefs = usePreferencesStore();
  return (
    <div className="flex flex-col gap-4">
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
      </CardGroup>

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

      <CardGroup title="聊天交互" bodyClassName="flex flex-col gap-3">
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
    </div>
  );
}

/** 偏好设置 · 布局分层：页面材质 + 侧边栏与聊天正文宽距 */
export function PreferenceLayoutPanel() {
  const surfaceStyle = useThemeStore((s) => s.surfaceStyle);
  const setSurfaceStyle = useThemeStore((s) => s.setSurfaceStyle);
  const layout = useLayoutStore();

  return (
    <div className="flex flex-col gap-4">
      <CardGroup title="页面材质" bodyClassName="flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <span className="text-[13px] text-[var(--mio-text)]">全局表面材质风格</span>
          <SegmentedPill
            value={surfaceStyle}
            options={MATERIAL_OPTIONS}
            onChange={setSurfaceStyle}
            size="md"
          />
        </div>
      </CardGroup>

      <CardGroup
        title="桌面版面宽距"
        titleAction={
          <button
            type="button"
            onClick={() => {
              layout.resetSidebarWidth();
              layout.resetChatColumnWidth();
            }}
            className={GHOST_BTN_CLS}
          >
            恢复默认宽距
          </button>
        }
        bodyClassName="flex flex-col gap-4"
      >
        <div className="flex flex-wrap items-center justify-between gap-3">
          <span className="text-[13px] text-[var(--mio-text)]">
            会话侧边栏宽度：<span className="font-mono">{layout.sidebarWidth}px</span>
          </span>
          <input
            type="range"
            min={SIDEBAR_MIN_W}
            max={SIDEBAR_MAX_W}
            step={4}
            value={layout.sidebarWidth}
            onChange={(e) => layout.setSidebarWidth(Number(e.target.value))}
            className="w-52 accent-[var(--mio-accent)]"
          />
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3">
          <span className="text-[13px] text-[var(--mio-text)]">
            聊天内容区最大宽度：
            <span className="font-mono">
              {layout.chatColumnWidth ? `${layout.chatColumnWidth}px` : "自适应"}
            </span>
          </span>
          <input
            type="range"
            min={CHAT_COLUMN_MIN_W}
            max={Math.min(CHAT_COLUMN_MAX_W, 1440)}
            step={20}
            value={layout.chatColumnWidth ?? 860}
            onChange={(e) => layout.setChatColumnWidth(Number(e.target.value))}
            className="w-52 accent-[var(--mio-accent)]"
          />
        </div>
      </CardGroup>
    </div>
  );
}

/** 偏好设置 · 通用分层：桌面应用级启动行为 */
export function PreferenceGeneralPanel() {
  const prefs = usePreferencesStore();
  return (
    <CardGroup title="启动逻辑" bodyClassName="flex flex-col gap-3.5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <span className="text-[13px] text-[var(--mio-text)]">启动默认打开页面</span>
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
      />
    </CardGroup>
  );
}

/** 偏好设置 · 调试分层：快捷进入诊断视图与本地界面复位 */
export function PreferenceDebugPanel() {
  const setSettingsSection = useNavStore((s) => s.setSettingsSection);
  const layout = useLayoutStore();
  return (
    <CardGroup title="调试工具入口" bodyClassName="flex flex-col gap-3">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <span className="text-[13px] text-[var(--mio-text)]">网络请求抓包流水</span>
        <button
          type="button"
          onClick={() => setSettingsSection("netcapture")}
          className={GHOST_BTN_CLS}
        >
          打开网络抓包 →
        </button>
      </div>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <span className="text-[13px] text-[var(--mio-text)]">内核运行日志与崩溃诊断</span>
        <button
          type="button"
          onClick={() => setSettingsSection("logs")}
          className={GHOST_BTN_CLS}
        >
          打开运行日志 →
        </button>
      </div>
      <div className="flex flex-wrap items-center justify-between gap-3 border-t border-[var(--mio-border)]/60 pt-3">
        <span className="text-[13px] text-[var(--mio-text)]">重置本机侧边栏与列宽布局缓存</span>
        <button
          type="button"
          onClick={() => {
            layout.resetSidebarWidth();
            layout.resetInspectorWidth();
            layout.resetChatColumnWidth();
          }}
          className={GHOST_BTN_CLS}
        >
          一键恢复默认
        </button>
      </div>
    </CardGroup>
  );
}
