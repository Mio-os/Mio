import { useEffect, useRef, useState } from "react";
import type { Assistant } from "@/api/types";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityIcon } from "@/designsystem/components/EntityIcon";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import {
  hasUploadedAssistantAvatar,
  invalidateAssistantAvatar,
  isDirectAvatarUrl,
  useAssistantAvatarMap,
} from "@/shared/media/assistantAvatar";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";

interface AssistantsSectionProps {
  createSignal: number;
}

/**
 * 设置分区：角色卡（清爽列表 + 右上角 `+` 弹窗新建 + 点击项弹窗编辑）。
 */
export function AssistantsSection({ createSignal }: AssistantsSectionProps) {
  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const [list, setList] = useState<Assistant[]>([]);
  const [draft, setDraft] = useState<Assistant | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<Assistant | null>(null);
  const [avatarPreviewUrl, setAvatarPreviewUrl] = useState<string | null>(null);
  const [uploadingAvatar, setUploadingAvatar] = useState(false);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const avatarMap = useAssistantAvatarMap(client, activeNodeId, list);

  async function reload() {
    if (!client) return;
    const data = await client.listAssistants();
    setList(data);
    useChatStore.setState({ assistants: data });
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setDraft({
        id: `a-${Date.now()}`,
        name: "新角色卡",
        avatar: "",
        description: "",
        personality: "",
        scenario: "",
        firstMessage: "",
        mesExamples: "",
      });
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  useEffect(() => {
    if (!client || !draft || !hasUploadedAssistantAvatar(draft.avatar)) {
      setAvatarPreviewUrl(null);
      return;
    }
    if (isDirectAvatarUrl(draft.avatar)) {
      setAvatarPreviewUrl(draft.avatar);
      return;
    }
    let cancelled = false;
    let objUrl: string | null = null;
    client
      .fetchAssistantAvatarBlob(draft.id)
      .then((blob) => {
        if (cancelled) return;
        objUrl = URL.createObjectURL(blob);
        setAvatarPreviewUrl(objUrl);
      })
      .catch(() => {
        if (!cancelled) setAvatarPreviewUrl(null);
      });
    return () => {
      cancelled = true;
      if (objUrl) URL.revokeObjectURL(objUrl);
    };
  }, [client, draft?.id, draft?.avatar]);

  if (!client) return <DisconnectedCard />;

  async function handleUploadAvatar(file: File) {
    if (!client || !draft) return;
    setUploadingAvatar(true);
    setError(null);
    try {
      const ext = file.name.split(".").pop()?.toLowerCase() || "jpg";
      const savedPath = await client.uploadAssistantAvatar(draft.id, ext, file);
      invalidateAssistantAvatar(activeNodeId, draft.id);
      const localPreview = URL.createObjectURL(file);
      setAvatarPreviewUrl(localPreview);
      setDraft({ ...draft, avatar: savedPath });
      setNotice("角色头像已上传，点击「保存角色卡」生效");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setUploadingAvatar(false);
    }
  }

  async function handleSave() {
    if (!client || !draft) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await client.upsertAssistant(draft);
      setDraft(null);
      await reload();
      setNotice("角色卡已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleCopy(id: string) {
    if (!client) return;
    setBusy(true);
    try {
      await client.copyAssistant(id);
      await reload();
      setNotice("已复制角色卡");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <CardGroup title={`角色卡（${list.length}）`} padding="list" divided>
        {list.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          list.map((a) => (
            <ListRow
              key={a.id}
              appearance="grouped"
              stopTrailingPropagation
              onClick={() => setDraft({ ...a })}
              leading={
                <EntityIcon
                  name={a.name || "A"}
                  image={avatarMap[a.id]}
                  size={34}
                  shape="circle"
                />
              }
              title={a.name || a.id}
              subtitle={a.description || undefined}
              trailing={
                <>
                  <IconButton label="复制角色卡" size="sm" onClick={() => void handleCopy(a.id)}>
                    <AppIcons.Copy className="h-3.5 w-3.5" />
                  </IconButton>
                  <IconButton
                    label="删除角色卡"
                    size="sm"
                    danger
                    onClick={() => setDeleteTarget(a)}
                  >
                    <AppIcons.Delete className="h-3.5 w-3.5" />
                  </IconButton>
                </>
              }
            />
          ))
        )}
      </CardGroup>

      <ModalDialog open={draft !== null} onClose={() => setDraft(null)} maxWidthClass="max-w-[540px]">
        {draft && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="text-[15px] font-semibold text-[var(--mio-text)]">
                {list.some((x) => x.id === draft.id) ? "编辑角色卡" : "新建角色卡"}
              </span>
              <IconButton label="关闭" size="sm" onClick={() => setDraft(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="flex max-h-[72vh] flex-col gap-3 overflow-y-auto p-5">
              <div className="flex items-center justify-between gap-3 rounded-[12px] border border-[var(--mio-border)]/65 p-3">
                <div className="flex items-center gap-3">
                  <EntityIcon
                    name={draft.name || "A"}
                    image={avatarPreviewUrl || undefined}
                    size={44}
                    shape="circle"
                  />
                  <div className="text-[12px] text-[var(--mio-text-muted)]">
                    {hasUploadedAssistantAvatar(draft.avatar)
                      ? "已配置角色头像"
                      : "未配置头像（默认首字徽章）"}
                  </div>
                </div>
                <div className="flex items-center gap-1.5">
                  <label className={GHOST_BTN_CLS}>
                    <span>{uploadingAvatar ? "上传中…" : "上传头像"}</span>
                    <input
                      type="file"
                      accept="image/*"
                      disabled={uploadingAvatar}
                      className="hidden"
                      onChange={(e) => {
                        const f = e.target.files?.[0];
                        if (f) void handleUploadAvatar(f);
                        e.target.value = "";
                      }}
                    />
                  </label>
                  {hasUploadedAssistantAvatar(draft.avatar) && (
                    <button
                      type="button"
                      onClick={() => {
                        setDraft({ ...draft, avatar: "" });
                        setAvatarPreviewUrl(null);
                      }}
                      className={GHOST_BTN_CLS}
                    >
                      清除
                    </button>
                  )}
                </div>
              </div>
              <FieldLabel label="角色名称">
                <input
                  autoFocus
                  value={draft.name}
                  onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                  className={FIELD_CLS}
                />
              </FieldLabel>
              <FieldLabel label="简介与设定">
                <textarea
                  rows={3}
                  value={draft.description}
                  onChange={(e) => setDraft({ ...draft, description: e.target.value })}
                  className={`${FIELD_CLS} resize-y`}
                />
              </FieldLabel>
              <FieldLabel label="性格特征">
                <textarea
                  rows={2}
                  value={draft.personality ?? ""}
                  onChange={(e) => setDraft({ ...draft, personality: e.target.value })}
                  className={`${FIELD_CLS} resize-y`}
                />
              </FieldLabel>
              <FieldLabel label="场景背景">
                <textarea
                  rows={2}
                  value={draft.scenario ?? ""}
                  onChange={(e) => setDraft({ ...draft, scenario: e.target.value })}
                  className={`${FIELD_CLS} resize-y`}
                />
              </FieldLabel>
              <FieldLabel label="开场白">
                <textarea
                  rows={2}
                  value={draft.firstMessage ?? ""}
                  onChange={(e) => setDraft({ ...draft, firstMessage: e.target.value })}
                  className={`${FIELD_CLS} resize-y`}
                />
              </FieldLabel>
              <FieldLabel label="对话示例">
                <textarea
                  rows={3}
                  value={draft.mesExamples ?? ""}
                  onChange={(e) => setDraft({ ...draft, mesExamples: e.target.value })}
                  placeholder="可选，用于引导角色的说话风格"
                  className={`${FIELD_CLS} resize-y`}
                />
              </FieldLabel>
              <div className="flex flex-col gap-2">
                <div className="flex items-center justify-between">
                  <span className="text-[12px] text-[var(--mio-text-muted)]">
                    备用开场白（{(draft.alternateGreetings ?? []).length}）
                  </span>
                  <button
                    type="button"
                    onClick={() =>
                      setDraft({
                        ...draft,
                        alternateGreetings: [...(draft.alternateGreetings ?? []), ""],
                      })
                    }
                    className={GHOST_BTN_CLS}
                  >
                    + 添加备用开场白
                  </button>
                </div>
                {(draft.alternateGreetings ?? []).map((greet, idx) => (
                  <div key={idx} className="flex items-start gap-2">
                    <textarea
                      rows={2}
                      value={greet}
                      onChange={(e) => {
                        const listNext = [...(draft.alternateGreetings ?? [])];
                        listNext[idx] = e.target.value;
                        setDraft({ ...draft, alternateGreetings: listNext });
                      }}
                      placeholder={`备用开场白 #${idx + 1}`}
                      className={`${FIELD_CLS} flex-1 resize-y`}
                    />
                    <IconButton
                      label="移除备用开场白"
                      size="sm"
                      danger
                      onClick={() =>
                        setDraft({
                          ...draft,
                          alternateGreetings: (draft.alternateGreetings ?? []).filter((_, i) => i !== idx),
                        })
                      }
                    >
                      <AppIcons.Delete className="h-3.5 w-3.5" />
                    </IconButton>
                  </div>
                ))}
              </div>
              <div className="flex justify-end gap-2 pt-1">
                <button type="button" onClick={() => setDraft(null)} className={GHOST_BTN_CLS}>
                  取消
                </button>
                <button type="button" disabled={busy} onClick={() => void handleSave()} className={PRIMARY_BTN_CLS}>
                  保存角色卡
                </button>
              </div>
            </div>
          </>
        )}
      </ModalDialog>

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除角色卡？"
        description={
          deleteTarget
            ? `确定删除角色卡「${deleteTarget.name || deleteTarget.id}」？此操作不可撤销。`
            : undefined
        }
        confirmLabel="删除"
        danger
        busy={busy}
        onClose={() => setDeleteTarget(null)}
        onConfirm={async () => {
          if (!client || !deleteTarget) return;
          setBusy(true);
          try {
            await client.deleteAssistant(deleteTarget.id);
            setDeleteTarget(null);
            await reload();
            setNotice("角色卡已删除");
          } catch (e) {
            setError(e instanceof Error ? e.message : String(e));
          } finally {
            setBusy(false);
          }
        }}
      />
    </div>
  );
}
