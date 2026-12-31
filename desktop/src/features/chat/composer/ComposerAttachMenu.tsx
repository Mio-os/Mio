import { AppIcons, Button, IconButton, Popover } from "@/designsystem";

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
      <IconButton
        label="添加图片、文件或应用内资源"
        size="lg"
        shape="circle"
        active={open}
        disabled={disabled}
        onClick={onToggle}
        className={`mio-action-orb transition-colors ${
          open ? "text-[var(--mio-accent)]" : "text-[var(--mio-text-muted)]"
        }`}
      >
        <AppIcons.Add className="h-mio-icon-md w-mio-icon-md" />
      </IconButton>

      <Popover open={open} onClose={onClose} align="right" side="top" widthClass="w-auto">
        <div className="flex items-center gap-1 p-1">
          <Button
            variant="ghost"
            onClick={() => {
              onClose();
              onPickImage();
            }}
            className="flex h-auto w-[64px] flex-col gap-1 rounded-mio-md border-0 px-0 py-2 font-normal text-[var(--mio-text)]"
          >
            <AppIcons.Image className="h-mio-icon-lg w-mio-icon-lg text-[var(--mio-text-muted)]" />
            <span className="text-mio-xs">图库</span>
          </Button>
          <Button
            variant="ghost"
            onClick={() => {
              onClose();
              onPickFile();
            }}
            className="flex h-auto w-[64px] flex-col gap-1 rounded-mio-md border-0 px-0 py-2 font-normal text-[var(--mio-text)]"
          >
            <AppIcons.Attach className="h-mio-icon-lg w-mio-icon-lg text-[var(--mio-text-muted)]" />
            <span className="text-mio-xs">文件</span>
          </Button>
          <Button
            variant="ghost"
            onClick={() => {
              onClose();
              onOpenInApp();
            }}
            className="flex h-auto w-[64px] flex-col gap-1 rounded-mio-md border-0 px-0 py-2 font-normal text-[var(--mio-text)]"
          >
            <AppIcons.ViewTrace className="h-mio-icon-lg w-mio-icon-lg text-[var(--mio-text-muted)]" />
            <span className="text-mio-xs">应用内</span>
          </Button>
        </div>
      </Popover>
    </div>
  );
}
