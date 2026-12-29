import { Button, Surface } from "@/designsystem";
import type { ContextBusChannel, ContextBusSlice } from "@/store/flowTapStore";
import {
  toneCssVar,
  type PatchbayCard,
  type PatchbayPin,
  type PatchbaySelection,
} from "./flowMeta";

const BUS_BAR_SEGMENTS: readonly { key: ContextBusChannel; color: string }[] = [
  { key: "preset", color: "var(--mio-accent)" },
  { key: "history", color: "var(--mio-flow-active)" },
  { key: "memory", color: "var(--mio-flow-thinking)" },
  { key: "skills", color: "var(--mio-success)" },
  { key: "knowledge", color: "var(--mio-flow-subagent)" },
  { key: "tools", color: "var(--mio-flow-wait)" },
  { key: "tool_result", color: "var(--mio-accent-soft-fg)" },
];

function PinSocket({
  pin,
  selected,
  onClick,
}: {
  pin: PatchbayPin;
  selected: boolean;
  onClick: (e: React.MouseEvent) => void;
}) {
  const toneColor = toneCssVar(pin.tone);
  const dot = (
    <span
      className="h-2.5 w-2.5 shrink-0 rounded-mio-pill border-mio-hairline transition-transform duration-mio-fast"
      style={{
        color: toneColor,
        borderColor: pin.active || selected ? toneColor : "var(--mio-border)",
        backgroundColor:
          pin.active || selected
            ? toneColor
            : pin.hasTraffic
              ? `color-mix(in srgb, ${toneColor} 58%, transparent)`
              : "var(--mio-surface-container)",
        boxShadow: pin.active ? "var(--mio-flow-pin-active-shadow)" : "none",
      }}
    />
  );

  return (
    <Button
      variant="ghost"
      pressFeedback="pressable"
      onClick={onClick}
      className={`flex h-mio-control-xs w-full justify-between gap-1.5 rounded-mio-xs border-0 px-2 py-0 text-left text-mio-xs ${
        selected ? "font-semibold text-[var(--mio-accent)]" : "font-normal text-[var(--mio-text)]"
      }`}
    >
      {pin.side === "left" ? (
        <>
          <span className="flex min-w-0 items-center gap-1.5">
            {dot}
            <span className={`truncate ${pin.tone === "muted" ? "text-[var(--mio-text-muted)]" : ""}`}>
              {pin.label}
            </span>
          </span>
          {pin.metric && (
            <span className="shrink-0 font-mono text-mio-2xs text-[var(--mio-text-muted)]">
              {pin.metric}
            </span>
          )}
        </>
      ) : (
        <>
          <span className="min-w-0 truncate">{pin.label}</span>
          <span className="flex shrink-0 items-center gap-1.5">
            {pin.metric && (
              <span className="font-mono text-mio-2xs text-[var(--mio-text-muted)]">
                {pin.metric}
              </span>
            )}
            {dot}
          </span>
        </>
      )}
    </Button>
  );
}

interface LiveFlowCardProps {
  card: PatchbayCard;
  related: boolean;
  selection: PatchbaySelection | null;
  contextBreakdown: Partial<Record<ContextBusChannel, ContextBusSlice>>;
  totalContextBytes: number;
  onSelect: (sel: PatchbaySelection) => void;
  onOpenSubagent: (sessionId: string) => void;
}

