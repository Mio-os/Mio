import { useEffect, useState } from "react";
import type { WorkspaceCheckpoint } from "@/api/runtimeTypes";
import {
  AppIcons,
  Badge,
  Button,
  ConfirmDialog,
  EmptyState,
  IconButton,
  ModalDialog,
  showToast,
} from "@/designsystem";
import { useClientScope } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { formatShortTime } from "./BackgroundJobCard";

interface SessionCheckpointsDialogProps {
  open: boolean;
  onClose: () => void;
  sessionId: string | null;
  checkpoints: WorkspaceCheckpoint[];
  loading: boolean;
  onRefresh: () => void;
}

/**
 * 会话级 Shadow-Git 回合代码快照列表与一键回滚弹窗：
 * - 回滚前后端会自动再拍一份 `pre_restore` 安全备份快照，彻底避免误回滚丢改代码。
 */
export function SessionCheckpointsDialog({
  open,
  onClose,
  sessionId,
  checkpoints,
  loading,
  onRefresh,
}: SessionCheckpointsDialogProps) {
  const client = useNodeStore((s) => s.client);
  const scope = useClientScope(client);
  const [restoreTarget, setRestoreTarget] = useState<WorkspaceCheckpoint | null>(null);
  const [restoring, setRestoring] = useState(false);

  useEffect(() => {
    scope.invalidateChannel("restore");
    setRestoreTarget(null);
    setRestoring(false);
  }, [client, sessionId, scope]);

  async function handleConfirmRestore() {
    if (!sessionId || !restoreTarget || restoring) return;
    const run = scope.beginChannel("restore");
    if (!run) {
      showToast("当前未连接到服务器节点，无法回滚代码快照", "error");
      return;
    }
    setRestoring(true);
    try {
      const res = await run.client.restoreSessionCheckpoint(sessionId, restoreTarget.id);
      if (!run.isCurrent()) return;
      setRestoreTarget(null);
      showToast(
        `已回滚 ${res.restoredFiles} 个文件${res.removedFiles > 0 ? `（清理 ${res.removedFiles} 个新增文件）` : ""}，已自动备份回滚前快照`,
        "success",
      );
      onRefresh();
    } catch (e) {
      if (!run.isCurrent()) return;
      showToast(e instanceof Error ? e.message : String(e), "error");
    } finally {
      if (run.isCurrent()) setRestoring(false);
    }
  }

  return (
    <>
      <ModalDialog open={open} onClose={onClose} maxWidthClass="max-w-[var(--mio-dialog-w-lg)]">
        <div className="flex h-[50px] shrink-0 items-center justify-between border-b-mio-hairline border-[var(--mio-border)]/70 px-5">
          <div className="flex items-center gap-2">
            <span className="text-mio-md font-semibold">回合代码快照</span>
            {checkpoints.length > 0 && (
              <Badge tone="neutral">{checkpoints.length}</Badge>
            )}
          </div>
          <div className="flex items-center gap-1">
            <IconButton label="刷新" size="sm" onClick={onRefresh}>
              <AppIcons.Refresh className={`h-3.5 w-3.5 ${loading ? "animate-spin" : ""}`} />
            </IconButton>
            <IconButton label="关闭" size="sm" onClick={onClose}>
              <AppIcons.Close className="h-4 w-4" />
            </IconButton>
          </div>
        </div>

        <div className="mio-scroll-hidden min-h-0 flex-1 space-y-2 overflow-y-auto p-3.5">
          {checkpoints.length === 0 ? (
            <EmptyState className="py-8" />
          ) : (
            checkpoints.map((cp) => (
              <div
                key={cp.id}
                className="flex items-center justify-between gap-3 rounded-mio-md border-mio-hairline border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/30 px-3.5 py-2.5"
              >
                <div className="min-w-0 flex-1">
                  <div className="flex flex-wrap items-center gap-1.5">
                    <Badge tone="accent" mono>
                      #{cp.step}
                    </Badge>
                    <Badge tone="neutral" mono>
                      {cp.triggerTool}
                    </Badge>
                    <span className="truncate text-mio-sm font-medium text-[var(--mio-text)]">
                      {cp.label || cp.triggerTool}
                    </span>
                  </div>
                  <div className="mt-1 flex flex-wrap items-center gap-2 font-mono text-mio-xs text-[var(--mio-text-muted)]">
                    <span>{cp.fileCount} 个文件</span>
                    <span>·</span>
                    <span>{cp.commitHash.slice(0, 7)}</span>
                    {cp.createdAt > 0 && (
                      <>
                        <span>·</span>
                        <span>{formatShortTime(cp.createdAt)}</span>
                      </>
                    )}
                  </div>
                </div>
                <Button
                  size="sm"
                  variant="secondary"
                  disabled={!sessionId || !client}
                  onClick={() => setRestoreTarget(cp)}
                >
                  回滚到此
                </Button>
              </div>
            ))
          )}
        </div>
      </ModalDialog>

      <ConfirmDialog
        open={restoreTarget !== null}
        title="回滚工作区到此代码快照？"
        description={
          restoreTarget
            ? `确定将工作区文件恢复到快照「${restoreTarget.label || restoreTarget.triggerTool}」（#${restoreTarget.step} · ${restoreTarget.commitHash.slice(0, 7)}）？系统会在回滚前自动拍一份当前状态的安全快照，误操作也可随时撤销。`
            : undefined
        }
        confirmLabel="确认回滚"
        danger
        busy={restoring}
        onClose={() => !restoring && setRestoreTarget(null)}
        onConfirm={() => void handleConfirmRestore()}
      />
    </>
  );
}
