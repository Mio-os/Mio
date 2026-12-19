import { useEffect, useState } from "react";
import type { VideoProfile } from "@/api/configTypes";
import type { ComfyWorkflow, VideoTask } from "@/api/creationTypes";
import type { JsonValue } from "@/api/generated/mioModel.generated";
import type { MioBackendClient } from "@/api/mioClient";
import {
  AppIcons,
  Button,
  ConfirmDialog,
  EntityIcon,
  IconButton,
  ModalDialog,
  Surface,
  TextArea,
} from "@/designsystem";
import { isWorkflowMediaProtocol } from "@/shared";
import { useNavStore } from "@/store/navStore";
import { ComfyArgsForm } from "./ComfyArgsForm";
import {
  hasComfyPromptParam,
  serializeComfyArguments,
  visibleComfyParams,
} from "./comfyFormUtils";
import { isVideoTaskActive } from "./creationStore";

interface VideoComposerCardProps {
  client: MioBackendClient;
  videoProfiles: VideoProfile[];
  videoTasks: VideoTask[];
  busy: boolean;
  loadWorkflow: (profileId: string) => Promise<ComfyWorkflow | null>;
  onSubmit: (
    profileId: string,
    prompt: string,
    comfyArgs: Record<string, JsonValue> | null,
  ) => Promise<void>;
  onStop: (id: string) => Promise<void>;
  onResume: (id: string) => Promise<void>;
  onDelete: (id: string) => Promise<void>;
}

const PHASE_LABELS: Record<string, string> = {
  PENDING: "等待中",
  SUBMITTING: "提交中",
  QUEUED: "排队中",
  RUNNING: "生成中",
  DOWNLOADING: "下载中",
  DONE: "已完成",
  FAILED: "失败",
  CANCELLED: "已取消",
  EXPIRED: "已过期",
  PAUSED: "已暂停",
  DELETING: "删除中",
  DELETED: "已删除",
};

