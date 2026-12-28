import type { CSSProperties } from "react";
import {
  AppIcons,
  Button,
  IconButton,
  SWATCH_FAN_OFFSETS_PX,
  type ThemeSwatchDeck,
} from "@/designsystem";

const CJK_RE = /[\u3400-\u9FFF]/;

interface ThemeSwatchCardProps {
  deck: ThemeSwatchDeck;
  active: boolean;
  /** 省略时渲染为只读实时预览卡（用于风格工坊）。 */
  onSelect?: () => void;
  /** 仅自建风格传入，悬停/聚焦时于右上角淡入编辑钮。 */
  onEdit?: () => void;
  editLabel?: string;
  /** 仅自建风格传入，悬停/聚焦时于右上角淡入删除钮，常态保持画面纯净。 */
  onDelete?: () => void;
  deleteLabel?: string;
}

/**
 * 7 层等弧胶囊实体色卡：
 * - 反向渐变底板（上浅雾 → 下深主色）衬出 7 层由深到浅的真实色片；
 * - 每片左上角自动按亮度翻转高对比 HEX 色号；
 * - 选中态不叠外框繁杂装饰，直接用对应主题主色点亮底部艺术字与四芒星细线。
 */
export function ThemeSwatchCard({
  deck,
  active,
  onSelect,
  onEdit,
  editLabel = "编辑配色",
  onDelete,
  deleteLabel = "删除配色",
}: ThemeSwatchCardProps) {
  const hasCjk = CJK_RE.test(deck.scriptName);
  const accessibleName =
    deck.label !== deck.scriptName ? `${deck.scriptName}（${deck.label}）` : deck.label;

  const cardStyle = {
    background: `radial-gradient(ellipse 85% 55% at 24% 8%, ${deck.backdropTop}ee 0%, transparent 72%), linear-gradient(180deg, ${deck.backdropTop} 0%, ${deck.backdropMid} 50%, ${deck.backdropBottom} 100%)`,
    "--mio-swatch-idle-wordmark": deck.idleWordmarkHex,
    "--mio-swatch-active-wordmark": deck.activeWordmarkHex,
  } as CSSProperties;

  const content = (
    <div className="mio-swatch-inner">
      <div className="mio-swatch-stack" aria-hidden="true">
        {deck.layers.map((layer, idx) => {
          const fanOffset = SWATCH_FAN_OFFSETS_PX[idx] ?? 0;
          const pillStyle = {
            backgroundColor: layer.hex,
            zIndex: idx + 1,
            "--mio-swatch-fan-y": `${fanOffset}px`,
          } as CSSProperties;
          return (
            <div key={`${layer.hex}-${idx}`} className="mio-swatch-pill" style={pillStyle}>
              <span className="mio-swatch-hex" style={{ color: layer.inkHex }}>
                {layer.hex}
              </span>
            </div>
          );
        })}
      </div>

      <div className="mio-swatch-signature">
        <span className="mio-swatch-wordmark" data-cjk={hasCjk ? "true" : undefined}>
          {deck.scriptName}
        </span>
        <div className="mio-swatch-star-rule" aria-hidden="true">
          <span className="mio-swatch-star-line mio-swatch-star-line--left" />
          <svg width="10" height="10" viewBox="0 0 16 16" fill="currentColor">
            <path d="M8 0.5 L9.7 6.3 L15.5 8 L9.7 9.7 L8 15.5 L6.3 9.7 L0.5 8 L6.3 6.3 Z" />
          </svg>
          <span className="mio-swatch-star-line mio-swatch-star-line--right" />
        </div>
      </div>
    </div>
  );

  if (!onSelect) {
    return (
      <div
        role="img"
        aria-label={accessibleName}
        data-active={active ? "true" : "false"}
        className="mio-swatch-card cursor-default"
        style={cardStyle}
      >
        {content}
      </div>
    );
  }

  const buttonNode = (
    <Button
      variant="ghost"
      onClick={onSelect}
      aria-pressed={active}
      aria-label={accessibleName}
      title={accessibleName}
      data-active={active ? "true" : "false"}
      className="mio-swatch-card h-auto w-full whitespace-normal text-left"
      style={cardStyle}
    >
      {content}
    </Button>
  );

  if (!onEdit && !onDelete) return buttonNode;

  return (
    <div className="mio-swatch-card-wrap relative">
      {buttonNode}
      <div className="mio-swatch-actions">
        {onEdit && (
          <IconButton label={editLabel} size="sm" onClick={onEdit}>
            <AppIcons.Edit className="h-3.5 w-3.5" />
          </IconButton>
        )}
        {onDelete && (
          <IconButton label={deleteLabel} size="sm" danger onClick={onDelete}>
            <AppIcons.Delete className="h-3.5 w-3.5" />
          </IconButton>
        )}
      </div>
    </div>
  );
}
