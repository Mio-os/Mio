import { useEffect, useState } from "react";
import type { GalleryImageStorage, MediaImageEntry } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { MediaImageInfo } from "@/api/runtimeTypes";
import {
  AppIcons,
  Button,
  CardGroup,
  ConfirmDialog,
  EmptyState,
  IconButton,
  ImageWithFallback,
  ListRow,
  ModalDialog,
  StatusBanner,
} from "@/designsystem";
import { DisconnectedCard, formatBytes, useClientScope } from "@/shared";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { R2MediaSettingsCard } from "./R2MediaSettingsCard";

function triggerMediaDownload(url: string, reference: string, mime?: string | null) {
  const ext = mime?.includes("jpeg")
    ? "jpg"
    : mime?.includes("webp")
      ? "webp"
      : mime?.includes("gif")
        ? "gif"
        : "png";
  const safeRef = reference.replace(/[^a-zA-Z0-9_-]+/g, "-").slice(0, 32) || "media";
  const a = document.createElement("a");
  a.href = url;
  a.download = `${safeRef}.${ext}`;
  document.body.appendChild(a);
  a.click();
  a.remove();
}

function MediaListThumb({
  client,
  reference,
  alt,
}: {
  client: MioBackendClient;
  reference: string;
  alt: string;
}) {
  const [thumbUrl, setThumbUrl] = useState<string | null>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    let cancelled = false;
    let objUrl: string | null = null;
    setThumbUrl(null);
    setFailed(false);
    void client
      .fetchMediaBlob(reference)
      .then((blob) => {
        if (cancelled) return;
        objUrl = URL.createObjectURL(blob);
        setThumbUrl(objUrl);
      })
      .catch(() => {
        if (!cancelled) setFailed(true);
      });
    return () => {
      cancelled = true;
      if (objUrl) URL.revokeObjectURL(objUrl);
    };
  }, [client, reference]);

  return (
    <div className="flex h-10 w-10 shrink-0 items-center justify-center overflow-hidden rounded-mio-sm border-mio-hairline border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]">
      {thumbUrl || failed ? (
        <ImageWithFallback
          src={failed ? "" : thumbUrl}
          alt={alt}
          className="h-full w-full object-cover"
          fallback={
            <AppIcons.Image
              aria-label="缩略图加载失败"
              className="h-4 w-4 text-[var(--mio-text-muted)] opacity-55"
            />
          }
        />
      ) : (
        <AppIcons.Loading className="h-3.5 w-3.5 animate-spin text-[var(--mio-text-muted)] opacity-55" />
      )}
    </div>
  );
}

/**
 * 应用数据 · 媒体中转与管理（独立模块 `features/data`，仅保留唯一只读大图灯箱白名单）。
 */
