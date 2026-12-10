import { useEffect, useState } from "react";
import type { GalleryImageStorage, MediaImageEntry } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import { DisconnectedCard, GHOST_BTN_CLS, StatusBanner, formatBytes } from "./SocketGuard";

/**
 * 设置分区：媒体中转与图库存储（直连总插座 `/api/v1/media/*`）。
 */
export function MediaSection() {
  const client = useNodeStore((s) => s.client);
  const [storage, setStorage] = useState<GalleryImageStorage | null>(null);
  const [images, setImages] = useState<MediaImageEntry[]>([]);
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

  if (!client) return <DisconnectedCard />;

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <EntityCard className="flex items-center justify-between gap-3">
        <div>
          <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">媒体存储概览</div>
          <div className="mt-0.5 text-[12px] text-[var(--mio-text-muted)]">
            {storage
              ? `${storage.count} 张媒体 · 本地缓存 ${formatBytes(storage.localBytes)}`
              : "暂无"}
          </div>
        </div>
        <button type="button" onClick={() => void reload()} className={GHOST_BTN_CLS}>
          刷新
        </button>
      </EntityCard>

      <EntityCard className="flex flex-col gap-2">
        <div className="text-[13px] font-semibold text-[var(--mio-text)]">媒体条目</div>
        {images.length === 0 ? (
          <EmptyState className="py-6" />
        ) : (
          <div className="divide-y divide-[var(--mio-border)]/60">
            {images.map((img) => (
              <div key={img.reference} className="flex items-center justify-between gap-2 py-2 text-[12.5px]">
                <div className="min-w-0">
                  <div className="truncate font-mono text-[12px] text-[var(--mio-text)]">
                    {img.reference}
                  </div>
                  <div className="text-[11px] text-[var(--mio-text-muted)]">
                    {img.width && img.height ? `${img.width}×${img.height} · ` : ""}
                    {new Date(img.time).toLocaleString()}
                  </div>
                </div>
                <IconButton
                  label="删除媒体"
                  size="sm"
                  danger
                  onClick={() =>
                    void client.deleteMediaImages([img.reference]).then(() => {
                      setNotice("已删除媒体条目");
                      return reload();
                    })
                  }
                >
                  <AppIcons.Delete className="h-3.5 w-3.5" />
                </IconButton>
              </div>
            ))}
          </div>
        )}
      </EntityCard>
    </div>
  );
}
