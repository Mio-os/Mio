import { useEffect, useState } from "react";
import type { AdvancedImageProfile } from "@/api/configTypes";
import type { ComfyImageJob } from "@/api/creationTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { ModelInfo } from "@/api/types";
import { EntityIcon, FIELD_CLS, GHOST_BTN_CLS, PRIMARY_BTN_CLS } from "@/designsystem";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { ModelBrandIcon } from "@/designsystem/icons/ModelBrandIcon";
import { useNavStore } from "@/store/navStore";
import { ComfyArgsForm } from "./ComfyArgsForm";
import {
  allowedRatiosForProtocol,
  hasComfyPromptParam,
  serializeComfyArguments,
  visibleComfyParams,
} from "./comfyFormUtils";
import type { ImageSourceRef } from "./creationStore";

interface ImageComposerCardProps {
  client: MioBackendClient;
  imageModels: ModelInfo[];
  imageProfiles: AdvancedImageProfile[];
  comfyJobs: ComfyImageJob[];
  busy: boolean;
  onGenerate: (
    source: ImageSourceRef,
    prompt: string,
    aspectRatio: string,
    comfyArgs: Record<string, unknown> | null,
  ) => Promise<void>;
  onResumeComfy: (id: string) => Promise<void>;
}

/** 创作库：生图工作台（按协议约束比例 + 完整 ComfyUI 动态参数表单 + 队列状态机严格对齐）。 */
export function ImageComposerCard({
  client,
  imageModels,
  imageProfiles,
  comfyJobs,
  busy,
  onGenerate,
  onResumeComfy,
}: ImageComposerCardProps) {
  const openSettingsSection = useNavStore((s) => s.openSettingsSection);
  const [prompt, setPrompt] = useState("");
  const [source, setSource] = useState<ImageSourceRef | null>(null);
  const [aspectRatio, setAspectRatio] = useState("1:1");
  const [comfyFields, setComfyFields] = useState<Record<string, string>>({});
  const [dismissedJobIds, setDismissedJobIds] = useState<Record<string, boolean>>({});
  const [sourcePickerOpen, setSourcePickerOpen] = useState(false);

  // 自动选中首个可用生图渠道
  useEffect(() => {
    if (source) {
      const stillExists =
        source.mode === "ADVANCED"
          ? imageProfiles.some((p) => p.id === source.id)
          : imageModels.some((m) => m.id === source.id);
      if (stillExists) return;
    }
    if (imageProfiles.length > 0) {
      const first = imageProfiles[0];
      const allowed = allowedRatiosForProtocol(first.protocol);
      setSource({ mode: "ADVANCED", id: first.id });
      setAspectRatio(allowed.includes(first.aspectRatio) ? first.aspectRatio : allowed[0]);
      setComfyFields({});
    } else if (imageModels.length > 0) {
      setSource({ mode: "SIMPLE", id: imageModels[0].id });
      setComfyFields({});
    } else {
      setSource(null);
    }
  }, [imageModels, imageProfiles, source]);

  const activeProfile =
    source?.mode === "ADVANCED" ? imageProfiles.find((p) => p.id === source.id) ?? null : null;
  const activeModel =
    source?.mode === "SIMPLE" ? imageModels.find((m) => m.id === source.id) ?? null : null;
  const isComfy = activeProfile?.protocol === "COMFYUI";
  const comfyWf = isComfy ? activeProfile.workflow ?? null : null;
  const needsMainPrompt = !isComfy || hasComfyPromptParam(comfyWf);
  const allowedRatios = allowedRatiosForProtocol(activeProfile?.protocol);

  useEffect(() => {
    if (activeProfile && !isComfy && !allowedRatios.includes(aspectRatio)) {
      setAspectRatio(
        allowedRatios.includes(activeProfile.aspectRatio)
          ? activeProfile.aspectRatio
          : allowedRatios[0],
      );
    }
  }, [activeProfile?.id, activeProfile?.protocol]);

  const activeSourceLabel = activeProfile
    ? `${activeProfile.name} (${activeProfile.protocol})`
    : activeModel
      ? activeModel.name || activeModel.wireId
      : "未配置生图渠道";

  const activeComfyJobs = comfyJobs.filter(
    (j) => j.owner === "library" && j.state !== "已保存" && !dismissedJobIds[j.id],
  );
  const hasAnySource = imageProfiles.length > 0 || imageModels.length > 0;
  const canSubmit = !busy && Boolean(source) && (needsMainPrompt ? Boolean(prompt.trim()) : true);

  async function submit() {
    if (!canSubmit || !source) return;
    const args = isComfy ? serializeComfyArguments(comfyWf, comfyFields, prompt) : null;
    await onGenerate(source, prompt, aspectRatio, args);
  }

  const comfyParamCount = visibleComfyParams(comfyWf).length;

  return (
    <div className="mio-slot-card flex flex-col gap-3.5 rounded-[20px] p-5">
      {needsMainPrompt && (
        <textarea
          rows={3}
          value={prompt}
          onChange={(e) => setPrompt(e.target.value)}
          onKeyDown={(e) => {
            if ((e.ctrlKey || e.metaKey) && e.key === "Enter") {
              e.preventDefault();
              void submit();
            }
          }}
          placeholder="描述你想生成的画面内容…（Ctrl+Enter 快速生成）"
          className={`${FIELD_CLS} min-h-[82px] resize-y py-2.5 text-[13.5px] leading-relaxed`}
        />
      )}

      {isComfy && (
        <ComfyArgsForm
          workflow={comfyWf}
          fields={comfyFields}
          client={client}
          onChange={setComfyFields}
        />
      )}

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() =>
              hasAnySource
                ? setSourcePickerOpen(true)
                : openSettingsSection("providers_image")
            }
            className="mio-tactile inline-flex h-9 cursor-pointer items-center gap-2 rounded-full border border-[var(--mio-border)] bg-[var(--mio-surface-container)]/70 px-3.5 text-[12.5px] font-medium text-[var(--mio-text)]"
          >
            <AppIcons.Image className="h-4 w-4 text-[var(--mio-accent)]" />
            <span className="max-w-[240px] truncate">{activeSourceLabel}</span>
          </button>

          {activeProfile && !isComfy && (
            <select
              value={aspectRatio}
              onChange={(e) => setAspectRatio(e.target.value)}
              aria-label="宽高比"
              className="h-9 rounded-full border border-[var(--mio-border)] bg-[var(--mio-surface-container)]/70 px-3 text-[12.5px] text-[var(--mio-text)] outline-none"
            >
              {allowedRatios.map((r) => (
                <option key={r} value={r}>
                  比例 {r}
                </option>
              ))}
            </select>
          )}

          {isComfy && comfyParamCount > 0 && (
            <span className="rounded-full bg-[var(--mio-surface-container)] px-2.5 py-1 text-[11.5px] text-[var(--mio-text-muted)]">
              ComfyUI · {comfyParamCount} 项参数
            </span>
          )}

          {!hasAnySource && (
            <button
              type="button"
              onClick={() => openSettingsSection("providers_image")}
              className="mio-tactile cursor-pointer text-[12px] font-medium text-[var(--mio-accent)]"
            >
              前往配置图像渠道 →
            </button>
          )}
        </div>

        <button
          type="button"
          disabled={!canSubmit}
          onClick={() => void submit()}
          className={PRIMARY_BTN_CLS}
        >
          {busy ? (
            <AppIcons.Loading className="h-4 w-4 animate-spin" />
          ) : (
            <AppIcons.Creation className="h-4 w-4" />
          )}
          <span>{busy ? "生成中…" : "生成图片"}</span>
        </button>
      </div>

      {activeComfyJobs.length > 0 && (
        <div className="flex flex-col gap-2 border-t border-[var(--mio-border)]/65 pt-3">
          <div className="text-[12px] font-medium text-[var(--mio-text-muted)]">
            ComfyUI 图像作业（{activeComfyJobs.length}）
          </div>
          {activeComfyJobs.map((job) => (
            <div
              key={job.id}
              className="flex items-center justify-between gap-2 rounded-[12px] bg-[var(--mio-surface-container)]/65 px-3 py-2 text-[12px]"
            >
              <div className="min-w-0">
                <span
                  className={
                    job.state === "失败"
                      ? "font-medium text-[var(--mio-danger)]"
                      : "font-medium text-[var(--mio-text)]"
                  }
                >
                  {job.state}
                </span>
                {job.detail && (
                  <span className="ml-2 truncate text-[var(--mio-text-muted)]">{job.detail}</span>
                )}
              </div>
              <div className="flex shrink-0 items-center gap-1.5">
                {job.state === "已暂停" && (
                  <button
                    type="button"
                    onClick={() => void onResumeComfy(job.id)}
                    className="mio-tactile shrink-0 cursor-pointer rounded-full bg-[var(--mio-accent-soft)] px-2.5 py-1 text-[11.5px] font-medium text-[var(--mio-accent-soft-fg)]"
                  >
                    恢复
                  </button>
                )}
                {job.state === "失败" && (
                  <IconButton
                    label="隐藏失败记录"
                    size="sm"
                    onClick={() => setDismissedJobIds((prev) => ({ ...prev, [job.id]: true }))}
                  >
                    <AppIcons.Close className="h-3.5 w-3.5" />
                  </IconButton>
                )}
              </div>
            </div>
          ))}
        </div>
      )}

      {/* 图像来源切换弹窗 */}
      <ModalDialog
        open={sourcePickerOpen}
        onClose={() => setSourcePickerOpen(false)}
        maxWidthClass="max-w-[460px]"
      >
        <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
          <span className="text-[15px] font-semibold text-[var(--mio-text)]">选择生图渠道</span>
          <IconButton label="关闭" size="sm" onClick={() => setSourcePickerOpen(false)}>
            <AppIcons.Close className="h-4 w-4" />
          </IconButton>
        </div>
        <div className="flex max-h-[68vh] flex-col gap-4 overflow-y-auto p-5">
          {imageProfiles.length > 0 && (
            <div className="flex flex-col gap-1.5">
              <div className="text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                图像生成渠道（高级）
              </div>
              {imageProfiles.map((p) => {
                const active = source?.mode === "ADVANCED" && source.id === p.id;
                const ratios = allowedRatiosForProtocol(p.protocol);
                return (
                  <button
                    key={p.id}
                    type="button"
                    onClick={() => {
                      setSource({ mode: "ADVANCED", id: p.id });
                      setAspectRatio(ratios.includes(p.aspectRatio) ? p.aspectRatio : ratios[0]);
                      setComfyFields({});
                      setSourcePickerOpen(false);
                    }}
                    className={`mio-tactile flex w-full cursor-pointer items-center justify-between gap-2.5 rounded-[12px] border px-3.5 py-2.5 text-left text-[13px] ${
                      active
                        ? "border-[var(--mio-accent)]/65 bg-[var(--mio-accent-soft)]/50 text-[var(--mio-accent-soft-fg)]"
                        : "border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/40 text-[var(--mio-text)]"
                    }`}
                  >
                    <span className="flex min-w-0 items-center gap-2.5">
                      <EntityIcon name={p.name} brandType="provider" size={28} />
                      <span className="min-w-0">
                        <span className="block truncate font-medium">{p.name}</span>
                        <span className="block truncate font-mono text-[11px] opacity-70">
                          {p.wireId || p.protocol} · {p.aspectRatio}
                        </span>
                      </span>
                    </span>
                    <span className="shrink-0 font-mono text-[11px] opacity-75">{p.protocol}</span>
                  </button>
                );
              })}
            </div>
          )}

          {imageModels.length > 0 && (
            <div className="flex flex-col gap-1.5">
              <div className="text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                通用提供商生图模型（IMAGE）
              </div>
              {imageModels.map((m) => {
                const active = source?.mode === "SIMPLE" && source.id === m.id;
                return (
                  <button
                    key={m.id}
                    type="button"
                    onClick={() => {
                      setSource({ mode: "SIMPLE", id: m.id });
                      setComfyFields({});
                      setSourcePickerOpen(false);
                    }}
                    className={`mio-tactile flex w-full cursor-pointer items-center justify-between gap-2.5 rounded-[12px] border px-3.5 py-2.5 text-left text-[13px] ${
                      active
                        ? "border-[var(--mio-accent)]/65 bg-[var(--mio-accent-soft)]/50 text-[var(--mio-accent-soft-fg)]"
                        : "border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/40 text-[var(--mio-text)]"
                    }`}
                  >
                    <span className="flex min-w-0 items-center gap-2.5">
                      <ModelBrandIcon wireId={m.wireId} name={m.name} className="h-5 w-5 shrink-0" />
                      <span className="min-w-0">
                        <span className="block truncate font-medium">{m.name || m.wireId}</span>
                        <span className="block truncate font-mono text-[11px] opacity-70">{m.wireId}</span>
                      </span>
                    </span>
                    <span className="shrink-0 text-[11px] opacity-75">{m.providerName}</span>
                  </button>
                );
              })}
            </div>
          )}

          <div className="flex justify-end border-t border-[var(--mio-border)]/65 pt-3">
            <button
              type="button"
              onClick={() => {
                setSourcePickerOpen(false);
                openSettingsSection("providers_image");
              }}
              className={GHOST_BTN_CLS}
            >
              管理图像渠道 →
            </button>
          </div>
        </div>
      </ModalDialog>
    </div>
  );
}
