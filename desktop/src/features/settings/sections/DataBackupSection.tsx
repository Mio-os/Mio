import { useEffect, useState } from "react";
import type { DataBackupEstimate, OrphanScanReport, StorageStats } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
  formatBytes,
} from "./SocketGuard";

const ORPHAN_CATEGORY_LABELS: Readonly<Record<string, string>> = {
  PLUGIN_RESIDUES: "插件暂存残留",
  UPLOAD_ATTACHMENTS: "游离上传附件",
  TEMP_DOWNLOADS: "临时下载缓存",
  SESSION_LOGS: "过期会话日志",
};

/**
 * 设置分区：数据详情、ZIP 备份导入导出与孤儿存储清理（直连总插座 `/api/v1/stats/storage` `/backup/*` `/storage/cleaner/*`）。
 */
export function DataBackupSection() {
  const client = useNodeStore((s) => s.client);
  const [storage, setStorage] = useState<StorageStats | null>(null);
  const [estimate, setEstimate] = useState<DataBackupEstimate | null>(null);
  const [orphans, setOrphans] = useState<OrphanScanReport | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function reload() {
    if (!client) return;
    const [st, est] = await Promise.all([client.getStorageStats(), client.estimateBackup()]);
    setStorage(st);
    setEstimate(est);
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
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

  async function handleImport(file: File) {
    if (!client) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const res = await client.importBackupZip(file);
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

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <EntityCard className="flex flex-col gap-3">
        <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">数据占用详情</div>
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
      </EntityCard>

      <EntityCard className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">全量备份（ZIP）</div>
            {estimate && (
              <div className="text-[12px] text-[var(--mio-text-muted)]">
                预计体积：{formatBytes(estimate.totalBytes)}
              </div>
            )}
          </div>
          <div className="flex items-center gap-2">
            <button type="button" disabled={busy} onClick={() => void handleExport()} className={PRIMARY_BTN_CLS}>
              导出 ZIP
            </button>
            <label className={GHOST_BTN_CLS}>
              <span>导入覆盖</span>
              <input
                type="file"
                accept=".zip,application/zip"
                className="hidden"
                onChange={(e) => {
                  const f = e.target.files?.[0];
                  if (f) void handleImport(f);
                  e.target.value = "";
                }}
              />
            </label>
          </div>
        </div>
      </EntityCard>

      <EntityCard className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">孤儿文件清理</div>
          <div className="flex items-center gap-2">
            <button type="button" disabled={busy} onClick={() => void handleScanOrphans()} className={GHOST_BTN_CLS}>
              扫描
            </button>
            {orphans && orphans.categories.length > 0 && (
              <button type="button" disabled={busy} onClick={() => void handleCleanOrphans()} className={PRIMARY_BTN_CLS}>
                一键清理
              </button>
            )}
          </div>
        </div>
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
      </EntityCard>
    </div>
  );
}
