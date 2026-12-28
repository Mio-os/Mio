import type { CSSProperties } from "react";
import { Button, type InkPackDefinition } from "@/designsystem";

interface InkSwatchCardProps {
  pack: InkPackDefinition;
  active: boolean;
  onSelect: () => void;
}

/**
 * 文字墨水迷你单渐变色卡（与上方 7 层主题色卡同源视觉语言，但尺寸更小巧）：
 * - 卡片内仅保留一枚立体渐变胶囊，下方对齐标出构成该文字渐变的真实色点与 HEX；
 * - 底部英文手写艺术字与四芒星细线直接以对应渐变墨水着色，选中时零外框装饰、直接点亮字色。
 */
export function InkSwatchCard({ pack, active, onSelect }: InkSwatchCardProps) {
  const isGradient = pack.stops.length > 0 && pack.textGradientCss !== null;
  const accessibleName = `${pack.scriptName}（${pack.label}）`;

  const cardStyle = (
    pack.backdrop
      ? {
          background: `radial-gradient(ellipse 85% 55% at 24% 8%, ${pack.backdrop.top}ee 0%, transparent 72%), linear-gradient(180deg, ${pack.backdrop.top} 0%, ${pack.backdrop.mid} 50%, ${pack.backdrop.bottom} 100%)`,
          "--mio-ink-card-gradient": pack.textGradientCss ?? undefined,
          "--mio-ink-card-accent": pack.starAccentHex ?? undefined,
        }
      : {}
  ) as CSSProperties;

  return (
    <Button
      variant="ghost"
      onClick={onSelect}
      aria-pressed={active}
      aria-label={accessibleName}
      title={accessibleName}
      data-active={active ? "true" : "false"}
      className={`mio-ink-card h-auto w-full whitespace-normal text-left ${pack.backdrop ? "" : "mio-ink-card--standard"}`}
      style={cardStyle}
    >
      <div className="mio-ink-stage" aria-hidden="true">
        <div
          className="mio-ink-pill"
          style={{
            background: isGradient ? pack.previewCss : "var(--mio-text)",
          }}
        />

        {isGradient ? (
          <div className="mio-ink-stops">
            {pack.stops.map((hex, idx) => (
              <div key={`${hex}-${idx}`} className="mio-ink-stop">
                <span className="mio-ink-stop-dot" style={{ backgroundColor: hex }} />
                <span className="mio-ink-stop-hex">{hex}</span>
              </div>
            ))}
          </div>
        ) : (
          <div className="mio-ink-stops--single">
            <div className="mio-ink-stop">
              <span
                className="mio-ink-stop-dot"
                style={{ backgroundColor: "var(--mio-text)" }}
              />
              <span className="mio-ink-stop-label">跟随主题纯色</span>
            </div>
          </div>
        )}
      </div>

      <div className="mio-ink-signature">
        <span
          className={`mio-ink-wordmark ${
            isGradient ? "mio-ink-wordmark--gradient" : "mio-ink-wordmark--solid"
          }`}
        >
          {pack.scriptName}
        </span>
        <div className="mio-ink-star-rule" aria-hidden="true">
          <span className="mio-swatch-star-line mio-swatch-star-line--left" />
          <svg width="9" height="9" viewBox="0 0 16 16" fill="currentColor">
            <path d="M8 0.5 L9.7 6.3 L15.5 8 L9.7 9.7 L8 15.5 L6.3 9.7 L0.5 8 L6.3 6.3 Z" />
          </svg>
          <span className="mio-swatch-star-line mio-swatch-star-line--right" />
        </div>
      </div>
    </Button>
  );
}
