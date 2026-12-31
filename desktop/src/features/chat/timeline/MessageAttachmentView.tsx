import { AppIcons, IconButton, ImageWithFallback, InteractiveSurfaceCard, ModalDialog, Surface } from "@/designsystem";
import { NodeFilePreviewModal } from "@/shared";
import { useEffect, useState } from "react";
import { useNodeStore } from "@/store/nodeStore";
import { useListAnchor } from "./ListAnchorContext";

function isDirectImageSrc(url: string): boolean {
  return /^(?:data:|https?:\/\/|blob:)/i.test(url);
}

function fileUriToNodePath(raw: string): string {
  if (!/^file:\/\//i.test(raw)) return raw;
  let rest = raw.slice("file://".length);
  if (/^\/[A-Za-z]:/.test(rest)) rest = rest.slice(1);
  try {
    return decodeURIComponent(rest);
  } catch {
    return rest;
  }
}

/** 渲染消息内的图片分片：直连 data/http URL，media_* 引用经总插座拉 Blob 转 ObjectURL，并支持点击放大预览。 */
export function MessageImageAttachment({ url }: { url: string }) {
  const client = useNodeStore((s) => s.client);
  const anchor = useListAnchor();
  const [resolvedSrc, setResolvedSrc] = useState<string | null>(() =>
    isDirectImageSrc(url) ? url : null,
  );
  const [loadState, setLoadState] = useState<"loading" | "ready" | "error">(() =>
    isDirectImageSrc(url) ? "ready" : client && url.trim() ? "loading" : "error",
  );
  const [previewOpen, setPreviewOpen] = useState(false);

  useEffect(() => {
    if (isDirectImageSrc(url)) {
      setResolvedSrc(url);
      setLoadState("ready");
      return;
    }
    if (!client || !url.trim()) {
      setResolvedSrc(null);
      setLoadState("error");
      return;
    }
    let revoked = false;
    let objectUrl: string | null = null;
    setResolvedSrc(null);
    setLoadState("loading");
    const loader = /^file:\/\//i.test(url)
      ? client.fetchNodeFileRaw(fileUriToNodePath(url))
      : client.fetchMediaBlob(url);
    loader
      .then((blob) => {
        if (revoked) return;
        objectUrl = URL.createObjectURL(blob);
        setResolvedSrc(objectUrl);
        setLoadState("ready");
      })
      .catch(() => {
        if (!revoked) {
          setResolvedSrc(null);
          setLoadState("error");
        }
      });
    return () => {
      revoked = true;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [client, url]);

  if (loadState === "loading") {
    return (
      <Surface
        slot="imageBlock"
        className="inline-flex min-h-[84px] min-w-[140px] items-center justify-center gap-2 rounded-mio-md px-3 py-2 text-mio-sm text-[var(--mio-text-muted)]"
      >
        <AppIcons.Loading className="h-4 w-4 shrink-0 animate-spin text-[var(--mio-accent)]" />
        <span>正在加载图片…</span>
      </Surface>
    );
  }

  const effectiveSrc = loadState === "ready" ? resolvedSrc : null;

  return (
    <>
      <InteractiveSurfaceCard
        slot="imageBlock"
        radius="md"
        pressFeedback="pressable"
        aria-label="预览图片附件"
        title="预览图片附件"
        onClick={() => {
          anchor.enterReading();
          setPreviewOpen(true);
        }}
        className="block overflow-hidden p-0"
      >
        <ImageWithFallback
          src={effectiveSrc}
          alt="图片附件"
          className="max-h-[240px] max-w-[min(300px,100%)] object-cover"
          fallback={
            <div className="flex min-h-[84px] min-w-[168px] flex-col items-center justify-center gap-1.5 bg-[var(--mio-surface-container)]/75 px-4 py-3 text-mio-sm text-[var(--mio-text-muted)]">
              <AppIcons.Image className="h-5 w-5 opacity-55" />
              <span>图片加载或解码失败</span>
            </div>
          }
        />
      </InteractiveSurfaceCard>

      <ModalDialog
        open={previewOpen}
        onClose={() => setPreviewOpen(false)}
        maxWidthClass="max-w-[min(860px,calc(100vw-48px))]"
      >
        <div className="flex shrink-0 items-center justify-between border-b-mio-hairline border-[var(--mio-border)]/60 px-4 py-2.5">
          <span className="text-mio-base font-medium">图片预览</span>
          <IconButton label="关闭预览" size="sm" onClick={() => setPreviewOpen(false)}>
            <AppIcons.Close className="h-4 w-4" />
          </IconButton>
        </div>
        <div className="flex min-h-0 flex-1 justify-center overflow-auto p-4">
          <ImageWithFallback
            src={effectiveSrc}
            resetKey={previewOpen}
            alt="图片附件大图"
            className="max-h-full max-w-full rounded-mio-sm object-contain"
            fallback={
              <div className="flex min-h-[180px] w-full flex-col items-center justify-center gap-2 py-8 text-mio-base text-[var(--mio-text-muted)]">
                <AppIcons.Image className="h-7 w-7 opacity-45" />
                <span>图片加载或解码失败</span>
              </div>
            }
          />
        </div>
      </ModalDialog>
    </>
  );
}

/** 渲染消息内的文档 / MP4 视频附件卡片，支持点击预览文档或在线播放视频。 */
export function MessageDocumentAttachment({
  url,
  fileName,
}: {
  url: string;
  fileName: string;
}) {
  const client = useNodeStore((s) => s.client);
  const anchor = useListAnchor();
  const displayName = fileName?.trim() || url.split(/[\\/]/).pop() || "附件文件";
  const lower = displayName.toLowerCase();
  const isVideo = lower.endsWith(".mp4") || lower.endsWith(".webm") || lower.endsWith(".mov");
  const nodePath = fileUriToNodePath(url);
  const [open, setOpen] = useState(false);
  const [videoSrc, setVideoSrc] = useState<string | null>(null);
  const [videoErr, setVideoErr] = useState<string | null>(null);

  useEffect(() => {
    if (!open || !isVideo) {
      setVideoSrc(null);
      setVideoErr(null);
      return;
    }
    if (isDirectImageSrc(url)) {
      setVideoSrc(url);
      setVideoErr(null);
      return;
    }
    if (!client || !nodePath) {
      setVideoErr("未连接节点，无法加载视频");
      return;
    }
    let revoked = false;
    let objectUrl: string | null = null;
    setVideoSrc(null);
    setVideoErr(null);
    client
      .fetchNodeFileRaw(nodePath)
      .then((blob) => {
        if (revoked) return;
        objectUrl = URL.createObjectURL(blob);
        setVideoSrc(objectUrl);
      })
      .catch((e) => {
        if (!revoked) setVideoErr(e instanceof Error ? e.message : String(e));
      });
    return () => {
      revoked = true;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [open, isVideo, client, url, nodePath]);

  return (
    <>
      <InteractiveSurfaceCard
        title={url}
        onClick={() => {
          anchor.enterReading();
          setOpen(true);
        }}
        slot="foldedBox"
        radius="md"
        pressFeedback="tactile"
        className="inline-flex max-w-full items-center gap-2 px-3 py-2 text-mio-sm"
      >
        {isVideo ? (
          <AppIcons.Video className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
        ) : (
          <AppIcons.Code className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
        )}
        <span className="max-w-[240px] truncate font-medium text-[var(--mio-text)]">
          {displayName}
        </span>
      </InteractiveSurfaceCard>

      {isVideo ? (
        <ModalDialog
          open={open}
          onClose={() => setOpen(false)}
          maxWidthClass="max-w-[min(860px,calc(100vw-48px))]"
        >
          <div className="flex shrink-0 items-center justify-between border-b-mio-hairline border-[var(--mio-border)]/60 px-4 py-2.5">
            <span className="truncate text-mio-base font-medium">{displayName}</span>
            <IconButton label="关闭预览" size="sm" onClick={() => setOpen(false)}>
              <AppIcons.Close className="h-4 w-4" />
            </IconButton>
          </div>
          <div className="flex min-h-0 flex-1 justify-center overflow-auto p-4">
            {videoErr ? (
              <span className="my-auto text-mio-sm text-[var(--mio-danger)]">{videoErr}</span>
            ) : videoSrc ? (
              <video src={videoSrc} controls autoPlay className="max-h-full max-w-full rounded-mio-sm object-contain" />
            ) : (
              <AppIcons.Loading className="my-auto h-5 w-5 animate-spin text-[var(--mio-accent)]" />
            )}
          </div>
        </ModalDialog>
      ) : (
        <NodeFilePreviewModal
          open={open}
          path={nodePath}
          title={displayName}
          onClose={() => setOpen(false)}
        />
      )}
    </>
  );
}
