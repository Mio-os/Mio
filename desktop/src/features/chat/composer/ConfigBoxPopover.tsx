import { useEffect, useState } from "react";
import type { SessionPermission } from "@/api/types";
import { AppIcons, MenuDivider, MenuSubHeader, OptionRow, Popover } from "@/designsystem";
import type { SessionConfigTab } from "./sessionConfig/SessionConfigModal";

interface ConfigBoxPopoverProps {
  open: boolean;
  onClose: () => void;
  hasActiveSession: boolean;
  thinkingLabel: string;
  enabledLocalToolCount: number;
  permissionMode: SessionPermission;
  permissionChallengeId: string | null;
  onChangePermission: (mode: SessionPermission) => void;
  onConfirmPermission: () => void;
  onCancelPermission?: () => void;
  workspaceName: string;
  bindingSummary?: string;
  compressing?: boolean;
  onOpenSessionTab: (tab: SessionConfigTab) => void;
  onCompressNow: () => void;
}

type SubPage = null | "permission";

const PERMISSION_ITEMS: {
  id: SessionPermission;
  label: string;
  desc: string;
}[] = [
  { id: "PLAN", label: "只读", desc: "仅允许查询与读取" },
  { id: "GUARDED", label: "自动审批", desc: "常规自动放行、高敏确认" },
  { id: "FULL", label: "完全放行", desc: "常规与变更自动放行（强询问与高危除外）" },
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
    <span className="relative inline-flex h-mio-icon-md w-mio-icon-md items-center justify-center">
      <span className={`h-[5px] w-[5px] rounded-full border border-current ${dotColor}`} />
      <AppIcons.Permission className="absolute inset-0 h-mio-icon-md w-mio-icon-md" />
    </span>
  );
}

/**
 * 右上角第一个图标：当前会话与工作区配置盒（1:1 还原安卓 `ConfigBoxMenu.kt` + `ConfigBoxCompressRow.kt`）。
 * 全部菜单与单选项统一走 `OptionRow` / `MenuDivider` / `MenuSubHeader`，绝不手写外层选中高亮底色框。
 */
export function ConfigBoxPopover({
  open,
  onClose,
  hasActiveSession,
  thinkingLabel,
  enabledLocalToolCount,
  permissionMode,
  permissionChallengeId,
  onChangePermission,
  onConfirmPermission,
  onCancelPermission,
  workspaceName,
  bindingSummary,
  compressing = false,
  onOpenSessionTab,
  onCompressNow,
}: ConfigBoxPopoverProps) {
  const [subPage, setSubPage] = useState<SubPage>(null);

  useEffect(() => {
    if (open) setSubPage(null);
  }, [open]);

  function openTab(tab: SessionConfigTab) {
    onClose();
    onOpenSessionTab(tab);
  }

  const permItem = PERMISSION_ITEMS.find((p) => p.id === permissionMode) ?? PERMISSION_ITEMS[1];
  const toolValue = enabledLocalToolCount > 0 ? `${enabledLocalToolCount} 组工具` : "未启用工具";

  const valueText = (text?: string) =>
    text ? (
      <span className="max-w-[96px] truncate text-mio-sm text-[var(--mio-text-muted)]">{text}</span>
    ) : undefined;

  return (
    <Popover open={open} onClose={onClose} align="right" side="bottom" widthClass="w-[var(--mio-popover-w-sm)]">
      {subPage === null && (
        <div className="flex flex-col gap-0.5 p-1">
          <OptionRow
            leading={<AppIcons.Thinking className="h-mio-icon-md w-mio-icon-md" />}
            title="思考"
            trailing={valueText(thinkingLabel)}
            onClick={() => openTab("thinking")}
          />
          <OptionRow
            leading={<AppIcons.Tool className="h-mio-icon-md w-mio-icon-md" />}
            title="工具"
            trailing={valueText(toolValue)}
            onClick={() => openTab("tools")}
          />
          <OptionRow
            leading={<PermissionModeIcon mode={permissionMode} />}
            title="权限"
            trailing={valueText(permItem.label)}
            onClick={() => setSubPage("permission")}
          />
          <OptionRow
            leading={<AppIcons.Memory className="h-mio-icon-md w-mio-icon-md" />}
            title="记忆"
            trailing={valueText(workspaceName || "工作区")}
            onClick={() => openTab("memory")}
          />
          {hasActiveSession && (
            <OptionRow
              leading={<AppIcons.Agent className="h-mio-icon-md w-mio-icon-md" />}
              title="自动化"
              onClick={() => openTab("automation")}
            />
          )}
          <OptionRow
            leading={<AppIcons.Layers className="h-mio-icon-md w-mio-icon-md" />}
            title="绑定"
            trailing={valueText(bindingSummary || "默认预设")}
            onClick={() => openTab("binding")}
          />
          <MenuDivider />
          {/* 1:1 对齐安卓 ConfigBoxCompressRow：左侧进入本会话压缩参数，右侧恒展示「立即压缩」 */}
          <div className="flex items-center justify-between gap-1 pr-1">
            <OptionRow
              className="min-w-0 flex-1"
              leading={<AppIcons.ContextCompress className="h-mio-icon-md w-mio-icon-md" />}
              title="上下文压缩"
              onClick={() => openTab("compress")}
            />
            <button
              type="button"
              disabled={compressing}
              onClick={() => {
                onClose();
                onCompressNow();
              }}
              className="mio-tactile shrink-0 cursor-pointer rounded-mio-sm px-2.5 py-1 text-mio-sm font-medium text-[var(--mio-accent)] disabled:opacity-45"
            >
              {compressing ? "压缩中…" : "立即压缩"}
            </button>
          </div>
        </div>
      )}

      {subPage === "permission" && (
        <div className="flex flex-col gap-0.5 p-1">
          <MenuSubHeader title="权限模式" onBack={() => setSubPage(null)} />
          {PERMISSION_ITEMS.map(({ id, label, desc }) => {
            const active = id === permissionMode;
            return (
              <OptionRow
                key={id}
                dataValue={id}
                selected={active}
                leading={<PermissionModeIcon mode={id} />}
                title={label}
                subtitle={desc}
                onClick={() => {
                  onChangePermission(id);
                  if (id !== "FULL") onClose();
                }}
              />
            );
          })}
          {permissionChallengeId && (
            <div className="mt-1 flex items-center justify-between gap-2 rounded-mio-sm border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-2.5 py-2 text-mio-xs text-[var(--mio-danger)]">
              <span>切换完全放行需确认</span>
              <div className="flex shrink-0 items-center gap-1">
                {onCancelPermission && (
                  <button
                    type="button"
                    onClick={() => onCancelPermission()}
                    className="mio-tactile cursor-pointer rounded-mio-sm border border-[var(--mio-danger)]/40 px-2 py-1 text-mio-xs font-medium text-[var(--mio-danger)]"
                  >
                    取消
                  </button>
                )}
                <button
                  type="button"
                  onClick={() => {
                    onConfirmPermission();
                    onClose();
                  }}
                  className="mio-tactile cursor-pointer rounded-mio-sm bg-[var(--mio-danger)] px-2.5 py-1 text-mio-xs font-medium text-[var(--mio-danger-fg)]"
                >
                  确认
                </button>
              </div>
            </div>
          )}
        </div>
      )}
    </Popover>
  );
}
