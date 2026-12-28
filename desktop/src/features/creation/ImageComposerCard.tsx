import { useEffect, useState } from "react";
import type { AdvancedImageProfile } from "@/api/configTypes";
import type { ComfyImageJob } from "@/api/creationTypes";
import type { JsonValue } from "@/api/generated/mioModel.generated";
import type { MioBackendClient } from "@/api/mioClient";
import type { ModelInfo } from "@/api/types";
import {
  AppIcons,
  Button,
  EntityIcon,
  IconButton,
  ModalDialog,
  ModelBrandIcon,
  OptionRow,
  OptionSectionHeader,
  Select,
  Surface,
  TextArea,
} from "@/designsystem";
import { isWorkflowMediaProtocol } from "@/shared";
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
    comfyArgs: Record<string, JsonValue> | null,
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
  const isComfy = isWorkflowMediaProtocol(activeProfile?.protocol);
  const comfyWf = isComfy ? activeProfile?.workflow ?? null : null;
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
    <Surface slot="card" className="flex flex-col gap-3.5 rounded-mio-xl p-5">
      {needsMainPrompt && (
        <TextArea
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
          className="min-h-[82px] py-2.5 text-mio-base leading-relaxed"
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
        <div className="flex min-w-0 max-w-full flex-wrap items-center gap-2">
          <Button
            variant="secondary"
            pill
            onClick={() =>
              hasAnySource
                ? setSourcePickerOpen(true)
                : openSettingsSection("providers_image")
            }
            className="h-9 max-w-full gap-2 border-mio-hairline border-[var(--mio-border)] bg-[var(--mio-surface-container)]/70 px-3.5 text-mio-sm font-medium text-[var(--mio-text)]"
          >
            <AppIcons.Image className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
            <span className="min-w-0 max-w-[240px] truncate">{activeSourceLabel}</span>
          </Button>

          {activeProfile && !isComfy && (
            <Select
              value={aspectRatio}
              onChange={(e) => setAspectRatio(e.target.value)}
              aria-label="宽高比"
              className="h-9 !w-auto rounded-mio-pill px-3 text-mio-sm"
            >
              {allowedRatios.map((r) => (
                <option key={r} value={r}>
                  比例 {r}
                </option>
              ))}
            </Select>
          )}

          {isComfy && comfyParamCount > 0 && (
            <span className="rounded-mio-pill bg-[var(--mio-surface-container)] px-2.5 py-1 text-mio-xs text-[var(--mio-text-muted)]">
              ComfyUI · {comfyParamCount} 项参数
            </span>
          )}

          {!hasAnySource && (
            <Button
              variant="ghost"
              size="sm"
              onClick={() => openSettingsSection("providers_image")}
              className="px-1.5 text-mio-sm font-medium text-[var(--mio-accent)]"
            >
              前往配置图像渠道 →
            </Button>
          )}
        </div>

        <Button
          disabled={!canSubmit}
          onClick={() => void submit()}
          variant="primary"
        >
          {busy ? (
            <AppIcons.Loading className="h-4 w-4 animate-spin" />
          ) : (
            <AppIcons.Creation className="h-4 w-4" />
          )}
          <span>{busy ? "生成中…" : "生成图片"}</span>
        </Button>
      </div>

      {activeComfyJobs.length > 0 && (
        <div className="flex flex-col gap-2 border-t-mio-hairline border-[var(--mio-border)]/65 pt-3">
          <div className="text-mio-sm font-medium text-[var(--mio-text-muted)]">
            ComfyUI 图像作业（{activeComfyJobs.length}）
          </div>
          {activeComfyJobs.map((job) => (
            <div
              key={job.id}
              className="flex items-center justify-between gap-2 rounded-mio-md bg-[var(--mio-surface-container)]/65 px-3 py-2 text-mio-sm"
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
                  <Button
                    variant="secondary"
                    size="xs"
                    pill
                    onClick={() => void onResumeComfy(job.id)}
                    className="bg-[var(--mio-accent-soft)] px-2.5 text-[var(--mio-accent-soft-fg)]"
                  >
                    恢复
                  </Button>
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
        maxWidthClass="max-w-[var(--mio-dialog-w-md)]"
      >
        <div className="flex h-[52px] shrink-0 items-center justify-between border-b-mio-hairline border-[var(--mio-border)]/70 pl-5 pr-3">
          <span className="text-mio-md font-semibold text-[var(--mio-text)]">选择生图渠道</span>
          <IconButton label="关闭" size="sm" onClick={() => setSourcePickerOpen(false)}>
            <AppIcons.Close className="h-4 w-4" />
          </IconButton>
        </div>
        <div className="flex min-h-0 flex-1 flex-col gap-3 overflow-y-auto p-4">
          {imageProfiles.length > 0 && (
            <div className="flex flex-col gap-0.5">
              <OptionSectionHeader first label="图像生成渠道（高级）" />
              {imageProfiles.map((p) => {
                const active = source?.mode === "ADVANCED" && source.id === p.id;
                const ratios = allowedRatiosForProtocol(p.protocol);
                return (
                  <OptionRow
                    key={p.id}
                    selected={active}
                    leading={<EntityIcon name={p.name} brandType="provider" size={24} />}
                    title={p.name}
                    subtitle={`${p.wireId || p.protocol} · ${p.aspectRatio}`}
                    subtitleMono
                    trailing={
                      <span className="shrink-0 font-mono text-mio-xs text-[var(--mio-text-muted)]">
                        {p.protocol}
                      </span>
                    }
                    onClick={() => {
                      setSource({ mode: "ADVANCED", id: p.id });
                      setAspectRatio(ratios.includes(p.aspectRatio) ? p.aspectRatio : ratios[0]);
                      setComfyFields({});
                      setSourcePickerOpen(false);
                    }}
                  />
                );
              })}
            </div>
          )}

          {imageModels.length > 0 && (
            <div className="flex flex-col gap-0.5">
              <OptionSectionHeader
                first={imageProfiles.length === 0}
                label="通用提供商生图模型（IMAGE）"
              />
              {imageModels.map((m) => {
                const active = source?.mode === "SIMPLE" && source.id === m.id;
                return (
                  <OptionRow
                    key={m.id}
                    selected={active}
                    leading={<ModelBrandIcon wireId={m.wireId} name={m.name} className="h-5 w-5 shrink-0" />}
                    title={m.name || m.wireId}
                    subtitle={m.wireId}
                    subtitleMono
                    trailing={
                      m.providerName ? (
                        <span className="shrink-0 text-mio-xs text-[var(--mio-text-muted)]">
                          {m.providerName}
                        </span>
                      ) : undefined
                    }
                    onClick={() => {
                      setSource({ mode: "SIMPLE", id: m.id });
                      setComfyFields({});
                      setSourcePickerOpen(false);
                    }}
                  />
                );
              })}
            </div>
          )}

          <div className="flex justify-end border-t-mio-hairline border-[var(--mio-border)]/65 pt-3">
            <Button
              onClick={() => {
                setSourcePickerOpen(false);
                openSettingsSection("providers_image");
              }}
              variant="secondary"
            >
              管理图像渠道 →
            </Button>
          </div>
        </div>
      </ModalDialog>
    </Surface>
  );
}
