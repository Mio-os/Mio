import { useEffect, useRef, useState } from "react";
import type { Assistant } from "@/api/types";
import {
  AppIcons,
  Button,
  ButtonLabel,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  EmptyState,
  EntityIcon,
  FieldLabel,
  IconButton,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  StatusBanner,
  TextArea,
  TextInput,
  type SegmentedOption,
} from "@/designsystem";
import {
  DisconnectedCard,
  hasUploadedAssistantAvatar,
  invalidateAssistantAvatar,
  isDirectAvatarUrl,
  useAssistantAvatarMap,
} from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";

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
  const scopeRev = useScopeRevision("assistants");
  const avatarMap = useAssistantAvatarMap(client, activeNodeId, list);
  const clientRef = useRef(client);
  clientRef.current = client;
  const listRef = useRef(list);
  listRef.current = list;
  const draftRef = useRef(draft);
  draftRef.current = draft;
  const selectedIdRef = useRef(selectedId);
  selectedIdRef.current = selectedId;
  const loadSeqRef = useRef(0);
  const uploadSeqRef = useRef(0);

  async function reload(preferId?: string | null, preserveDirty = false) {
    if (!client) return;
    const reqClient = client;
    const seq = ++loadSeqRef.current;
    const data = await reqClient.listAssistants();
    if (seq !== loadSeqRef.current || clientRef.current !== reqClient) return;
    const curDraft = draftRef.current;
    const prevSaved = curDraft
      ? listRef.current.find((a) => a.id === curDraft.id) ?? null
      : null;
    const isDirty = Boolean(
      curDraft && (!prevSaved || JSON.stringify(prevSaved) !== JSON.stringify(curDraft)),
    );
    setList(data);
    useChatStore.setState({ assistants: data });
    if (preserveDirty && isDirty) return;
    const nextId = preferId === undefined ? selectedIdRef.current : preferId;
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
    loadSeqRef.current += 1;
    uploadSeqRef.current += 1;
    setList([]);
    setSelectedId(null);
    setDraft(null);
    setDetailTab("profile");
    setDeleteTarget(null);
    setAvatarPreviewUrl(null);
    setUploadingAvatar(false);
    setBusy(false);
    setNotice(null);
    setError(null);
    if (!client) return;
    const reqClient = client;
    reload(null).catch((e) => {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    });
  }, [client]);

  useEffect(() => {
    if (!client || scopeRev === 0) return;
    const reqClient = client;
    reload(undefined, true).catch((e) => {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    });
  }, [scopeRev]);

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
    setAvatarPreviewUrl(null);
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
    if (!client || !draft || uploadingAvatar) return;
    const reqClient = client;
    const reqNodeId = activeNodeId;
    const targetId = draft.id;
    const seq = ++uploadSeqRef.current;
    setUploadingAvatar(true);
    setError(null);
    try {
      const ext = file.name.split(".").pop()?.toLowerCase() || "jpg";
      const savedPath = await reqClient.uploadAssistantAvatar(targetId, ext, file);
      if (clientRef.current !== reqClient || seq !== uploadSeqRef.current) return;
      invalidateAssistantAvatar(reqNodeId, targetId);
      setDraft((cur) => (cur?.id === targetId ? { ...cur, avatar: savedPath } : cur));
      if (draftRef.current?.id === targetId) {
        setNotice("头像已上传，点击「保存助手」生效");
      }
    } catch (e) {
      if (clientRef.current === reqClient && seq === uploadSeqRef.current) {
        setError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (clientRef.current === reqClient && seq === uploadSeqRef.current) {
        setUploadingAvatar(false);
      }
    }
  }

  async function handleSave() {
    if (!client || !draft || busy) return;
    const reqClient = client;
    const payload = draft;
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      const saved = await reqClient.upsertAssistant(payload);
      if (clientRef.current !== reqClient) return;
      await reload(saved.id || payload.id);
      if (clientRef.current === reqClient) setNotice("助手已保存");
    } catch (e) {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (clientRef.current === reqClient) setBusy(false);
    }
  }

  async function handleCopy(id: string) {
    if (!client || busy) return;
    const reqClient = client;
    setBusy(true);
    setError(null);
    try {
      const copied = await reqClient.copyAssistant(id);
      if (clientRef.current !== reqClient) return;
      await reload(copied?.id ?? id);
      if (clientRef.current === reqClient) setNotice("已复制助手");
    } catch (e) {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (clientRef.current === reqClient) setBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner error={error} notice={notice} />

      <MasterDetailLayout
        listTitle={`助手（${list.length}）`}
        emptyIcon="Assistant"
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
          !draft ? null : (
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
                      <ButtonLabel variant="secondary">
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
                      </ButtonLabel>
                      {hasUploadedAssistantAvatar(draft.avatar) && (
                        <Button
                          onClick={() => {
                            setDraft({ ...draft, avatar: "" });
                            setAvatarPreviewUrl(null);
                          }}
                          variant="secondary"
                        >
                          清除
                        </Button>
                      )}
                    </div>
                  </div>

                  <FieldLabel label="助手名称">
                    <TextInput
                      value={draft.name}
                      onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                    />
                  </FieldLabel>

                  <FieldLabel label="简介与设定">
                    <TextArea
                      rows={3}
                      value={draft.description}
                      onChange={(e) => setDraft({ ...draft, description: e.target.value })}
                    />
                  </FieldLabel>

                  <FieldLabel label="性格特征">
                    <TextArea
                      rows={2}
                      value={draft.personality ?? ""}
                      onChange={(e) => setDraft({ ...draft, personality: e.target.value })}
                    />
                  </FieldLabel>

                  <FieldLabel label="场景背景">
                    <TextArea
                      rows={2}
                      value={draft.scenario ?? ""}
                      onChange={(e) => setDraft({ ...draft, scenario: e.target.value })}
                    />
                  </FieldLabel>
                </div>
              ) : (
                <div className="flex flex-col gap-3.5">
                  <FieldLabel label="主开场白">
                    <TextArea
                      rows={3}
                      value={draft.firstMessage ?? ""}
                      onChange={(e) => setDraft({ ...draft, firstMessage: e.target.value })}
                    />
                  </FieldLabel>

                  <FieldLabel label="对话示例">
                    <TextArea
                      rows={3}
                      value={draft.mesExamples ?? ""}
                      onChange={(e) => setDraft({ ...draft, mesExamples: e.target.value })}
                      placeholder="可选，用于引导助手的说话风格"
                    />
                  </FieldLabel>

                  <div className="flex flex-col gap-2">
                    <div className="flex items-center justify-between">
                      <span className="text-[12px] text-[var(--mio-text-muted)]">
                        备用开场白（{(draft.alternateGreetings ?? []).length}）
                      </span>
                      <Button
                        onClick={() =>
                          setDraft({
                            ...draft,
                            alternateGreetings: [...(draft.alternateGreetings ?? []), ""],
                          })
                        }
                        variant="secondary"
                      >
                        + 添加备用开场白
                      </Button>
                    </div>
                    {(draft.alternateGreetings ?? []).length === 0 ? (
                      <EmptyState className="py-5" />
                    ) : (
                      (draft.alternateGreetings ?? []).map((greet, idx) => (
                        <div key={idx} className="flex items-start gap-2">
                          <TextArea
                            rows={2}
                            value={greet}
                            onChange={(e) => {
                              const next = [...(draft.alternateGreetings ?? [])];
                              next[idx] = e.target.value;
                              setDraft({ ...draft, alternateGreetings: next });
                            }}
                            placeholder={`备用开场白 #${idx + 1}`}
                            className="flex-1"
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
                    <Button
                      onClick={() => setDeleteTarget(draft)}
                      variant="danger"
                    >
                      删除助手
                    </Button>
                  )}
                </div>
                <div className="flex items-center gap-2">
                  <Button
                    disabled={busy}
                    onClick={() => void handleSave()}
                    variant="primary"
                  >
                    保存助手
                  </Button>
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
          const reqClient = client;
          const target = deleteTarget;
          setBusy(true);
          try {
            await reqClient.deleteAssistant(target.id);
          } catch (e) {
            if (clientRef.current === reqClient) {
              setBusy(false);
              throw e;
            }
            return;
          }
          if (clientRef.current !== reqClient) return;
          setDeleteTarget(null);
          setError(null);
          setNotice("助手已删除");
          try {
            await reload(null);
          } catch (e) {
            if (clientRef.current === reqClient) {
              setError(e instanceof Error ? e.message : String(e));
            }
          } finally {
            if (clientRef.current === reqClient) setBusy(false);
          }
        }}
      />
    </div>
  );
}
