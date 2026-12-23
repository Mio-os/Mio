import { useEffect, useState } from "react";
import type { MediaImageEntry } from "@/api/configTypes";
import type { VideoTask } from "@/api/creationTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { MediaImageInfo } from "@/api/runtimeTypes";
import {
  AppIcons,
  Button,
  ConfirmDialog,
  EmptyState,
  IconButton,
  ModalDialog,
  showToast,
  Surface,
} from "@/designsystem";
import { formatBytes } from "@/shared";
import { extFromMime } from "./comfyFormUtils";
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

function formatVideoDur(ms?: number): string {
  if (!ms || ms <= 0) return "";
  const sec = Math.max(1, Math.round(ms / 1000));
  return `${sec}s`;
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
  const key = `img:${entry.reference}`;
  const cachedUrl = useCreationStore((s) => s.blobUrls[key]);
  const failed = useCreationStore((s) => Boolean(s.failedBlobs[key]));
  const ensureImageBlobUrl = useCreationStore((s) => s.ensureImageBlobUrl);
  const [imgError, setImgError] = useState(false);

  useEffect(() => {
    setImgError(false);
  }, [cachedUrl]);

  useEffect(() => {
    if (!cachedUrl && !failed) {
      void ensureImageBlobUrl(client, entry.reference);
    }
  }, [cachedUrl, failed, client, ensureImageBlobUrl, entry.reference]);

  return (
    <Surface
      as="button"
      type="button"
      slot="card"
      onClick={() => cachedUrl && onOpen(cachedUrl)}
      className="mio-tactile group relative flex w-full cursor-pointer flex-col overflow-hidden rounded-mio-lg text-left"
    >
      <div className="relative aspect-square min-h-[120px] w-full overflow-hidden bg-[var(--mio-surface-container)]">
        {cachedUrl && !imgError ? (
          <img
            src={cachedUrl}
            alt={entry.creation?.prompt || "生成作品"}
            onError={() => setImgError(true)}
            className="h-full w-full object-cover transition-transform duration-300 group-hover:scale-[1.03]"
          />
        ) : failed || imgError ? (
          <div className="flex h-full min-h-[120px] w-full flex-col items-center justify-center gap-1.5 px-2 text-center text-mio-xs text-[var(--mio-text-muted)]">
            <AppIcons.Image className="h-5 w-5 opacity-45" />
            <span>{imgError ? "图片加载或解码失败" : "加载失败"}</span>
          </div>
        ) : (
          <div className="flex h-full w-full items-center justify-center text-[var(--mio-text-muted)]">
            <AppIcons.Loading className="h-5 w-5 animate-spin opacity-60" />
          </div>
        )}
        {entry.creation && (
          <div className="absolute left-2 top-2 flex items-center gap-1">
            <span className="rounded-full border border-[var(--mio-border)]/75 bg-[var(--mio-surface)]/88 px-2 py-0.5 text-mio-2xs font-medium text-[var(--mio-text)]">
              {entry.creation.mode === "ADVANCED" ? "高级" : "生图"}
            </span>
            {entry.creation.origin === "TOOLCALL" && (
              <span className="rounded-full border border-[var(--mio-border)]/75 bg-[var(--mio-surface)]/88 px-2 py-0.5 text-mio-2xs text-[var(--mio-text-muted)]">
                对话
              </span>
            )}
          </div>
        )}
      </div>
      <div className="flex flex-col gap-0.5 px-3 py-2 text-mio-xs text-[var(--mio-text-muted)]">
        {entry.creation?.prompt && (
          <span className="line-clamp-2 break-words text-mio-sm text-[var(--mio-text)]">
            {entry.creation.prompt}
          </span>
        )}
        <div className="flex items-center justify-between gap-2">
          <span className="truncate font-mono">
            {entry.width && entry.height ? `${entry.width}×${entry.height}` : "图片"}
          </span>
          <span className="shrink-0">{formatTime(entry.time)}</span>
        </div>
      </div>
    </Surface>
  );
}

