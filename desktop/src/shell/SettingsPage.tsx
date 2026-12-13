import { useEffect, useRef, useState } from "react";
import { ErrorBoundary } from "@/designsystem/components/ErrorBoundary";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { AssistantsSection } from "@/features/assistant/AssistantsSection";
import { PromptsSection } from "@/features/prompts/PromptsSection";
import { ProviderHubSection } from "@/features/provider/ProviderHubSection";
import { ColorModeSection } from "@/features/settings/ColorModeSection";
import { GlobalConfigSection } from "@/features/settings/GlobalConfigSection";
import { NodesSection } from "@/features/settings/NodesSection";
import { PreferencesSection } from "@/features/settings/PreferencesSection";
import { AutomationSection } from "@/features/settings/sections/AutomationSection";
import { DataBackupSection } from "@/features/settings/sections/DataBackupSection";
import { LogsSection, NetcaptureSection } from "@/features/settings/sections/DebugSection";
import { KnowledgeSection } from "@/features/settings/sections/KnowledgeSection";
import { MediaSection } from "@/features/settings/sections/MediaSection";
import { MemorySection } from "@/features/settings/sections/MemorySection";
import { PluginsSection } from "@/features/settings/sections/PluginsSection";
import { SkillsSection } from "@/features/settings/sections/SkillsSection";
import { ToolsMcpSection } from "@/features/settings/sections/ToolsMcpSection";
import { WorkEnvSection } from "@/features/settings/sections/WorkEnvSection";
import {
  findSettingsSectionLabel,
  getSettingsCreateLabel,
  isWideSettingsSection,
} from "@/shell/routeRegistry";
import { useNavStore } from "@/store/navStore";
import { SettingsTreeNav } from "./SettingsTreeNav";

interface SettingsPageProps {
  onBack: () => void;
  onConnect: () => void;
}

/**
 * 壳层设置总装页（归属 `shell/`，对齐安卓 `:app` 总装各平级 `feature/*` 模块）：
 * 左侧固定两级导航树，右侧按路由分发到独立业务模块，零业务模块间横向耦合。
 */
export function SettingsPage({ onConnect }: SettingsPageProps) {
  const section = useNavStore((s) => s.settingsSection);
  const subTab = useNavStore((s) => s.settingsSubTab);
  const setSection = useNavStore((s) => s.setSettingsSection);
  const detailScrollRef = useRef<HTMLDivElement>(null);
  const [createSignal, setCreateSignal] = useState(0);
  const [narrowNavOpen, setNarrowNavOpen] = useState(false);
  const [dynamicCreateLabel, setDynamicCreateLabel] = useState<string | null | undefined>(
    undefined,
  );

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

  const activeLabel = findSettingsSectionLabel(section);
  const createLabel =
    dynamicCreateLabel === undefined ? getSettingsCreateLabel(section) : dynamicCreateLabel;
  const wideLayout = isWideSettingsSection(section);

  return (
    <div className="relative flex min-h-0 min-w-0 flex-1 overflow-hidden">
      {/* 宽窗左侧两级导航区（≥ 768px 固定 240px）；窄窗自动收为按需抽屉 */}
      <div className="mio-scroll-hidden mio-slot-panel mb-2.5 ml-2.5 mt-[calc(var(--mio-top-bar-inset,54px)+8px)] hidden w-[240px] shrink-0 overflow-y-auto rounded-[18px] px-3.5 py-4 md:block">
        <SettingsTreeNav activeSection={section} onSelectSection={(s) => setSection(s, null)} />
      </div>

      {narrowNavOpen && (
        <div
          className="mio-modal-backdrop fixed inset-0 z-30 md:hidden"
          onClick={() => setNarrowNavOpen(false)}
        >
          <div
            onClick={(e) => e.stopPropagation()}
            className="mio-scroll-hidden mio-slot-float mio-drawer-in absolute bottom-2.5 left-2.5 top-[calc(var(--mio-top-bar-inset,54px)+8px)] w-[min(264px,calc(100vw-24px))] overflow-y-auto rounded-[18px] px-3.5 py-4"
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

      {/* 右列独立滚动工作区：起于顶栏下方，主从双栏页自动扩展至 1060px */}
      <div
        ref={detailScrollRef}
        className="mio-scroll-reserved mio-scroll-top-fade mt-[var(--mio-top-bar-inset,54px)] min-w-0 flex-1 pb-8 pl-4 pr-[10px] pt-4 sm:pl-6 sm:pr-[18px]"
      >
        <div
          className={`mx-auto flex w-full flex-col gap-4 ${
            wideLayout ? "max-w-[1060px]" : "max-w-[var(--mio-page-column)]"
          }`}
        >
          <div className="flex flex-wrap items-center justify-between gap-2.5">
            <div className="flex min-w-0 items-center gap-2">
              <button
                type="button"
                onClick={() => setNarrowNavOpen((v) => !v)}
                aria-label="展开设置目录"
                className="mio-slot-pill mio-tactile inline-flex h-7 shrink-0 cursor-pointer items-center gap-1.5 whitespace-nowrap rounded-full px-2.5 text-[12px] text-[var(--mio-text)] md:hidden"
              >
                <AppIcons.SidebarToggle className="h-3.5 w-3.5" />
                <span>目录</span>
              </button>
              <h2 className="mio-ink-heading m-0 truncate text-[16px] font-semibold tracking-tight">
                {activeLabel}
              </h2>
            </div>
            {createLabel && (
              <button
                type="button"
                onClick={() => setCreateSignal((n) => n + 1)}
                style={{
                  boxShadow:
                    "0 6px 18px -8px color-mix(in srgb, var(--mio-accent) 60%, transparent)",
                }}
                className="mio-tactile inline-flex h-8 shrink-0 cursor-pointer items-center gap-1.5 whitespace-nowrap rounded-full bg-[var(--mio-accent)] px-3.5 text-[12.5px] font-medium text-[var(--mio-accent-fg)]"
              >
                <AppIcons.Add className="h-4 w-4" />
                <span>{createLabel}</span>
              </button>
            )}
          </div>

          <ErrorBoundary resetKey={section} compact>
            {section === "color_mode" && <ColorModeSection />}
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
            {section === "tools" &&
              (subTab === "plugins" ? (
                <PluginsSection createSignal={createSignal} />
              ) : (
                <ToolsMcpSection
                  mode={subTab === "mcp" ? "mcp" : subTab === "search" ? "search" : "catalog"}
                  createSignal={createSignal}
                />
              ))}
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
        </div>
      </div>
    </div>
  );
}
