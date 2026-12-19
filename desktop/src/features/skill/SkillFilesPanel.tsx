import { useEffect, useRef, useState } from "react";
import type { SkillFileEntry } from "@/api/runtimeTypes";
import {
  AppIcons,
  Button,
  ConfirmDialog,
  EmptyState,
  IconButton,
  StatusBanner,
  TextArea,
} from "@/designsystem";
import { validateSkillEntryRelPath } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";

interface SkillFilesPanelProps {
  skillName: string;
  onSaved?: (msg: string) => void;
}

function parentDir(path: string): string {
  const idx = path.lastIndexOf("/");
  return idx < 0 ? "" : path.slice(0, idx);
}

/**
 * 技能多文件目录树与原位文本编辑器（替代旧 `SkillFilesModal`，零弹窗）。
 */
export function SkillFilesPanel({ skillName, onSaved }: SkillFilesPanelProps) {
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
  const clientRef = useRef(client);
  clientRef.current = client;
  const skillNameRef = useRef(skillName);
  skillNameRef.current = skillName;
  const openSeqRef = useRef(0);
  const treeSeqRef = useRef(0);

  async function loadTree(skill: string, dir: string) {
    if (!client) return;
    const reqClient = client;
    const seq = ++treeSeqRef.current;
    setLoadingTree(true);
    setError(null);
    try {
      const list = await reqClient.listSkillTree(skill, dir);
      if (
        seq !== treeSeqRef.current ||
        clientRef.current !== reqClient ||
        skillNameRef.current !== skill
      ) {
        return;
      }
      setEntries(list);
    } catch (e) {
      if (
        seq !== treeSeqRef.current ||
        clientRef.current !== reqClient ||
        skillNameRef.current !== skill
      ) {
        return;
      }
      setError(`读取技能目录失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      if (
        seq === treeSeqRef.current &&
        clientRef.current === reqClient &&
        skillNameRef.current === skill
      ) {
        setLoadingTree(false);
      }
    }
  }

  async function openFile(skill: string, relPath: string) {
    if (!client) return;
    const reqClient = client;
    const seq = ++openSeqRef.current;
    setSelectedFile(relPath);
    setLoadingFile(true);
    setError(null);
    try {
      const text = await reqClient.readSkillText(skill, relPath);
      if (
        seq !== openSeqRef.current ||
        clientRef.current !== reqClient ||
        skillNameRef.current !== skill
      ) {
        return;
      }
      setContent(text);
    } catch (e) {
      if (
        seq !== openSeqRef.current ||
        clientRef.current !== reqClient ||
        skillNameRef.current !== skill
      ) {
        return;
      }
      setContent("");
      setError(`读取 ${relPath} 失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      if (
        seq === openSeqRef.current &&
        clientRef.current === reqClient &&
        skillNameRef.current === skill
      ) {
        setLoadingFile(false);
      }
    }
  }

  useEffect(() => {
    openSeqRef.current += 1;
    treeSeqRef.current += 1;
    setDirPath("");
    setEntries([]);
    setSelectedFile("");
    setContent("");
    setLoadingTree(false);
    setLoadingFile(false);
    setSaving(false);
    setCreatingKind(null);
    setCreatingName("");
    setDeleteTarget(null);
    setNotice(null);
    setError(null);
    if (!skillName || !client) return;
    void loadTree(skillName, "");
    void openFile(skillName, "SKILL.md");
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [skillName, client]);

  async function handleSave() {
    if (!client || !selectedFile || saving) return;
    const reqClient = client;
    const targetSkill = skillName;
    const targetFile = selectedFile;
    const targetDir = dirPath;
    setSaving(true);
    setError(null);
    try {
      const ok = await reqClient.writeSkillText(targetSkill, targetFile, content);
      if (clientRef.current !== reqClient || skillNameRef.current !== targetSkill) return;
      if (ok === false) throw new Error("保存失败（路径可能非法或技能不存在）");
      if (onSaved) {
        setNotice(null);
        onSaved(`${targetSkill}/${targetFile} 已保存`);
      } else {
        setNotice(`已保存 ${targetFile}`);
      }
      await loadTree(targetSkill, targetDir);
    } catch (e) {
      if (clientRef.current === reqClient && skillNameRef.current === targetSkill) {
        setError(`保存失败：${e instanceof Error ? e.message : String(e)}`);
      }
    } finally {
      if (clientRef.current === reqClient && skillNameRef.current === targetSkill) {
        setSaving(false);
      }
    }
  }

  async function handleCreateEntry() {
    if (!client || !creatingKind) return;
    const validationErr = validateSkillEntryRelPath(creatingName, creatingKind);
    if (validationErr) {
      setError(validationErr);
      setNotice(null);
      return;
    }
    const reqClient = client;
    const targetSkill = skillName;
    const targetDir = dirPath;
    const kind = creatingKind;
    const clean = creatingName.trim().replace(/^\/+|\/+$/g, "");
    const relPath = targetDir ? `${targetDir}/${clean}` : clean;
    setError(null);
    setNotice(null);
    try {
      if (kind === "folder") {
        const ok = await reqClient.createSkillFolder(targetSkill, relPath);
        if (clientRef.current !== reqClient || skillNameRef.current !== targetSkill) return;
        if (!ok) throw new Error("创建目录失败（可能已存在或路径非法）");
        setNotice(`已新建目录：${relPath}`);
      } else {
        const ok = await reqClient.writeSkillText(targetSkill, relPath, "");
        if (clientRef.current !== reqClient || skillNameRef.current !== targetSkill) return;
        if (!ok) throw new Error("创建文件失败（路径可能非法或技能不存在）");
        setNotice(`已新建文件：${relPath}`);
        await openFile(targetSkill, relPath);
        if (clientRef.current !== reqClient || skillNameRef.current !== targetSkill) return;
      }
      setCreatingKind(null);
      setCreatingName("");
      await loadTree(targetSkill, targetDir);
    } catch (e) {
      if (clientRef.current === reqClient && skillNameRef.current === targetSkill) {
        setError(e instanceof Error ? e.message : String(e));
      }
    }
  }

  async function handleConfirmDelete() {
    if (!client || !deleteTarget) return;
    const reqClient = client;
    const targetSkill = skillName;
    const target = deleteTarget;
    setError(null);
    try {
      const ok = await reqClient.deleteSkillEntry(targetSkill, target.relPath);
      if (!ok) throw new Error("删除失败");
    } catch (e) {
      if (clientRef.current !== reqClient || skillNameRef.current !== targetSkill) return;
      throw e;
    }
    if (clientRef.current !== reqClient || skillNameRef.current !== targetSkill) return;
    setDeleteTarget(null);
    setNotice(`已删除 ${target.relPath}`);
    const affectsSelected =
      selectedFile === target.relPath ||
      (target.isDir && selectedFile.startsWith(`${target.relPath}/`));
    if (affectsSelected) {
      openSeqRef.current += 1;
      setSelectedFile("");
      setContent("");
      setLoadingFile(false);
    }
    const nextDir =
      dirPath === target.relPath || (target.isDir && dirPath.startsWith(`${target.relPath}/`))
        ? parentDir(target.relPath)
        : dirPath;
    if (nextDir !== dirPath) setDirPath(nextDir);
    await loadTree(targetSkill, nextDir);
  }

  return (
    <div className="flex flex-col gap-3">
      <StatusBanner error={error} notice={notice} />

      <div className="grid grid-cols-1 gap-3 lg:grid-cols-[200px_minmax(0,1fr)]">
        <div className="flex h-[380px] flex-col rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35">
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
                  const openEntry = () => {
                    if (entry.isDir) {
                      setDirPath(entry.relPath);
                      void loadTree(skillName, entry.relPath);
                    } else {
                      void openFile(skillName, entry.relPath);
                    }
                  };
                  return (
                    <div
                      key={entry.relPath}
                      role="button"
                      tabIndex={0}
                      onClick={openEntry}
                      onKeyDown={(e) => {
                        if (e.key === "Enter" || e.key === " ") {
                          e.preventDefault();
                          openEntry();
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

        <div className="flex h-[380px] flex-col gap-2">
          <div className="flex items-center justify-between gap-2 text-[11.5px] text-[var(--mio-text-muted)]">
            <span className="truncate font-mono">{selectedFile}</span>
            <Button
              disabled={saving || loadingFile || !selectedFile}
              onClick={() => void handleSave()}
              variant="primary"
            >
              {saving ? "保存中…" : "保存文件"}
            </Button>
          </div>
          <TextArea
            value={loadingFile ? "加载中…" : content}
            disabled={loadingFile}
            onChange={(e) => setContent(e.target.value)}
            mono className="min-h-0 flex-1 resize-none text-[12.5px] leading-relaxed"
          />
        </div>
      </div>

      <ConfirmDialog
        open={Boolean(deleteTarget)}
        title={deleteTarget?.isDir ? "删除目录" : "删除文件"}
        description={
          deleteTarget ? `确定删除「${deleteTarget.relPath}」？此操作不可撤销。` : undefined
        }
        confirmLabel="确认删除"
        danger
        onConfirm={() => handleConfirmDelete()}
        onClose={() => setDeleteTarget(null)}
      />
    </div>
  );
}
