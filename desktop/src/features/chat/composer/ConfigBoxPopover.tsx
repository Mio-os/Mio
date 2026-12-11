import { useEffect, useState } from "react";
import type { SessionPermission, ThinkingLevelItem } from "@/api/types";
import { Popover } from "@/designsystem/components/Popover";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNavStore, type SettingsJumpTarget } from "@/store/navStore";

interface ConfigBoxPopoverProps {
  open: boolean;
  onClose: () => void;
  thinkingLevels: ThinkingLevelItem[];
  thinkingIndex: number;
  onChangeThinking: (index: number) => void;
  permissionMode: SessionPermission;
  permissionChallengeId: string | null;
  onChangePermission: (mode: SessionPermission) => void;
  onConfirmPermission: () => void;
  workspaceName: string;
}

type SubPage = null | "thinking" | "permission";

const PERMISSION_ITEMS: {
  id: SessionPermission;
  label: string;
  desc: string;
}[] = [
  { id: "PLAN", label: "只读", desc: "仅允许查询与读取" },
  { id: "GUARDED", label: "自动审批", desc: "常规自动放行、高敏确认" },
  { id: "FULL", label: "完全放行", desc: "直接执行无需审批" },
];

/**
 * 1:1 还原安卓 `PermissionModeIcon`：原版 `Ic_Chat_Permission` 盾牌 + 中心绿/白/红状态点。
 */
function PermissionModeIcon({ mode }: { mode: SessionPermission }) {
  const dotColor =
    mode === "PLAN"
      ? "bg-[var(--mio-success)]"
      : mode === "FULL"
        ? "bg-[var(--mio-danger)]"
        : "bg-[var(--mio-surface)]";
  return (
    <span className="relative inline-flex h-[18px] w-[18px] items-center justify-center">
      <span className={`h-[5px] w-[5px] rounded-full border border-current ${dotColor}`} />
      <AppIcons.Permission className="absolute inset-0 h-[18px] w-[18px]" />
    </span>
  );
}

/**
 * 右上角第一个图标：会话逻辑配置盒（1:1 还原安卓 `ConfigBoxMenu.kt` 语义与原版图标）。
 * 专注逻辑层配置：思考 / 工具 / 权限 / 记忆 / 自动化 / 绑定 / 上下文压缩。
 */
