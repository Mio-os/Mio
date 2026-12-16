import { useEffect, useRef, useState } from "react";
import type { AdvancedImageProfile, AdvancedImageProtocol } from "@/api/configTypes";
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

const IMAGE_PROTOCOLS: {
  value: AdvancedImageProtocol;
  label: string;
  ratios: string[];
  defaultBaseUrl: string;
}[] = [
  {
    value: "GEMINI",
    label: "Gemini 生图",
    ratios: ["1:1", "3:4", "4:3", "9:16", "16:9", "21:9", "4:5", "5:4", "2:3", "3:2"],
    defaultBaseUrl: "https://generativelanguage.googleapis.com",
  },
  {
    value: "OPENAI_IMAGES",
    label: "OpenAI Images",
    ratios: ["1:1", "3:2", "2:3"],
    defaultBaseUrl: "https://api.openai.com/v1",
  },
  {
    value: "ARK_SEEDREAM",
    label: "火山方舟 Seedream",
    ratios: ["1:1", "4:3", "3:4", "16:9", "9:16", "21:9", "3:2", "2:3"],
    defaultBaseUrl: "https://ark.cn-beijing.volces.com/api/v3",
  },
  {
    value: "DASHSCOPE_QWEN_IMAGE",
    label: "通义万相",
    ratios: ["1:1", "4:3", "3:4", "16:9", "9:16"],
    defaultBaseUrl: "https://dashscope.aliyuncs.com/api/v1",
  },
  {
    value: "COMFYUI",
    label: "ComfyUI",
    ratios: ["1:1"],
    defaultBaseUrl: "http://127.0.0.1:8188",
  },
];

interface ImageProvidersSectionProps {
  createSignal: number;
}

/** 提供商分栏 2：图像生成渠道（主从双栏原位编辑，彻底取消模态弹窗）。 */
export function ImageProvidersSection({ createSignal }: ImageProvidersSectionProps) {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("image_gen");
  const [list, setList] = useState<AdvancedImageProfile[]>([]);
  const [draft, setDraft] = useState<{ profile: AdvancedImageProfile; apiKey: string } | null>(null);
  const [comfyGraphJson, setComfyGraphJson] = useState("{}");
  const [busy, setBusy] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<AdvancedImageProfile | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const prevSavedIdRef = useRef<string | null>(null);

  async function selectProfile(item: AdvancedImageProfile) {
    if (!client) return;
    const access = await client.getImageProfileAccess(item.id).catch(() => null);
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
    const data = await client.listImageProfiles();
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
          id: `img-${Date.now()}`,
          name: "",
          baseUrl: "https://api.openai.com/v1",
          wireId: "",
          aspectRatio: "1:1",
          protocol: "OPENAI_IMAGES",
          path: "",
        },
        apiKey: "",
      });
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return <DisconnectedCard />;

  const protoMeta =
    IMAGE_PROTOCOLS.find((p) => p.value === draft?.profile.protocol) ?? IMAGE_PROTOCOLS[0];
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
      setError("请填写图像渠道名称");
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
      await client.saveImageProfile(
        {
          ...draft.profile,
          name: draft.profile.name.trim(),
          baseUrl: draft.profile.baseUrl.trim(),
          workflow: nextWorkflow,
        },
        draft.apiKey.trim(),
      );
      await reload(draft.profile.id);
      setNotice("图像渠道已保存");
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
        listTitle={`图像渠道（${list.length}）`}
        emptyIcon="Image"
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
                title={draft.profile.name.trim() || "新建图像生成渠道"}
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
                <FieldLabel label="生图协议">
                  <Select
                    value={draft.profile.protocol}
                    disabled={isSaved}
                    onChange={(e) => {
                      const nextProto = e.target.value as AdvancedImageProtocol;
                      const meta =
                        IMAGE_PROTOCOLS.find((x) => x.value === nextProto) ?? IMAGE_PROTOCOLS[0];
                      setDraft({
                        ...draft,
                        profile: {
                          ...draft.profile,
                          protocol: nextProto,
                          baseUrl: draft.profile.baseUrl.trim() || meta.defaultBaseUrl,
                          aspectRatio: meta.ratios.includes(draft.profile.aspectRatio)
                            ? draft.profile.aspectRatio
                            : meta.ratios[0],
                        },
                      });
                    }}
                    className="disabled:opacity-60"
                  >
                    {IMAGE_PROTOCOLS.map((p) => (
                      <option key={p.value} value={p.value}>
                        {p.label}
                      </option>
                    ))}
                  </Select>
                </FieldLabel>
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1.5fr_1fr]">
                <FieldLabel label="模型标识（wireId）">
                  <TextInput
                    value={draft.profile.wireId}
                    onChange={(e) =>
                      setDraft({ ...draft, profile: { ...draft.profile, wireId: e.target.value } })
                    }
                    placeholder="如：gpt-image-1"
                    mono
                  />
                </FieldLabel>
                <FieldLabel label="默认宽高比">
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
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1.5fr_1fr]">
                <FieldLabel label="Base URL">
                  <TextInput
                    value={draft.profile.baseUrl}
                    onChange={(e) =>
                      setDraft({ ...draft, profile: { ...draft.profile, baseUrl: e.target.value } })
                    }
                    placeholder="https://..."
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
                  title="ComfyUI 节点探测与工作流校验"
                  placeholder='{"1": {"class_type": "..."}}'
                  showFetchDefinitions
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
                  保存图像渠道
                </Button>
              </div>
            </CardGroup>
          )
        }
      />

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除图像生成渠道？"
        description={
          deleteTarget ? `确定删除图像渠道「${deleteTarget.name}」？此操作不可撤销。` : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={async () => {
          if (!client || !deleteTarget) return;
          const target = deleteTarget;
          setDeleteTarget(null);
          await client.deleteImageProfile(target.id);
          await reload(null);
          setNotice("图像渠道已删除");
        }}
      />
    </div>
  );
}
