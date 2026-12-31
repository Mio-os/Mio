import { useEffect, useState } from "react";
import type { DataBackupEstimate, OrphanScanReport, StorageStats } from "@/api/configTypes";
import type { DataBackupInspection } from "@/api/runtimeTypes";
import {
  CardGroup,
  ConfirmDialog,
  EmptyState,
  ButtonLabel,
  StatusBanner,
  Button,
} from "@/designsystem";
import { DisconnectedCard, formatBytes, useClientScope } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";

const ORPHAN_CATEGORY_LABELS: Readonly<Record<string, string>> = {
  PLUGIN_RESIDUES: "插件暂存残留",
  UPLOAD_ATTACHMENTS: "游离上传附件",
  TEMP_DOWNLOADS: "临时下载缓存",
  SESSION_LOGS: "过期会话日志",
};

const BACKUP_SECTION_LABELS: Readonly<Record<string, string>> = {
  databases: "数据库",
  skills: "技能资产",
  plugins: "已装插件",
  media: "媒体作品",
  workspaces: "工作区",
  containers: "Linux 容器",
  attachments: "会话附件",
  config: "节点配置",
};

/**
 * 应用数据 · 数据与备份（独立模块 `features/data`，零编辑弹窗；导入预检清单原位展开确认）。
 */
