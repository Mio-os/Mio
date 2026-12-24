import { useEffect, useRef, useState } from "react";
import { useShallow } from "zustand/react/shallow";
import type { MemoryCategory, MemoryFile, TavernPreset } from "@/api/configTypes";
import type { SessionConfig } from "@/api/types";
import {
  AppIcons,
  Button,
  CardGroup,
  ConfirmDialog,
  EmptyState,
  FieldLabel,
  IconButton,
  ListRow,
  SegmentedPill,
  Select,
  TactileSwitch,
  TextArea,
  TextInput,
  type SegmentedOption,
} from "@/designsystem";
import { ModelSelect, useClientScope } from "@/shared";
import { resolveEffectiveSessionConfig, useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

const CAT_OPTS: readonly SegmentedOption<MemoryCategory>[] = [
  { value: "PROFILE", label: "工作区画像" },
  { value: "COMPREHENSIVE", label: "工作区综合记忆" },
];

interface SessionMemoryTabProps {
  workspaceId: string;
  workspaceName: string;
  onStatus: (notice: string | null, error?: string | null) => void;
}

/**
 * 会话配置盒 → 当前工作区记忆页：
 * 严格隔离在当前工作区（`WORKSPACE`），不与全局设置中的全局记忆混淆。
 */
export function SessionMemoryTab({
  workspaceId,
  workspaceName,
  onStatus,
}: SessionMemoryTabProps) {
  const client = useNodeStore((s) => s.client);
  const clientScope = useClientScope(client);
  const chat = useChatStore(
    useShallow((s) => ({
      activeSessionId: s.activeSessionId,
      activeWorkspaceId: s.activeWorkspaceId,
      sessions: s.sessions,
      activeSubagents: s.activeSubagents,
      viewedSubagent: s.viewedSubagent,
      globalConfig: s.globalConfig,
      workspaceConfigs: s.workspaceConfigs,
      draftConfigByWorkspace: s.draftConfigByWorkspace,
      models: s.models,
      updateSessionConfig: s.updateSessionConfig,
    })),
  );
  const effectiveCfg = resolveEffectiveSessionConfig(chat);

  const [category, setCategory] = useState<MemoryCategory>("PROFILE");
  const [files, setFiles] = useState<MemoryFile[]>([]);
  const [presets, setPresets] = useState<TavernPreset[]>([]);
  const [creating, setCreating] = useState(false);
  const [newName, setNewName] = useState("");
  const [editing, setEditing] = useState<{ name: string; content: string } | null>(null);
  const [saving, setSaving] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<MemoryFile | null>(null);
  const [deleting, setDeleting] = useState(false);
  const activeClientRef = useRef(client);
  const mountedRef = useRef(true);

  useEffect(() => {
    activeClientRef.current = client;
  }, [client]);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  const effectiveWorkspaceId = workspaceId || "default";
  const scope = { type: "WORKSPACE" as const, id: effectiveWorkspaceId };
  const chatModels = chat.models.filter((m) => m.type === "CHAT");

  async function reload() {
    const run = clientScope.beginChannel("memory");
    if (!run) return;
    const targetScope = { type: "WORKSPACE" as const, id: effectiveWorkspaceId };
    const targetCategory = category;
    const res = await run.awaitCurrent(run.client.listMemoryFiles(targetScope));
    if (!res.ok) return;
    run.apply(() => {
      setFiles(res.value.filter((f) => f.category === targetCategory));
    });
  }

  useEffect(() => {
    clientScope.invalidateChannel("memory");
    clientScope.invalidateChannel("presets");
    setFiles([]);
    setPresets([]);
    setEditing(null);
    setSaving(false);
    setCreating(false);
    setNewName("");
    setDeleteTarget(null);
    setDeleting(false);
  }, [client, clientScope]);

  useEffect(() => {
    clientScope.invalidateChannel("save");
    clientScope.invalidateChannel("delete");
    clientScope.invalidateChannel("pin");
    setEditing(null);
    setCreating(false);
    setDeleteTarget(null);
    setSaving(false);
    setDeleting(false);
    const run = clientScope.beginChannel("memory");
    if (!run) {
      setFiles([]);
      return () => {
        clientScope.invalidateChannel("memory");
        clientScope.invalidateChannel("save");
        clientScope.invalidateChannel("delete");
        clientScope.invalidateChannel("pin");
      };
    }
    setFiles([]);
    const targetScope = { type: "WORKSPACE" as const, id: effectiveWorkspaceId };
    const targetCategory = category;
    run.client
      .listMemoryFiles(targetScope)
      .then((all) => {
        run.apply(() => setFiles(all.filter((f) => f.category === targetCategory)));
      })
      .catch((e) => {
        run.apply(() => onStatus(null, e instanceof Error ? e.message : String(e)));
      });
    return () => {
      clientScope.invalidateChannel("memory");
      clientScope.invalidateChannel("save");
      clientScope.invalidateChannel("delete");
      clientScope.invalidateChannel("pin");
    };
  }, [client, clientScope, effectiveWorkspaceId, category]);

  useEffect(() => {
    const run = clientScope.beginChannel("presets");
    if (!run) return;
    run.client
      .listPresets()
      .then((list) => {
        run.apply(() => setPresets(list));
      })
      .catch((e) => {
        run.apply(() => onStatus(null, e instanceof Error ? e.message : String(e)));
      });
    return () => {
      clientScope.invalidateChannel("presets");
    };
  }, [client, clientScope]);

  async function handleCreate() {
    if (saving || !newName.trim()) return;
    const run = clientScope.beginChannel("save");
    if (!run) {
      onStatus(null, "当前未连接到服务器节点，无法新建工作区记忆");
      return;
    }
    const name = newName.trim();
    const targetScope = { type: "WORKSPACE" as const, id: effectiveWorkspaceId };
    const targetCategory = category;
    setSaving(true);
    onStatus(null, null);
    try {
      await run.client.writeMemoryFile(targetScope, targetCategory, name, "");
      if (!run.isCurrent()) return;
      setNewName("");
      setCreating(false);
      await reload();
      run.apply(() => onStatus(`已新建工作区记忆：${name}`));
    } catch (e) {
      run.apply(() => onStatus(null, e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setSaving(false));
    }
  }

  async function handleSaveEdit() {
    if (saving || !editing) return;
    const run = clientScope.beginChannel("save");
    if (!run) {
      onStatus(null, "当前未连接到服务器节点，无法保存工作区记忆");
      return;
    }
    const targetScope = { type: "WORKSPACE" as const, id: effectiveWorkspaceId };
    const targetCategory = category;
    const targetEdit = editing;
    setSaving(true);
    onStatus(null, null);
    try {
      await run.client.writeMemoryFile(targetScope, targetCategory, targetEdit.name, targetEdit.content);
      if (!run.isCurrent()) return;
      setEditing(null);
      await reload();
      run.apply(() => onStatus("工作区记忆已保存"));
    } catch (e) {
      run.apply(() => onStatus(null, e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setSaving(false));
    }
  }

  async function applyConfig(patch: Partial<SessionConfig>, fallbackError = "保存记忆配置失败") {
    const startClient = client;
    const startSessionId = useChatStore.getState().activeSessionId;
    if (startSessionId && !startClient) {
      onStatus(null, "当前未连接到服务器节点，无法保存记忆配置");
      return;
    }
    onStatus(null, null);
    const saved = await chat.updateSessionConfig(startClient, patch);
    if (
      !mountedRef.current ||
      activeClientRef.current !== startClient ||
      useNodeStore.getState().client !== startClient ||
      useChatStore.getState().activeSessionId !== startSessionId
    ) {
      return;
    }
    if (!saved) {
      onStatus(null, useChatStore.getState().bannerError || fallbackError);
    }
  }

  async function handleConfirmDelete() {
    if (deleting || !deleteTarget) return;
    const run = clientScope.beginChannel("delete");
    if (!run) {
      throw new Error("当前未连接到服务器节点，无法删除工作区记忆");
    }
    const targetScope = { type: "WORKSPACE" as const, id: effectiveWorkspaceId };
    const targetCategory = category;
    const targetName = deleteTarget.name;
    setDeleting(true);
    try {
      try {
        await run.client.deleteMemoryFile(targetScope, targetCategory, targetName);
      } catch (e) {
        if (!run.isCurrent()) return;
        throw e;
      }
      if (!run.isCurrent()) return;
      setDeleteTarget(null);
      try {
        await reload();
        run.apply(() => onStatus("记忆文件已删除"));
      } catch (e) {
        run.apply(() => onStatus(null, e instanceof Error ? e.message : String(e)));
      }
    } finally {
      run.apply(() => setDeleting(false));
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <CardGroup title="提取策略" variant="inset" bodyClassName="flex flex-col gap-3">
        <div className="flex items-center justify-between gap-3">
          <div className="min-w-0">
            <div className="text-mio-base font-medium text-[var(--mio-text)]">本会话每轮自动提取记忆</div>
            <div className="text-mio-xs text-[var(--mio-text-muted)]">
              归属工作区：{workspaceName || "默认工作区"}
            </div>
          </div>
          <TactileSwitch
            checked={effectiveCfg.memoryAutoExtract ?? false}
            onChange={(v) => void applyConfig({ memoryAutoExtract: v })}
            label="每轮自动提取记忆"
          />
        </div>
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <FieldLabel label="提取模型">
            <ModelSelect
              models={chatModels}
              value={effectiveCfg.memoryExtractModelId ?? ""}
              emptyOption={{ value: "", label: "跟随当前聊天模型" }}
              onValueChange={(v) => void applyConfig({ memoryExtractModelId: v })}
            />
          </FieldLabel>
          <FieldLabel label="提取预设">
            <Select
              value={effectiveCfg.memoryExtractPresetId ?? ""}
              onChange={(e) => void applyConfig({ memoryExtractPresetId: e.target.value })}
            >
              <option value="">跟随默认提取预设</option>
              {presets.map((p) => (
                <option key={p.id} value={p.id}>
                  {p.name || p.id}
                </option>
              ))}
            </Select>
          </FieldLabel>
        </div>
      </CardGroup>

      <div className="flex flex-wrap items-center justify-between gap-2">
        <SegmentedPill value={category} options={CAT_OPTS} onChange={setCategory} size="sm" />
        <Button
          onClick={() => setCreating((v) => !v)}
          variant="primary"
        >
          <AppIcons.Add className="h-3.5 w-3.5" />
          <span>新建记忆</span>
        </Button>
      </div>

      {creating && (
        <CardGroup variant="inset" bodyClassName="flex items-end gap-2">
          <div className="flex-1">
            <FieldLabel label="记忆文件名">
              <TextInput
                autoFocus
                value={newName}
                onChange={(e) => setNewName(e.target.value)}
                onKeyDown={(e) => e.key === "Enter" && void handleCreate()}
                placeholder="如：project-notes.md"
              />
            </FieldLabel>
          </div>
          <Button onClick={() => setCreating(false)} variant="secondary">
            取消
          </Button>
          <Button
            disabled={saving || !newName.trim()}
            onClick={() => void handleCreate()}
            variant="primary"
          >
            {saving ? "创建中…" : "创建"}
          </Button>
        </CardGroup>
      )}

      {editing ? (
        <CardGroup
          title={editing.name}
          variant="inset"
          titleAction={
            <Button onClick={() => setEditing(null)} variant="secondary">
              返回列表
            </Button>
          }
          bodyClassName="flex flex-col gap-3"
        >
          <TextArea
            rows={10}
            value={editing.content}
            onChange={(e) => setEditing({ ...editing, content: e.target.value })}
            mono
          />
          <div className="flex justify-end gap-2">
            <Button onClick={() => setEditing(null)} variant="secondary">
              取消
            </Button>
            <Button disabled={saving} onClick={() => void handleSaveEdit()} variant="primary">
              {saving ? "保存中…" : "保存"}
            </Button>
          </div>
        </CardGroup>
      ) : (
        <CardGroup
          title={`记忆文件（${files.length}）`}
          variant="inset"
          padding="list"
          divided
        >
          {files.length === 0 ? (
            <EmptyState className="py-7" />
          ) : (
            files.map((f) => (
              <ListRow
                key={f.name}
                appearance="grouped"
                stopTrailingPropagation
                onClick={() => setEditing({ name: f.name, content: f.content })}
                leading={<AppIcons.Memory className="h-4 w-4 text-[var(--mio-accent)]" />}
                title={f.name}
                subtitle={f.content || undefined}
                trailing={
                  <>
                    <IconButton
                      label={f.pinned ? "取消常驻" : "设为常驻"}
                      size="sm"
                      onClick={() => {
                        const run = clientScope.beginChannel("pin");
                        if (!run) {
                          onStatus(null, "当前未连接到服务器节点，无法更新记忆常驻状态");
                          return;
                        }
                        onStatus(null, null);
                        void run.client
                          .setMemoryPinned(scope, category, f.name, !f.pinned)
                          .then(() => (run.isCurrent() ? reload() : undefined))
                          .catch((e) =>
                            run.apply(() => onStatus(null, e instanceof Error ? e.message : String(e))),
                          );
                      }}
                    >
                      {f.pinned ? (
                        <AppIcons.Pin className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
                      ) : (
                        <AppIcons.Unpin className="h-3.5 w-3.5" />
                      )}
                    </IconButton>
                    <IconButton
                      label="删除记忆"
                      size="sm"
                      danger
                      onClick={() => setDeleteTarget(f)}
                    >
                      <AppIcons.Delete className="h-3.5 w-3.5" />
                    </IconButton>
                  </>
                }
              />
            ))
          )}
        </CardGroup>
      )}

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除工作区记忆？"
        description={
          deleteTarget
            ? `确定删除记忆文件「${deleteTarget.name}」？此操作不可撤销。`
            : undefined
        }
        confirmLabel="删除"
        danger
        busy={deleting}
        onClose={() => setDeleteTarget(null)}
        onConfirm={handleConfirmDelete}
      />
    </div>
  );
}
