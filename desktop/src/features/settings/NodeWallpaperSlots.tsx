import { useRef } from "react";
import type { NodeBackground, NodeBackgroundSlot } from "@/api/configTypes";
import { AppIcons, Button, ImageWithFallback, Slider, Surface, TactileSwitch } from "@/designsystem";

interface NodeWallpaperSlotsProps {
  nodeBg: NodeBackground;
  landscapeUrl: string;
  portraitUrl: string;
  opacityValue?: number;
  syncing?: boolean;
  busy: boolean;
  onUpload: (slot: NodeBackgroundSlot, file: File) => void;
  onDelete: (slot: NodeBackgroundSlot) => void;
  onRetrySync?: () => void;
  onOpacityChange: (opacity: number) => void;
  onToggleLockScreen: (show: boolean) => void;
}

interface SlotCardProps {
  slot: NodeBackgroundSlot;
  title: string;
  subtitle: string;
  previewUrl: string;
  hasImage: boolean;
  otherSlotHasImage: boolean;
  syncing: boolean;
  aspectClass: string;
  opacity: number;
  busy: boolean;
  onUpload: (file: File) => void;
  onDelete: () => void;
  onRetrySync?: () => void;
}

function WallpaperSlotCard({
  title,
  subtitle,
  previewUrl,
  hasImage,
  otherSlotHasImage,
  syncing,
  aspectClass,
  opacity,
  busy,
  onUpload,
  onDelete,
  onRetrySync,
}: SlotCardProps) {
  const inputRef = useRef<HTMLInputElement>(null);
  return (
    <div className="flex flex-col gap-2.5 rounded-[var(--mio-radius-md)] border-mio-hairline border-[var(--mio-border)] bg-[var(--mio-surface-container)]/50 p-3">
      <input
        ref={inputRef}
        type="file"
        accept="image/png,image/jpeg,image/webp,image/gif"
        className="hidden"
        onChange={(e) => {
          const file = e.target.files?.[0];
          e.target.value = "";
          if (file) onUpload(file);
        }}
      />
      <div className="flex items-start justify-between gap-2">
        <div className="min-w-0">
          <div className="text-mio-sm font-medium text-[var(--mio-text)]">{title}</div>
          <div className="mt-0.5 text-mio-xs text-[var(--mio-text-muted)]">{subtitle}</div>
        </div>
        <div className="flex shrink-0 items-center gap-1.5">
          <Button
            size="sm"
            variant="secondary"
            disabled={busy}
            onClick={() => inputRef.current?.click()}
            className="inline-flex items-center gap-1"
          >
            <AppIcons.Image className="h-3.5 w-3.5" />
            <span>{hasImage ? "更换" : "上传"}</span>
          </Button>
          {hasImage && (
            <Button size="sm" variant="ghost" disabled={busy} onClick={onDelete}>
              清除
            </Button>
          )}
        </div>
      </div>

      <div
        className={`relative w-full overflow-hidden rounded-[var(--mio-radius-sm)] border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-bg)] ${aspectClass}`}
      >
        {hasImage && previewUrl ? (
          <>
            <ImageWithFallback
              src={previewUrl}
              alt={`${title}预览`}
              style={{ opacity }}
              className="h-full w-full object-cover"
              fallback={
                <div className="flex h-full w-full items-center justify-center text-mio-xs text-[var(--mio-text-muted)]">
                  预览加载失败
                </div>
              }
            />
            <Surface
              as="span"
              slot="pill"
              radius="pill"
              className="absolute bottom-1.5 right-1.5 px-2 py-0.5 text-mio-2xs text-[var(--mio-text)]"
            >
              云端已托管
            </Surface>
          </>
        ) : hasImage && syncing ? (
          <div className="flex h-full w-full flex-col items-center justify-center gap-1 text-mio-xs text-[var(--mio-text-muted)]">
            <AppIcons.Loading className="h-4 w-4 animate-spin opacity-60" />
            <span>正在加载云端壁纸预览…</span>
          </div>
        ) : hasImage ? (
          <div className="flex h-full w-full flex-col items-center justify-center gap-1.5 text-mio-xs text-[var(--mio-text-muted)]">
            <span>云端壁纸预览加载失败</span>
            {onRetrySync && (
              <Button size="sm" variant="ghost" disabled={busy} onClick={onRetrySync}>
                重试加载
              </Button>
            )}
          </div>
        ) : (
          <div className="flex h-full w-full flex-col items-center justify-center gap-1 text-mio-xs text-[var(--mio-text-muted)]">
            <AppIcons.Image className="h-4 w-4 opacity-50" />
            <span>{otherSlotHasImage ? "暂无（将自动回退复用另一槽位）" : "暂无"}</span>
          </div>
        )}
      </div>
    </div>
  );
}

