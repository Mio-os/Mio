import { useEffect, useRef, useState } from "react";
import type { VideoProfile, VideoProtocol } from "@/api/configTypes";
import type { ComfyWorkflow } from "@/api/creationTypes";
import {
  Button,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  EntityIcon,
  FieldLabel,
  ListRow,
  MasterDetailLayout,
  Select,
  StatusBanner,
  TextInput,
} from "@/designsystem";
import {
  DisconnectedCard,
  VIDEO_PROTOCOL_LIST,
  getVideoProtocolSpec,
  isWorkflowMediaProtocol,
  useClientScope,
  validateHttpUrl,
} from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { ComfyWorkflowFieldset, parseComfyWorkflowOrFallback } from "./ComfyWorkflowFieldset";

interface VideoProvidersSectionProps {
  createSignal: number;
}

/** 提供商分栏 5：视频生成渠道（主从双栏原位编辑，彻底取消模态弹窗）。 */
export function VideoProvidersSection({ createSignal }: VideoProvidersSectionProps) {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("video_gen");
  const [list, setList] = useState<VideoProfile[]>([]);
  const [draft, setDraft] = useState<{ profile: VideoProfile; apiKey: string } | null>(null);
  const [comfyGraphJson, setComfyGraphJson] = useState("{}");
  const [accessLoaded, setAccessLoaded] = useState(false);
  const [loadingAccess, setLoadingAccess] = useState(false);
  const [accessError, setAccessError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<VideoProfile | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const prevSavedIdRef = useRef<string | null>(null);
  const scope = useClientScope(client);
  const listRef = useRef(list);
  listRef.current = list;
  const draftRef = useRef(draft);
  draftRef.current = draft;
  const comfyGraphJsonRef = useRef(comfyGraphJson);
  comfyGraphJsonRef.current = comfyGraphJson;
  const savedSnapshotRef = useRef<string | null>(null);

  function snapshotOf(profile: VideoProfile, apiKey: string, graphJson: string): string {
    return JSON.stringify({ profile, apiKey, graphJson });
  }

  async function selectProfile(item: VideoProfile) {
    const run = scope.beginChannel("select");
    if (!run) return;
    const fallbackGraph = item.workflow ? JSON.stringify(item.workflow, null, 2) : "{}";
    setLoadingAccess(true);
    setAccessLoaded(false);
    setAccessError(null);
    setNotice(null);
    setError(null);
    setComfyGraphJson(fallbackGraph);
    setDraft({ profile: { ...item }, apiKey: "" });
    savedSnapshotRef.current = snapshotOf(item, "", fallbackGraph);
    try {
      const access = await run.client.getVideoProfileAccess(item.id);
      run.apply(() => {
        const mergedProfile = access?.profile ? { ...item, ...access.profile } : { ...item };
        const graphJson = mergedProfile.workflow
          ? JSON.stringify(mergedProfile.workflow, null, 2)
          : "{}";
        const apiKey = access?.apiKey ?? "";
        setComfyGraphJson(graphJson);
        setDraft({ profile: mergedProfile, apiKey });
        savedSnapshotRef.current = snapshotOf(mergedProfile, apiKey, graphJson);
        setAccessLoaded(true);
        setAccessError(null);
      });
    } catch (e) {
      run.apply(() => {
        const msg = e instanceof Error ? e.message : String(e);
        setAccessLoaded(false);
        setAccessError(msg);
        setError(`加载视频渠道凭据失败（已锁定保存以防误清空密钥/工作流）：${msg}`);
      });
    } finally {
      run.apply(() => setLoadingAccess(false));
    }
  }

  async function reload(preferId?: string | null, preserveDirty = false) {
    const run = scope.beginChannel("load");
    if (!run) return;
    const res = await run.awaitCurrent(run.client.listVideoProfiles());
    if (!res.ok) return;
    const data = res.value;
    const curDraft = draftRef.current;
    const curSaved = curDraft && listRef.current.some((x) => x.id === curDraft.profile.id);
    const isDirty = Boolean(
      curDraft &&
        (!curSaved ||
          savedSnapshotRef.current !==
            snapshotOf(curDraft.profile, curDraft.apiKey, comfyGraphJsonRef.current)),
    );
    setList(data);
    if (preserveDirty && isDirty) return;
    const targetId = preferId === undefined ? curDraft?.profile.id : preferId;
    const matched = data.find((x) => x.id === targetId) ?? data[0] ?? null;
    if (matched) {
      await selectProfile(matched);
    } else {
      scope.invalidateChannel("select");
      savedSnapshotRef.current = null;
      setAccessLoaded(false);
      setAccessError(null);
      setLoadingAccess(false);
      setComfyGraphJson("{}");
      setDraft(null);
    }
  }

  useEffect(() => {
    scope.invalidateChannel("load");
    scope.invalidateChannel("select");
    prevSavedIdRef.current = null;
    savedSnapshotRef.current = null;
    setList([]);
    setDraft(null);
    setComfyGraphJson("{}");
    setAccessLoaded(false);
    setLoadingAccess(false);
    setAccessError(null);
    setBusy(false);
    setDeleteTarget(null);
    setError(null);
    setNotice(null);
    const run = scope.begin();
    if (!run) return;
    reload(null).catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
  }, [client]);

  useEffect(() => {
    if (scopeRev === 0) return;
    const run = scope.begin();
    if (!run) return;
    reload(undefined, true).catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
  }, [scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      if (draftRef.current && listRef.current.some((x) => x.id === draftRef.current?.profile.id)) {
        prevSavedIdRef.current = draftRef.current.profile.id;
      }
      scope.invalidateChannel("select");
      savedSnapshotRef.current = null;
      setLoadingAccess(false);
      setAccessError(null);
      setAccessLoaded(true);
      setError(null);
      setNotice(null);
      setComfyGraphJson("{}");
      const defaultSpec = getVideoProtocolSpec("SEEDANCE");
      setDraft({
        profile: {
          id: `vid-${Date.now()}`,
          name: "",
          baseUrl: defaultSpec.defaultBaseUrl,
          wireId: "",
          aspectRatio: defaultSpec.ratios[0] ?? "16:9",
          protocol: "SEEDANCE",
          duration: defaultSpec.durations[0] ?? 5,
          resolution: defaultSpec.resolutions[0] ?? "720p",
          path: "",
        },
        apiKey: "",
      });
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return <DisconnectedCard />;

  const protoMeta = getVideoProtocolSpec(draft?.profile.protocol);
  const isWorkflowProtocol = isWorkflowMediaProtocol(draft?.profile.protocol);
  const isSaved = Boolean(draft && list.some((x) => x.id === draft.profile.id));

  function handleCancelDraft() {
    setError(null);
    setNotice(null);
    const prev =
      (prevSavedIdRef.current && list.find((x) => x.id === prevSavedIdRef.current)) ||
      list[0] ||
      null;
    if (prev) void selectProfile(prev);
    else setDraft(null);
  }

  async function handleSave() {
    if (!draft || busy) return;
    const run = scope.begin();
    if (!run) return;
    if (isSaved && !accessLoaded) {
      setError("渠道凭据尚未加载成功，请先点击「重试加载凭据」后再保存");
      setNotice(null);
      return;
    }
    if (!draft.profile.name.trim()) {
      setError("请填写视频渠道名称");
      setNotice(null);
      return;
    }
    const urlErr = validateHttpUrl(draft.profile.baseUrl, "Base URL");
    if (urlErr) {
      setError(urlErr);
      setNotice(null);
      return;
    }
    let nextWorkflow: ComfyWorkflow | null | undefined = draft.profile.workflow;
    if (isWorkflowMediaProtocol(draft.profile.protocol)) {
      try {
        nextWorkflow = parseComfyWorkflowOrFallback(comfyGraphJson, draft.profile.workflow);
      } catch (e) {
        setError(`ComfyUI 工作流 JSON 解析失败：${e instanceof Error ? e.message : String(e)}`);
        return;
      }
    } else {
      nextWorkflow = null;
    }
    const payload: VideoProfile = {
      ...draft.profile,
      name: draft.profile.name.trim(),
      baseUrl: draft.profile.baseUrl.trim(),
      workflow: nextWorkflow,
    };
    const trimmedApiKey = draft.apiKey.trim();
    setBusy(true);
    setError(null);
    setNotice(null);
    try {
      await run.client.saveVideoProfile(payload, trimmedApiKey);
      if (!run.isCurrent()) return;
      await reload(payload.id);
      run.apply(() => setNotice("视频渠道已保存"));
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setBusy(false));
    }
  }

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner
        error={error}
        notice={notice}
        onDismiss={() => {
          setError(null);
          setNotice(null);
        }}
      />

      <MasterDetailLayout
        listTitle={`视频渠道（${list.length}）`}
        emptyIcon="Video"
        listEmpty={list.length === 0}
        listContent={list.map((item) => (
          <ListRow
            key={item.id}
            appearance="grouped"
            active={draft?.profile.id === item.id}
            onClick={() => void selectProfile(item)}
            leading={<EntityIcon name={item.name} brandType="provider" size={32} />}
            title={item.name}
            subtitle={
              <span className="font-mono">
                {item.protocol} · {item.aspectRatio}
              </span>
            }
          />
        ))}
        detailContent={
          !draft ? null : (
            <CardGroup bodyClassName="flex flex-col gap-3.5">
              <DetailPanelHeader
                leading={
                  <EntityIcon
                    name={draft.profile.name.trim() || draft.profile.protocol}
                    brandType="provider"
                    size={38}
                  />
                }
                title={draft.profile.name.trim() || "新建视频生成渠道"}
                subtitle={<span className="font-mono">{draft.profile.protocol}</span>}
                actions={
                  isSaved ? (
                    <Button
                      onClick={() => setDeleteTarget(draft.profile)}
                      variant="danger"
                    >
                      删除渠道
                    </Button>
                  ) : undefined
                }
              />

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <FieldLabel label="名称">
                  <TextInput
                    value={draft.profile.name}
                    onChange={(e) =>
                      setDraft({ ...draft, profile: { ...draft.profile, name: e.target.value } })
                    }
                  />
                </FieldLabel>
                <FieldLabel label="视频协议">
                  <Select
                    value={draft.profile.protocol}
                    disabled={isSaved}
                    onChange={(e) => {
                      const nextProto = e.target.value as VideoProtocol;
                      const prevMeta = getVideoProtocolSpec(draft.profile.protocol);
                      const meta = getVideoProtocolSpec(nextProto);
                      const curBase = draft.profile.baseUrl.trim();
                      setDraft({
                        ...draft,
                        profile: {
                          ...draft.profile,
                          protocol: nextProto,
                          baseUrl:
                            !curBase || curBase === prevMeta.defaultBaseUrl
                              ? meta.defaultBaseUrl
                              : draft.profile.baseUrl,
                          aspectRatio: meta.ratios.includes(draft.profile.aspectRatio)
                            ? draft.profile.aspectRatio
                            : meta.ratios[0],
                          duration:
                            draft.profile.duration != null &&
                            meta.durations.includes(draft.profile.duration)
                              ? draft.profile.duration
                              : (meta.durations[0] ?? null),
                          resolution:
                            draft.profile.resolution &&
                            meta.resolutions.includes(draft.profile.resolution)
                              ? draft.profile.resolution
                              : (meta.resolutions[0] ?? null),
                        },
                      });
                    }}
                    className="disabled:opacity-60"
                  >
                    {VIDEO_PROTOCOL_LIST.map((p) => (
                      <option key={p.value} value={p.value}>
                        {p.label}
                      </option>
                    ))}
                  </Select>
                </FieldLabel>
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                <FieldLabel label="模型标识">
                  <TextInput
                    value={draft.profile.wireId}
                    onChange={(e) =>
                      setDraft({ ...draft, profile: { ...draft.profile, wireId: e.target.value } })
                    }
                    mono
                  />
                </FieldLabel>
                <FieldLabel label="宽高比">
                  <Select
                    value={draft.profile.aspectRatio}
                    onChange={(e) =>
                      setDraft({
                        ...draft,
                        profile: { ...draft.profile, aspectRatio: e.target.value },
                      })
                    }
                  >
                    {protoMeta.ratios.map((r) => (
                      <option key={r} value={r}>
                        {r}
                      </option>
                    ))}
                  </Select>
                </FieldLabel>
                <FieldLabel label="分辨率">
                  <Select
                    value={draft.profile.resolution ?? ""}
                    onChange={(e) =>
                      setDraft({
                        ...draft,
                        profile: { ...draft.profile, resolution: e.target.value || null },
                      })
                    }
                  >
                    <option value="">默认</option>
                    {protoMeta.resolutions.map((r) => (
                      <option key={r} value={r}>
                        {r}
                      </option>
                    ))}
                  </Select>
                </FieldLabel>
              </div>

              {protoMeta.durations.length > 0 && (
                <FieldLabel label="默认时长（秒）">
                  <Select
                    value={draft.profile.duration ?? ""}
                    onChange={(e) =>
                      setDraft({
                        ...draft,
                        profile: {
                          ...draft.profile,
                          duration: e.target.value ? Number(e.target.value) : null,
                        },
                      })
                    }
                  >
                    <option value="">默认</option>
                    {protoMeta.durations.map((sec) => (
                      <option key={sec} value={sec}>
                        {sec} 秒
                      </option>
                    ))}
                  </Select>
                </FieldLabel>
              )}

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1.5fr_1fr]">
                <FieldLabel label="Base URL">
                  <TextInput
                    value={draft.profile.baseUrl}
                    onChange={(e) =>
                      setDraft({ ...draft, profile: { ...draft.profile, baseUrl: e.target.value } })
                    }
                    mono
                  />
                </FieldLabel>
                <FieldLabel label="请求路径（可选）">
                  <TextInput
                    value={draft.profile.path}
                    onChange={(e) =>
                      setDraft({ ...draft, profile: { ...draft.profile, path: e.target.value } })
                    }
                    mono
                  />
                </FieldLabel>
              </div>

              <FieldLabel label="API Key">
                <TextInput
                  type="password"
                  value={draft.apiKey}
                  onChange={(e) => setDraft({ ...draft, apiKey: e.target.value })}
                  mono
                />
              </FieldLabel>

              {isWorkflowProtocol && (
                <ComfyWorkflowFieldset
                  key={draft.profile.id}
                  client={client}
                  baseUrl={draft.profile.baseUrl}
                  apiKey={draft.apiKey}
                  video
                  title="ComfyUI 视频工作流 JSON"
                  placeholder='{"output":"9","parameters":[...]}'
                  value={comfyGraphJson}
                  onChange={setComfyGraphJson}
                  onError={setError}
                />
              )}

              <div className="flex flex-wrap items-center justify-end gap-2 border-t-mio-hairline border-[var(--mio-border)]/60 pt-3">
                {isSaved && accessError && (
                  <Button
                    disabled={loadingAccess}
                    onClick={() => void selectProfile(draft.profile)}
                    variant="secondary"
                  >
                    {loadingAccess ? "加载中…" : "重试加载凭据"}
                  </Button>
                )}
                {!isSaved && (
                  <Button disabled={busy} onClick={handleCancelDraft} variant="secondary">
                    取消
                  </Button>
                )}
                <Button
                  disabled={busy || loadingAccess || (isSaved && !accessLoaded) || !draft.profile.name.trim()}
                  onClick={() => void handleSave()}
                  variant="primary"
                >
                  保存视频渠道
                </Button>
              </div>
            </CardGroup>
          )
        }
      />

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除视频生成渠道？"
        description={
          deleteTarget ? `确定删除视频渠道「${deleteTarget.name}」？此操作不可撤销。` : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={async () => {
          if (!deleteTarget) return;
          const run = scope.begin();
          if (!run) return;
          const target = deleteTarget;
          try {
            await run.client.deleteVideoProfile(target.id);
          } catch (e) {
            if (!run.isCurrent()) return;
            throw e;
          }
          if (!run.isCurrent()) return;
          setDeleteTarget(null);
          setError(null);
          setNotice("视频渠道已删除");
          await reload(null)
            .then(() => {
              run.apply(() => setNotice("视频渠道已删除"));
            })
            .catch((e) => {
              run.apply(() => setError(e instanceof Error ? e.message : String(e)));
            });
        }}
      />
    </div>
  );
}
