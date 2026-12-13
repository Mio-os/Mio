import { useEffect, useRef, useState } from "react";
import type { Assistant } from "@/api/types";
import {
  CardGroup,
  ConfirmDialog,
  DANGER_BTN_CLS,
  DetailPanelHeader,
  EmptyState,
  EntityIcon,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  IconButton,
  ListRow,
  MasterDetailLayout,
  PRIMARY_BTN_CLS,
  SegmentedPill,
  StatusBanner,
  type SegmentedOption,
} from "@/designsystem";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import {
  hasUploadedAssistantAvatar,
  invalidateAssistantAvatar,
  isDirectAvatarUrl,
  useAssistantAvatarMap,
} from "@/shared/media/assistantAvatar";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

type AssistantDetailTab = "profile" | "greetings";

const ASSISTANT_TABS: readonly SegmentedOption<AssistantDetailTab>[] = [
  { value: "profile", label: "基本与人设" },
  { value: "greetings", label: "开场白与示例" },
];

interface AssistantsSectionProps {
  createSignal: number;
}

/**
 * 服务配置 · 助手（独立模块 `features/assistant`，主从双栏 + 右侧分段原位编辑，彻底取消编辑弹窗）：
 * 左侧纯展示助手列表；右侧顶栏分段切换「基本与人设 / 开场白与示例」，告别超长单卡与模态弹窗。
 */
