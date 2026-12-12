import { useEffect, useState } from "react";
import type { GalleryImageStorage, MediaImageEntry } from "@/api/configTypes";
import type { MediaImageInfo } from "@/api/runtimeTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import { GHOST_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard, formatBytes } from "@/shared/node/DisconnectedCard";
import { R2MediaSettingsCard } from "./R2MediaSettingsCard";

/**
 * 设置分区：Cloudflare R2 媒体中转与图库存储（直连总插座 `/api/v1/media/*`）。
 */
export function MediaSection() {
  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const [storage, setStorage] = useState<GalleryImageStorage | null>(null);
  const [images, setImages] = useState<MediaImageEntry[]>([]);
  const [previewTarget, setPreviewTarget] = useState<MediaImageEntry | null>(null);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [previewInfo, setPreviewInfo] = useState<MediaImageInfo | null>(null);
  const [loadingPreview, setLoadingPreview] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<MediaImageEntry | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function reload() {
    if (!client) return;
    const [st, list] = await Promise.all([client.getMediaImageStorage(), client.listMediaImages()]);
    setStorage(st);
    setImages(list);
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (!client || !previewTarget) {
      setPreviewUrl(null);
      setPreviewInfo(null);
      return;
    }
    let cancelled = false;
    let objUrl: string | null = null;
    setLoadingPreview(true);
    setPreviewInfo(null);
    setPreviewUrl(null);
    Promise.allSettled([
      client.getMediaImageInfo(previewTarget.reference),
      client.fetchMediaBlob(previewTarget.reference),
    ])
      .then(([infoRes, blobRes]) => {
        if (cancelled) return;
        if (infoRes.status === "fulfilled") setPreviewInfo(infoRes.value);
        if (blobRes.status === "fulfilled") {
          objUrl = URL.createObjectURL(blobRes.value);
          setPreviewUrl(objUrl);
        }
      })
      .finally(() => {
        if (!cancelled) setLoadingPreview(false);
      });
    return () => {
      cancelled = true;
      if (objUrl) URL.revokeObjectURL(objUrl);
    };
  }, [client, previewTarget]);

  if (!client) return <DisconnectedCard />;

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <R2MediaSettingsCard
        client={client}
        nodeId={activeNodeId}
        onNotice={setNotice}
        onError={setError}
      />

      <CardGroup
        title="媒体存储概览"
        titleAction={
          <button type="button" onClick={() => void reload()} className={GHOST_BTN_CLS}>
            刷新
          </button>
        }
      >
        <div className="text-[12.5px] text-[var(--mio-text-muted)]">
          {storage
            ? `${storage.count} 张媒体 · 本地缓存 ${formatBytes(storage.localBytes)}`
            : "暂无"}
        </div>
      </CardGroup>

      <CardGroup title={`媒体条目（${images.length}）`} padding="list" divided>
        {images.length === 0 ? (
          <EmptyState className="py-6" />
        ) : (
          images.map((img) => (
            <ListRow
              key={img.reference}
              appearance="grouped"
              stopTrailingPropagation
              onClick={() => setPreviewTarget(img)}
              title={
                <div className="flex min-w-0 items-center gap-2">
                  <span className="truncate font-mono text-[12px]">{img.reference}</span>
                  <span
                    className={`shrink-0 rounded-full px-2 py-0.5 text-[10px] ${
                      img.creation
                        ? "bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]"
                        : "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]"
                    }`}
                  >
                    {img.creation ? "创作作品" : "聊天附件"}
                  </span>
                </div>
              }
              subtitle={`${img.creation?.prompt ? `${img.creation.prompt.slice(0, 36)} · ` : ""}${img.width && img.height ? `${img.width}×${img.height} · ` : ""}${img.time ? new Date(img.time).toLocaleString() : "—"}`}
              trailing={
                <IconButton
                  label="删除媒体"
                  size="sm"
                  danger
                  onClick={() => setDeleteTarget(img)}
                >
                  <AppIcons.Delete className="h-3.5 w-3.5" />
                </IconButton>
              }
            />
          ))
        )}
      </CardGroup>

      <ModalDialog
        open={previewTarget !== null}
        onClose={() => setPreviewTarget(null)}
        maxWidthClass="max-w-[560px]"
      >
        {previewTarget && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="truncate text-[14.5px] font-semibold text-[var(--mio-text)]">
                {previewInfo?.title || previewInfo?.originalFileName || previewTarget.reference}
              </span>
              <IconButton label="关闭" size="sm" onClick={() => setPreviewTarget(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="flex max-h-[75vh] flex-col gap-3.5 overflow-y-auto p-5">
              {loadingPreview ? (
                <div className="py-10 text-center text-[12.5px] text-[var(--mio-text-muted)]">
                  加载媒体信息…
                </div>
              ) : (
                <>
                  {previewUrl && (
                    <div className="flex max-h-[280px] items-center justify-center overflow-hidden rounded-[12px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/40 p-2">
                      <img
                        src={previewUrl}
                        alt={previewInfo?.title || previewTarget.reference}
                        className="max-h-[260px] max-w-full rounded-[8px] object-contain"
                      />
                    </div>
                  )}
                  <div className="divide-y divide-[var(--mio-border)]/60 rounded-[12px] border border-[var(--mio-border)]/70 px-3 text-[12px]">
                    <div className="flex justify-between gap-2 py-2">
                      <span className="text-[var(--mio-text-muted)]">引用键</span>
                      <span className="select-text break-all font-mono text-[var(--mio-text)]">
                        {previewTarget.reference}
                      </span>
                    </div>
                    {previewInfo?.mime && (
                      <div className="flex justify-between gap-2 py-2">
                        <span className="text-[var(--mio-text-muted)]">MIME</span>
                        <span className="font-mono text-[var(--mio-text)]">{previewInfo.mime}</span>
                      </div>
                    )}
                    {(previewInfo?.width || previewTarget.width) && (
                      <div className="flex justify-between gap-2 py-2">
                        <span className="text-[var(--mio-text-muted)]">尺寸</span>
                        <span className="font-mono text-[var(--mio-text)]">
                          {previewInfo?.width ?? previewTarget.width} ×{" "}
                          {previewInfo?.height ?? previewTarget.height}
                        </span>
                      </div>
                    )}
                    {previewInfo?.sizeBytes != null && (
                      <div className="flex justify-between gap-2 py-2">
                        <span className="text-[var(--mio-text-muted)]">体积</span>
                        <span className="font-mono text-[var(--mio-text)]">
                          {formatBytes(previewInfo.sizeBytes)}
                        </span>
                      </div>
                    )}
                    {previewInfo?.sha256 && (
                      <div className="flex justify-between gap-2 py-2">
                        <span className="shrink-0 text-[var(--mio-text-muted)]">SHA-256</span>
                        <span className="select-text truncate font-mono text-[11px] text-[var(--mio-text)]">
                          {previewInfo.sha256}
                        </span>
                      </div>
                    )}
                    <div className="flex justify-between gap-2 py-2">
                      <span className="text-[var(--mio-text-muted)]">时间</span>
                      <span className="text-[var(--mio-text)]">
                        {previewInfo?.time ?? previewTarget.time
                          ? new Date((previewInfo?.time ?? previewTarget.time) as number).toLocaleString()
                          : "—"}
                      </span>
                    </div>
                  </div>
                </>
              )}
            </div>
          </>
        )}
      </ModalDialog>

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除媒体条目？"
        description={
          deleteTarget
            ? `确定永久删除媒体「${deleteTarget.reference}」？此操作不可撤销。`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={async () => {
          if (!client || !deleteTarget) return;
          const target = deleteTarget;
          setDeleteTarget(null);
          await client.deleteMediaImages([target.reference]);
          setNotice("已删除媒体条目");
          if (previewTarget?.reference === target.reference) setPreviewTarget(null);
          await reload();
        }}
      />
    </div>
  );
}
