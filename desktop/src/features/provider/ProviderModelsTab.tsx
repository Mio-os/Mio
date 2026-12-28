import { useMemo, useState } from "react";
import type { ModelInfo, ModelType } from "@/api/types";
import {
  AppIcons,
  Button,
  ConfirmDialog,
  EmptyState,
  IconButton,
  ListRow,
  ModelBrandIcon,
  OptionRow,
  Select,
  TextInput,
} from "@/designsystem";
import { GENERAL_MODEL_TYPES, MODEL_TYPE_LABELS } from "./providerModelHelpers";

interface ProviderModelsTabProps {
  models: ModelInfo[];
  remoteModels: ModelInfo[];
  pickerOpen: boolean;
  busy: boolean;
  onClosePicker: () => void;
  onFetchRemote: () => void;
  onToggleRemote: (rm: ModelInfo) => void;
  onAddModel: (wireId: string, name: string, type: ModelType) => Promise<boolean | void>;
  onEditModel: (model: ModelInfo) => void;
  onDeleteModel: (modelId: string) => void;
}

/**
 * 提供商右侧「模型列表」页签：
 * 远端模型搜索勾选 + 手动新增（仅通用 4 类型：聊天 / 嵌入 / 图像 / 重排）+ 点击模型进入完整参数与思考映射编辑。
 */
