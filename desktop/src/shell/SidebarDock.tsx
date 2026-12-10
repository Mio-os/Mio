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
 * 左侧边栏底部四格触感玻璃 Dock（1:1 映射安卓 4 个 HomeTab：主页 / 桌宠 / 创作库 / 设置）。
 * 再次点击已激活项或点击任意会话即切回主聊天页。
 */
export function SidebarDock({ activePage, onSelectPage }: SidebarDockProps) {
  return (
    <nav
      aria-label="主导航"
      style={{ boxShadow: "var(--mio-shadow-inset)" }}
      className="grid grid-cols-4 gap-1 rounded-[14px] bg-[var(--mio-surface-container)]/90 p-1"
    >
      {DOCK_ITEMS.map(({ id, label, Icon }) => {
        const active = activePage === id;
        return (
          <button
            key={id}
            type="button"
            title={active ? `返回聊天（当前：${label}）` : label}
            onClick={() => onSelectPage(id)}
            style={
              active
                ? {
                    boxShadow: "var(--mio-highlight-top), 0 3px 10px -3px rgba(0,0,0,0.14)",
                  }
                : undefined
            }
            className={`mio-tactile flex cursor-pointer flex-col items-center justify-center gap-0.5 rounded-[10px] py-1.5 transition-colors ${
              active
                ? "bg-[var(--mio-surface)] text-[var(--mio-accent)]"
                : "text-[var(--mio-text-muted)] hover:bg-[var(--mio-surface-hover)]/65 hover:text-[var(--mio-text)]"
            }`}
          >
            <Icon className="h-[15px] w-[15px]" />
            <span className="text-[10.5px] font-medium leading-tight">{label}</span>
          </button>
        );
      })}
    </nav>
  );
}
