import { useEffect, useMemo, useRef, useState } from "react";
import {
  ErrorBoundary,
  ResizeHandle,
  SettingsCreateActionProvider,
  showToast,
  type SettingsCreateActionPayload,
} from "@/designsystem";
import { AppIcons } from "@/designsystem/icons/AppIcons";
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
import { SkillsSection } from "@/features/skill/SkillsSection";
import { ToolsHubSection } from "@/features/tools/ToolsHubSection";
import { WorkEnvSection } from "@/features/workenv/WorkEnvSection";
import { PageColumnResizeHandles } from "@/shared/layout/PageColumnResizeHandles";
import { findSettingsSectionLabel, getSettingsCreateLabel } from "@/shell/routeRegistry";
import { SETTINGS_NAV_MIN_W, useLayoutStore } from "@/store/layoutStore";
import { useNavStore, type SettingsSectionId } from "@/store/navStore";
import { SettingsTreeNav } from "./SettingsTreeNav";

interface SettingsPageProps {
  onBack: () => void;
  onConnect: () => void;
}

/** 顶部自带 `SettingsSubTabs` 的聚合页，其 `+ 新建` 主操作统一嵌入分段栏右侧。 */
const SUBTAB_SECTIONS: ReadonlySet<SettingsSectionId> = new Set([
  "preferences",
  "providers",
  "prompts",
  "tools",
]);

/**
 * 壳层设置总装页（归属 `shell/`，对齐安卓 `:app` 总装各平级 `feature/*` 模块）：
 * - 宽屏全区统一移除多余的重复大标题，左右两栏顶部严丝合缝平齐（窄屏抽屉态仅在 `md:hidden` 保留目录触发条）；
 * - `+ 新建` 主操作由 `SettingsCreateActionProvider` 统一派发给 `SettingsSubTabs` 或 `MasterDetailLayout`；
 * - 左侧导航栏与右侧工作区外缘均支持自由拖拽调宽（持久化 + 双击复位）。
 */
