import { useEffect, useState } from "react";
import type { MediaImageEntry, StoredDocumentInfo } from "@/api/configTypes";
import {
  AppIcons,
  Button,
  EmptyState,
  IconButton,
  ImageWithFallback,
  ModalDialog,
  StatusBanner,
} from "@/designsystem";
import { formatBytes } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { makeAttachmentId, readBlobAsDataUrl, type StagedAttachment } from "./composerAttachments";

interface InAppFilesModalProps {
  open: boolean;
  onClose: () => void;
  onConfirm: (items: StagedAttachment[]) => void;
}

/**
 * 应用内附件选择器（1:1 对齐安卓 `InAppFilesPicker.kt`）：
 * 展示当前节点已存图库图片（网格缩略图）与文档附件（列表），多选后零拷贝直接复用原路径/引用入栏。
 */
export function InAppFilesModal({ open, onClose, onConfirm }: InAppFilesModalProps) {
  if (!open) return null;
  return <InAppFilesModalContent onClose={onClose} onConfirm={onConfirm} />;
}

function InAppFilesModalContent({
  onClose,
  onConfirm,
}: Omit<InAppFilesModalProps, "open">) {
  const client = useNodeStore((s) => s.client);
  const [images, setImages] = useState<MediaImageEntry[]>([]);
  const [docs, setDocs] = useState<StoredDocumentInfo[]>([]);
  const [thumbs, setThumbs] = useState<Record<string, string>>({});
  const [failedThumbs, setFailedThumbs] = useState<Record<string, boolean>>({});
  const [blobs, setBlobs] = useState<Record<string, Blob>>({});
  const [selectedImages, setSelectedImages] = useState<string[]>([]);
  const [selectedDocs, setSelectedDocs] = useState<string[]>([]);
  const [loading, setLoading] = useState(() => Boolean(client));
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!client) {
      setImages([]);
      setDocs([]);
      setThumbs({});
      setFailedThumbs({});
      setBlobs({});
      setSelectedImages([]);
      setSelectedDocs([]);
      setLoading(false);
      setError(null);
      return;
    }
    let cancelled = false;
    const createdUrls: string[] = [];
    setLoading(true);
    setError(null);
    setImages([]);
    setDocs([]);
    setSelectedImages([]);
    setSelectedDocs([]);
    setThumbs({});
    setFailedThumbs({});
    setBlobs({});

    Promise.allSettled([
      client.listMediaImages(),
      client.listAttachmentDocuments(),
    ])
      .then(async ([imgRes, docRes]) => {
        if (cancelled) return;
        const errors: string[] = [];
        const imgList =
          imgRes.status === "fulfilled"
            ? imgRes.value
            : (errors.push(
                `图片列表加载失败：${imgRes.reason instanceof Error ? imgRes.reason.message : String(imgRes.reason)}`,
              ),
              [] as MediaImageEntry[]);
        const docList =
          docRes.status === "fulfilled"
            ? docRes.value
            : (errors.push(
                `文档列表加载失败：${docRes.reason instanceof Error ? docRes.reason.message : String(docRes.reason)}`,
              ),
              [] as StoredDocumentInfo[]);
        setImages(imgList);
        setDocs(docList);
        if (errors.length > 0) {
          setError(errors.join("；"));
        }
        setLoading(false);

        // 分批拉取前 36 张图缩略图，避免阻塞弹窗首帧
        const top = imgList.slice(0, 36);
        await Promise.all(
          top.map(async (entry) => {
            try {
              const blob = await client.fetchMediaBlob(entry.reference);
              if (cancelled) return;
              const url = URL.createObjectURL(blob);
              createdUrls.push(url);
              setThumbs((prev) => ({ ...prev, [entry.reference]: url }));
              setBlobs((prev) => ({ ...prev, [entry.reference]: blob }));
            } catch {
              if (!cancelled) {
                setFailedThumbs((prev) => ({ ...prev, [entry.reference]: true }));
              }
            }
          }),
        );
      });

    return () => {
      cancelled = true;
      for (const u of createdUrls) URL.revokeObjectURL(u);
    };
  }, [client]);

  function toggleImg(ref: string) {
    setSelectedImages((prev) => (prev.includes(ref) ? prev.filter((x) => x !== ref) : [...prev, ref]));
  }

  function toggleDoc(url: string) {
    setSelectedDocs((prev) => (prev.includes(url) ? prev.filter((x) => x !== url) : [...prev, url]));
  }

  const totalSelected = selectedImages.length + selectedDocs.length;

  async function handleConfirm() {
    if (totalSelected === 0) return;
    const picked: StagedAttachment[] = [];

    for (const ref of selectedImages) {
      let previewUrl: string | undefined;
      const b = blobs[ref];
      if (b && !failedThumbs[ref]) {
        previewUrl = await readBlobAsDataUrl(b).catch(() => undefined);
      }
      picked.push({
        id: makeAttachmentId("inapp-img"),
        kind: "image",
        name: ref.split("/").pop() || "应用内图片",
        previewUrl,
        part: { type: "image", url: ref },
      });
    }

    for (const url of selectedDocs) {
      const doc = docs.find((d) => d.url === url);
      if (!doc) continue;
      picked.push({
        id: makeAttachmentId("inapp-doc"),
        kind: "document",
        name: doc.name,
        part: { type: "document", url: doc.url, fileName: doc.name },
      });
    }

    onConfirm(picked);
    onClose();
  }

  return (
    <ModalDialog
      open
      onClose={onClose}
      maxWidthClass="max-w-[min(560px,calc(100vw-40px))]"
    >
      <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
        <span className="text-[15px] font-semibold text-[var(--mio-text)]">应用内图片与文件</span>
        <IconButton label="关闭" size="sm" onClick={onClose}>
          <AppIcons.Close className="h-4 w-4" />
        </IconButton>
      </div>

      <div className="flex flex-col gap-3 p-4">
        <StatusBanner error={error} />

        <div className="mio-scroll-reserved max-h-[380px] pr-1">
          {loading ? (
            <div className="py-12 text-center text-[12.5px] text-[var(--mio-text-muted)]">
              加载应用内图库与文件…
            </div>
          ) : images.length === 0 && docs.length === 0 ? (
            <EmptyState className="py-10" />
          ) : (
            <div className="flex flex-col gap-4">
              {images.length > 0 && (
                <div>
                  <div className="mb-2 text-[12px] font-medium text-[var(--mio-text-muted)]">
                    图片（{images.length}）
                  </div>
                  <div className="grid grid-cols-3 gap-2 sm:grid-cols-4">
                    {images.map((img) => {
                      const active = selectedImages.includes(img.reference);
                      const thumb = thumbs[img.reference];
                      const failedThumb = Boolean(failedThumbs[img.reference]);
                      const fallbackTile = (
                        <div className="flex h-full w-full flex-col items-center justify-center gap-1 px-1.5 text-center text-[11px] text-[var(--mio-text-muted)]">
                          <AppIcons.Image className="h-4 w-4 opacity-50" />
                          <span className="leading-tight">图片加载或解码失败</span>
                        </div>
                      );
                      return (
                        <button
                          key={img.reference}
                          type="button"
                          onClick={() => toggleImg(img.reference)}
                          className={`mio-pressable relative aspect-square cursor-pointer overflow-hidden rounded-[12px] border bg-[var(--mio-surface-container)]/50 ${
                            active
                              ? "border-[var(--mio-accent)] ring-2 ring-[var(--mio-accent)]/35"
                              : "border-[var(--mio-border)]/75"
                          }`}
                        >
                          {failedThumb ? (
                            fallbackTile
                          ) : thumb ? (
                            <ImageWithFallback
                              src={thumb}
                              alt={img.reference}
                              className="h-full w-full object-cover"
                              onError={() =>
                                setFailedThumbs((prev) =>
                                  prev[img.reference] ? prev : { ...prev, [img.reference]: true },
                                )
                              }
                              fallback={fallbackTile}
                            />
                          ) : (
                            <div className="flex h-full w-full items-center justify-center text-[var(--mio-text-muted)]">
                              <AppIcons.Image className="h-5 w-5 opacity-60" />
                            </div>
                          )}
                          {active && (
                            <span className="absolute right-1.5 top-1.5 inline-flex h-5 w-5 items-center justify-center rounded-full bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]">
                              <AppIcons.Copied className="h-3 w-3" />
                            </span>
                          )}
                        </button>
                      );
                    })}
                  </div>
                </div>
              )}

              {docs.length > 0 && (
                <div>
                  <div className="mb-2 text-[12px] font-medium text-[var(--mio-text-muted)]">
                    文件（{docs.length}）
                  </div>
                  <div className="flex flex-col gap-1.5">
                    {docs.map((doc) => {
                      const active = selectedDocs.includes(doc.url);
                      return (
                        <button
                          key={doc.url}
                          type="button"
                          onClick={() => toggleDoc(doc.url)}
                          className={`mio-pressable flex w-full cursor-pointer items-center justify-between gap-2.5 rounded-[12px] border px-3 py-2 text-left ${
                            active
                              ? "border-[var(--mio-accent)]/60 bg-[var(--mio-accent-soft)]/55"
                              : "border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35"
                          }`}
                        >
                          <div className="flex min-w-0 items-center gap-2.5">
                            <span className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-[9px] bg-[var(--mio-surface)] text-[var(--mio-accent)]">
                              <AppIcons.Code className="h-4 w-4" />
                            </span>
                            <div className="min-w-0">
                              <div className="truncate text-[12.5px] font-medium text-[var(--mio-text)]">
                                {doc.name}
                              </div>
                              <div className="text-[11px] text-[var(--mio-text-muted)]">
                                {formatBytes(doc.sizeBytes)}
                                {doc.lastModified
                                  ? ` · ${new Date(doc.lastModified).toLocaleDateString()}`
                                  : ""}
                              </div>
                            </div>
                          </div>
                          {active && (
                            <span className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-full bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]">
                              <AppIcons.Copied className="h-3 w-3" />
                            </span>
                          )}
                        </button>
                      );
                    })}
                  </div>
                </div>
              )}
            </div>
          )}
        </div>

        <div className="flex justify-end gap-2 border-t border-[var(--mio-border)]/60 pt-3">
          <Button onClick={onClose} variant="secondary">
            取消
          </Button>
          <Button
            disabled={totalSelected === 0}
            onClick={() => void handleConfirm()}
            variant="primary"
          >
            {totalSelected > 0 ? `添加 (${totalSelected})` : "添加"}
          </Button>
        </div>
      </div>
    </ModalDialog>
  );
}
