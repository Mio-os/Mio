import { useCallback, useEffect, useMemo, useRef, useState, type CSSProperties } from "react";
import { createPortal } from "react-dom";
import { hasNodeCapability } from "@/api/capabilities";
import {
  AppIcons,
  ErrorBoundary,
  ResizeHandle,
  SettingsCreateActionProvider,
  showToast,
  Surface,
  Z_CLASS,
  type SettingsCreateActionPayload,
} from "@/designsystem";
import { AssistantsSection } from "@/features/assistant/AssistantsSection";
import { AutomationSection } from "@/features/automation/AutomationSection";
import { DataBackupSection } from "@/features/data/DataBackupSection";
import { MediaSection } from "@/features/data/MediaSection";
import { LogsSection } from "@/features/debug/LogsSection";
import { NetcaptureSection } from "@/features/debug/NetcaptureSection";
import { KnowledgeSection } from "@/features/knowledge/KnowledgeSection";
import { MemorySection } from "@/features/memory/MemorySection";
import { PromptsSection } from "@/features/prompts/PromptsSection";
import { ProviderHubSection } from "@/features/provider/ProviderHubSection";
import { GlobalConfigSection } from "@/features/settings/GlobalConfigSection";
import { NodesSection } from "@/features/settings/NodesSection";
import { PreferencesSection } from "@/features/settings/PreferencesSection";
import { SecuritySection } from "@/features/settings/SecuritySection";
import { SkillsSection } from "@/features/skill/SkillsSection";
import { ToolsHubSection } from "@/features/tools/ToolsHubSection";
import { WorkEnvSection } from "@/features/workenv/WorkEnvSection";
import { PageStageShell } from "@/shared";
import {
  findSettingsSectionLabel,
  findSettingsSectionMeta,
  getSettingsCreateLabel,
  sectionHasSubTabs,
} from "@/shell/routeRegistry";
import {
  SETTINGS_NAV_COLLAPSED_W,
  SETTINGS_NAV_MIN_W,
  useLayoutStore,
} from "@/store/layoutStore";
import { useNavStore, type SettingsSectionId } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { SettingsTreeNav } from "./SettingsTreeNav";

interface SettingsPageProps {
  onConnect: () => void;
  viewportWidth?: number;
}

/**
 * 壳层设置总装页（归属 `shell/`，对齐安卓 `:app` 总装各平级 `feature/*` 模块）：
 * - 左侧两级导航支持在「完整树形目录（边缘拖拽调宽）」与「60px 极简图标窄条」之间一键切换；
 * - 左右两栏顶边严格平齐（侧栏 44px 头部 ↔ 右侧 44px 吸顶胶囊分段栏）；
 * - 所有列表类 `+ 新建 / + 安装` 一律就近下沉至对应 `MasterDetailLayout` 列表头，局部卡片操作留在对应卡片内。
 */