export function DataBackupSection() {
  const client = useNodeStore((s) => s.client);
  const [storage, setStorage] = useState<StorageStats | null>(null);
  const [estimate, setEstimate] = useState<DataBackupEstimate | null>(null);
  const [orphans, setOrphans] = useState<OrphanScanReport | null>(null);
  const [pendingImport, setPendingImport] = useState<{
    file: File;
    inspection: DataBackupInspection;
  } | null>(null);
  const [busy, setBusy] = useState(false);
  const [confirmCleanKind, setConfirmCleanKind] = useState<null | "orphans" | "attachments">(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const scope = useClientScope(client);

  async function reload(activeRun = scope.begin()) {
    if (!activeRun) return;
    const [st, est] = await Promise.all([
      activeRun.client.getStorageStats(),
      activeRun.client.estimateBackup(),
    ]);
    activeRun.apply(() => {
      setStorage(st);
      setEstimate(est);
    });
  }

  useEffect(() => {
    scope.invalidateChannel("op");
    setStorage(null);
    setEstimate(null);
    setOrphans(null);
    setPendingImport(null);
    setConfirmCleanKind(null);
    setBusy(false);
    setError(null);
    setNotice(null);
    const run = scope.beginChannel("init");
    if (!run) return;
    Promise.all([run.client.getStorageStats(), run.client.estimateBackup()])
      .then(([st, est]) => {
        run.apply(() => {
          setStorage(st);
          setEstimate(est);
        });
      })
      .catch((e) => {
        run.apply(() => setError(e instanceof Error ? e.message : String(e)));
      });
    return () => {
      scope.invalidateChannel("init");
    };
  }, [client, scope]);

  if (!client) return <DisconnectedCard />;

  async function runExclusiveOp(
    action: (run: NonNullable<ReturnType<typeof scope.beginChannel>>) => Promise<void>,
    formatError?: (e: unknown) => string,
  ) {
    if (busy) return;
    const run = scope.beginChannel("op");
    if (!run) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await action(run);
    } catch (e) {
      run.apply(() =>
        setError(formatError ? formatError(e) : e instanceof Error ? e.message : String(e)),
      );
    } finally {
      run.apply(() => setBusy(false));
    }
  }

  async function handleExport() {
    setNotice(null);
    await runExclusiveOp(async (run) => {
      const blob = await run.client.exportBackupZip();
      run.apply(() => {
        const url = URL.createObjectURL(blob);
        const a = document.createElement("a");
        a.href = url;
        a.download = `mio-backup-${new Date().toISOString().slice(0, 10)}.zip`;
        a.click();
        window.setTimeout(() => URL.revokeObjectURL(url), 10_000);
        setNotice(`已导出备份包（${formatBytes(blob.size)}）`);
      });
    });
  }

  async function handleInspectImport(file: File) {
    setNotice(null);
    await runExclusiveOp(
      async (run) => {
        const inspection = await run.client.inspectBackupZip(file);
        run.apply(() => setPendingImport({ file, inspection }));
      },
      (e) => `备份包校验失败：${e instanceof Error ? e.message : String(e)}`,
    );
  }

  async function handleConfirmImport() {
    if (!pendingImport) return;
    const file = pendingImport.file;
    setNotice(null);
    await runExclusiveOp(async (run) => {
      const res = await run.client.importBackupZip(file);
      run.apply(() => {
        setPendingImport(null);
        if (res.type === "failed") {
          setError(res.message || "导入失败");
        } else {
          setNotice(
            (res.type === "needs_restart" ? res.message : null) ||
              "导入完成，请重启服务端使数据生效",
          );
        }
      });
    });
  }

  async function handleCancelImport() {
    setPendingImport(null);
    const run = scope.begin();
    if (!run) return;
    try {
      await run.client.cancelBackup();
    } catch (e) {
      run.apply(() =>
        setError(`取消导入会话失败：${e instanceof Error ? e.message : String(e)}`),
      );
    }
  }

  async function handleScanOrphans() {
    await runExclusiveOp(async (run) => {
      const report = await run.client.scanStorageOrphans();
      run.apply(() => setOrphans(report));
    });
  }

  async function handleCleanOrphans() {
    await runExclusiveOp(async (run) => {
      const res = await run.client.cleanStorageOrphans();
      if (!run.apply(() => setNotice(`已清理 ${res.deletedItems} 项，释放 ${formatBytes(res.freedBytes)}`))) {
        return;
      }
      const nextOrphans = await run.client.scanStorageOrphans();
      if (!run.apply(() => setOrphans(nextOrphans))) return;
      await reload(run);
    });
  }

  async function handleSweepAttachments() {
    await runExclusiveOp(async (run) => {
      const res = await run.client.sweepAttachmentOrphans();
      if (!run.apply(() => setNotice(`游离附件扫描完成：清理 ${res.deleted} 个过期未引用附件`))) {
        return;
      }
      await reload(run);
    }, (e) => `清理游离附件失败：${e instanceof Error ? e.message : String(e)}`);
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner
        error={error}
        notice={notice}
        onDismiss={() => {
          setError(null);
          setNotice(null);
        }}
      />

      <CardGroup title="数据占用详情" bodyClassName="flex flex-col gap-3">
        {storage ? (
          <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-3">
            <div className="rounded-mio-md bg-[var(--mio-surface-container)]/55 p-3">
              <div className="text-mio-xs text-[var(--mio-text-muted)]">会话文本</div>
              <div className="mt-1 text-mio-lg font-semibold text-[var(--mio-text)]">
                {formatBytes(storage.textBytes)}
              </div>
              <div className="text-mio-xs text-[var(--mio-text-muted)]">
                {storage.textCharCount.toLocaleString()} 字符
              </div>
            </div>
            <div className="rounded-mio-md bg-[var(--mio-surface-container)]/55 p-3">
              <div className="text-mio-xs text-[var(--mio-text-muted)]">图片媒体</div>
              <div className="mt-1 text-mio-lg font-semibold text-[var(--mio-text)]">
                {formatBytes(storage.imageBytes)}
              </div>
              <div className="text-mio-xs text-[var(--mio-text-muted)]">{storage.imageCount} 张</div>
            </div>
            <div className="rounded-mio-md bg-[var(--mio-surface-container)]/55 p-3">
              <div className="text-mio-xs text-[var(--mio-text-muted)]">附件文档</div>
              <div className="mt-1 text-mio-lg font-semibold text-[var(--mio-text)]">
                {formatBytes(storage.documentBytes)}
              </div>
              <div className="text-mio-xs text-[var(--mio-text-muted)]">
                {storage.documentCount} 个
              </div>
            </div>
          </div>
        ) : (
          <EmptyState className="py-4" />
        )}
      </CardGroup>

      <CardGroup
        title="全量备份（ZIP）"
        titleAction={
          estimate ? (
            <span className="text-mio-xs text-[var(--mio-text-muted)]">
              预计体积：{formatBytes(estimate.totalBytes)}
            </span>
          ) : undefined
        }
        bodyClassName="flex flex-col gap-3.5"
      >
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="text-mio-sm text-[var(--mio-text-muted)]">
            打包或恢复当前节点的数据库与全部会话资产
          </div>
          <div className="flex items-center gap-2">
            <Button
              disabled={busy}
              onClick={() => void handleExport()}
              variant="primary"
            >
              导出 ZIP
            </Button>
            <ButtonLabel
              variant="secondary"
              className={`focus-within:ring-2 focus-within:ring-[var(--mio-accent)]/50 ${
                busy ? "pointer-events-none opacity-45" : ""
              }`}
            >
              <span>导入覆盖</span>
              <input
                type="file"
                disabled={busy}
                accept=".zip,application/zip"
                className="sr-only"
                onChange={(e) => {
                  const f = e.target.files?.[0];
                  if (f) void handleInspectImport(f);
                  e.target.value = "";
                }}
              />
            </ButtonLabel>
          </div>
        </div>

        {pendingImport && (
          <div className="flex flex-col gap-3 rounded-mio-lg border-mio-hairline border-[var(--mio-border)]/80 bg-[var(--mio-surface-container)]/35 p-4 text-mio-sm">
            <div className="flex items-center justify-between gap-2">
              <span className="text-mio-base font-semibold text-[var(--mio-text)]">
                待导入备份包预检清单
              </span>
              <span className="font-mono text-mio-xs text-[var(--mio-text-muted)]">
                v{pendingImport.inspection.formatVersion}
              </span>
            </div>
            <div className="rounded-mio-sm border-mio-hairline border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-mio-sm text-[var(--mio-danger)]">
              确认导入将覆盖当前节点的数据库与会话资产，操作不可撤销。
            </div>
            <div className="space-y-1 text-[var(--mio-text-muted)]">
              <div>
                文件名：{pendingImport.file.name}（{formatBytes(pendingImport.file.size)}）
              </div>
              <div>来源设备：{pendingImport.inspection.manifest.device || "未知"}</div>
              {pendingImport.inspection.manifest.exportedAt > 0 && (
                <div>
                  导出时间：{new Date(pendingImport.inspection.manifest.exportedAt).toLocaleString()}
                </div>
              )}
            </div>
            <div className="divide-y-mio-hairline divide-[var(--mio-border)]/60 rounded-mio-md border-mio-hairline border-[var(--mio-border)]/70 px-3">
              {pendingImport.inspection.manifest.databases.map((db) => (
                <div key={db.name} className="flex justify-between py-1.5 font-mono text-mio-xs">
                  <span>{db.name}</span>
                  <span className="text-[var(--mio-text-muted)]">{formatBytes(db.bytes)}</span>
                </div>
              ))}
              {pendingImport.inspection.manifest.sections.map((sec) => (
                <div key={sec.name} className="flex justify-between py-1.5 text-mio-xs">
                  <span>{BACKUP_SECTION_LABELS[sec.name] ?? sec.name}</span>
                  <span className="text-[var(--mio-text-muted)]">
                    {sec.fileCount} 项 · {formatBytes(sec.bytes)}
                  </span>
                </div>
              ))}
            </div>
            <div className="flex justify-end gap-2 pt-1">
              <Button
                disabled={busy}
                onClick={() => void handleCancelImport()}
                variant="secondary"
              >
                取消
              </Button>
              <Button
                disabled={busy}
                onClick={() => void handleConfirmImport()}
                variant="primary"
              >
                {busy ? "导入中…" : "确认覆盖导入"}
              </Button>
            </div>
          </div>
        )}
      </CardGroup>

      <CardGroup
        title="孤儿文件清理"
        titleAction={
          <>
            <Button
              disabled={busy}
              onClick={() => setConfirmCleanKind("attachments")}
              variant="secondary"
            >
              清理游离附件
            </Button>
            <Button
              disabled={busy}
              onClick={() => void handleScanOrphans()}
              variant="secondary"
            >
              扫描
            </Button>
            {orphans && orphans.categories.length > 0 && (
              <Button
                disabled={busy}
                onClick={() => setConfirmCleanKind("orphans")}
                variant="primary"
              >
                一键清理
              </Button>
            )}
          </>
        }
        bodyClassName="flex flex-col gap-3"
      >
        {orphans ? (
          orphans.categories.length === 0 ? (
            <EmptyState className="py-3" />
          ) : (
            <div className="divide-y-mio-hairline divide-[var(--mio-border)]/60 text-mio-sm">
              {orphans.categories.map((c) => (
                <div key={c.category} className="flex justify-between py-2">
                  <span>{ORPHAN_CATEGORY_LABELS[c.category] ?? c.category}</span>
                  <span className="text-[var(--mio-text-muted)]">
                    {c.itemCount} 项 · {formatBytes(c.bytes)}
                  </span>
                </div>
              ))}
            </div>
          )
        ) : (
          <EmptyState className="py-3" />
        )}
      </CardGroup>

      <ConfirmDialog
        open={confirmCleanKind !== null}
        title={confirmCleanKind === "orphans" ? "清理扫描出的孤儿文件？" : "清理游离上传附件？"}
        description={
          confirmCleanKind === "orphans"
            ? "确定永久删除本次扫描出的孤儿残留与临时文件？此操作不可撤销。"
            : "确定扫描并永久删除已失去会话引用的游离附件？此操作不可撤销。"
        }
        confirmLabel="确认清理"
        danger
        busy={busy}
        onClose={() => setConfirmCleanKind(null)}
        onConfirm={() => {
          const kind = confirmCleanKind;
          setConfirmCleanKind(null);
          if (kind === "orphans") void handleCleanOrphans();
          else if (kind === "attachments") void handleSweepAttachments();
        }}
      />
    </div>
  );
}
