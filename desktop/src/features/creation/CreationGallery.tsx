import { useEffect, useState } from "react";
import type { MediaImageEntry } from "@/api/configTypes";
import type { VideoTask } from "@/api/creationTypes";
import type { MioBackendClient } from "@/api/mioClient";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useCreationStore } from "./creationStore";

interface CreationGalleryProps {
  mode: "image" | "video";
  client: MioBackendClient;
  images: MediaImageEntry[];
  completedVideos: VideoTask[];
  onDeleteImage: (ref: string) => Promise<void>;
  onDeleteVideo: (id: string) => Promise<void>;
}

function triggerBlobDownload(url: string, filename: string) {
  const a = document.createElement("a");
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
}

function formatTime(ts?: number | null): string {
  if (!ts) return "";
  const d = new Date(ts);
  return `${d.getMonth() + 1}/${d.getDate()} ${String(d.getHours()).padStart(2, "0")}:${String(d.getMinutes()).padStart(2, "0")}`;
}

function AuthImageTile({
  entry,
  client,
  onOpen,
}: {
  entry: MediaImageEntry;
  client: MioBackendClient;
  onOpen: (url: string) => void;
}) {
  const cachedUrl = useCreationStore((s) => s.blobUrls[`img:${entry.reference}`]);
  const ensureImageBlobUrl = useCreationStore((s) => s.ensureImageBlobUrl);

  useEffect(() => {
    if (!cachedUrl) {
      void ensureImageBlobUrl(client, entry.reference);
    }
  }, [cachedUrl, client, ensureImageBlobUrl, entry.reference]);

  return (
    <button
      type="button"
      onClick={() => cachedUrl && onOpen(cachedUrl)}
      className="mio-slot-card mio-tactile group relative flex w-full cursor-pointer flex-col overflow-hidden rounded-[16px] text-left"
    >
      <div className="relative aspect-square w-full overflow-hidden bg-[var(--mio-surface-container)]">
        {cachedUrl ? (
          <img
            src={cachedUrl}
            alt="创作作品"
            loading="lazy"
            className="h-full w-full object-cover"
          />
        ) : (
          <div className="flex h-full w-full items-center justify-center">
            <AppIcons.Loading className="h-4 w-4 animate-spin text-[var(--mio-text-muted)]" />
          </div>
        )}
      </div>
      <div className="flex items-center justify-between gap-2 px-3 py-2 text-[11px] text-[var(--mio-text-muted)]">
        <span className="truncate font-mono">
          {entry.width && entry.height ? `${entry.width}×${entry.height}` : "图片"}
        </span>
        <span className="shrink-0">{formatTime(entry.time)}</span>
      </div>
    </button>
  );
}

function AuthVideoTile({
  task,
  client,
  onOpen,
}: {
  task: VideoTask;
  client: MioBackendClient;
  onOpen: (url: string) => void;
}) {
  const cachedUrl = useCreationStore((s) => s.blobUrls[`vid:${task.id}`]);
  const ensureVideoBlobUrl = useCreationStore((s) => s.ensureVideoBlobUrl);

  useEffect(() => {
    if (!cachedUrl) {
      void ensureVideoBlobUrl(client, task.id);
    }
  }, [cachedUrl, client, ensureVideoBlobUrl, task.id]);

  return (
    <button
      type="button"
      onClick={() => cachedUrl && onOpen(cachedUrl)}
      className="mio-slot-card mio-tactile flex w-full cursor-pointer flex-col overflow-hidden rounded-[16px] text-left"
    >
      <div className="relative aspect-video w-full overflow-hidden bg-[var(--mio-surface-container)]">
        {cachedUrl ? (
          <video
            src={cachedUrl}
            muted
            playsInline
            preload="metadata"
            className="h-full w-full object-cover"
          />
        ) : (
          <div className="flex h-full w-full items-center justify-center">
            <AppIcons.Video className="h-6 w-6 text-[var(--mio-text-muted)]" />
          </div>
        )}
      </div>
      <div className="flex flex-col gap-0.5 px-3 py-2">
        <div className="truncate text-[12px] font-medium text-[var(--mio-text)]">
          {task.prompt || task.profileName || "视频作品"}
        </div>
        <div className="flex items-center justify-between text-[11px] text-[var(--mio-text-muted)]">
          <span>{task.profileName}</span>
          <span>{formatTime(task.updated)}</span>
        </div>
      </div>
    </button>
  );
}

