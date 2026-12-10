import { AppIcons } from "@/designsystem/icons/AppIcons";
import type { AppPage } from "@/store/navStore";

type DockPage = Exclude<AppPage, "chat">;

interface DockItem {
  id: DockPage;
  label: string;
  Icon: typeof AppIcons.Home;
}

const DOCK_ITEMS: readonly DockItem[] = [
  { id: "home", label: "主页", Icon: AppIcons.Home },
  { id: "pets", label: "桌宠", Icon: AppIcons.Pets },
  { id: "creation", label: "创作库", Icon: AppIcons.Creation },
  { id: "settings", label: "设置", Icon: AppIcons.Settings },
];

interface SidebarDockProps {
  activePage: AppPage;
  onSelectPage: (page: DockPage) => void;
}

/**
 * 侧边栏下中区通透横排四入口（主页 / 桌宠 / 创作库 / 设置），无灰底框、无悬停闪灰。
 */
export function SidebarDock({ activePage, onSelectPage }: SidebarDockProps) {
  return (
    <nav aria-label="主导航" className="grid grid-cols-4 gap-1 px-2 py-1">
      {DOCK_ITEMS.map(({ id, label, Icon }) => {
        const active = activePage === id;
        return (
          <button
            key={id}
            type="button"
            title={label}
            onClick={() => onSelectPage(id)}
            className={`mio-tactile flex cursor-pointer flex-col items-center justify-center gap-1 rounded-[10px] py-2 ${
              active
                ? "bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent-soft-fg)]"
                : "text-[var(--mio-text-muted)]"
            }`}
          >
            <Icon className="h-5 w-5" />
            <span className="text-[11px] font-medium leading-none">{label}</span>
          </button>
        );
      })}
    </nav>
  );
}
