import { AppIcons, Popover } from "@/designsystem";

interface ComposerAttachMenuProps {
  disabled: boolean;
  open: boolean;
  onToggle: () => void;
  onClose: () => void;
  onPickImage: () => void;
  onPickFile: () => void;
  onOpenInApp: () => void;
}

/** 聊天输入舱右下 `+` 附件选择浮层（图库 / 文件 / 应用内资源，1:1 对齐安卓）。 */
export function ComposerAttachMenu({
  disabled,
  open,
  onToggle,
  onClose,
  onPickImage,
  onPickFile,
  onOpenInApp,
}: ComposerAttachMenuProps) {
  return (
    <div className="relative">
      <button
        type="button"
        disabled={disabled}
        onClick={onToggle}
        aria-label="添加图片、文件或应用内资源"
        title="添加图片、文件或应用内资源"
        className={`mio-tactile inline-flex h-[38px] w-[38px] cursor-pointer items-center justify-center rounded-full transition-colors disabled:opacity-40 ${
          open
            ? "bg-[var(--mio-accent-soft)] text-[var(--mio-accent)]"
            : "bg-[var(--mio-surface-elevated)]/90 text-[var(--mio-text-muted)]"
        }`}
      >
        <AppIcons.Add className="h-[19px] w-[19px]" />
      </button>

      <Popover open={open} onClose={onClose} align="right" side="top" widthClass="w-auto">
        <div className="flex items-center gap-1 p-1">
          <button
            type="button"
            onClick={() => {
              onClose();
              onPickImage();
            }}
            className="mio-tactile flex w-[64px] cursor-pointer flex-col items-center gap-1 rounded-[12px] py-2 text-[var(--mio-text)]"
          >
            <AppIcons.Image className="h-[20px] w-[20px] text-[var(--mio-text-muted)]" />
            <span className="text-[11.5px]">图库</span>
          </button>
          <button
            type="button"
            onClick={() => {
              onClose();
              onPickFile();
            }}
            className="mio-tactile flex w-[64px] cursor-pointer flex-col items-center gap-1 rounded-[12px] py-2 text-[var(--mio-text)]"
          >
            <AppIcons.Attach className="h-[20px] w-[20px] text-[var(--mio-text-muted)]" />
            <span className="text-[11.5px]">文件</span>
          </button>
          <button
            type="button"
            onClick={() => {
              onClose();
              onOpenInApp();
            }}
            className="mio-tactile flex w-[64px] cursor-pointer flex-col items-center gap-1 rounded-[12px] py-2 text-[var(--mio-text)]"
          >
            <AppIcons.ViewTrace className="h-[20px] w-[20px] text-[var(--mio-text-muted)]" />
            <span className="text-[11.5px]">应用内</span>
          </button>
        </div>
      </Popover>
    </div>
  );
}