type PreviewTarget =
  | { kind: "image"; ref: string; url: string; label: string }
  | { kind: "video"; id: string; url: string; label: string };

/** 创作库作品画廊（响应式多列网格 + 居中灯箱预览 + 下载与删除）。 */
export function CreationGallery({
  mode,
  client,
  images,
  completedVideos,
  onDeleteImage,
  onDeleteVideo,
}: CreationGalleryProps) {
  const [preview, setPreview] = useState<PreviewTarget | null>(null);
  const [confirmDelete, setConfirmDelete] = useState<PreviewTarget | null>(null);
  const count = mode === "image" ? images.length : completedVideos.length;

  return (
    <div className="flex flex-col gap-3">
      <div className="flex items-center justify-between px-1">
        <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">
          {mode === "image" ? "近期图片作品" : "已完成视频作品"}
        </span>
        <span className="font-mono text-[12px] text-[var(--mio-text-muted)]">{count} 项</span>
      </div>

      {count === 0 ? (
        <div className="mio-slot-card flex min-h-[220px] items-center justify-center rounded-[20px]">
          <EmptyState />
        </div>
      ) : mode === "image" ? (
        <div className="grid grid-cols-2 gap-3.5 sm:grid-cols-3 lg:grid-cols-4">
          {images.map((entry) => (
            <AuthImageTile
              key={entry.reference}
              entry={entry}
              client={client}
              onOpen={(url) =>
                setPreview({ kind: "image", ref: entry.reference, url, label: formatTime(entry.time) })
              }
            />
          ))}
        </div>
      ) : (
        <div className="grid grid-cols-1 gap-3.5 sm:grid-cols-2 lg:grid-cols-3">
          {completedVideos.map((task) => (
            <AuthVideoTile
              key={task.id}
              task={task}
              client={client}
              onOpen={(url) =>
                setPreview({
                  kind: "video",
                  id: task.id,
                  url,
                  label: task.prompt || task.profileName || "视频作品",
                })
              }
            />
          ))}
        </div>
      )}

      {/* 居中作品灯箱 */}
      <ModalDialog
        open={preview !== null}
        onClose={() => setPreview(null)}
        maxWidthClass="max-w-[780px]"
      >
        {preview && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="truncate text-[14px] font-semibold text-[var(--mio-text)]">
                {preview.label || "作品预览"}
              </span>
              <div className="flex shrink-0 items-center gap-1">
                <IconButton
                  label="下载作品"
                  size="sm"
                  onClick={() =>
                    triggerBlobDownload(
                      preview.url,
                      preview.kind === "image"
                        ? `mio-image-${Date.now()}.png`
                        : `mio-video-${Date.now()}.mp4`,
                    )
                  }
                >
                  <AppIcons.Export className="h-4 w-4" />
                </IconButton>
                <IconButton
                  label="删除作品"
                  size="sm"
                  danger
                  onClick={() => setConfirmDelete(preview)}
                >
                  <AppIcons.Delete className="h-4 w-4" />
                </IconButton>
                <IconButton label="关闭" size="sm" onClick={() => setPreview(null)}>
                  <AppIcons.Close className="h-4 w-4" />
                </IconButton>
              </div>
            </div>
            <div className="flex max-h-[76vh] items-center justify-center overflow-auto bg-[var(--mio-preview-scrim)] p-4">
              {preview.kind === "image" ? (
                <img
                  src={preview.url}
                  alt="作品大图"
                  className="max-h-[70vh] max-w-full rounded-[12px] object-contain"
                />
              ) : (
                <video
                  src={preview.url}
                  controls
                  autoPlay
                  className="max-h-[70vh] max-w-full rounded-[12px]"
                />
              )}
            </div>
          </>
        )}
      </ModalDialog>

      <ConfirmDialog
        open={confirmDelete !== null}
        title={confirmDelete?.kind === "video" ? "删除视频作品？" : "删除图片作品？"}
        description="确定永久删除此作品？此操作不可撤销。"
        confirmLabel="删除"
        danger
        onClose={() => setConfirmDelete(null)}
        onConfirm={() => {
          if (!confirmDelete) return;
          const target = confirmDelete;
          setConfirmDelete(null);
          setPreview(null);
          if (target.kind === "image") void onDeleteImage(target.ref);
          else void onDeleteVideo(target.id);
        }}
      />
    </div>
  );
}