export function ConfigBoxPopover({
  open,
  onClose,
  thinkingLevels,
  thinkingIndex,
  onChangeThinking,
  permissionMode,
  permissionChallengeId,
  onChangePermission,
  onConfirmPermission,
  workspaceName,
}: ConfigBoxPopoverProps) {
  const [subPage, setSubPage] = useState<SubPage>(null);
  const openSettingsSection = useNavStore((s) => s.openSettingsSection);

  // 每次重新打开时回到主菜单，收起动画期间保持当前子页不闪跳
  useEffect(() => {
    if (open) setSubPage(null);
  }, [open]);

  function closeAll() {
    onClose();
  }

  function jumpTo(section: SettingsJumpTarget) {
    closeAll();
    openSettingsSection(section);
  }

  const thinkingLabel = thinkingLevels[thinkingIndex]?.label ?? thinkingLevels[0]?.label ?? "关闭";
  const permItem = PERMISSION_ITEMS.find((p) => p.id === permissionMode) ?? PERMISSION_ITEMS[1];

  return (
    <Popover open={open} onClose={closeAll} align="right" side="bottom" widthClass="w-[244px]">
      {subPage === null && (
        <div className="flex flex-col gap-0.5 p-1">
          <MenuRow
            icon={<AppIcons.Thinking className="h-[18px] w-[18px]" />}
            title="思考"
            value={thinkingLabel}
            onClick={() => setSubPage("thinking")}
          />
          <MenuRow
            icon={<AppIcons.Tool className="h-[18px] w-[18px]" />}
            title="工具"
            value="MCP / 本地"
            onClick={() => jumpTo("tools")}
          />
          <MenuRow
            icon={<PermissionModeIcon mode={permissionMode} />}
            title="权限"
            value={permItem.label}
            onClick={() => setSubPage("permission")}
          />
          <MenuRow
            icon={<AppIcons.Memory className="h-[18px] w-[18px]" />}
            title="记忆"
            value={workspaceName || "工作区"}
            onClick={() => jumpTo("memory")}
          />
          <MenuRow
            icon={<AppIcons.Agent className="h-[18px] w-[18px]" />}
            title="自动化"
            onClick={() => jumpTo("automation")}
          />
          <MenuRow
            icon={<AppIcons.Layers className="h-[18px] w-[18px]" />}
            title="绑定与注入"
            onClick={() => jumpTo("prompts")}
          />
          <div className="my-1 h-px bg-[var(--mio-border)]/70" />
          <MenuRow
            icon={<AppIcons.ContextCompress className="h-[18px] w-[18px]" />}
            title="上下文压缩与全局"
            onClick={() => jumpTo("global_config")}
          />
        </div>
      )}

      {subPage === "thinking" && (
        <div className="flex flex-col gap-1 p-1">
          <SubHeader title="思考档位" onBack={() => setSubPage(null)} />
          {thinkingLevels.map((item, idx) => {
            const active = idx === thinkingIndex;
            return (
              <button
                key={`${item.label}-${idx}`}
                type="button"
                onClick={() => {
                  onChangeThinking(idx);
                  closeAll();
                }}
                className={`mio-tactile flex w-full cursor-pointer items-center justify-between rounded-[11px] px-3 py-2 text-[13px] ${
                  active
                    ? "bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                    : "text-[var(--mio-text)]"
                }`}
              >
                <span>{item.label}</span>
                {active && <AppIcons.Copied className="h-4 w-4 text-[var(--mio-accent)]" />}
              </button>
            );
          })}
        </div>
      )}

      {subPage === "permission" && (
        <div className="flex flex-col gap-1 p-1">
          <SubHeader title="权限模式" onBack={() => setSubPage(null)} />
          {PERMISSION_ITEMS.map(({ id, label, desc }) => {
            const active = id === permissionMode;
            return (
              <button
                key={id}
                type="button"
                onClick={() => {
                  onChangePermission(id);
                  if (id !== "FULL") closeAll();
                }}
                className={`mio-tactile flex w-full cursor-pointer items-center justify-between gap-2 rounded-[11px] px-3 py-2 text-left ${
                  active
                    ? "bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent-soft-fg)]"
                    : "text-[var(--mio-text)]"
                }`}
              >
                <span className="flex items-center gap-2.5">
                  <PermissionModeIcon mode={id} />
                  <span>
                    <span className="block text-[13px] font-medium leading-tight">{label}</span>
                    <span className="block text-[11px] opacity-75">{desc}</span>
                  </span>
                </span>
                {active && <AppIcons.Copied className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />}
              </button>
            );
          })}
          {permissionChallengeId && (
            <div className="mt-1 flex items-center justify-between gap-2 rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-2.5 py-2 text-[11.5px] text-[var(--mio-danger)]">
              <span>切换完全放行需确认</span>
              <button
                type="button"
                onClick={() => {
                  onConfirmPermission();
                  closeAll();
                }}
                className="mio-tactile cursor-pointer rounded-[8px] bg-[var(--mio-danger)] px-2.5 py-1 text-[11.5px] font-medium text-white"
              >
                确认
              </button>
            </div>
          )}
        </div>
      )}
    </Popover>
  );
}

function SubHeader({ title, onBack }: { title: string; onBack: () => void }) {
  return (
    <button
      type="button"
      onClick={onBack}
      className="mb-0.5 flex cursor-pointer items-center gap-1.5 rounded-[10px] px-2 py-1.5 text-[12.5px] font-semibold text-[var(--mio-text-muted)]"
    >
      <AppIcons.ChevronLeft className="h-4 w-4" />
      <span>{title}</span>
    </button>
  );
}

function MenuRow({
  icon,
  title,
  value,
  onClick,
}: {
  icon: React.ReactNode;
  title: string;
  value?: string;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      className="mio-tactile flex w-full cursor-pointer items-center justify-between gap-2 rounded-[11px] px-3 py-2 text-left text-[13px] text-[var(--mio-text)]"
    >
      <span className="flex min-w-0 items-center gap-2.5">
        <span className="shrink-0 text-[var(--mio-text-muted)]">{icon}</span>
        <span className="truncate font-medium">{title}</span>
      </span>
      {value && (
        <span className="max-w-[92px] truncate text-[12px] text-[var(--mio-text-muted)]">
          {value}
        </span>
      )}
    </button>
  );
}
