import { useEffect, useRef, useState } from "react";
import type { AdvancedImageProfile, AdvancedImageProtocol } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { EntityIcon } from "@/designsystem/components/EntityIcon";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "./SocketGuard";

const IMAGE_PROTOCOLS: { value: AdvancedImageProtocol; label: string; ratios: string[] }[] = [
  { value: "GEMINI", label: "Gemini 生图", ratios: ["1:1", "3:4", "4:3", "9:16", "16:9", "21:9"] },
  { value: "OPENAI_IMAGES", label: "OpenAI Images", ratios: ["1:1", "3:2", "2:3"] },
  { value: "ARK_SEEDREAM", label: "火山方舟 Seedream", ratios: ["1:1", "4:3", "3:4", "16:9", "9:16"] },
  { value: "DASHSCOPE_QWEN_IMAGE", label: "通义万相", ratios: ["1:1", "4:3", "3:4", "16:9", "9:16"] },
  { value: "COMFYUI", label: "ComfyUI", ratios: ["1:1"] },
];

interface ImageProvidersSectionProps {
  createSignal: number;
}

/** 提供商分栏 2：图像生成渠道（直连 `/creation/image-profiles`，配置独立隔离）。 */
export function ImageProvidersSection({ createSignal }: ImageProvidersSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [list, setList] = useState<AdvancedImageProfile[]>([]);
  const [draft, setDraft] = useState<{ profile: AdvancedImageProfile; apiKey: string } | null>(null);
  const [busy, setBusy] = useState(false);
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
    setDraft({ profile: { ...item }, apiKey: access?.apiKey ?? "" });
  }

  async function handleSave() {
    if (!client || !draft || !draft.profile.name.trim()) return;
    setBusy(true);
    setError(null);
    try {
      await client.saveImageProfile(
        { ...draft.profile, name: draft.profile.name.trim() },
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
      <EntityCard className="flex flex-col gap-2.5">
        <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
          图像生成渠道（{list.length}）
        </div>
        {list.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          <div className="flex flex-col gap-2">
            {list.map((item) => (
              <div
                key={item.id}
                onClick={() => void openEdit(item)}
                className="mio-tactile flex cursor-pointer items-center justify-between gap-3 rounded-[13px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3.5 py-3"
              >
                <div className="flex min-w-0 items-center gap-3">
                  <EntityIcon name={item.name} brandType="provider" size={34} />
                  <div className="min-w-0">
                    <div className="flex items-center gap-2">
                      <span className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                        {item.name}
                      </span>
                      <span className="rounded-full bg-[var(--mio-accent-soft)]/70 px-2 py-0.5 text-[10.5px] font-medium text-[var(--mio-accent-soft-fg)]">
                        {item.protocol}
                      </span>
                    </div>
                    <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                      {item.wireId || "默认模型"} · {item.aspectRatio}
                    </div>
                  </div>
                </div>
                <IconButton
                  label="删除图像渠道"
                  size="sm"
                  danger
                  onClick={(e) => {
                    e.stopPropagation();
                    void client.deleteImageProfile(item.id).then(() => reload());
                  }}
                >
                  <AppIcons.Delete className="h-3.5 w-3.5" />
                </IconButton>
              </div>
            ))}
          </div>
        )}
      </EntityCard>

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
                    onChange={(e) => {
                      const nextProto = e.target.value as AdvancedImageProtocol;
                      const meta = IMAGE_PROTOCOLS.find((x) => x.value === nextProto) ?? IMAGE_PROTOCOLS[0];
                      setDraft({
                        ...draft,
                        profile: {
                          ...draft.profile,
                          protocol: nextProto,
                          aspectRatio: meta.ratios.includes(draft.profile.aspectRatio)
                            ? draft.profile.aspectRatio
                            : meta.ratios[0],
                        },
                      });
                    }}
                    className={FIELD_CLS}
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
    </div>
  );
}