function AuthVideoTile({
  task,
  onOpen,
}: {
  task: VideoTask;
  onOpen: () => void;
}) {
  const dur = formatVideoDur(task.durationMs);
  return (
    <Surface
      as="button"
      type="button"
      slot="card"
      onClick={onOpen}
      className="mio-tactile group relative flex w-full cursor-pointer flex-col overflow-hidden rounded-mio-lg text-left"
    >
      <div className="relative flex aspect-video w-full items-center justify-center overflow-hidden bg-[var(--mio-surface-container)]">
        <div className="flex h-11 w-11 items-center justify-center rounded-full bg-[var(--mio-accent-soft)] text-[var(--mio-accent)] transition-transform duration-200 group-hover:scale-105">
          <AppIcons.Video className="h-5 w-5" />
        </div>
        {task.profileName && (
          <span className="absolute left-2.5 top-2.5 rounded-full border border-[var(--mio-border)]/75 bg-[var(--mio-surface)]/88 px-2 py-0.5 text-mio-2xs text-[var(--mio-text)]">
            {task.profileName}
          </span>
        )}
        {dur && (
          <span className="absolute right-2.5 top-2.5 rounded-full border border-[var(--mio-border)]/75 bg-[var(--mio-surface)]/88 px-2 py-0.5 font-mono text-mio-2xs text-[var(--mio-text)]">
            {dur}
          </span>
        )}
      </div>
      <div className="flex flex-col gap-0.5 px-3 py-2.5">
        <div className="line-clamp-2 break-words text-mio-sm font-medium text-[var(--mio-text)]">
          {task.prompt || task.profileName || "视频作品"}
        </div>
        <div className="flex items-center justify-between text-mio-xs text-[var(--mio-text-muted)]">
          <span className="truncate font-mono">
            {task.width && task.height ? `${task.width}×${task.height}` : task.profileName}
          </span>
          <span className="shrink-0">{formatTime(task.updated)}</span>
        </div>
      </div>
    </Surface>
  );
}

type PreviewTarget =
  | { kind: "image"; ref: string; url: string; label: string; prompt?: string }
  | { kind: "video"; id: string; url: string | null; label: string; prompt?: string; loading?: boolean };

