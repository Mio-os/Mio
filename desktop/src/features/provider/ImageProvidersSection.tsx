import { useEffect, useRef, useState } from "react";
import type { AdvancedImageProfile, AdvancedImageProtocol } from "@/api/configTypes";
import type { ComfyWorkflow } from "@/api/creationTypes";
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
  ListRow,
  MasterDetailLayout,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";
import { useNodeStore } from "@/store/nodeStore";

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
  const [list, setList] = useState<AdvancedImageProfile[]>([]);
  const [draft, setDraft] = useState<{ profile: AdvancedImageProfile; apiKey: string } | null>(null);
  const [comfyGraphJson, setComfyGraphJson] = useState("{}");
  const [comfyBusy, setComfyBusy] = useState(false);
  const [comfyMsg, setComfyMsg] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<AdvancedImageProfile | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function selectProfile(item: AdvancedImageProfile) {
    if (!client) return;
    const access = await client.getImageProfileAccess(item.id).catch(() => null);
    const mergedProfile = access?.profile ? { ...item, ...access.profile } : { ...item };
    setComfyMsg(null);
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
    if (createSignal > lastSignalRef.current) {
      setError(null);
      setNotice(null);
      setComfyMsg(null);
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

  async function handleFetchComfyDefs() {
    if (!client || !draft) return;
    setComfyBusy(true);
    setComfyMsg(null);
    setError(null);
    try {
      const defs = await client.fetchComfyDefinitions(draft.profile.baseUrl, draft.apiKey);
      const count = defs && typeof defs === "object" ? Object.keys(defs).length : 0;
      setComfyMsg(`连通成功：读取到 ${count} 个 ComfyUI 节点定义`);
    } catch (e) {
      setError(`拉取 ComfyUI 节点定义失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setComfyBusy(false);
    }
  }

  async function handleVerifyComfy() {
    if (!client || !draft) return;
    let graph: Record<string, unknown>;
    try {
      const parsed = JSON.parse(comfyGraphJson || "{}");
      if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
        throw new Error("工作流必须是 JSON 对象");
      }
      graph = parsed as Record<string, unknown>;
    } catch (e) {
      setError(`工作流 JSON 解析失败：${e instanceof Error ? e.message : String(e)}`);
      return;
    }
    setComfyBusy(true);
    setComfyMsg(null);
    setError(null);
    try {
      const res = await client.verifyComfyProfile(draft.profile.baseUrl, draft.apiKey, graph);
      const summary =
        typeof res === "string"
          ? res
          : res && typeof res === "object"
            ? JSON.stringify(res).slice(0, 160)
            : "通过";
      setComfyMsg(`工作流校验完成：${summary}`);
    } catch (e) {
      setError(`ComfyUI 工作流校验失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setComfyBusy(false);
    }
  }

  async function handleSave() {
    if (!client || !draft || !draft.profile.name.trim()) return;
    let nextWorkflow: ComfyWorkflow | null | undefined = draft.profile.workflow;
    if (draft.profile.protocol === "COMFYUI") {
      const trimmed = comfyGraphJson.trim();
      if (trimmed && trimmed !== "{}") {
        try {
          const parsed = JSON.parse(trimmed);
          if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
            throw new Error("工作流必须是 JSON 对象");
          }
          nextWorkflow = parsed as ComfyWorkflow;
        } catch (e) {
          setError(`ComfyUI 工作流 JSON 解析失败：${e instanceof Error ? e.message : String(e)}`);
          return;
        }
      }
    } else {
      nextWorkflow = null;
    }
    setBusy(true);
    setError(null);
    try {
      await client.saveImageProfile(
        { ...draft.profile, name: draft.profile.name.trim(), workflow: nextWorkflow },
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
      <StatusBanner error={error} notice={notice} />

      <MasterDetailLayout
        listTitle={`图像渠道（${list.length}）`}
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
          !draft ? (
            <CardGroup title="图像渠道配置">
              <EmptyState className="py-10" />
            </CardGroup>
          ) : (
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
                    <button
                      type="button"
                      onClick={() => setDeleteTarget(draft.profile)}
                      className={DANGER_BTN_CLS}
                    >
                      删除渠道
                    </button>
                  ) : undefined
                }
              />

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <FieldLabel label="名称">
                  <input
                    value={draft.profile.name}
                    onChange={(e) =>
                      setDraft({ ...draft, profile: { ...draft.profile, name: e.target.value } })
                    }
                    className={FIELD_CLS}
                  />
                </FieldLabel>
                <FieldLabel label="生图协议">
                  <select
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
                    className={`${FIELD_CLS} disabled:opacity-60`}
                  >
                    {IMAGE_PROTOCOLS.map((p) => (
                      <option key={p.value} value={p.value}>
                        {p.label}
                      </option>
                    ))}
                  </select>
                </FieldLabel>
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1.5fr_1fr]">
                <FieldLabel label="模型标识（wireId）">
                  <input
                    value={draft.profile.wireId}
                    onChange={(e) =>
                      setDraft({ ...draft, profile: { ...draft.profile, wireId: e.target.value } })
                    }
                    placeholder="如：gpt-image-1"
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
                <FieldLabel label="默认宽高比">
                  <select
                    value={draft.profile.aspectRatio}
                    onChange={(e) =>
                      setDraft({
                        ...draft,
                        profile: { ...draft.profile, aspectRatio: e.target.value },
                      })
                    }
                    className={FIELD_CLS}
                  >
                    {protoMeta.ratios.map((r) => (
                      <option key={r} value={r}>
                        {r}
                      </option>
                    ))}
                  </select>
                </FieldLabel>
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1.5fr_1fr]">
                <FieldLabel label="Base URL">
                  <input
                    value={draft.profile.baseUrl}
                    onChange={(e) =>
                      setDraft({ ...draft, profile: { ...draft.profile, baseUrl: e.target.value } })
                    }
                    placeholder="https://..."
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
                <FieldLabel label="请求路径（可选）">
                  <input
                    value={draft.profile.path}
                    onChange={(e) =>
                      setDraft({ ...draft, profile: { ...draft.profile, path: e.target.value } })
                    }
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
              </div>

              <FieldLabel label="API Key">
                <input
                  type="password"
                  value={draft.apiKey}
                  onChange={(e) => setDraft({ ...draft, apiKey: e.target.value })}
                  className={`${FIELD_CLS} font-mono`}
                />
              </FieldLabel>

              {draft.profile.protocol === "COMFYUI" && (
                <div className="flex flex-col gap-2 rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 p-3">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="text-[12px] font-medium text-[var(--mio-text)]">
                      ComfyUI 节点探测与工作流校验
                    </span>
                    <div className="flex items-center gap-1.5">
                      <button
                        type="button"
                        disabled={comfyBusy || !draft.profile.baseUrl.trim()}
                        onClick={() => void handleFetchComfyDefs()}
                        className={GHOST_BTN_CLS}
                      >
                        {comfyBusy ? "探测中…" : "拉取节点定义"}
                      </button>
                      <button
                        type="button"
                        disabled={comfyBusy || !draft.profile.baseUrl.trim()}
                        onClick={() => void handleVerifyComfy()}
                        className={GHOST_BTN_CLS}
                      >
                        校验工作流
                      </button>
                    </div>
                  </div>
                  <textarea
                    rows={4}
                    value={comfyGraphJson}
                    onChange={(e) => setComfyGraphJson(e.target.value)}
                    placeholder='{"1": {"class_type": "..."}}'
                    className={`${FIELD_CLS} resize-y font-mono text-[11.5px]`}
                  />
                  {comfyMsg && (
                    <div className="text-[11.5px] text-[var(--mio-accent)]">{comfyMsg}</div>
                  )}
                </div>
              )}

              <div className="flex justify-end gap-2 border-t border-[var(--mio-border)]/60 pt-3">
                <button
                  type="button"
                  disabled={busy || !draft.profile.name.trim()}
                  onClick={() => void handleSave()}
                  className={PRIMARY_BTN_CLS}
                >
                  保存图像渠道
                </button>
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
