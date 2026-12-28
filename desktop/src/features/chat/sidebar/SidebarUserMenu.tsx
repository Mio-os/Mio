import { AppIcons, Button, EntityIcon } from "@/designsystem";
import type { LocalUserProfile } from "./UserProfileModal";

interface SidebarUserMenuProps {
  profile: LocalUserProfile;
  avatarUrl?: string | null;
  onEditProfile: () => void;
}

/**
 * 侧边栏左下角用户资料入口（五大一级页已上提至顶部中间凹槽，此处专注个人头像、名称与资料配置）。
 */
export function SidebarUserMenu({ profile, avatarUrl, onEditProfile }: SidebarUserMenuProps) {
  return (
    <div className="p-2.5">
      <Button
        variant="ghost"
        pressFeedback="pressable"
        onClick={onEditProfile}
        aria-label="编辑用户名称与介绍"
        className="flex h-auto w-full justify-start gap-2.5 rounded-mio-md border-0 px-2.5 py-2 text-left font-normal"
      >
        <EntityIcon
          name={profile.name}
          image={avatarUrl || undefined}
          size={34}
          shape="circle"
          accent
        />
        <div className="min-w-0 flex-1">
          <div className="truncate text-mio-base font-semibold text-[var(--mio-text)]">
            {profile.name}
          </div>
          {profile.persona && (
            <div className="truncate text-mio-xs text-[var(--mio-text-muted)]">
              {profile.persona}
            </div>
          )}
        </div>
        <AppIcons.Edit className="h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)]" />
      </Button>
    </div>
  );
}