export function SettingsPage({ onConnect }: SettingsPageProps) {
  const section = useNavStore((s) => s.settingsSection);
  const setSection = useNavStore((s) => s.setSettingsSection);
  const settingsNavWidth = useLayoutStore((s) => s.settingsNavWidth);
  const setSettingsNavWidth = useLayoutStore((s) => s.setSettingsNavWidth);
  const resetSettingsNavWidth = useLayoutStore((s) => s.resetSettingsNavWidth);

  const stageRef = useRef<HTMLDivElement>(null);
  const detailScrollRef = useRef<HTMLDivElement>(null);
  const [createSignal, setCreateSignal] = useState(0);
  const [narrowNavOpen, setNarrowNavOpen] = useState(false);
  const [navResizing, setNavResizing] = useState(false);
  const [viewportW, setViewportW] = useState(() =>
    typeof window !== "undefined" ? window.innerWidth : 1280,
  );
  const [dynamicCreateLabel, setDynamicCreateLabel] = useState<string | null | undefined>(
    undefined,
  );

  useEffect(() => {
    const onResize = () => setViewportW(window.innerWidth);
    window.addEventListener("resize", onResize);
    return () => window.removeEventListener("resize", onResize);
  }, []);

  useEffect(() => {
    if (detailScrollRef.current) {
      detailScrollRef.current.scrollTop = 0;
    }
    setNarrowNavOpen(false);
    setDynamicCreateLabel(undefined);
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
  const activeLabel = findSettingsSectionLabel(section);
  const createLabel =
    dynamicCreateLabel === undefined ? getSettingsCreateLabel(section) : dynamicCreateLabel;

  const createAction = useMemo<SettingsCreateActionPayload | null>(() => {
    if (!createLabel) return null;
    return {
      label: createLabel,
      target: SUBTAB_SECTIONS.has(section) ? "subtabs" : "masterdetail",
      onClick: () => setCreateSignal((n) => n + 1),
    };
  }, [createLabel, section]);

  return (
    <div className="relative flex min-h-0 min-w-0 flex-1 overflow-hidden">
      {/* 宽窗左侧两级导航区（支持边缘拖拽调宽 + 双击复位）；窄窗自动收为按需抽屉 */}
      <div
        style={{ width: `${effectiveNavWidth}px` }}
        className={`relative mb-2.5 ml-2.5 mt-[calc(var(--mio-top-bar-inset,54px)+8px)] hidden shrink-0 md:block ${
          navResizing ? "" : "transition-[width] duration-150 ease-out"
        }`}
      >
        <div className="mio-scroll-hidden mio-slot-panel h-full overflow-y-auto rounded-[16px] px-2.5 py-3">
          <SettingsTreeNav activeSection={section} onSelectSection={(s) => setSection(s, null)} />
        </div>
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
      </div>

      {narrowNavOpen && (
        <div
          className="mio-modal-backdrop fixed inset-0 z-30 md:hidden"
          onClick={() => setNarrowNavOpen(false)}
        >
          <div
            onClick={(e) => e.stopPropagation()}
            className="mio-scroll-hidden mio-slot-float mio-drawer-in absolute bottom-2.5 left-2.5 top-[calc(var(--mio-top-bar-inset,54px)+8px)] w-[min(252px,calc(100vw-24px))] overflow-y-auto rounded-[16px] px-2.5 py-3"
          >
            <SettingsTreeNav
              activeSection={section}
              onSelectSection={(next) => {
                setSection(next, null);
                setNarrowNavOpen(false);
              }}
            />
          </div>
        </div>
      )}

      {/* 右列独立滚动工作区：顶边与左导航栏严丝合缝平齐（+8px），全区零多余重复大标题 */}
      <div ref={stageRef} className="relative flex min-h-0 min-w-0 flex-1 flex-col overflow-hidden">
        <div
          ref={detailScrollRef}
          className="mio-scroll-reserved mio-scroll-top-fade mt-[var(--mio-top-bar-inset,54px)] min-h-0 min-w-0 flex-1 pb-10 pl-4 pr-[10px] pt-2 sm:pl-6 sm:pr-[18px]"
        >
          <div className="mx-auto flex w-full max-w-[var(--mio-page-column)] flex-col gap-4">
            {/* 仅在窄屏隐藏左侧栏时显示目录入口与当前页标识，宽屏彻底省去重复标题 */}
            <div className="flex items-center gap-2 md:hidden">
              <button
                type="button"
                onClick={() => setNarrowNavOpen((v) => !v)}
                aria-label="展开设置目录"
                className="mio-slot-pill mio-tactile inline-flex h-7 shrink-0 cursor-pointer items-center gap-1.5 whitespace-nowrap rounded-[8px] px-2.5 text-[12px] text-[var(--mio-text)]"
              >
                <AppIcons.SidebarToggle className="h-3.5 w-3.5" />
                <span>目录</span>
              </button>
              <span className="truncate text-[14px] font-semibold text-[var(--mio-text)]">
                {activeLabel}
              </span>
            </div>

            <SettingsCreateActionProvider value={createAction}>
              <ErrorBoundary resetKey={section} compact>
                {section === "preferences" && (
                  <PreferencesSection
                    createSignal={createSignal}
                    onCreateLabelChange={setDynamicCreateLabel}
                  />
                )}
                {section === "global_config" && <GlobalConfigSection />}
                {section === "nodes" && (
                  <NodesSection onConnect={onConnect} createSignal={createSignal} />
                )}
                {section === "assistants" && <AssistantsSection createSignal={createSignal} />}
                {section === "providers" && (
                  <ProviderHubSection
                    createSignal={createSignal}
                    onCreateLabelChange={setDynamicCreateLabel}
                  />
                )}
                {section === "prompts" && (
                  <PromptsSection
                    createSignal={createSignal}
                    onCreateLabelChange={setDynamicCreateLabel}
                  />
                )}
                {section === "tools" && (
                  <ToolsHubSection
                    createSignal={createSignal}
                    onCreateLabelChange={setDynamicCreateLabel}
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
        </div>

        <PageColumnResizeHandles stageRef={stageRef} scrollElementRef={detailScrollRef} />
      </div>
    </div>
  );
}
