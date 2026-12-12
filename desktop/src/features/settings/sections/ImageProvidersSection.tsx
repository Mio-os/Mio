import { useEffect, useRef, useState } from "react";
import type { AdvancedImageProfile, AdvancedImageProtocol } from "@/api/configTypes";
import type { ComfyWorkflow } from "@/api/creationTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityIcon } from "@/designsystem/components/EntityIcon";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";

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

/** 提供商分栏 2：图像生成渠道（直连 `/creation/image-profiles`，配置独立隔离）。 */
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

  async function reload() {
    if (!client) return;
    setList(await client.listImageProfiles());
  }

  useEffect(() => {
    setError(null);
    setNotice(null);
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setError(null);
      setNotice(null);
      setDraft({
        profile: {
          id: `img-${Date.now()}`,
          name: "",
          baseUrl: "",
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

  async function openEdit(item: AdvancedImageProfile) {
    if (!client) return;
    const access = await client.getImageProfileAccess(item.id).catch(() => null);
    const mergedProfile = access?.profile ? { ...item, ...access.profile } : { ...item };
    setComfyMsg(null);
    setComfyGraphJson(
      mergedProfile.workflow ? JSON.stringify(mergedProfile.workflow, null, 2) : "{}",
    );
    setDraft({ profile: mergedProfile, apiKey: access?.apiKey ?? "" });
  }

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
      setDraft(null);
      await reload();
      setNotice("图像渠道已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />
      <CardGroup title={`图像生成渠道（${list.length}）`} padding="list" divided>
        {list.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          list.map((item) => (
            <ListRow
              key={item.id}
              appearance="grouped"
              stopTrailingPropagation
              onClick={() => void openEdit(item)}
              leading={<EntityIcon name={item.name} brandType="provider" size={34} />}
              title={item.name}
              badge={
                <span className="rounded-full bg-[var(--mio-accent-soft)]/70 px-2 py-0.5 text-[10.5px] font-medium text-[var(--mio-accent-soft-fg)]">
                  {item.protocol}
                </span>
              }
              subtitle={
                <span className="font-mono">
                  {item.wireId || "默认模型"} · {item.aspectRatio}
                </span>
              }
              trailing={
                <IconButton
                  label="删除图像渠道"
                  size="sm"
                  danger
                  onClick={() => setDeleteTarget(item)}
                >
                  <AppIcons.Delete className="h-3.5 w-3.5" />
                </IconButton>
              }
            />
          ))
        )}
      </CardGroup>

      <ModalDialog open={draft !== null} onClose={() => setDraft(null)} maxWidthClass="max-w-[520px]">
        {draft && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="text-[15px] font-semibold text-[var(--mio-text)]">图像生成渠道</span>
              <IconButton label="关闭" size="sm" onClick={() => setDraft(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="flex flex-col gap-3.5 p-5">
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <FieldLabel label="名称">
                  <input
                    autoFocus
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
                    disabled={list.some((x) => x.id === draft.profile.id)}
                    onChange={(e) => {
                      const nextProto = e.target.value as AdvancedImageProtocol;
                      const meta = IMAGE_PROTOCOLS.find((x) => x.value === nextProto) ?? IMAGE_PROTOCOLS[0];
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
                    rows={3}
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

              <div className="flex justify-end gap-2 pt-1">
                <button type="button" onClick={() => setDraft(null)} className={GHOST_BTN_CLS}>
                  取消
                </button>
                <button
                  type="button"
                  disabled={busy || !draft.profile.name.trim()}
                  onClick={() => void handleSave()}
                  className={PRIMARY_BTN_CLS}
                >
                  保存
                </button>
              </div>
            </div>
          </>
        )}
      </ModalDialog>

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
          await reload();
          setNotice(`已删除图像渠道：${target.name}`);
        }}
      />
    </div>
  );
}