export function ProviderModelsTab({
  models,
  remoteModels,
  pickerOpen,
  busy,
  onClosePicker,
  onFetchRemote,
  onToggleRemote,
  onAddModel,
  onEditModel,
  onDeleteModel,
}: ProviderModelsTabProps) {
  const [remoteSearch, setRemoteSearch] = useState("");
  const [newWireId, setNewWireId] = useState("");
  const [newModelName, setNewModelName] = useState("");
  const [newModelType, setNewModelType] = useState<ModelType>("CHAT");
  const [deleteTarget, setDeleteTarget] = useState<ModelInfo | null>(null);

  const addedWireSet = useMemo(() => new Set(models.map((m) => m.wireId)), [models]);

  const filteredRemote = useMemo(() => {
    const q = remoteSearch.trim().toLowerCase();
    if (!q) return remoteModels;
    return remoteModels.filter(
      (rm) => rm.wireId.toLowerCase().includes(q) || (rm.name || "").toLowerCase().includes(q),
    );
  }, [remoteModels, remoteSearch]);

  async function handleManualAdd() {
    if (!newWireId.trim()) return;
    const ok = await onAddModel(newWireId.trim(), newModelName.trim(), newModelType);
    if (ok !== false) {
      setNewWireId("");
      setNewModelName("");
    }
  }

  return (
    <div className="flex flex-col gap-3.5">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="text-mio-sm font-semibold text-[var(--mio-text)]">
          已添加模型（{models.length}）· 点击任意模型可编辑参数与思考映射
        </span>
        <Button disabled={busy} onClick={onFetchRemote} variant="primary">
          <AppIcons.Refresh className={`h-3.5 w-3.5 ${busy ? "animate-spin" : ""}`} />
          <span>{busy ? "获取中…" : "获取远端模型"}</span>
        </Button>
      </div>

      {pickerOpen && (
        <div className="flex flex-col gap-2.5 rounded-mio-md border-mio-hairline border-[var(--mio-accent)]/35 bg-[var(--mio-surface-container)]/45 p-3">
          <div className="flex items-center justify-between gap-2">
            <div className="relative flex-1">
              <TextInput
                value={remoteSearch}
                onChange={(e) => setRemoteSearch(e.target.value)}
                placeholder={`搜索远端模型（共 ${remoteModels.length} 个）`}
                className="pl-8"
              />
              <AppIcons.Search className="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-[var(--mio-text-muted)]" />
            </div>
            <IconButton label="收起远端列表" size="sm" onClick={onClosePicker}>
              <AppIcons.Close className="h-3.5 w-3.5" />
            </IconButton>
          </div>

          {filteredRemote.length === 0 ? (
            <EmptyState className="py-5" />
          ) : (
            <div className="flex max-h-[220px] flex-col gap-0.5 overflow-y-auto pr-1">
              {filteredRemote.map((rm) => {
                const added = addedWireSet.has(rm.wireId);
                const display = rm.name && rm.name !== rm.wireId ? rm.name : rm.wireId;
                return (
                  <OptionRow
                    key={rm.wireId}
                    disabled={busy}
                    selected={added}
                    showSelectedCheck={false}
                    leading={<ModelBrandIcon wireId={rm.wireId} name={display} className="h-4 w-4 shrink-0" />}
                    title={display}
                    subtitle={display !== rm.wireId ? rm.wireId : undefined}
                    subtitleMono
                    trailing={
                      <span
                        className={`shrink-0 text-mio-xs font-medium ${
                          added ? "text-[var(--mio-accent)]" : "text-[var(--mio-text-muted)]"
                        }`}
                      >
                        {added ? "已添加" : "+ 添加"}
                      </span>
                    }
                    onClick={() => onToggleRemote(rm)}
                  />
                );
              })}
            </div>
          )}
        </div>
      )}

      {/* 手动添加模型（仅 4 种通用类型：聊天 / 嵌入 / 图像 / 重排） */}
      <div className="grid grid-cols-1 gap-2 sm:grid-cols-2 xl:grid-cols-[minmax(0,1.25fr)_minmax(0,1fr)_96px_auto]">
        <TextInput
          value={newWireId}
          onChange={(e) => setNewWireId(e.target.value)}
          placeholder="模型 ID"
          mono
        />
        <TextInput
          value={newModelName}
          onChange={(e) => setNewModelName(e.target.value)}
          placeholder="显示名（可选）"
        />
        <Select
          value={newModelType}
          onChange={(e) => setNewModelType(e.target.value as ModelType)}
        >
          {GENERAL_MODEL_TYPES.map((t) => (
            <option key={t} value={t}>
              {MODEL_TYPE_LABELS[t]}
            </option>
          ))}
        </Select>
        <Button
          disabled={busy || !newWireId.trim()}
          onClick={() => void handleManualAdd()}
          variant="primary"
        >
          添加
        </Button>
      </div>

      {/* 已添加模型列表（单层发丝分隔列表，告别逐行套框；点击行直接打开完整编辑页） */}
      {models.length === 0 ? (
        <EmptyState className="py-6" />
      ) : (
        <div className="divide-y-mio-hairline divide-[var(--mio-hairline)] overflow-hidden rounded-mio-md border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] p-1">
          {models.map((m) => {
            const typeLabel = MODEL_TYPE_LABELS[m.type as ModelType] ?? String(m.type);
            const paramHints: string[] = [];
            if (m.contextTokens && m.contextTokens > 0) {
              paramHints.push(`${Math.round(m.contextTokens / 1000)}K`);
            }
            if (m.temperature !== null && m.temperature !== undefined) {
              paramHints.push(`T=${m.temperature}`);
            }
            if (m.thinking) paramHints.push("自定义思考");
            return (
              <ListRow
                key={m.id}
                appearance="grouped"
                stopTrailingPropagation
                onClick={() => onEditModel(m)}
                leading={<ModelBrandIcon wireId={m.wireId} name={m.name} className="h-4 w-4 shrink-0" />}
                title={m.name || m.wireId}
                subtitle={
                  <span className="font-mono">
                    {m.wireId}
                    {paramHints.length > 0 ? ` · ${paramHints.join(" · ")}` : ""}
                  </span>
                }
                trailing={
                  <>
                    <span className="rounded-mio-pill bg-[var(--mio-surface-container)] px-2 py-0.5 text-mio-2xs text-[var(--mio-text-muted)]">
                      {typeLabel}
                    </span>
                    <IconButton label="编辑模型参数" size="sm" onClick={() => onEditModel(m)}>
                      <AppIcons.Edit className="h-3.5 w-3.5" />
                    </IconButton>
                    <IconButton
                      label="删除模型"
                      size="sm"
                      danger
                      onClick={() => setDeleteTarget(m)}
                    >
                      <AppIcons.Delete className="h-3.5 w-3.5" />
                    </IconButton>
                  </>
                }
              />
            );
          })}
        </div>
      )}

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除模型？"
        description={
          deleteTarget
            ? `确定从该提供商移除模型「${deleteTarget.name || deleteTarget.wireId}」？`
            : undefined
        }
        confirmLabel="删除"
        danger
        busy={busy}
        onClose={() => setDeleteTarget(null)}
        onConfirm={() => {
          if (!deleteTarget) return;
          const id = deleteTarget.id;
          setDeleteTarget(null);
          onDeleteModel(id);
        }}
      />
    </div>
  );
}