/** 创作库作品画廊（防失败永转圈 + 视频按需加载 + 灯箱接入 `getMediaImageInfo` 元数据与提示词复制）。 */
export function CreationGallery({
  mode,
  client,
  images,
  completedVideos,
  onDeleteImage,
  onDeleteVideo,
}: CreationGalleryProps) {
  const ensureVideoBlobUrl = useCreationStore((s) => s.ensureVideoBlobUrl);
  const [previewState, setPreviewState] = useState<{
    ownerClient: MioBackendClient;
    target: PreviewTarget;
  } | null>(null);
  const [imageInfo, setImageInfo] = useState<MediaImageInfo | null>(null);
  const [lightboxImgError, setLightboxImgError] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState<PreviewTarget | null>(null);
  const preview = previewState && previewState.ownerClient === client ? previewState.target : null;
  const activeConfirmDelete = preview ? confirmDelete : null;
  const count = mode === "image" ? images.length : completedVideos.length;

  useEffect(() => {
    setPreviewState(null);
    setConfirmDelete(null);
    setImageInfo(null);
  }, [client]);

  useEffect(() => {
    setLightboxImgError(false);
  }, [preview?.url]);

  useEffect(() => {
    if (!preview || preview.kind !== "image") {
      setImageInfo(null);
      return;
    }
    let cancelled = false;
    setImageInfo(null);
    void client
      .getMediaImageInfo(preview.ref)
      .then((info) => {
        if (!cancelled) setImageInfo(info);
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, [client, preview?.kind === "image" ? preview.ref : null]);

  async function openVideoPreview(task: VideoTask) {
    const reqClient = client;
    setPreviewState({
      ownerClient: reqClient,
      target: {
        kind: "video",
        id: task.id,
        url: null,
        label: task.prompt || task.profileName || "视频作品",
        prompt: task.prompt,
        loading: true,
      },
    });
    const url = await ensureVideoBlobUrl(reqClient, task.id);
    setPreviewState((cur) =>
      cur &&
      cur.ownerClient === reqClient &&
      cur.target.kind === "video" &&
      cur.target.id === task.id
        ? { ownerClient: reqClient, target: { ...cur.target, url, loading: false } }
        : cur,
    );
  }

  const effectivePrompt =
    (preview?.kind === "image" ? imageInfo?.description || preview.prompt : preview?.prompt) ?? "";

  return (
    <div className="flex flex-col gap-3">
      <div className="flex items-center justify-between px-1">
        <span className="text-mio-base font-semibold text-[var(--mio-text)]">
          {mode === "image" ? "近期图片作品" : "已完成视频作品"}
        </span>
        <span className="font-mono text-mio-sm text-[var(--mio-text-muted)]">{count} 项</span>
      </div>

      {count === 0 ? (
        <Surface slot="card" className="flex min-h-[248px] items-center justify-center rounded-mio-xl">
          <EmptyState size="panel" icon={mode === "image" ? "Image" : "Video"} />
        </Surface>
      ) : mode === "image" ? (
        <div className="grid grid-cols-2 gap-3.5 sm:grid-cols-3 lg:grid-cols-4">
          {images.map((entry) => (
            <AuthImageTile
              key={entry.reference}
              entry={entry}
              client={client}
              onOpen={(url) =>
                setPreviewState({
                  ownerClient: client,
                  target: {
                    kind: "image",
                    ref: entry.reference,
                    url,
                    label: entry.creation?.prompt || formatTime(entry.time) || "图片作品",
                    prompt: entry.creation?.prompt,
                  },
                })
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
              onOpen={() => void openVideoPreview(task)}
            />
          ))}
        </div>
      )}

      {/* 居中作品灯箱 + 元数据详情 */}
      <ModalDialog
        open={preview !== null}
        onClose={() => setPreviewState(null)}
        maxWidthClass="max-w-[min(calc(100vw-var(--mio-space-2xl)),780px)]"
      >
        {preview && (
          <>
            <div className="flex h-[52px] shrink-0 items-center justify-between gap-2 border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="truncate text-mio-md font-semibold text-[var(--mio-text)]">
                {preview.label || "作品预览"}
              </span>
              <div className="flex shrink-0 items-center gap-1">
                {effectivePrompt && (
                  <Button
                    onClick={() => {
                      void navigator.clipboard
                        .writeText(effectivePrompt)
                        .then(() => {
                          showToast("已复制提示词", "success");
                        })
                        .catch((err) => {
                          showToast(
                            `复制提示词失败：${err instanceof Error ? err.message : String(err)}`,
                            "error",
                          );
                        });
                    }}
                    variant="secondary"
                  >
                    复制提示词
                  </Button>
                )}
                {preview.url && (
                  <IconButton
                    label="下载作品"
                    size="sm"
                    onClick={() =>
                      triggerBlobDownload(
                        preview.url!,
                        preview.kind === "image"
                          ? `mio-image-${Date.now()}.${extFromMime(imageInfo?.mime, "png")}`
                          : `mio-video-${Date.now()}.mp4`,
                      )
                    }
                  >
                    <AppIcons.Export className="h-4 w-4" />
                  </IconButton>
                )}
                <IconButton
                  label="删除作品"
                  size="sm"
                  danger
                  onClick={() => setConfirmDelete(preview)}
                >
                  <AppIcons.Delete className="h-4 w-4" />
                </IconButton>
                <IconButton label="关闭" size="sm" onClick={() => setPreviewState(null)}>
                  <AppIcons.Close className="h-4 w-4" />
                </IconButton>
              </div>
            </div>
            <div className="flex min-h-0 flex-1 justify-center overflow-auto bg-[var(--mio-preview-scrim)] p-4">
              {preview.kind === "image" ? (
                lightboxImgError ? (
                  <div className="my-auto flex min-h-[200px] w-full flex-col items-center justify-center gap-2 py-10 text-mio-base text-[var(--mio-text-muted)]">
                    <AppIcons.Image className="h-7 w-7 opacity-45" />
                    <span>图片加载或解码失败</span>
                  </div>
                ) : (
                  <img
                    src={preview.url}
                    alt="作品大图"
                    onError={() => setLightboxImgError(true)}
                    className="max-h-full max-w-full rounded-mio-md object-contain"
                  />
                )
              ) : preview.loading ? (
                <div className="my-auto flex items-center gap-2 py-16 text-mio-base text-[var(--mio-text-muted)]">
                  <AppIcons.Loading className="h-5 w-5 animate-spin" />
                  <span>正在加载视频流…</span>
                </div>
              ) : preview.url ? (
                <video
                  src={preview.url}
                  controls
                  autoPlay
                  className="max-h-full max-w-full rounded-mio-md object-contain"
                />
              ) : (
                <div className="my-auto py-16 text-mio-base text-[var(--mio-danger)]">视频加载失败</div>
              )}
            </div>
            {(imageInfo || effectivePrompt) && (
              <div className="flex max-h-[min(160px,32dvh)] shrink-0 flex-col gap-1.5 overflow-y-auto border-t border-[var(--mio-border)]/70 px-5 py-3 text-mio-sm text-[var(--mio-text-muted)]">
                {effectivePrompt && (
                  <div className="select-text break-words text-mio-sm text-[var(--mio-text)]">
                    {effectivePrompt}
                  </div>
                )}
                {imageInfo && (
                  <div className="flex flex-wrap items-center gap-x-4 gap-y-1 font-mono text-mio-xs">
                    {imageInfo.width && imageInfo.height && (
                      <span>
                        {imageInfo.width}×{imageInfo.height}
                      </span>
                    )}
                    {imageInfo.mime && <span>{imageInfo.mime}</span>}
                    {imageInfo.sizeBytes != null && <span>{formatBytes(imageInfo.sizeBytes)}</span>}
                    {imageInfo.sha256 && <span>SHA256 {imageInfo.sha256.slice(0, 12)}</span>}
                  </div>
                )}
              </div>
            )}
          </>
        )}
      </ModalDialog>

      <ConfirmDialog
        open={activeConfirmDelete !== null}
        title={activeConfirmDelete?.kind === "video" ? "删除视频作品？" : "删除图片作品？"}
        description="确定永久删除此作品？此操作不可撤销。"
        confirmLabel="删除"
        danger
        onClose={() => setConfirmDelete(null)}
        onConfirm={() => {
          if (!activeConfirmDelete) return;
          const target = activeConfirmDelete;
          setConfirmDelete(null);
          setPreviewState(null);
          if (target.kind === "image") void onDeleteImage(target.ref);
          else void onDeleteVideo(target.id);
        }}
      />
    </div>
  );
}
