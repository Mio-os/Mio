import { useEffect, useState } from "react";
import type { WorkEnv } from "@/api/configTypes";
import type { WorkEnvFileEntry, WorkEnvStats } from "@/api/runtimeTypes";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import {
  FIELD_CLS,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
  showToast,
} from "@/designsystem";
import { formatBytes } from "@/shared/node/DisconnectedCard";
import { useNodeStore } from "@/store/nodeStore";

interface WorkEnvFilesModalProps {
  workEnv: WorkEnv | null;
  onClose: () => void;
}

function parentRelPath(p: string): string {
  const clean = p.replace(/^\/+|\/+$/g, "");
  if (!clean) return "";
  const idx = clean.lastIndexOf("/");
  return idx > 0 ? clean.slice(0, idx) : "";
}

/**
 * WorkEnv 容器文件浏览器弹窗：
 * 目录浏览、文本就地编辑保存、新建文件/文件夹、上传导入、删除、单文件下载与整库 ZIP 导出。
 */
export function WorkEnvFilesModal({ workEnv, onClose }: WorkEnvFilesModalProps) {
  const client = useNodeStore((s) => s.client);
  const [relPath, setRelPath] = useState("");
  const [entries, setEntries] = useState<WorkEnvFileEntry[]>([]);
  const [stats, setStats] = useState<WorkEnvStats | null>(null);
  const [loading, setLoading] = useState(false);
  const [busy, setBusy] = useState(false);

  const [creatingKind, setCreatingKind] = useState<null | "file" | "dir">(null);
  const [newEntryName, setNewEntryName] = useState("");
  const [editingFile, setEditingFile] = useState<{ relPath: string; name: string; content: string } | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<WorkEnvFileEntry | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function loadDir(targetPath: string) {
    if (!client || !workEnv) return;
    setLoading(true);
    setError(null);
    try {
      const [list, st] = await Promise.all([
        client.listWorkEnvFiles(workEnv.id, targetPath),
        client.getWorkEnvStats(workEnv.id),
      ]);
      setEntries(list);
      setStats(st);
      setRelPath(targetPath);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    if (!workEnv) return;
    setEditingFile(null);
    setCreatingKind(null);
    setNewEntryName("");
    void loadDir("");
  }, [workEnv?.id]);

  if (!workEnv || !client) return null;

  async function openEntry(entry: WorkEnvFileEntry) {
    if (!client || !workEnv) return;
    if (entry.isDirectory) {
      await loadDir(entry.relPath);
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const res = await client.readWorkEnvFileText(workEnv.id, entry.relPath);
      if (res.binary) {
        const blob = await client.fetchWorkEnvFileRaw(workEnv.id, entry.relPath);
        const url = URL.createObjectURL(blob);
        const a = document.createElement("a");
        a.href = url;
        a.download = entry.name;
        a.click();
        URL.revokeObjectURL(url);
        showToast(`已下载二进制文件：${entry.name}`, "info");
      } else {
        setEditingFile({ relPath: entry.relPath, name: entry.name, content: res.text });
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleSaveFile() {
    if (!client || !workEnv || !editingFile) return;
    setBusy(true);
    setError(null);
    try {
      await client.writeWorkEnvFileText(workEnv.id, editingFile.relPath, editingFile.content);
      showToast(`已保存 ${editingFile.name}`, "success");
      setEditingFile(null);
      await loadDir(relPath);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleCreateEntry() {
    if (!client || !workEnv || !creatingKind || !newEntryName.trim()) return;
    setBusy(true);
    setError(null);
    try {
      await client.createWorkEnvEntry(
        workEnv.id,
        relPath,
        newEntryName.trim(),
        creatingKind === "dir",
      );
      setCreatingKind(null);
      setNewEntryName("");
      await loadDir(relPath);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleImportFile(file: File) {
    if (!client || !workEnv) return;
    setBusy(true);
    setError(null);
    try {
      const buf = await file.arrayBuffer();
      const bytes = new Uint8Array(buf);
      let bin = "";
      for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
      await client.importWorkEnvFile(workEnv.id, relPath, file.name, btoa(bin));
      showToast(`已导入 ${file.name}`, "success");
      await loadDir(relPath);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleExportZip() {
    if (!client || !workEnv) return;
    setBusy(true);
    setError(null);
    try {
      const blob = await client.exportWorkEnvZip(workEnv.id);
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `${workEnv.name || workEnv.id}.zip`;
      a.click();
      URL.revokeObjectURL(url);
      showToast(`已导出 ZIP（${formatBytes(blob.size)}）`, "success");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <ModalDialog
      open={workEnv !== null}
      onClose={onClose}
      maxWidthClass="max-w-[min(760px,calc(100vw-48px))]"
    >
      <div className="flex h-[54px] items-center justify-between gap-2 border-b border-[var(--mio-border)]/70 pl-5 pr-3">
        <div className="min-w-0">
          <div className="truncate text-[14.5px] font-semibold text-[var(--mio-text)]">
            容器文件 · {workEnv.name}
          </div>
          <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
            /{relPath}
            {stats ? ` · ${stats.fileCount} 文件 · ${formatBytes(stats.totalBytes)}` : ""}
          </div>
        </div>
        <div className="flex shrink-0 items-center gap-1.5">
          <button
            type="button"
            disabled={busy}
            onClick={() => void handleExportZip()}
            className={GHOST_BTN_CLS}
          >
            导出 ZIP
          </button>
          <IconButton label="刷新" size="sm" onClick={() => void loadDir(relPath)}>
            <AppIcons.Refresh className={`h-3.5 w-3.5 ${loading ? "animate-spin" : ""}`} />
          </IconButton>
          <IconButton label="关闭" size="sm" onClick={onClose}>
            <AppIcons.Close className="h-4 w-4" />
          </IconButton>
        </div>
      </div>

      <div className="flex max-h-[72vh] flex-col gap-3 overflow-y-auto p-4">
        <StatusBanner error={error} notice={null} />

        {editingFile ? (
          <div className="flex flex-col gap-3">
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <IconButton label="返回目录" size="sm" onClick={() => setEditingFile(null)}>
                  <AppIcons.ChevronLeft className="h-4 w-4" />
                </IconButton>
                <span className="font-mono text-[12.5px] font-medium text-[var(--mio-text)]">
                  {editingFile.relPath}
                </span>
              </div>
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  onClick={() => setEditingFile(null)}
                  className={GHOST_BTN_CLS}
                >
                  取消
                </button>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => void handleSaveFile()}
                  className={PRIMARY_BTN_CLS}
                >
                  {busy ? "保存中…" : "保存文件"}
                </button>
              </div>
            </div>
            <textarea
              rows={16}
              value={editingFile.content}
              onChange={(e) => setEditingFile({ ...editingFile, content: e.target.value })}
              className={`${FIELD_CLS} resize-y font-mono text-[12px] leading-relaxed`}
            />
          </div>
        ) : (
          <>
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-1.5">
                {relPath && (
                  <button
                    type="button"
                    onClick={() => void loadDir(parentRelPath(relPath))}
                    className={GHOST_BTN_CLS}
                  >
                    上级目录
                  </button>
                )}
              </div>
              <div className="flex flex-wrap items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => {
                    setCreatingKind("file");
                    setNewEntryName("");
                  }}
                  className={GHOST_BTN_CLS}
                >
                  + 文件
                </button>
                <button
                  type="button"
                  onClick={() => {
                    setCreatingKind("dir");
                    setNewEntryName("");
                  }}
                  className={GHOST_BTN_CLS}
                >
                  + 文件夹
                </button>
                <label className={GHOST_BTN_CLS}>
                  <span>导入文件</span>
                  <input
                    type="file"
                    className="hidden"
                    onChange={(e) => {
                      const f = e.target.files?.[0];
                      if (f) void handleImportFile(f);
                      e.target.value = "";
                    }}
                  />
                </label>
              </div>
            </div>

            {creatingKind && (
              <div className="flex items-center gap-2 rounded-[12px] border border-[var(--mio-border)]/70 p-2.5">
                <input
                  autoFocus
                  value={newEntryName}
                  onChange={(e) => setNewEntryName(e.target.value)}
                  onKeyDown={(e) => e.key === "Enter" && void handleCreateEntry()}
                  placeholder={creatingKind === "dir" ? "输入新文件夹名…" : "输入新文件名（如 script.py）…"}
                  className={`${FIELD_CLS} flex-1`}
                />
                <button
                  type="button"
                  disabled={busy || !newEntryName.trim()}
                  onClick={() => void handleCreateEntry()}
                  className={PRIMARY_BTN_CLS}
                >
                  创建
                </button>
                <IconButton label="取消" size="sm" onClick={() => setCreatingKind(null)}>
                  <AppIcons.Close className="h-3.5 w-3.5" />
                </IconButton>
              </div>
            )}

            {entries.length === 0 ? (
              <EmptyState label="当前目录为空" className="py-8" />
            ) : (
              <div className="divide-y divide-[var(--mio-border)]/60 rounded-[12px] border border-[var(--mio-border)]/70">
                {entries.map((entry) => (
                  <div
                    key={entry.relPath}
                    className="mio-pressable flex items-center justify-between gap-2 px-3 py-2 text-[12.5px]"
                  >
                    <button
                      type="button"
                      onClick={() => void openEntry(entry)}
                      className="flex min-w-0 flex-1 cursor-pointer items-center gap-2 text-left"
                    >
                      {entry.isDirectory ? (
                        <AppIcons.Workspace className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
                      ) : (
                        <AppIcons.Code className="h-4 w-4 shrink-0 text-[var(--mio-text-muted)]" />
                      )}
                      <span className="truncate font-mono text-[var(--mio-text)]">
                        {entry.name}
                      </span>
                      {!entry.isDirectory && (
                        <span className="shrink-0 font-mono text-[11px] text-[var(--mio-text-muted)]">
                          {formatBytes(entry.sizeBytes)}
                        </span>
                      )}
                    </button>
                    <IconButton
                      label="删除"
                      size="sm"
                      danger
                      disabled={busy}
                      onClick={() => setDeleteTarget(entry)}
                    >
                      <AppIcons.Delete className="h-3.5 w-3.5" />
                    </IconButton>
                  </div>
                ))}
              </div>
            )}
          </>
        )}
      </div>

      <ConfirmDialog
        open={deleteTarget !== null}
        title={deleteTarget?.isDirectory ? "删除容器文件夹？" : "删除容器文件？"}
        description={
          deleteTarget
            ? `确定永久删除「${deleteTarget.relPath}」？此操作不可撤销。`
            : undefined
        }
        confirmLabel="删除"
        danger
        busy={busy}
        onClose={() => setDeleteTarget(null)}
        onConfirm={async () => {
          if (!client || !workEnv || !deleteTarget) return;
          const target = deleteTarget;
          setDeleteTarget(null);
          await client.deleteWorkEnvFile(workEnv.id, target.relPath);
          await loadDir(relPath);
        }}
      />
    </ModalDialog>
  );
}
