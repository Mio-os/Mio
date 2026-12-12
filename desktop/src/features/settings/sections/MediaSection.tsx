import { useEffect, useState } from "react";
import type { GalleryImageStorage, MediaImageEntry } from "@/api/configTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import { GHOST_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard, formatBytes } from "@/shared/node/DisconnectedCard";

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
              title={<span className="font-mono text-[12px]">{img.reference}</span>}
              subtitle={`${img.width && img.height ? `${img.width}×${img.height} · ` : ""}${new Date(img.time).toLocaleString()}`}
              trailing={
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
              }
            />
          ))
        )}
      </CardGroup>
    </div>
  );
}
