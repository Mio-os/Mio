import { useState } from "react";
import { EntityIcon } from "@/designsystem/components/EntityIcon";
import { Popover } from "@/designsystem/components/Popover";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import type { AppPage } from "@/store/navStore";
import type { LocalUserProfile } from "./UserProfileModal";

type TargetPage = Exclude<AppPage, "chat">;

interface NavRowSpec {
  id: TargetPage;
  label: string;
  Icon: typeof AppIcons.Home;
}

const NAV_ROWS: readonly NavRowSpec[] = [
  { id: "home", label: "主页", Icon: AppIcons.Home },
  { id: "pets", label: "桌宠", Icon: AppIcons.Pets },
  { id: "creation", label: "创作库", Icon: AppIcons.Creation },
  { id: "settings", label: "设置", Icon: AppIcons.Settings },
];

interface SidebarUserMenuProps {
  profile: LocalUserProfile;
  onSelectPage: (page: TargetPage) => void;
  onEditProfile: () => void;
}

/**
 * 侧边栏左下角用户触发栏 + 向上弹出的功能菜单（对标参考图极简布局）：
 * - 底栏：圆形用户头像 + 名称 + 右侧上下双箭头；
 * - 点击后正上方弹出：用户信息头（点击编辑资料）+ 主页 / 桌宠 / 创作库 / 设置。
 */
export function SidebarUserMenu({
  profile,
  onSelectPage,
  onEditProfile,
}: SidebarUserMenuProps) {
  const [open, setOpen] = useState(false);

  return (
    <div className="p-2.5">
      <div className="relative">
        <button
          type="button"
          onClick={() => setOpen((v) => !v)}
          aria-expanded={open}
          aria-label="打开账户与功能菜单"
          className="mio-tactile flex w-full cursor-pointer items-center gap-2.5 rounded-[13px] px-2.5 py-2 text-left"
        >
          <EntityIcon name={profile.name} size={34} shape="circle" accent />
          <span className="min-w-0 flex-1 truncate text-[13.5px] font-semibold text-[var(--mio-text)]">
            {profile.name}
          </span>
          <AppIcons.ChevronsUpDown className="h-4 w-4 shrink-0 text-[var(--mio-text-muted)]" />
        </button>

        <Popover
          open={open}
          onClose={() => setOpen(false)}
          align="left"
          side="top"
          widthClass="w-[244px]"
        >
          <div className="flex flex-col gap-0.5 p-1">
            {/* 顶部用户信息头：点击打开用户资料配置弹窗 */}
            <button
              type="button"
              onClick={() => {
                setOpen(false);
                onEditProfile();
              }}
              className="mio-tactile flex w-full cursor-pointer items-center gap-3 rounded-[12px] px-2.5 py-2 text-left"
            >
              <EntityIcon name={profile.name} size={38} shape="circle" accent />
              <div className="min-w-0 flex-1">
                <div className="truncate text-[13.5px] font-semibold text-[var(--mio-text)]">
                  {profile.name}
                </div>
                <div className="truncate text-[11.5px] text-[var(--mio-text-muted)]">
                  {profile.persona || "点击编辑名称与介绍"}
                </div>
              </div>
              <AppIcons.Edit className="h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)]" />
            </button>

            <div className="my-1 h-px bg-[var(--mio-border)]/70" />

            {/* 四大功能页面跳转 */}
            {NAV_ROWS.map(({ id, label, Icon }) => (
              <button
                key={id}
                type="button"
                onClick={() => {
                  setOpen(false);
                  onSelectPage(id);
                }}
                className="mio-tactile flex w-full cursor-pointer items-center gap-2.5 rounded-[11px] px-3 py-2 text-left text-[13px] font-medium text-[var(--mio-text)]"
              >
                <Icon className="h-[18px] w-[18px] shrink-0 text-[var(--mio-text-muted)]" />
                <span className="truncate">{label}</span>
              </button>
            ))}
          </div>
        </Popover>
      </div>
    </div>
  );
}
