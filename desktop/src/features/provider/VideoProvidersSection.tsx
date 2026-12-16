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
import { DisconnectedCard, validateHttpUrl } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { ComfyWorkflowFieldset, parseComfyWorkflowOrFallback } from "./ComfyWorkflowFieldset";

const VIDEO_PROTOCOLS: {
  value: VideoProtocol;
  label: string;
  ratios: string[];
  durations: number[];
  resolutions: string[];
}[] = [
  {
    value: "SEEDANCE",
    label: "火山 Seedance",
    ratios: ["16:9", "9:16", "1:1"],
    durations: [5, 10],
    resolutions: ["480p", "720p"],
  },
  {
    value: "HAPPYHORSE",
    label: "阿里云通义视频",
    ratios: ["16:9", "9:16", "1:1", "4:3", "3:4"],
    durations: [5, 8, 10, 15],
    resolutions: ["480P", "720P", "1080P"],
  },
  { value: "COMFYUI", label: "ComfyUI", ratios: ["16:9"], durations: [], resolutions: [] },
];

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
  const [busy, setBusy] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<VideoProfile | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const prevSavedIdRef = useRef<string | null>(null);

  async function selectProfile(item: VideoProfile) {
    if (!client) return;
    const access = await client.getVideoProfileAccess(item.id).catch(() => null);
    const mergedProfile = access?.profile ? { ...item, ...access.profile } : { ...item };
    setComfyGraphJson(
      mergedProfile.workflow ? JSON.stringify(mergedProfile.workflow, null, 2) : "{}",
    );
    setDraft({ profile: mergedProfile, apiKey: access?.apiKey ?? "" });
    setNotice(null);
    setError(null);
  }

  async function reload(preferId?: string | null) {
    if (!client) return;
    const data = await client.listVideoProfiles();
    setList(data);
    const targetId = preferId === undefined ? draft?.profile.id : preferId;
    const matched = data.find((x) => x.id === targetId) ?? data[0] ?? null;
    if (matched) {
      await selectProfile(matched);
    } else {
      setDraft(null);
    }
  }

  useEffect(() => {
    setError(null);
    setNotice(null);
    if (!client) return;
    reload(null).catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (!client || scopeRev === 0) return;
    reload().catch((e) => setError(String(e)));
  }, [scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      if (draft && list.some((x) => x.id === draft.profile.id)) {
        prevSavedIdRef.current = draft.profile.id;
      }
      setError(null);
      setNotice(null);
      setComfyGraphJson("{}");
      setDraft({
        profile: {
          id: `vid-${Date.now()}`,
          name: "",
          baseUrl: "https://ark.cn-beijing.volces.com/api/v3",
          wireId: "",
          aspectRatio: "16:9",
          protocol: "SEEDANCE",
          duration: 5,
          resolution: "720p",
          path: "",
        },
        apiKey: "",
      });
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return <DisconnectedCard />;

  const protoMeta =
    VIDEO_PROTOCOLS.find((p) => p.value === draft?.profile.protocol) ?? VIDEO_PROTOCOLS[0];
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
    if (!client || !draft) return;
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
    if (draft.profile.protocol === "COMFYUI") {
      try {
        nextWorkflow = parseComfyWorkflowOrFallback(comfyGraphJson, draft.profile.workflow);
      } catch (e) {
        setError(`ComfyUI 工作流 JSON 解析失败：${e instanceof Error ? e.message : String(e)}`);
        return;
      }
    } else {
      nextWorkflow = null;
    }
    setBusy(true);
    setError(null);
    try {
      await client.saveVideoProfile(
        {
          ...draft.profile,
          name: draft.profile.name.trim(),
          baseUrl: draft.profile.baseUrl.trim(),
          workflow: nextWorkflow,
        },
        draft.apiKey.trim(),
      );
      await reload(draft.profile.id);
      setNotice("视频渠道已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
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
                      const meta =
                        VIDEO_PROTOCOLS.find((x) => x.value === nextProto) ?? VIDEO_PROTOCOLS[0];
                      setDraft({
                        ...draft,
                        profile: {
                          ...draft.profile,
                          protocol: nextProto,
                          aspectRatio: meta.ratios[0],
                          duration: meta.durations[0] ?? null,
                          resolution: meta.resolutions[0] ?? null,
                        },
                      });
                    }}
                    className="disabled:opacity-60"
                  >
                    {VIDEO_PROTOCOLS.map((p) => (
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

              {draft.profile.protocol === "COMFYUI" && (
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

              <div className="flex justify-end gap-2 border-t border-[var(--mio-border)]/60 pt-3">
                {!isSaved && (
                  <Button disabled={busy} onClick={handleCancelDraft} variant="secondary">
                    取消
                  </Button>
                )}
                <Button
                  disabled={busy || !draft.profile.name.trim()}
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
          if (!client || !deleteTarget) return;
          const target = deleteTarget;
          setDeleteTarget(null);
          await client.deleteVideoProfile(target.id);
          await reload(null);
          setNotice("视频渠道已删除");
        }}
      />
    </div>
  );
}
