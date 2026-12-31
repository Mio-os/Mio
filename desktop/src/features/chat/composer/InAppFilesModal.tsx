import { useEffect, useRef, useState } from "react";
import type { MediaImageEntry, StoredDocumentInfo } from "@/api/configTypes";
import {
  AppIcons,
  Button,
  EmptyState,
  IconButton,
  ImageWithFallback,
  ModalDialog,
  OptionRow,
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
  const [confirming, setConfirming] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const confirmingRef = useRef(false);
  const mountedRef = useRef(true);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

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
  const handleRequestClose = () => {
    if (!confirmingRef.current) onClose();
  };

  async function handleConfirm() {
    if (totalSelected === 0 || confirmingRef.current) return;
    confirmingRef.current = true;
    setConfirming(true);
    const capturedClient = client;
    const picked: StagedAttachment[] = [];

    try {
      for (const ref of selectedImages) {
        let previewUrl: string | undefined;
        const b = blobs[ref];
        if (b && !failedThumbs[ref]) {
          previewUrl = (await readBlobAsDataUrl(b).catch(() => null)) ?? undefined;
          if (!mountedRef.current || useNodeStore.getState().client !== capturedClient) return;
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

      if (!mountedRef.current || useNodeStore.getState().client !== capturedClient) return;
      onConfirm(picked);
      onClose();
    } finally {
      confirmingRef.current = false;
      if (mountedRef.current) {
        setConfirming(false);
      }
    }
  }

  return (
    <ModalDialog
      open
      onClose={handleRequestClose}
      maxWidthClass="max-w-[var(--mio-dialog-w-lg)]"
    >
      <div className="flex h-[52px] shrink-0 items-center justify-between border-b-mio-hairline border-[var(--mio-border)]/70 pl-5 pr-3">
        <span className="text-mio-md font-semibold text-[var(--mio-text)]">应用内图片与文件</span>
        <IconButton label="关闭" size="sm" disabled={confirming} onClick={handleRequestClose}>
          <AppIcons.Close className="h-4 w-4" />
        </IconButton>
      </div>

      <div className="flex min-h-0 flex-1 flex-col gap-3 p-4">
        <StatusBanner error={error} onDismiss={() => setError(null)} />

        <div className="mio-scroll-reserved min-h-0 flex-1 pr-1">
          {loading ? (
            <div className="py-12 text-center text-mio-sm text-[var(--mio-text-muted)]">
              加载应用内图库与文件…
            </div>
          ) : images.length === 0 && docs.length === 0 ? (
            <EmptyState className="py-10" />
          ) : (
            <div className="flex flex-col gap-4">
              {images.length > 0 && (
                <div>
                  <div className="mb-2 text-mio-sm font-medium text-[var(--mio-text-muted)]">
                    图片（{images.length}）
                  </div>
                  <div className="grid grid-cols-3 gap-2 sm:grid-cols-4">
                    {images.map((img) => {
                      const active = selectedImages.includes(img.reference);
                      const thumb = thumbs[img.reference];
                      const failedThumb = Boolean(failedThumbs[img.reference]);
                      const fallbackTile = (
                        <div className="flex h-full w-full flex-col items-center justify-center gap-1 px-1.5 text-center text-mio-xs text-[var(--mio-text-muted)]">
                          <AppIcons.Image className="h-4 w-4 opacity-50" />
                          <span className="leading-tight">图片加载或解码失败</span>
                        </div>
                      );
                      return (
                        <Button
                          key={img.reference}
                          variant="ghost"
                          pressFeedback="pressable"
                          onClick={() => toggleImg(img.reference)}
                          className={`relative aspect-square h-auto w-full overflow-hidden rounded-mio-md border-mio-hairline bg-[var(--mio-surface-container)]/50 p-0 ${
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
                            <span className="absolute right-1.5 top-1.5 inline-flex h-5 w-5 items-center justify-center rounded-mio-pill bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]">
                              <AppIcons.Copied className="h-3 w-3" />
                            </span>
                          )}
                        </Button>
                      );
                    })}
                  </div>
                </div>
              )}

              {docs.length > 0 && (
                <div>
                  <div className="mb-2 text-mio-sm font-medium text-[var(--mio-text-muted)]">
                    文件（{docs.length}）
                  </div>
                  <div className="flex flex-col gap-0.5">
                    {docs.map((doc) => {
                      const active = selectedDocs.includes(doc.url);
                      return (
                        <OptionRow
                          key={doc.url}
                          selected={active}
                          leading={
                            <span className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-mio-sm bg-[var(--mio-surface)] text-[var(--mio-accent)]">
                              <AppIcons.Code className="h-4 w-4" />
                            </span>
                          }
                          title={doc.name}
                          subtitle={`${formatBytes(doc.sizeBytes)}${
                            doc.lastModified
                              ? ` · ${new Date(doc.lastModified).toLocaleDateString()}`
                              : ""
                          }`}
                          onClick={() => toggleDoc(doc.url)}
                        />
                      );
                    })}
                  </div>
                </div>
              )}
            </div>
          )}
        </div>

        <div className="flex shrink-0 justify-end gap-2 border-t-mio-hairline border-[var(--mio-border)]/60 pt-3">
          <Button disabled={confirming} onClick={handleRequestClose} variant="secondary">
            取消
          </Button>
          <Button
            disabled={totalSelected === 0 || confirming}
            onClick={() => void handleConfirm()}
            variant="primary"
          >
            {confirming ? "处理中…" : totalSelected > 0 ? `添加 (${totalSelected})` : "添加"}
          </Button>
        </div>
      </div>
    </ModalDialog>
  );
}