/** 节点云端双槽壁纸（横屏/桌面 + 竖屏/移动）上传、不透明度与锁屏隐私展示控件。 */
export function NodeWallpaperSlots({
  nodeBg,
  landscapeUrl,
  portraitUrl,
  opacityValue,
  syncing = false,
  busy,
  onUpload,
  onDelete,
  onRetrySync,
  onOpacityChange,
  onToggleLockScreen,
}: NodeWallpaperSlotsProps) {
  const effectiveOpacity = opacityValue ?? nodeBg.imageOpacity;
  return (
    <div className="flex flex-col gap-3.5 border-t-mio-hairline border-[var(--mio-hairline)] pt-3.5">
      <div className="text-mio-xs text-[var(--mio-text-muted)]">
        支持 PNG / JPEG / WebP / GIF（单张 ≤ 16 MiB），只传一张时横竖屏自动互补复用。
      </div>

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        <WallpaperSlotCard
          slot="landscape"
          title="横屏壁纸（桌面 / 宽屏）"
          subtitle="电脑端与横向浏览优先加载"
          previewUrl={landscapeUrl}
          hasImage={nodeBg.hasLandscape}
          otherSlotHasImage={nodeBg.hasPortrait}
          syncing={syncing}
          aspectClass="h-28"
          opacity={effectiveOpacity}
          busy={busy}
          onUpload={(f) => onUpload("landscape", f)}
          onDelete={() => onDelete("landscape")}
          onRetrySync={onRetrySync}
        />
        <WallpaperSlotCard
          slot="portrait"
          title="竖屏壁纸（手机 / 竖屏）"
          subtitle="手机 Web 与 Android 竖屏优先加载"
          previewUrl={portraitUrl}
          hasImage={nodeBg.hasPortrait}
          otherSlotHasImage={nodeBg.hasLandscape}
          syncing={syncing}
          aspectClass="h-28"
          opacity={effectiveOpacity}
          busy={busy}
          onUpload={(f) => onUpload("portrait", f)}
          onDelete={() => onDelete("portrait")}
          onRetrySync={onRetrySync}
        />
      </div>

      <div className="flex flex-wrap items-center justify-between gap-2 text-mio-sm">
        <span className="text-[var(--mio-text-muted)]">
          背景不透明度：{Math.round(effectiveOpacity * 100)}%
        </span>
        <Slider
          label="云端背景不透明度"
          min={0.1}
          max={1}
          step={0.02}
          value={effectiveOpacity}
          onChange={onOpacityChange}
          className="w-44 max-w-full"
        />
      </div>

      <div className="flex items-center justify-between gap-3 border-t-mio-hairline border-[var(--mio-hairline)] pt-3">
        <div className="min-w-0">
          <div className="text-mio-sm font-medium text-[var(--mio-text)]">
            允许在 Web 锁屏页展示壁纸
          </div>
          <div className="mt-0.5 text-mio-xs text-[var(--mio-text-muted)]">
            开启后未登录云端页面即可看到背景；服务端启用 --hide-lock-profile 时强制隐藏
          </div>
        </div>
        <TactileSwitch
          checked={nodeBg.showOnLockScreen}
          disabled={busy}
          onChange={onToggleLockScreen}
          label="允许在 Web 锁屏页展示壁纸"
        />
      </div>
    </div>
  );
}