export function SettingsPage({ onConnect, viewportWidth }: SettingsPageProps) {
  const section = useNavStore((s) => s.settingsSection);
  const setSection = useNavStore((s) => s.setSettingsSection);
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const settingsNavWidth = useLayoutStore((s) => s.settingsNavWidth);
  const settingsNavCollapsed = useLayoutStore((s) => s.settingsNavCollapsed);
  const setSettingsNavWidth = useLayoutStore((s) => s.setSettingsNavWidth);
  const resetSettingsNavWidth = useLayoutStore((s) => s.resetSettingsNavWidth);
  const toggleSettingsNavCollapsed = useLayoutStore((s) => s.toggleSettingsNavCollapsed);

  const detailScrollRef = useRef<HTMLDivElement>(null);
  const [createSignal, setCreateSignal] = useState(0);
  const [narrowNavOpen, setNarrowNavOpen] = useState(false);
  const [navResizing, setNavResizing] = useState(false);
  const [dynamicCreate, setDynamicCreate] = useState<{
    section: SettingsSectionId;
    label: string | null;
  } | null>(null);

  const handleProvidersCreateLabel = useCallback((label: string | null) => {
    setDynamicCreate({ section: "providers", label });
  }, []);
  const handlePromptsCreateLabel = useCallback((label: string | null) => {
    setDynamicCreate({ section: "prompts", label });
  }, []);
  const handleToolsCreateLabel = useCallback((label: string | null) => {
    setDynamicCreate({ section: "tools", label });
  }, []);

  const viewportW = viewportWidth ?? (typeof window !== "undefined" ? window.innerWidth : 1280);

  useEffect(() => {
    if (!serverInfo) return;
    const meta = findSettingsSectionMeta(section);
    if (meta?.requiredCapability && !hasNodeCapability(serverInfo, meta.requiredCapability)) {
      setSection("global_config", null);
    }
  }, [section, serverInfo, setSection]);

  useEffect(() => {
    if (detailScrollRef.current) {
      detailScrollRef.current.scrollTop = 0;
    }
    setNarrowNavOpen(false);
  }, [section]);

  useEffect(() => {
    if (!narrowNavOpen) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") setNarrowNavOpen(false);
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [narrowNavOpen]);

  const effectiveNavWidth = Math.min(
    settingsNavWidth,
    Math.max(SETTINGS_NAV_MIN_W, Math.floor(viewportW * 0.36)),
  );
  const displayedNavWidth = settingsNavCollapsed ? SETTINGS_NAV_COLLAPSED_W : effectiveNavWidth;
  const activeLabel = findSettingsSectionLabel(section);
  const hasSubTabs = sectionHasSubTabs(section);
  const createLabel =
    dynamicCreate && dynamicCreate.section === section
      ? dynamicCreate.label
      : getSettingsCreateLabel(section);

  const createAction = useMemo<SettingsCreateActionPayload | null>(() => {
    if (!createLabel) return null;
    return {
      label: createLabel,
      onClick: () => setCreateSignal((n) => n + 1),
    };
  }, [createLabel]);

  const stageStickyStyle = {
    "--mio-settings-sticky-top": hasSubTabs ? "58px" : "0px",
  } as CSSProperties;

  return (
    <div className="relative flex min-h-0 min-w-0 flex-1 overflow-hidden">
      {/* 宽窗左侧两级导航区：完整树形目录（可拖拽调宽）↔ 60px 极简图标窄条一键切换 */}
      <div
        style={{ width: `${displayedNavWidth}px` }}
        className={`relative mb-2.5 ml-2.5 mt-[calc(var(--mio-top-bar-inset,54px)+8px)] hidden shrink-0 md:block ${
          navResizing ? "" : "transition-[width] duration-200 ease-[var(--mio-ease-out)]"
        }`}
      >
        <Surface
          slot="panel"
          radius={settingsNavCollapsed ? "pill" : "xl"}
          className="flex h-full flex-col overflow-hidden"
        >
          <SettingsTreeNav
            activeSection={section}
            onSelectSection={(s) => setSection(s, null)}
            collapsed={settingsNavCollapsed}
            onToggleCollapsed={toggleSettingsNavCollapsed}
          />
        </Surface>
        {!settingsNavCollapsed && (
          <ResizeHandle
            side="right"
            label="拖拽调整设置侧边栏宽度（双击复位）"
            onResize={(dx) =>
              setSettingsNavWidth(useLayoutStore.getState().settingsNavWidth + dx)
            }
            onReset={() => {
              resetSettingsNavWidth();
              showToast("已恢复默认设置侧栏宽度", "info");
            }}
            onDraggingChange={setNavResizing}
          />
        )}
      </div>

      {narrowNavOpen &&
        typeof document !== "undefined" &&
        createPortal(
          <div
            data-testid="mobile-settings-drawer"
            className={`mio-modal-backdrop fixed inset-0 ${Z_CLASS.modal} md:hidden`}
            onClick={() => setNarrowNavOpen(false)}
          >
            <Surface
              onClick={(e) => e.stopPropagation()}
              slot="float"
              opaque
              radius="xl"
              style={{
                top: "max(12px, env(safe-area-inset-top))",
                bottom: "max(12px, env(safe-area-inset-bottom))",
              }}
              className="mio-drawer-in-left absolute left-3 flex w-[min(276px,calc(100vw-32px))] flex-col overflow-hidden"
            >
              <SettingsTreeNav
                activeSection={section}
                onSelectSection={(next) => {
                  setSection(next, null);
                  setNarrowNavOpen(false);
                }}
              />
            </Surface>
          </div>,
          document.body,
        )}

      {/* 右列独立滚动工作区：顶边与左导航栏严丝合缝平齐（+8px），吸顶分段栏与侧栏头同高呼应 */}
      <PageStageShell
        scrollRef={detailScrollRef}
        scrollMarginTopClassName="mt-[calc(var(--mio-top-bar-inset,54px)+8px)]"
        topFade={false}
        scrollClassName="pb-10 pl-4 pr-[10px] pt-0 sm:pl-6 sm:pr-[18px]"
        contentClassName="gap-4"
        resizePadClassName={undefined}
        resizeHorizontalPadPx={undefined}
      >
        {/* 仅在窄屏隐藏左侧栏时显示目录入口与当前页标识，宽屏彻底省去重复标题 */}
        <div className="flex items-center gap-2 md:hidden">
          <Surface
            as="button"
            type="button"
            slot="pill"
            radius="pill"
            onClick={() => setNarrowNavOpen((v) => !v)}
            aria-label="展开设置目录"
            className="mio-tactile inline-flex h-8 shrink-0 cursor-pointer items-center gap-1.5 whitespace-nowrap px-3 text-[12px] text-[var(--mio-text)]"
          >
            <AppIcons.SidebarToggle className="h-3.5 w-3.5" />
            <span>目录</span>
          </Surface>
          <span className="truncate text-[14px] font-semibold text-[var(--mio-text)]">
            {activeLabel}
          </span>
        </div>

        <div style={stageStickyStyle} className="flex min-w-0 flex-col gap-4">
          <SettingsCreateActionProvider value={createAction}>
            <ErrorBoundary resetKey={section} compact>
              {section === "preferences" && <PreferencesSection />}
              {section === "global_config" && <GlobalConfigSection />}
              {section === "nodes" && (
                <NodesSection onConnect={onConnect} createSignal={createSignal} />
              )}
              {section === "security" && <SecuritySection key={activeNodeId} />}
              {section === "assistants" && <AssistantsSection createSignal={createSignal} />}
              {section === "providers" && (
                <ProviderHubSection
                  createSignal={createSignal}
                  onCreateLabelChange={handleProvidersCreateLabel}
                />
              )}
              {section === "prompts" && (
                <PromptsSection
                  createSignal={createSignal}
                  onCreateLabelChange={handlePromptsCreateLabel}
                />
              )}
              {section === "tools" && (
                <ToolsHubSection
                  createSignal={createSignal}
                  onCreateLabelChange={handleToolsCreateLabel}
                />
              )}
              {section === "skills" && <SkillsSection createSignal={createSignal} />}
              {section === "knowledge" && <KnowledgeSection createSignal={createSignal} />}
              {section === "memory" && <MemorySection createSignal={createSignal} />}
              {section === "workenv" && <WorkEnvSection createSignal={createSignal} />}
              {section === "automation" && <AutomationSection createSignal={createSignal} />}
              {section === "data_backup" && <DataBackupSection />}
              {section === "media" && <MediaSection />}
              {section === "netcapture" && <NetcaptureSection />}
              {section === "logs" && <LogsSection />}
            </ErrorBoundary>
          </SettingsCreateActionProvider>
        </div>
      </PageStageShell>
    </div>
  );
}
