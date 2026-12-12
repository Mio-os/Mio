import { EntityIcon } from "@/designsystem/components/EntityIcon";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import type { AppPage } from "@/store/navStore";
import type { LocalUserProfile } from "./UserProfileModal";

interface SidebarUserMenuProps {
  profile: LocalUserProfile;
  avatarUrl?: string | null;
  onSelectPage: (page: Exclude<AppPage, "chat">) => void;
  onEditProfile: () => void;
}

/**
 * 侧边栏左下角用户资料入口（五大一级页已上提至顶部中间凹槽，此处专注个人头像、名称与资料配置）。
 */
export function SidebarUserMenu({ profile, avatarUrl, onEditProfile }: SidebarUserMenuProps) {
  return (
    <div className="p-2.5">
      <button
        type="button"
        onClick={onEditProfile}
        aria-label="编辑用户名称与介绍"
        className="mio-pressable flex w-full cursor-pointer items-center gap-2.5 rounded-[13px] px-2.5 py-2 text-left"
      >
        <EntityIcon
          name={profile.name}
          image={avatarUrl || undefined}
          size={34}
          shape="circle"
          accent
        />
        <div className="min-w-0 flex-1">
          <div className="truncate text-[13.5px] font-semibold text-[var(--mio-text)]">
            {profile.name}
          </div>
          {profile.persona && (
            <div className="truncate text-[11px] text-[var(--mio-text-muted)]">
              {profile.persona}
            </div>
          )}
        </div>
        <AppIcons.Edit className="h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)]" />
      </button>
    </div>
  );
}