/** 神经总线单张模块/总线/动态分支卡片（100% 走 Mio 材质槽与主题变量）。 */
export function LiveFlowCard({
  card,
  related,
  selection,
  contextBreakdown,
  totalContextBytes,
  onSelect,
  onOpenSubagent,
}: LiveFlowCardProps) {
  const isSelected = selection?.kind === "card" && selection.cardId === card.id;
  const hasActive = card.activeCount > 0;
  const hasWait = card.waitCount > 0;
  const isBus = card.kind === "bus";
  const busTotalBytes = Math.max(1, totalContextBytes);

  const borderColor = isSelected
    ? "var(--mio-accent)"
    : hasWait
      ? "var(--mio-flow-wait)"
      : hasActive
        ? "var(--mio-flow-active)"
        : isBus
          ? "color-mix(in srgb, var(--mio-accent) 44%, var(--mio-border))"
          : undefined;

  return (
    <Surface
      style={{
        left: card.x,
        top: card.y,
        width: card.width,
        height: card.height,
        borderColor,
        opacity: related ? 1 : 0.42,
      }}
      slot="card"
      noBackdrop
      className="absolute flex flex-col overflow-hidden rounded-mio-md transition-[opacity,border-color,box-shadow] duration-mio-normal"
    >
      <div className="flex h-mio-control-lg shrink-0 items-center justify-between gap-2 border-b-mio-hairline border-[var(--mio-border)]/60 px-2.5">
        <Button
          variant="ghost"
          pressFeedback="pressable"
          onClick={(e) => {
            e.stopPropagation();
            onSelect({
              kind: "card",
              cardId: card.id,
              moduleIds: card.moduleIds,
              title: card.title,
              subtitle: card.subtitle,
              subagentId: card.subagentId ?? null,
            });
          }}
          className="flex h-full min-w-0 flex-1 justify-start gap-2 rounded-none border-0 px-0 py-0 text-left font-normal"
        >
          <span
            className={`inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-mio-xs ${
              hasWait
                ? "bg-[color-mix(in_srgb,var(--mio-flow-wait)_18%,transparent)] text-[var(--mio-flow-wait)]"
                : hasActive
                  ? "bg-[color-mix(in_srgb,var(--mio-flow-active)_16%,transparent)] text-[var(--mio-flow-active)]"
                  : card.kind === "subagent"
                    ? "bg-[color-mix(in_srgb,var(--mio-flow-subagent)_16%,transparent)] text-[var(--mio-flow-subagent)]"
                    : "bg-[var(--mio-accent-soft)]/65 text-[var(--mio-accent)]"
            }`}
          >
            <card.Icon className="h-3.5 w-3.5" />
          </span>
          <div className="min-w-0">
            <div className="truncate text-mio-sm font-semibold leading-tight text-[var(--mio-text)]">
              {card.title}
            </div>
            <div className="truncate text-mio-2xs leading-tight text-[var(--mio-text-muted)]">
              {card.subtitle}
            </div>
          </div>
        </Button>

        {card.kind === "subagent" && card.subagentId ? (
          <Button
            variant="ghost"
            size="xs"
            pill
            pressFeedback="pressable"
            onClick={(e) => {
              e.stopPropagation();
              onOpenSubagent(card.subagentId!);
            }}
            className="h-auto border-0 bg-[var(--mio-accent-soft)]/70 px-1.5 py-0.5 font-mono text-mio-2xs font-medium text-[var(--mio-accent-soft-fg)]"
          >
            进入→
          </Button>
        ) : card.badge ? (
          <span className="shrink-0 rounded-mio-pill bg-[var(--mio-accent-soft)]/70 px-1.5 py-0.5 font-mono text-mio-2xs font-medium text-[var(--mio-accent-soft-fg)]">
            {card.badge}
          </span>
        ) : (
          <span
            className={`h-2 w-2 shrink-0 rounded-mio-pill ${
              hasWait
                ? "animate-pulse bg-[var(--mio-flow-wait)]"
                : hasActive
                  ? "animate-pulse bg-[var(--mio-flow-active)]"
                  : card.totalHits > 0
                    ? "bg-[var(--mio-success)]/75"
                    : "bg-[var(--mio-border)]"
            }`}
          />
        )}
      </div>

      <div className="relative flex-1">
        {isBus && totalContextBytes > 0 && (
          <div className="mx-2.5 mt-2 flex h-1.5 overflow-hidden rounded-mio-pill bg-[var(--mio-surface-container)]">
            {BUS_BAR_SEGMENTS.map((seg) => {
              const bytes = contextBreakdown[seg.key]?.bytes ?? 0;
              if (bytes <= 0) return null;
              return (
                <div
                  key={seg.key}
                  style={{ width: `${Math.max(3, (bytes / busTotalBytes) * 100)}%`, backgroundColor: seg.color }}
                  className="h-full transition-all duration-mio-slow"
                />
              );
            })}
          </div>
        )}

        {card.pins.map((pin) => {
          const pinSelected =
            selection?.kind === "card" && selection.cardId === card.id && selection.focusPort === pin.id;
          const sharedRow =
            !isBus && card.pins.some((p) => p.side !== pin.side && p.offsetY === pin.offsetY);
          const posClass = sharedRow
            ? pin.side === "left"
              ? "left-0.5 w-[49%]"
              : "right-0.5 w-[49%]"
            : "inset-x-0.5";

          return (
            <div key={pin.id} style={{ top: pin.offsetY - 54 }} className={`absolute ${posClass}`}>
              <PinSocket
                pin={pin}
                selected={pinSelected}
                onClick={(e) => {
                  e.stopPropagation();
                  onSelect({
                    kind: "card",
                    cardId: card.id,
                    moduleIds: [pin.moduleId],
                    title: `${card.title} · ${pin.label}`,
                    subtitle: pin.id,
                    focusPort: pin.id,
                    subagentId: card.subagentId ?? null,
                  });
                }}
              />
            </div>
          );
        })}
      </div>
    </Surface>
  );
}
