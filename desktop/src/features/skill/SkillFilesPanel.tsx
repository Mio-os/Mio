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
  TextInput,
} from "@/designsystem";
import { useClientScope, validateSkillEntryRelPath } from "@/shared";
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
  const [creatingBusy, setCreatingBusy] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<SkillFileEntry | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const scope = useClientScope(client);
  const skillNameRef = useRef(skillName);
  skillNameRef.current = skillName;

  function beginSkillRun(targetSkill: string, channel: "tree" | "open" | "save" | "create" | "delete") {
    const run = scope.beginChannel(channel);
    if (!run) return null;
    const isCurrent = () => run.isCurrent() && skillNameRef.current === targetSkill;
    return {
      client: run.client,
      isCurrent,
      apply(fn: () => void) {
        if (!isCurrent()) return false;
        fn();
        return true;
      },
    };
  }

  async function loadTree(skill: string, dir: string) {
    const run = beginSkillRun(skill, "tree");
    if (!run) return;
    setLoadingTree(true);
    setError(null);
    try {
      const list = await run.client.listSkillTree(skill, dir);
      run.apply(() => setEntries(list));
    } catch (e) {
      run.apply(() =>
        setError(`读取技能目录失败：${e instanceof Error ? e.message : String(e)}`),
      );
    } finally {
      run.apply(() => setLoadingTree(false));
    }
  }

  async function openFile(skill: string, relPath: string) {
    const run = beginSkillRun(skill, "open");
    if (!run) return;
    setSelectedFile(relPath);
    setLoadingFile(true);
    setError(null);
    try {
      const text = await run.client.readSkillText(skill, relPath);
      run.apply(() => setContent(text));
    } catch (e) {
      run.apply(() => {
        setContent("");
        setError(`读取 ${relPath} 失败：${e instanceof Error ? e.message : String(e)}`);
      });
    } finally {
      run.apply(() => setLoadingFile(false));
    }
  }

  useEffect(() => {
    scope.invalidateChannel("open");
    scope.invalidateChannel("tree");
    scope.invalidateChannel("save");
    scope.invalidateChannel("create");
    scope.invalidateChannel("delete");
    setDirPath("");
    setEntries([]);
    setSelectedFile("");
    setContent("");
    setLoadingTree(false);
    setLoadingFile(false);
    setSaving(false);
    setCreatingKind(null);
    setCreatingName("");
    setCreatingBusy(false);
    setDeleteTarget(null);
    setNotice(null);
    setError(null);
    if (skillName && client) {
      void loadTree(skillName, "");
      void openFile(skillName, "SKILL.md");
    }
    return () => {
      scope.invalidateChannel("open");
      scope.invalidateChannel("tree");
      scope.invalidateChannel("save");
      scope.invalidateChannel("create");
      scope.invalidateChannel("delete");
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [skillName, client]);

  async function handleSave() {
    if (!selectedFile || saving) return;
    const targetSkill = skillName;
    const run = beginSkillRun(targetSkill, "save");
    if (!run) return;
    const targetFile = selectedFile;
    const targetDir = dirPath;
    setSaving(true);
    setError(null);
    try {
      const ok = await run.client.writeSkillText(targetSkill, targetFile, content);
      if (!run.isCurrent()) return;
      if (ok === false) throw new Error("保存失败（路径可能非法或技能不存在）");
      if (onSaved) {
        setNotice(null);
        onSaved(`${targetSkill}/${targetFile} 已保存`);
      } else {
        setNotice(`已保存 ${targetFile}`);
      }
      await loadTree(targetSkill, targetDir);
    } catch (e) {
      run.apply(() => setError(`保存失败：${e instanceof Error ? e.message : String(e)}`));
    } finally {
      run.apply(() => setSaving(false));
    }
  }

  async function handleCreateEntry() {
    if (creatingBusy) return;
    const targetSkill = skillName;
    const run = beginSkillRun(targetSkill, "create");
    if (!run || !creatingKind) return;
    const validationErr = validateSkillEntryRelPath(creatingName, creatingKind);
    if (validationErr) {
      setError(validationErr);
      setNotice(null);
      return;
    }
    const targetDir = dirPath;
    const kind = creatingKind;
    const clean = creatingName.trim().replace(/^\/+|\/+$/g, "");
    const relPath = targetDir ? `${targetDir}/${clean}` : clean;
    setCreatingBusy(true);
    setError(null);
    setNotice(null);
    try {
      if (kind === "folder") {
        const ok = await run.client.createSkillFolder(targetSkill, relPath);
        if (!run.isCurrent()) return;
        if (!ok) throw new Error("创建目录失败（可能已存在或路径非法）");
        setNotice(`已新建目录：${relPath}`);
      } else {
        const ok = await run.client.writeSkillText(targetSkill, relPath, "");
        if (!run.isCurrent()) return;
        if (!ok) throw new Error("创建文件失败（路径可能非法或技能不存在）");
        setNotice(`已新建文件：${relPath}`);
        await openFile(targetSkill, relPath);
        if (!run.isCurrent()) return;
      }
      setCreatingKind(null);
      setCreatingName("");
      await loadTree(targetSkill, targetDir);
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setCreatingBusy(false));
    }
  }

  async function handleConfirmDelete() {
    if (!deleteTarget) return;
    const targetSkill = skillName;
    const run = beginSkillRun(targetSkill, "delete");
    if (!run) return;
    const target = deleteTarget;
    setError(null);
    try {
      const ok = await run.client.deleteSkillEntry(targetSkill, target.relPath);
      if (!ok) throw new Error("删除失败");
    } catch (e) {
      run.apply(() => {
        throw e;
      });
      return;
    }
    if (!run.isCurrent()) return;
    setDeleteTarget(null);
    setNotice(`已删除 ${target.relPath}`);
    const affectsSelected =
      selectedFile === target.relPath ||
      (target.isDir && selectedFile.startsWith(`${target.relPath}/`));
    if (affectsSelected) {
      scope.invalidateChannel("open");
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
      <StatusBanner error={error} notice={notice} onDismiss={() => { setError(null); setNotice(null); }} />

      <div className="grid grid-cols-1 gap-3 lg:grid-cols-[200px_minmax(0,1fr)]">
        <div className="flex h-[240px] flex-col rounded-mio-md border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 lg:h-[380px]">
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
              <span className="truncate font-mono text-mio-xs text-[var(--mio-text-muted)]">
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
              <TextInput
                autoFocus
                mono
                value={creatingName}
                onChange={(e) => setCreatingName(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === "Enter") void handleCreateEntry();
                  if (e.key === "Escape") {
                    e.preventDefault();
                    setCreatingKind(null);
                  }
                }}
                placeholder={creatingKind === "folder" ? "目录名" : "如 notes.md"}
                className="h-7 min-w-0 flex-1 px-2 text-mio-xs"
              />
              <Button
                size="sm"
                variant="primary"
                disabled={creatingBusy}
                onClick={() => void handleCreateEntry()}
              >
                建
              </Button>
            </div>
          )}

          <div className="min-h-0 flex-1 overflow-y-auto p-1.5">
            {loadingTree ? (
              <div className="py-6 text-center text-mio-sm text-[var(--mio-text-muted)]">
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
                      className="mio-pressable group flex items-center justify-between gap-1.5 rounded-mio-sm px-2 py-1 text-mio-sm"
                    >
                      <button
                        type="button"
                        onClick={openEntry}
                        className={`flex min-w-0 flex-1 cursor-pointer items-center gap-1.5 py-0.5 text-left ${
                          active
                            ? "font-semibold text-[var(--mio-accent)]"
                            : "text-[var(--mio-text)]"
                        }`}
                      >
                        {entry.isDir ? (
                          <AppIcons.Workspace className="h-3.5 w-3.5 shrink-0 text-[var(--mio-accent)]" />
                        ) : (
                          <AppIcons.Code className="h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)]" />
                        )}
                        <span className="truncate font-mono">{entry.name}</span>
                      </button>
                      {!isRootSkillMd && (
                        <IconButton
                          label={`删除 ${entry.name}`}
                          size="sm"
                          danger
                          onClick={() => setDeleteTarget(entry)}
                          className="h-7 w-7 opacity-75 group-hover:opacity-100"
                        >
                          <AppIcons.Delete className="h-3.5 w-3.5" />
                        </IconButton>
                      )}
                    </div>
                  );
                })}
              </div>
            )}
          </div>
        </div>

        <div className="flex h-[280px] flex-col gap-2 lg:h-[380px]">
          <div className="flex items-center justify-between gap-2 text-mio-xs text-[var(--mio-text-muted)]">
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
            mono className="min-h-0 flex-1 resize-none text-mio-sm leading-relaxed"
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