export function AssistantsSection({ createSignal }: AssistantsSectionProps) {
  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const [list, setList] = useState<Assistant[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [draft, setDraft] = useState<Assistant | null>(null);
  const [detailTab, setDetailTab] = useState<AssistantDetailTab>("profile");
  const [deleteTarget, setDeleteTarget] = useState<Assistant | null>(null);
  const [avatarPreviewUrl, setAvatarPreviewUrl] = useState<string | null>(null);
  const [uploadingAvatar, setUploadingAvatar] = useState(false);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const avatarMap = useAssistantAvatarMap(client, activeNodeId, list);

  async function reload(preferId?: string | null) {
    if (!client) return;
    const data = await client.listAssistants();
    setList(data);
    useChatStore.setState({ assistants: data });
    const nextId = preferId === undefined ? selectedId : preferId;
    const matched = data.find((a) => a.id === nextId) ?? data[0] ?? null;
    if (matched) {
      setSelectedId(matched.id);
      setDraft({
        ...matched,
        alternateGreetings: [...(matched.alternateGreetings ?? [])],
      });
    } else {
      setSelectedId(null);
      setDraft(null);
    }
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      const fresh: Assistant = {
        id: `a-${Date.now()}`,
        name: "新助手",
        avatar: "",
        description: "",
        personality: "",
        scenario: "",
        firstMessage: "",
        mesExamples: "",
        alternateGreetings: [],
      };
      setSelectedId(fresh.id);
      setDraft(fresh);
      setDetailTab("profile");
      setNotice(null);
      setError(null);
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

  const isSaved = Boolean(draft && list.some((x) => x.id === draft.id));

  function selectAssistant(a: Assistant) {
    setSelectedId(a.id);
    setDraft({ ...a, alternateGreetings: [...(a.alternateGreetings ?? [])] });
    setNotice(null);
    setError(null);
  }

  async function handleUploadAvatar(file: File) {
    if (!client || !draft) return;
    setUploadingAvatar(true);
    setError(null);
    try {
      const ext = file.name.split(".").pop()?.toLowerCase() || "jpg";
      const savedPath = await client.uploadAssistantAvatar(draft.id, ext, file);
      invalidateAssistantAvatar(activeNodeId, draft.id);
      setDraft({ ...draft, avatar: savedPath });
      setNotice("头像已上传，点击「保存助手」生效");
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
      const saved = await client.upsertAssistant(draft);
      await reload(saved.id || draft.id);
      setNotice("助手已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  async function handleCopy(id: string) {
    if (!client) return;
    setBusy(true);
    setError(null);
    try {
      const copied = await client.copyAssistant(id);
      await reload(copied?.id ?? id);
      setNotice("已复制助手");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner error={error} notice={notice} />

      <MasterDetailLayout
        listTitle={`助手（${list.length}）`}
        listEmpty={list.length === 0}
        listContent={list.map((a) => (
          <ListRow
            key={a.id}
            appearance="grouped"
            active={draft?.id === a.id}
            onClick={() => selectAssistant(a)}
            leading={
              <EntityIcon
                name={a.name || "A"}
                image={avatarMap[a.id]}
                size={32}
                shape="circle"
              />
            }
            title={a.name || a.id}
            subtitle={a.description || undefined}
          />
        ))}
        detailContent={
          !draft ? (
            <CardGroup title="助手详情">
              <EmptyState className="py-10" />
            </CardGroup>
          ) : (
            <CardGroup bodyClassName="flex flex-col gap-4">
              <DetailPanelHeader
                leading={
                  <EntityIcon
                    name={draft.name || "A"}
                    image={avatarPreviewUrl || undefined}
                    size={40}
                    shape="circle"
                  />
                }
                title={draft.name.trim() || "新建助手"}
                subtitle={isSaved ? draft.id : "未保存草稿"}
                actions={
                  <>
                    <SegmentedPill
                      value={detailTab}
                      options={ASSISTANT_TABS}
                      onChange={setDetailTab}
                      size="sm"
                    />
                    {isSaved && (
                      <IconButton
                        label="复制助手"
                        size="sm"
                        onClick={() => void handleCopy(draft.id)}
                      >
                        <AppIcons.Copy className="h-3.5 w-3.5" />
                      </IconButton>
                    )}
                  </>
                }
              />

              {detailTab === "profile" ? (
                <div className="flex flex-col gap-3.5">
                  <div className="flex flex-wrap items-center justify-between gap-3 rounded-[12px] border border-[var(--mio-border)]/65 bg-[var(--mio-surface-container)]/30 p-3">
                    <div className="flex items-center gap-3">
                      <EntityIcon
                        name={draft.name || "A"}
                        image={avatarPreviewUrl || undefined}
                        size={42}
                        shape="circle"
                      />
                      <span className="text-[12px] text-[var(--mio-text-muted)]">
                        {hasUploadedAssistantAvatar(draft.avatar)
                          ? "已配置助手头像"
                          : "未配置头像（默认首字徽章）"}
                      </span>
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

                  <FieldLabel label="助手名称">
                    <input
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
                </div>
              ) : (
                <div className="flex flex-col gap-3.5">
                  <FieldLabel label="主开场白">
                    <textarea
                      rows={3}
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
                      placeholder="可选，用于引导助手的说话风格"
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
                    {(draft.alternateGreetings ?? []).length === 0 ? (
                      <EmptyState className="py-5" />
                    ) : (
                      (draft.alternateGreetings ?? []).map((greet, idx) => (
                        <div key={idx} className="flex items-start gap-2">
                          <textarea
                            rows={2}
                            value={greet}
                            onChange={(e) => {
                              const next = [...(draft.alternateGreetings ?? [])];
                              next[idx] = e.target.value;
                              setDraft({ ...draft, alternateGreetings: next });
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
                                alternateGreetings: (draft.alternateGreetings ?? []).filter(
                                  (_, i) => i !== idx,
                                ),
                              })
                            }
                          >
                            <AppIcons.Delete className="h-3.5 w-3.5" />
                          </IconButton>
                        </div>
                      ))
                    )}
                  </div>
                </div>
              )}

              <div className="flex flex-wrap items-center justify-between gap-2 border-t border-[var(--mio-border)]/60 pt-3">
                <div>
                  {isSaved && (
                    <button
                      type="button"
                      onClick={() => setDeleteTarget(draft)}
                      className={DANGER_BTN_CLS}
                    >
                      删除助手
                    </button>
                  )}
                </div>
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    disabled={busy}
                    onClick={() => void handleSave()}
                    className={PRIMARY_BTN_CLS}
                  >
                    保存助手
                  </button>
                </div>
              </div>
            </CardGroup>
          )
        }
      />

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除助手？"
        description={
          deleteTarget
            ? `确定删除助手「${deleteTarget.name || deleteTarget.id}」？此操作不可撤销。`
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
            await reload(null);
            setNotice("助手已删除");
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