export function MediaSection() {
  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const activePage = useNavStore((s) => s.activePage);
  const scopeRev = useScopeRevision("media");
  const [storage, setStorage] = useState<GalleryImageStorage | null>(null);
  const [images, setImages] = useState<MediaImageEntry[]>([]);
  const [previewTarget, setPreviewTarget] = useState<MediaImageEntry | null>(null);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [previewInfo, setPreviewInfo] = useState<MediaImageInfo | null>(null);
  const [previewBlobFailed, setPreviewBlobFailed] = useState(false);
  const [loadingPreview, setLoadingPreview] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<MediaImageEntry | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const scope = useClientScope(client);

  async function reload() {
    const run = scope.beginChannel("load");
    if (!run) return;
    const res = await run.awaitCurrent(
      Promise.all([
        run.client.getMediaImageStorage(),
        run.client.listMediaImages(),
      ]),
    );
    if (!res.ok) return;
    const [st, list] = res.value;
    run.apply(() => {
      setStorage(st);
      setImages(list);
    });
  }

  useEffect(() => {
    scope.invalidateChannel("load");
    setStorage(null);
    setImages([]);
    setPreviewTarget(null);
    setDeleteTarget(null);
    setNotice(null);
    setError(null);
    const run = scope.begin();
    if (!run) return;
    reload().catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [client, activeNodeId]);

  useEffect(() => {
    if (scopeRev === 0) return;
    const run = scope.begin();
    if (!run) return;
    reload().catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [scopeRev]);

  useEffect(() => {
    if (activePage !== "settings") {
      setNotice(null);
      setError(null);
    }
  }, [activePage]);

  useEffect(() => {
    if (!client || !previewTarget) {
      setPreviewUrl(null);
      setPreviewInfo(null);
      setPreviewBlobFailed(false);
      return;
    }
    let cancelled = false;
    let objUrl: string | null = null;
    setLoadingPreview(true);
    setPreviewInfo(null);
    setPreviewUrl(null);
    setPreviewBlobFailed(false);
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
        } else {
          setPreviewBlobFailed(true);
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
      <StatusBanner
        error={error}
        notice={notice}
        onDismiss={() => {
          setError(null);
          setNotice(null);
        }}
      />

      <R2MediaSettingsCard
        client={client}
        nodeId={activeNodeId}
        onNotice={setNotice}
        onError={setError}
      />

      <CardGroup
        title="媒体存储概览"
        titleAction={
          <Button
            onClick={() => {
              const run = scope.begin();
              if (!run) return;
              void reload().catch((e) =>
                run.apply(() => setError(e instanceof Error ? e.message : String(e))),
              );
            }}
            variant="secondary"
          >
            刷新
          </Button>
        }
      >
        {storage ? (
          <div className="text-mio-sm text-[var(--mio-text-muted)]">
            {storage.count} 张媒体 · 本地缓存 {formatBytes(storage.localBytes)}
          </div>
        ) : (
          <EmptyState className="py-4" />
        )}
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
              leading={
                <MediaListThumb
                  client={client}
                  reference={img.reference}
                  alt={img.creation?.prompt || img.reference}
                />
              }
              title={
                <div className="flex min-w-0 items-center gap-2">
                  <span className="truncate font-mono text-mio-sm">{img.reference}</span>
                  <span
                    className={`shrink-0 rounded-mio-pill px-2 py-0.5 text-mio-2xs ${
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

      {/* 白名单：只读图片大图灯箱 */}
      <ModalDialog
        open={previewTarget !== null}
        onClose={() => setPreviewTarget(null)}
        maxWidthClass="max-w-[var(--mio-dialog-w-lg)]"
      >
        {previewTarget && (
          <>
            <div className="flex h-[52px] shrink-0 items-center justify-between gap-2 border-b-mio-hairline border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="truncate text-mio-md font-semibold text-[var(--mio-text)]">
                {previewInfo?.title || previewInfo?.originalFileName || previewTarget.reference}
              </span>
              <div className="flex shrink-0 items-center gap-1">
                {previewUrl && (
                  <IconButton
                    label="下载媒体"
                    size="sm"
                    onClick={() =>
                      triggerMediaDownload(previewUrl, previewTarget.reference, previewInfo?.mime)
                    }
                  >
                    <AppIcons.Export className="h-4 w-4" />
                  </IconButton>
                )}
                <IconButton
                  label="删除媒体"
                  size="sm"
                  danger
                  onClick={() => setDeleteTarget(previewTarget)}
                >
                  <AppIcons.Delete className="h-4 w-4" />
                </IconButton>
                <IconButton label="关闭" size="sm" onClick={() => setPreviewTarget(null)}>
                  <AppIcons.Close className="h-4 w-4" />
                </IconButton>
              </div>
            </div>
            <div className="flex min-h-0 flex-1 flex-col gap-3.5 overflow-y-auto p-5">
              {loadingPreview ? (
                <div className="py-10 text-center text-mio-sm text-[var(--mio-text-muted)]">
                  加载媒体信息…
                </div>
              ) : (
                <>
                  {(previewUrl || previewBlobFailed) && (
                    <div className="flex max-h-[280px] min-h-[140px] shrink-0 items-center justify-center overflow-hidden rounded-mio-md border-mio-hairline border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)] p-2">
                      <ImageWithFallback
                        src={previewBlobFailed ? "" : previewUrl}
                        resetKey={previewTarget.reference}
                        alt={previewInfo?.title || previewTarget.reference}
                        className="max-h-[260px] max-w-full rounded-mio-sm object-contain"
                        fallback={
                          <div className="flex flex-col items-center justify-center gap-2 px-4 py-6 text-mio-sm text-[var(--mio-text-muted)]">
                            <AppIcons.Image className="h-6 w-6 opacity-45" />
                            <span>图片加载或解码失败</span>
                          </div>
                        }
                      />
                    </div>
                  )}
                  <div className="divide-y-mio-hairline divide-[var(--mio-border)]/60 rounded-mio-md border-mio-hairline border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/75 px-3 text-mio-sm">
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
                        <span className="select-text truncate font-mono text-mio-xs text-[var(--mio-text)]">
                          {previewInfo.sha256}
                        </span>
                      </div>
                    )}
                    <div className="flex justify-between gap-2 py-2">
                      <span className="text-[var(--mio-text-muted)]">时间</span>
                      <span className="text-[var(--mio-text)]">
                        {previewInfo?.time ?? previewTarget.time
                          ? new Date(
                              (previewInfo?.time ?? previewTarget.time) as number,
                            ).toLocaleString()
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
          if (!deleteTarget) return;
          const run = scope.begin();
          if (!run) return;
          const target = deleteTarget;
          try {
            await run.client.deleteMediaImages([target.reference]);
          } catch (e) {
            if (!run.isCurrent()) return;
            throw e;
          }
          if (
            !run.apply(() => {
              setDeleteTarget(null);
              setError(null);
              setNotice("已删除媒体条目");
              if (previewTarget?.reference === target.reference) setPreviewTarget(null);
            })
          ) {
            return;
          }
          await reload().catch((e) => {
            run.apply(() => setError(e instanceof Error ? e.message : String(e)));
          });
        }}
      />
    </div>
  );
}
