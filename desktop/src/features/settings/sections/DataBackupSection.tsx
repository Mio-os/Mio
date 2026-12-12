import { useEffect, useState } from "react";
import type { DataBackupEstimate, OrphanScanReport, StorageStats } from "@/api/configTypes";
import type { DataBackupInspection } from "@/api/runtimeTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import { GHOST_BTN_CLS, PRIMARY_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard, formatBytes } from "@/shared/node/DisconnectedCard";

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
  workenvs: "工作环境",
  attachments: "会话附件",
  config: "节点配置",
};

/**
 * 设置分区：数据详情、ZIP 备份导入导出与孤儿存储清理（直连总插座 `/api/v1/stats/storage` `/backup/*` `/storage/cleaner/*`）。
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

  async function reload() {
    if (!client) return;
    const [st, est] = await Promise.all([client.getStorageStats(), client.estimateBackup()]);
    setStorage(st);
    setEstimate(est);
  }

  useEffect(() => {
    setStorage(null);
    setEstimate(null);
    setOrphans(null);
    setPendingImport(null);
    setError(null);
    setNotice(null);
    if (!client) return;
    let cancelled = false;
    Promise.all([client.getStorageStats(), client.estimateBackup()])
      .then(([st, est]) => {
        if (cancelled) return;
        setStorage(st);
        setEstimate(est);
      })
      .catch((e) => {
        if (!cancelled) setError(String(e));
      });
    return () => {
      cancelled = true;
    };
  }, [client]);

  if (!client) return <DisconnectedCard />;

  async function handleExport() {
    if (!client) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const blob = await client.exportBackupZip();
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `mio-backup-${new Date().toISOString().slice(0, 10)}.zip`;
      a.click();
      URL.revokeObjectURL(url);
      setNotice(`已导出备份包（${formatBytes(blob.size)}）`);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleInspectImport(file: File) {
    if (!client) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const inspection = await client.inspectBackupZip(file);
      setPendingImport({ file, inspection });
    } catch (e) {
      setError(`备份包校验失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setBusy(false);
    }
  }

  async function handleConfirmImport() {
    if (!client || !pendingImport) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const res = await client.importBackupZip(pendingImport.file);
      setPendingImport(null);
      if (res.type === "failed") {
        setError(res.message || "导入失败");
      } else {
        setNotice(res.message || "导入完成，请重启服务端使数据生效");
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleCancelImport() {
    setPendingImport(null);
    if (client) {
      await client.cancelBackup().catch(() => {});
    }
  }

  async function handleScanOrphans() {
    if (!client) return;
    setBusy(true);
    try {
      setOrphans(await client.scanStorageOrphans());
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleCleanOrphans() {
    if (!client) return;
    setBusy(true);
    try {
      const res = await client.cleanStorageOrphans();
      setNotice(`已清理 ${res.deletedItems} 项，释放 ${formatBytes(res.freedBytes)}`);
      setOrphans(await client.scanStorageOrphans());
      await reload();
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleSweepAttachments() {
    if (!client) return;
    setBusy(true);
    setError(null);
    try {
      const res = await client.sweepAttachmentOrphans();
      setNotice(`游离附件扫描完成：清理 ${res.deleted} 个过期未引用附件`);
      await reload();
    } catch (e) {
      setError(`清理游离附件失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <CardGroup title="数据占用详情" bodyClassName="flex flex-col gap-3">
        {storage ? (
          <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-3">
            <div className="rounded-[12px] bg-[var(--mio-surface-container)]/55 p-3">
              <div className="text-[11.5px] text-[var(--mio-text-muted)]">会话文本</div>
              <div className="mt-1 text-[16px] font-semibold text-[var(--mio-text)]">
                {formatBytes(storage.textBytes)}
              </div>
              <div className="text-[11px] text-[var(--mio-text-muted)]">
                {storage.textCharCount.toLocaleString()} 字符
              </div>
            </div>
            <div className="rounded-[12px] bg-[var(--mio-surface-container)]/55 p-3">
              <div className="text-[11.5px] text-[var(--mio-text-muted)]">图片媒体</div>
              <div className="mt-1 text-[16px] font-semibold text-[var(--mio-text)]">
                {formatBytes(storage.imageBytes)}
              </div>
              <div className="text-[11px] text-[var(--mio-text-muted)]">{storage.imageCount} 张</div>
            </div>
            <div className="rounded-[12px] bg-[var(--mio-surface-container)]/55 p-3">
              <div className="text-[11.5px] text-[var(--mio-text-muted)]">附件文档</div>
              <div className="mt-1 text-[16px] font-semibold text-[var(--mio-text)]">
                {formatBytes(storage.documentBytes)}
              </div>
              <div className="text-[11px] text-[var(--mio-text-muted)]">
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
            <span className="text-[11.5px] text-[var(--mio-text-muted)]">
              预计体积：{formatBytes(estimate.totalBytes)}
            </span>
          ) : undefined
        }
        bodyClassName="flex flex-wrap items-center justify-between gap-2"
      >
        <div className="text-[12.5px] text-[var(--mio-text-muted)]">
          打包或恢复当前节点的数据库与全部会话资产
        </div>
        <div className="flex items-center gap-2">
          <button type="button" disabled={busy} onClick={() => void handleExport()} className={PRIMARY_BTN_CLS}>
            导出 ZIP
          </button>
          <label
            className={`${GHOST_BTN_CLS} focus-within:ring-2 focus-within:ring-[var(--mio-accent)]/50 ${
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
          </label>
        </div>
      </CardGroup>

      <CardGroup
        title="孤儿文件清理"
        titleAction={
          <>
            <button type="button" disabled={busy} onClick={() => setConfirmCleanKind("attachments")} className={GHOST_BTN_CLS}>
              清理游离附件
            </button>
            <button type="button" disabled={busy} onClick={() => void handleScanOrphans()} className={GHOST_BTN_CLS}>
              扫描
            </button>
            {orphans && orphans.categories.length > 0 && (
              <button type="button" disabled={busy} onClick={() => setConfirmCleanKind("orphans")} className={PRIMARY_BTN_CLS}>
                一键清理
              </button>
            )}
          </>
        }
        bodyClassName="flex flex-col gap-3"
      >
        {orphans ? (
          orphans.categories.length === 0 ? (
            <EmptyState className="py-3" />
          ) : (
            <div className="divide-y divide-[var(--mio-border)]/60 text-[12.5px]">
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

      <ModalDialog
        open={pendingImport !== null}
        onClose={() => void handleCancelImport()}
        maxWidthClass="max-w-[500px]"
      >
        {pendingImport && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="text-[15px] font-semibold text-[var(--mio-text)]">确认导入备份包</span>
              <IconButton label="关闭" size="sm" onClick={() => void handleCancelImport()}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="flex flex-col gap-3 p-5 text-[12.5px]">
              <div className="rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-[12px] text-[var(--mio-danger)]">
                确认导入将覆盖当前节点的数据库与会话资产，操作不可撤销。
              </div>
              <div className="space-y-1 text-[var(--mio-text-muted)]">
                <div>文件名：{pendingImport.file.name}（{formatBytes(pendingImport.file.size)}）</div>
                <div>
                  格式版本：v{pendingImport.inspection.formatVersion} · 来源设备：
                  {pendingImport.inspection.manifest.device || "未知"}
                </div>
                {pendingImport.inspection.manifest.exportedAt > 0 && (
                  <div>
                    导出时间：
                    {new Date(pendingImport.inspection.manifest.exportedAt).toLocaleString()}
                  </div>
                )}
              </div>
              <div className="divide-y divide-[var(--mio-border)]/60 rounded-[12px] border border-[var(--mio-border)]/70 px-3">
                {pendingImport.inspection.manifest.databases.map((db) => (
                  <div key={db.name} className="flex justify-between py-1.5 font-mono text-[11.5px]">
                    <span>{db.name}</span>
                    <span className="text-[var(--mio-text-muted)]">{formatBytes(db.bytes)}</span>
                  </div>
                ))}
                {pendingImport.inspection.manifest.sections.map((sec) => (
                  <div key={sec.name} className="flex justify-between py-1.5 text-[11.5px]">
                    <span>{BACKUP_SECTION_LABELS[sec.name] ?? sec.name}</span>
                    <span className="text-[var(--mio-text-muted)]">
                      {sec.fileCount} 项 · {formatBytes(sec.bytes)}
                    </span>
                  </div>
                ))}
              </div>
              <div className="flex justify-end gap-2 pt-1">
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => void handleCancelImport()}
                  className={GHOST_BTN_CLS}
                >
                  取消
                </button>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => void handleConfirmImport()}
                  className={PRIMARY_BTN_CLS}
                >
                  {busy ? "导入中…" : "确认覆盖导入"}
                </button>
              </div>
            </div>
          </>
        )}
      </ModalDialog>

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