/** 创作库：视频生成输入台（胶囊渠道弹窗 + 统一强类型 ComfyArgsForm + 参数摘要 + 队列严格状态机）。 */
export function VideoComposerCard({
  client,
  videoProfiles,
  videoTasks,
  busy,
  loadWorkflow,
  onSubmit,
  onStop,
  onResume,
  onDelete,
}: VideoComposerCardProps) {
  const openSettingsSection = useNavStore((s) => s.openSettingsSection);
  const [profileId, setProfileId] = useState("");
  const [prompt, setPrompt] = useState("");
  const [workflow, setWorkflow] = useState<ComfyWorkflow | null>(null);
  const [fields, setFields] = useState<Record<string, string>>({});
  const [pickerOpen, setPickerOpen] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<VideoTask | null>(null);

  useEffect(() => {
    if (profileId && videoProfiles.some((p) => p.id === profileId)) return;
    setProfileId(videoProfiles[0]?.id ?? "");
  }, [videoProfiles, profileId]);

  const activeProfile = videoProfiles.find((p) => p.id === profileId) ?? null;

  useEffect(() => {
    setFields({});
    if (!profileId || !activeProfile || !isWorkflowMediaProtocol(activeProfile.protocol)) {
      setWorkflow(null);
      return;
    }
    if (activeProfile.workflow) {
      setWorkflow(activeProfile.workflow);
      return;
    }
    let cancelled = false;
    void loadWorkflow(profileId)
      .then((wf) => {
        if (!cancelled) setWorkflow(wf);
      })
      .catch((err) => {
        if (!cancelled) {
          console.warn("[VideoComposerCard] 加载视频工作流参数失败:", err);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [profileId, activeProfile?.protocol, activeProfile?.workflow, loadWorkflow]);

  const isComfy = isWorkflowMediaProtocol(activeProfile?.protocol);
  const needsMainPrompt = !isComfy || hasComfyPromptParam(workflow);
  const comfyParamCount = visibleComfyParams(workflow).length;

  const queueTasks = videoTasks.filter(
    (t) => t.phase !== "DONE" && t.phase !== "DELETED" && (!t.owner || t.owner === "library"),
  );
  const canSubmit = !busy && Boolean(profileId) && (needsMainPrompt ? Boolean(prompt.trim()) : true);

  async function submit() {
    if (!canSubmit) return;
    const args = isComfy ? serializeComfyArguments(workflow, fields, prompt) : null;
    await onSubmit(profileId, prompt, args);
  }

  return (
    <Surface slot="card" className="flex flex-col gap-3.5 rounded-[20px] p-5">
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
          placeholder="描述你想生成的视频镜头、动作与氛围…（Ctrl+Enter 快速生成）"
          className="min-h-[82px] py-2.5 text-[13.5px] leading-relaxed"
        />
      )}

      {isComfy && (
        <ComfyArgsForm workflow={workflow} fields={fields} client={client} onChange={setFields} />
      )}

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() =>
              videoProfiles.length > 0
                ? setPickerOpen(true)
                : openSettingsSection("providers_video")
            }
            className="mio-tactile inline-flex h-9 cursor-pointer items-center gap-2 rounded-full border border-[var(--mio-border)] bg-[var(--mio-surface-container)]/70 px-3.5 text-[12.5px] font-medium text-[var(--mio-text)]"
          >
            <AppIcons.Video className="h-4 w-4 text-[var(--mio-accent)]" />
            <span className="max-w-[240px] truncate">
              {activeProfile ? `${activeProfile.name} (${activeProfile.protocol})` : "未配置视频渠道"}
            </span>
          </button>

          {activeProfile && (
            <div className="flex flex-wrap items-center gap-1.5 text-[11.5px] text-[var(--mio-text-muted)]">
              {activeProfile.aspectRatio && (
                <span className="rounded-full bg-[var(--mio-surface-container)] px-2.5 py-1 font-mono">
                  {activeProfile.aspectRatio}
                </span>
              )}
              {activeProfile.duration && (
                <span className="rounded-full bg-[var(--mio-surface-container)] px-2.5 py-1 font-mono">
                  {activeProfile.duration}s
                </span>
              )}
              {activeProfile.resolution && (
                <span className="rounded-full bg-[var(--mio-surface-container)] px-2.5 py-1 font-mono">
                  {activeProfile.resolution}
                </span>
              )}
              {isComfy && comfyParamCount > 0 && (
                <span className="rounded-full bg-[var(--mio-surface-container)] px-2.5 py-1">
                  {comfyParamCount} 项参数
                </span>
              )}
            </div>
          )}

          {videoProfiles.length === 0 && (
            <button
              type="button"
              onClick={() => openSettingsSection("providers_video")}
              className="mio-tactile cursor-pointer text-[12px] font-medium text-[var(--mio-accent)]"
            >
              前往配置视频渠道 →
            </button>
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
            <AppIcons.Video className="h-4 w-4" />
          )}
          <span>{busy ? "提交中…" : "生成视频"}</span>
        </Button>
      </div>

      {queueTasks.length > 0 && (
        <div className="flex flex-col gap-2 border-t border-[var(--mio-border)]/65 pt-3">
          <div className="text-[12px] font-medium text-[var(--mio-text-muted)]">
            任务队列（{queueTasks.length}）
          </div>
          {queueTasks.map((task) => {
            const active = isVideoTaskActive(task);
            const canResume = task.phase === "PAUSED";
            return (
              <div
                key={task.id}
                className="flex items-center justify-between gap-3 rounded-[12px] bg-[var(--mio-surface-container)]/65 px-3.5 py-2.5 text-[12.5px]"
              >
                <div className="min-w-0 flex-1">
                  <div className="flex items-center gap-2">
                    <span
                      className={`rounded-full px-2 py-0.5 text-[10.5px] font-medium ${
                        active
                          ? "bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]"
                          : "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]"
                      }`}
                    >
                      {PHASE_LABELS[task.phase] ?? task.phase}
                    </span>
                    <span className="truncate font-medium text-[var(--mio-text)]">
                      {task.prompt || task.profileName || task.id}
                    </span>
                  </div>
                  {task.detail && (
                    <div className="mt-0.5 truncate text-[11px] text-[var(--mio-text-muted)]">
                      {task.detail}
                    </div>
                  )}
                </div>

                <div className="flex shrink-0 items-center gap-1">
                  {active && (
                    <IconButton label="暂停跟踪" size="sm" onClick={() => void onStop(task.id)}>
                      <AppIcons.Stop className="h-3.5 w-3.5" />
                    </IconButton>
                  )}
                  {canResume && (
                    <IconButton label="恢复任务" size="sm" onClick={() => void onResume(task.id)}>
                      <AppIcons.Refresh className="h-3.5 w-3.5" />
                    </IconButton>
                  )}
                  <IconButton label="删除任务" size="sm" danger onClick={() => setDeleteTarget(task)}>
                    <AppIcons.Delete className="h-3.5 w-3.5" />
                  </IconButton>
                </div>
              </div>
            );
          })}
        </div>
      )}

      <ModalDialog open={pickerOpen} onClose={() => setPickerOpen(false)} maxWidthClass="max-w-[460px]">
        <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
          <span className="text-[15px] font-semibold text-[var(--mio-text)]">选择视频渠道</span>
          <IconButton label="关闭" size="sm" onClick={() => setPickerOpen(false)}>
            <AppIcons.Close className="h-4 w-4" />
          </IconButton>
        </div>
        <div className="flex max-h-[68vh] flex-col gap-2 overflow-y-auto p-5">
          {videoProfiles.map((p) => {
            const active = p.id === profileId;
            return (
              <button
                key={p.id}
                type="button"
                onClick={() => {
                  setProfileId(p.id);
                  setPickerOpen(false);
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
                      {[p.wireId || p.protocol, p.aspectRatio, p.duration ? `${p.duration}s` : null, p.resolution]
                        .filter(Boolean)
                        .join(" · ")}
                    </span>
                  </span>
                </span>
                <span className="shrink-0 font-mono text-[11px] opacity-75">{p.protocol}</span>
              </button>
            );
          })}
          <div className="mt-2 flex justify-end border-t border-[var(--mio-border)]/65 pt-3">
            <Button
              onClick={() => {
                setPickerOpen(false);
                openSettingsSection("providers_video");
              }}
              variant="secondary"
            >
              管理视频渠道 →
            </Button>
          </div>
        </div>
      </ModalDialog>

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除视频任务？"
        description={
          deleteTarget
            ? `确定删除任务「${deleteTarget.prompt || deleteTarget.profileName || deleteTarget.id}」？`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={() => {
          if (!deleteTarget) return;
          const id = deleteTarget.id;
          setDeleteTarget(null);
          void onDelete(id);
        }}
      />
    </Surface>
  );
}
