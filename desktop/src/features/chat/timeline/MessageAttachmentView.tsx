import { useEffect, useState } from "react";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import { useListAnchor } from "./ListAnchorContext";

function isDirectImageSrc(url: string): boolean {
  return (
    url.startsWith("data:") ||
    url.startsWith("http://") ||
    url.startsWith("https://") ||
    url.startsWith("blob:")
  );
}

/** 渲染消息内的图片分片：直连 data/http URL，media_* 引用经总插座拉 Blob 转 ObjectURL，并支持点击放大预览。 */
export function MessageImageAttachment({ url }: { url: string }) {
  const client = useNodeStore((s) => s.client);
  const anchor = useListAnchor();
  const [resolvedSrc, setResolvedSrc] = useState<string | null>(() =>
    isDirectImageSrc(url) ? url : null,
  );
  const [previewOpen, setPreviewOpen] = useState(false);

  useEffect(() => {
    if (isDirectImageSrc(url)) {
      setResolvedSrc(url);
      return;
    }
    if (!client || !url.trim() || url.startsWith("file://")) {
      setResolvedSrc(null);
      return;
    }
    let revoked = false;
    let objectUrl: string | null = null;
    client
      .fetchMediaBlob(url)
      .then((blob) => {
        if (revoked) return;
        objectUrl = URL.createObjectURL(blob);
        setResolvedSrc(objectUrl);
      })
      .catch(() => {
        if (!revoked) setResolvedSrc(null);
      });
    return () => {
      revoked = true;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [client, url]);

  if (!resolvedSrc) {
    return (
      <div className="mio-slot-inset inline-flex items-center gap-2 rounded-[12px] px-3 py-2 text-[12px] text-[var(--mio-text-muted)]">
        <AppIcons.Image className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
        <span className="max-w-[240px] truncate">{url}</span>
      </div>
    );
  }

  return (
    <>
      <button
        type="button"
        aria-label="预览图片附件"
        title="预览图片附件"
        onClick={() => {
          anchor.enterReading();
          setPreviewOpen(true);
        }}
        className="mio-tactile block cursor-pointer overflow-hidden rounded-[12px] border border-[var(--mio-border)]/60"
      >
        <img
          src={resolvedSrc}
          alt="图片附件"
          className="max-h-[240px] max-w-[300px] object-cover"
        />
      </button>

      <ModalDialog
        open={previewOpen}
        onClose={() => setPreviewOpen(false)}
        maxWidthClass="max-w-[min(860px,calc(100vw-48px))]"
      >
        <div className="flex items-center justify-between border-b border-[var(--mio-border)]/60 px-4 py-2.5">
          <span className="text-[13px] font-medium">图片预览</span>
          <IconButton label="关闭预览" size="sm" onClick={() => setPreviewOpen(false)}>
            <AppIcons.Close className="h-4 w-4" />
          </IconButton>
        </div>
        <div className="flex max-h-[75vh] items-center justify-center overflow-auto p-4">
          <img src={resolvedSrc} alt="图片附件大图" className="max-h-[68vh] max-w-full rounded-[10px]" />
        </div>
      </ModalDialog>
    </>
  );
}

/** 渲染消息内的文档 / MP4 视频附件卡片。 */
export function MessageDocumentAttachment({
  url,
  fileName,
}: {
  url: string;
  fileName: string;
}) {
  const displayName = fileName?.trim() || url.split(/[\\/]/).pop() || "附件文件";
  const lower = displayName.toLowerCase();
  const isVideo = lower.endsWith(".mp4") || lower.endsWith(".webm") || lower.endsWith(".mov");

  return (
    <div
      title={url}
      className="mio-slot-inset inline-flex max-w-full items-center gap-2 rounded-[12px] px-3 py-2 text-[12px]"
    >
      {isVideo ? (
        <AppIcons.Video className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
      ) : (
        <AppIcons.Code className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
      )}
      <span className="max-w-[240px] truncate font-medium text-[var(--mio-text)]">
        {displayName}
      </span>
    </div>
  );
}
