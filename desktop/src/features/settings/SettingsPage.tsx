import { EntityCard } from "@/designsystem/components/EntityCard";
import { PageHeader } from "@/designsystem/components/PageHeader";
import { AppIcons, type AppIconName } from "@/designsystem/icons/AppIcons";
import { useNavStore, type SettingsSectionId } from "@/store/navStore";
import { AppearanceSection } from "./sections/AppearanceSection";
import {
  CapabilitiesSection,
  DataDebugSection,
  ServicesSection,
} from "./sections/CatalogSections";
import { NodesSection } from "./sections/NodesSection";

interface SettingsNavItem {
  id: SettingsSectionId;
  label: string;
  icon: AppIconName;
}

const SETTINGS_NAV: readonly SettingsNavItem[] = [
  { id: "appearance", label: "外观与主题", icon: "Theme" },
  { id: "nodes", label: "节点与连接", icon: "Server" },
  { id: "services", label: "服务与挂载", icon: "Model" },
  { id: "capabilities", label: "能力与环境", icon: "Plugin" },
  { id: "data_debug", label: "数据与调试", icon: "Database" },
];

interface SettingsPageProps {
  sidebarOpen: boolean;
  onToggleSidebar: () => void;
  onConnect: () => void;
  onEnablePreview: () => void;
}

/**
 * 一级页：设置（桌面双栏布局，1:1 对齐安卓 `SettingsScreen` 用户头 + 5 大分组）。
 */
export function SettingsPage({
  sidebarOpen,
  onToggleSidebar,
  onConnect,
  onEnablePreview,
}: SettingsPageProps) {
  const section = useNavStore((s) => s.settingsSection);
  const setSection = useNavStore((s) => s.setSettingsSection);

  return (
    <div className="flex min-w-0 flex-1 flex-col overflow-hidden">
      <PageHeader
        title="设置"
        sidebarOpen={sidebarOpen}
        onToggleSidebar={onToggleSidebar}
      />

      <div className="min-h-0 flex-1 overflow-y-auto px-6 py-6">
        <div className="mx-auto grid w-full max-w-[960px] grid-cols-1 gap-5 md:grid-cols-[216px_1fr]">
          {/* 左列：用户卡片 + 5 个设置分类 */}
          <div className="flex flex-col gap-3">
            <EntityCard padding="sm" className="flex items-center gap-3">
              <span
                style={{
                  boxShadow:
                    "inset 0 1px 0 rgba(255,255,255,0.32), 0 3px 10px -2px color-mix(in srgb, var(--mio-accent) 42%, transparent)",
                }}
                className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]"
              >
                <AppIcons.User className="h-4 w-4" />
              </span>
              <div className="min-w-0">
                <div className="truncate text-[13.5px] font-semibold text-[var(--mio-text)]">
                  Mio Desktop
                </div>
                <div className="truncate text-[11.5px] text-[var(--mio-text-muted)]">本地工作台</div>
              </div>
            </EntityCard>

            <nav aria-label="设置分类" className="flex flex-col gap-1">
              {SETTINGS_NAV.map((item) => {
                const Icon = AppIcons[item.icon];
                const active = section === item.id;
                return (
                  <button
                    key={item.id}
                    type="button"
                    onClick={() => setSection(item.id)}
                    style={
                      active
                        ? { boxShadow: "var(--mio-highlight-top)" }
                        : undefined
                    }
                    className={`mio-tactile flex cursor-pointer items-center gap-2.5 rounded-[12px] px-3 py-2 text-left text-[13px] transition-colors ${
                      active
                        ? "bg-[var(--mio-accent-soft)]/75 font-medium text-[var(--mio-accent-soft-fg)]"
                        : "text-[var(--mio-text-muted)] hover:bg-[var(--mio-surface-hover)]/80 hover:text-[var(--mio-text)]"
                    }`}
                  >
                    <Icon className="h-4 w-4 shrink-0" />
                    <span className="truncate">{item.label}</span>
                  </button>
                );
              })}
            </nav>
          </div>

          {/* 右列：当前设置分类详情 */}
          <div className="min-w-0">
            {section === "appearance" && <AppearanceSection />}
            {section === "nodes" && (
              <NodesSection onConnect={onConnect} onEnablePreview={onEnablePreview} />
            )}
            {section === "services" && <ServicesSection />}
            {section === "capabilities" && <CapabilitiesSection />}
            {section === "data_debug" && <DataDebugSection />}
          </div>
        </div>
      </div>
    </div>
  );
}
