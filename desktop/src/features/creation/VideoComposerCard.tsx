import { useEffect, useState } from "react";
import type { VideoProfile } from "@/api/configTypes";
import type { ComfyWorkflow, VideoTask } from "@/api/creationTypes";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { FIELD_CLS, PRIMARY_BTN_CLS } from "@/designsystem";
import { useNavStore } from "@/store/navStore";
import { isVideoTaskActive } from "./creationStore";

interface VideoComposerCardProps {
  videoProfiles: VideoProfile[];
  videoTasks: VideoTask[];
  busy: boolean;
  loadWorkflow: (profileId: string) => Promise<ComfyWorkflow | null>;
  onSubmit: (profileId: string, prompt: string, comfyFields: Record<string, string>) => Promise<void>;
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

/** 创作库：视频生成输入台 + ComfyUI 动态参数 + 进行中/失败任务队列控制。 */
export function VideoComposerCard({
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
  const [deleteTarget, setDeleteTarget] = useState<VideoTask | null>(null);

  useEffect(() => {
    if (profileId && videoProfiles.some((p) => p.id === profileId)) return;
    setProfileId(videoProfiles[0]?.id ?? "");
  }, [videoProfiles, profileId]);

  useEffect(() => {
    setFields({});
    if (!profileId) {
      setWorkflow(null);
      return;
    }
    let cancelled = false;
    loadWorkflow(profileId)
      .then((wf) => {
        if (!cancelled) setWorkflow(wf);
      })
      .catch(() => {
        if (!cancelled) setWorkflow(null);
      });
    return () => {
      cancelled = true;
    };
  }, [profileId, loadWorkflow]);

  const wfFields = workflow?.parameters ?? [];
  const queueTasks = videoTasks.filter((t) => t.phase !== "DONE");

  async function submit() {
    if (!profileId || (!prompt.trim() && wfFields.length === 0) || busy) return;
    await onSubmit(profileId, prompt, fields);
  }

  return (
    <div className="mio-slot-card flex flex-col gap-3.5 rounded-[20px] p-5">
      <textarea
        rows={3}
        value={prompt}
        onChange={(e) => setPrompt(e.target.value)}
        placeholder="描述视频镜头、动作与氛围…"
        className={`${FIELD_CLS} min-h-[82px] resize-y py-2.5 text-[13.5px] leading-relaxed`}
      />

      {wfFields.length > 0 && (
        <div className="grid grid-cols-1 gap-2.5 rounded-[14px] bg-[var(--mio-surface-container)]/50 p-3 sm:grid-cols-2">
          {wfFields.map((f, idx) => {
            const key = f.key || `field_${idx}`;
            const defaultStr =
              f.default === undefined || f.default === null ? "" : String(f.default);
            const choices = f.choices ?? [];
            return (
              <label key={key} className="flex flex-col gap-1 text-[11.5px] text-[var(--mio-text-muted)]">
                <span>{f.label || f.description || key}</span>
                {choices.length > 0 ? (
                  <select
                    value={fields[key] ?? defaultStr}
                    onChange={(e) => setFields((prev) => ({ ...prev, [key]: e.target.value }))}
                    className={FIELD_CLS}
                  >
                    {choices.map((opt) => (
                      <option key={opt} value={opt}>
                        {opt}
                      </option>
                    ))}
                  </select>
                ) : (
                  <input
                    value={fields[key] ?? defaultStr}
                    onChange={(e) => setFields((prev) => ({ ...prev, [key]: e.target.value }))}
                    placeholder={f.type ? `${f.type}` : undefined}
                    className={FIELD_CLS}
                  />
                )}
              </label>
            );
          })}
        </div>
      )}

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap items-center gap-2">
          {videoProfiles.length > 0 ? (
            <select
              value={profileId}
              onChange={(e) => setProfileId(e.target.value)}
              aria-label="选择视频生成渠道"
              className="h-9 rounded-full border border-[var(--mio-border)] bg-[var(--mio-surface-container)]/70 px-3.5 text-[12.5px] font-medium text-[var(--mio-text)] outline-none"
            >
              {videoProfiles.map((p) => (
                <option key={p.id} value={p.id}>
                  {p.name} ({p.protocol})
                </option>
              ))}
            </select>
          ) : (
            <button
              type="button"
              onClick={() => openSettingsSection("providers_video")}
              className="mio-tactile cursor-pointer text-[12px] font-medium text-[var(--mio-accent)]"
            >
              前往配置视频渠道 →
            </button>
          )}
        </div>

        <button
          type="button"
          disabled={busy || !profileId || (!prompt.trim() && wfFields.length === 0)}
          onClick={() => void submit()}
          className={PRIMARY_BTN_CLS}
        >
          {busy ? (
            <AppIcons.Loading className="h-4 w-4 animate-spin" />
          ) : (
            <AppIcons.Video className="h-4 w-4" />
          )}
          <span>{busy ? "提交中…" : "生成视频"}</span>
        </button>
      </div>

      {queueTasks.length > 0 && (
        <div className="flex flex-col gap-2 border-t border-[var(--mio-border)]/65 pt-3">
          <div className="text-[12px] font-medium text-[var(--mio-text-muted)]">
            任务队列（{queueTasks.length}）
          </div>
          {queueTasks.map((task) => {
            const active = isVideoTaskActive(task);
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
                  {active ? (
                    <IconButton label="停止跟踪" size="sm" onClick={() => void onStop(task.id)}>
                      <AppIcons.Stop className="h-3.5 w-3.5" />
                    </IconButton>
                  ) : (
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
    </div>
  );
}
