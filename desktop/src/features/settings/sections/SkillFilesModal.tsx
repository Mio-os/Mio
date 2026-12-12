import { useEffect, useState } from "react";
import type { SkillFileEntry } from "@/api/runtimeTypes";
import { FIELD_CLS, GHOST_BTN_CLS, PRIMARY_BTN_CLS, StatusBanner } from "@/designsystem";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";

interface SkillFilesModalProps {
  skillName: string | null;
  onClose: () => void;
  onSaved?: (msg: string) => void;
}

function parentDir(path: string): string {
  const idx = path.lastIndexOf("/");
  return idx < 0 ? "" : path.slice(0, idx);
}

/**
 * 技能多文件目录树与文本编辑器弹窗：
 * 支持目录浏览（`/skills/{name}/tree`）、新建文件/文件夹、删除条目、编辑任意文本文件。
 */
export function SkillFilesModal({ skillName, onClose, onSaved }: SkillFilesModalProps) {
  const client = useNodeStore((s) => s.client);
  const [dirPath, setDirPath] = useState("");
  const [entries, setEntries] = useState<SkillFileEntry[]>([]);
  const [loadingTree, setLoadingTree] = useState(false);

  const [selectedFile, setSelectedFile] = useState<string>("SKILL.md");
  const [content, setContent] = useState("");
  const [loadingFile, setLoadingFile] = useState(false);
  const [saving, setSaving] = useState(false);

  const [creatingKind, setCreatingKind] = useState<"file" | "folder" | null>(null);
  const [creatingName, setCreatingName] = useState("");
  const [deleteTarget, setDeleteTarget] = useState<SkillFileEntry | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  async function loadTree(skill: string, dir: string) {
    if (!client) return;
    setLoadingTree(true);
    setError(null);
    try {
      const list = await client.listSkillTree(skill, dir);
      setEntries(list);
    } catch (e) {
      setError(`读取技能目录失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setLoadingTree(false);
    }
  }

  async function openFile(skill: string, relPath: string) {
    if (!client) return;
    setSelectedFile(relPath);
    setLoadingFile(true);
    setError(null);
    try {
      const text = await client.readSkillText(skill, relPath);
      setContent(text);
    } catch (e) {
      setContent("");
      setError(`读取 ${relPath} 失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setLoadingFile(false);
    }
  }

  useEffect(() => {
    if (!skillName || !client) return;
    setDirPath("");
    setCreatingKind(null);
    setCreatingName("");
    setNotice(null);
    setError(null);
    void loadTree(skillName, "");
    void openFile(skillName, "SKILL.md");
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [skillName, client]);

  async function handleSave() {
    if (!client || !skillName || !selectedFile) return;
    setSaving(true);
    setError(null);
    try {
      await client.writeSkillText(skillName, selectedFile, content);
      setNotice(`已保存 ${selectedFile}`);
      onSaved?.(`${skillName}/${selectedFile} 已保存`);
      await loadTree(skillName, dirPath);
    } catch (e) {
      setError(`保存失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setSaving(false);
    }
  }

  async function handleCreateEntry() {
    if (!client || !skillName || !creatingKind || !creatingName.trim()) return;
    const clean = creatingName.trim().replace(/^\/+|\/+$/g, "");
    const relPath = dirPath ? `${dirPath}/${clean}` : clean;
    setError(null);
    try {
      if (creatingKind === "folder") {
        const ok = await client.createSkillFolder(skillName, relPath);
        if (!ok) throw new Error("创建目录失败（可能已存在或路径非法）");
        setNotice(`已新建目录：${relPath}`);
      } else {
        await client.writeSkillText(skillName, relPath, "");
        setNotice(`已新建文件：${relPath}`);
        await openFile(skillName, relPath);
      }
      setCreatingKind(null);
      setCreatingName("");
      await loadTree(skillName, dirPath);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function handleConfirmDelete() {
    if (!client || !skillName || !deleteTarget) return;
    const target = deleteTarget;
    setDeleteTarget(null);
    setError(null);
    try {
      const ok = await client.deleteSkillEntry(skillName, target.relPath);
      if (!ok) throw new Error("删除失败");
      setNotice(`已删除 ${target.relPath}`);
      if (selectedFile === target.relPath) {
        await openFile(skillName, "SKILL.md");
      }
      await loadTree(skillName, dirPath);
    } catch (e) {
      setError(`删除失败：${e instanceof Error ? e.message : String(e)}`);
    }
  }

  return (
    <>
      <ModalDialog
        open={skillName !== null}
        onClose={onClose}
        maxWidthClass="max-w-[min(860px,calc(100vw-40px))]"
      >
        {skillName && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <div className="flex min-w-0 items-center gap-2">
                <AppIcons.Skill className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
                <span className="truncate font-mono text-[14px] font-semibold text-[var(--mio-text)]">
                  {skillName} / {selectedFile}
                </span>
              </div>
              <IconButton label="关闭" size="sm" onClick={onClose}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>

            <div className="flex flex-col gap-3 p-4">
              <StatusBanner error={error} notice={notice} />

              <div className="grid grid-cols-1 gap-3 md:grid-cols-[235px_1fr]">
                {/* 左侧目录树 */}
                <div className="flex h-[390px] flex-col rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35">
                  <div className="flex items-center justify-between gap-1 border-b border-[var(--mio-border)]/60 px-2.5 py-2">
                    <div className="flex min-w-0 items-center gap-1">
                      {dirPath && (
                        <IconButton
                          label="返回上级"
                          size="sm"
                          onClick={() => {
                            const up = parentDir(dirPath);
                            setDirPath(up);
                            void loadTree(skillName, up);
                          }}
                        >
                          <AppIcons.Back className="h-3.5 w-3.5" />
                        </IconButton>
                      )}
                      <span className="truncate font-mono text-[11.5px] text-[var(--mio-text-muted)]">
                        /{dirPath}
                      </span>
                    </div>
                    <div className="flex shrink-0 items-center gap-0.5">
                      <IconButton
                        label="新建文件"
                        size="sm"
                        onClick={() => {
                          setCreatingKind("file");
                          setCreatingName("");
                        }}
                      >
                        <AppIcons.Code className="h-3.5 w-3.5" />
                      </IconButton>
                      <IconButton
                        label="新建目录"
                        size="sm"
                        onClick={() => {
                          setCreatingKind("folder");
                          setCreatingName("");
                        }}
                      >
                        <AppIcons.Workspace className="h-3.5 w-3.5" />
                      </IconButton>
                      <IconButton
                        label="刷新目录"
                        size="sm"
                        onClick={() => void loadTree(skillName, dirPath)}
                      >
                        <AppIcons.Refresh className="h-3.5 w-3.5" />
                      </IconButton>
                    </div>
                  </div>

                  {creatingKind && (
                    <div className="flex items-center gap-1 border-b border-[var(--mio-border)]/60 p-2">
                      <input
                        autoFocus
                        value={creatingName}
                        onChange={(e) => setCreatingName(e.target.value)}
                        onKeyDown={(e) => {
                          if (e.key === "Enter") void handleCreateEntry();
                          if (e.key === "Escape") setCreatingKind(null);
                        }}
                        placeholder={creatingKind === "folder" ? "目录名" : "如 notes.md"}
                        className="h-7 min-w-0 flex-1 rounded-md border border-[var(--mio-border)] bg-[var(--mio-surface)] px-2 font-mono text-[11.5px] text-[var(--mio-text)] outline-none focus:border-[var(--mio-accent)]"
                      />
                      <button
                        type="button"
                        onClick={() => void handleCreateEntry()}
                        className="mio-pressable cursor-pointer rounded-md bg-[var(--mio-accent)] px-2 py-1 text-[11px] font-medium text-[var(--mio-accent-fg)]"
                      >
                        建
                      </button>
                    </div>
                  )}

                  <div className="min-h-0 flex-1 overflow-y-auto p-1.5">
                    {loadingTree ? (
                      <div className="py-6 text-center text-[12px] text-[var(--mio-text-muted)]">
                        加载中…
                      </div>
                    ) : entries.length === 0 ? (
                      <EmptyState className="py-6" />
                    ) : (
                      <div className="flex flex-col gap-0.5">
                        {entries.map((entry) => {
                          const active = !entry.isDir && entry.relPath === selectedFile;
                          const isRootSkillMd = entry.relPath === "SKILL.md";
                          return (
                            <div
                              key={entry.relPath}
                              onClick={() => {
                                if (entry.isDir) {
                                  setDirPath(entry.relPath);
                                  void loadTree(skillName, entry.relPath);
                                } else {
                                  void openFile(skillName, entry.relPath);
                                }
                              }}
                              className={`mio-pressable group flex cursor-pointer items-center justify-between gap-1.5 rounded-[8px] px-2 py-1.5 text-[12px] ${
                                active
                                  ? "bg-[var(--mio-accent-soft)] font-medium text-[var(--mio-accent-soft-fg)]"
                                  : "text-[var(--mio-text)]"
                              }`}
                            >
                              <div className="flex min-w-0 items-center gap-1.5">
                                {entry.isDir ? (
                                  <AppIcons.Workspace className="h-3.5 w-3.5 shrink-0 text-[var(--mio-accent)]" />
                                ) : (
                                  <AppIcons.Code className="h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)]" />
                                )}
                                <span className="truncate font-mono">{entry.name}</span>
                              </div>
                              {!isRootSkillMd && (
                                <IconButton
                                  label={`删除 ${entry.name}`}
                                  size="sm"
                                  danger
                                  onClick={(e) => {
                                    e.stopPropagation();
                                    setDeleteTarget(entry);
                                  }}
                                  className="!h-5 !w-5 opacity-70 group-hover:opacity-100"
                                >
                                  <AppIcons.Delete className="h-3 w-3" />
                                </IconButton>
                              )}
                            </div>
                          );
                        })}
                      </div>
                    )}
                  </div>
                </div>

                {/* 右侧文本编辑器 */}
                <div className="flex h-[390px] flex-col gap-2">
                  <textarea
                    value={loadingFile ? "加载中…" : content}
                    disabled={loadingFile}
                    onChange={(e) => setContent(e.target.value)}
                    className={`${FIELD_CLS} min-h-0 flex-1 resize-none font-mono text-[12.5px] leading-relaxed`}
                  />
                  <div className="flex justify-end gap-2">
                    <button type="button" onClick={onClose} className={GHOST_BTN_CLS}>
                      关闭
                    </button>
                    <button
                      type="button"
                      disabled={saving || loadingFile || !selectedFile}
                      onClick={() => void handleSave()}
                      className={PRIMARY_BTN_CLS}
                    >
                      {saving ? "保存中…" : "保存文件"}
                    </button>
                  </div>
                </div>
              </div>
            </div>
          </>
        )}
      </ModalDialog>

      <ConfirmDialog
        open={Boolean(deleteTarget)}
        title={deleteTarget?.isDir ? "删除目录" : "删除文件"}
        description={
          deleteTarget ? `确定删除「${deleteTarget.relPath}」？此操作不可撤销。` : undefined
        }
        confirmLabel="确认删除"
        danger
        onConfirm={() => void handleConfirmDelete()}
        onClose={() => setDeleteTarget(null)}
      />
    </>
  );
}
