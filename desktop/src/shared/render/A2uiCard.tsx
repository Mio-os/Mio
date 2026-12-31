import { memo, useEffect, useMemo, useState, type CSSProperties } from "react";
import { A2uiSurface, type ReactCatalogComponent } from "@a2ui/react";
import { MessageProcessor, type ActionPayload, type SurfaceModel } from "@a2ui/web_core";
import { AppIcons, Button, ContentReveal, Surface } from "@/designsystem";
import { MIO_A2UI_CATALOG_V09, MIO_A2UI_CATALOG_V1 } from "./a2uiMioCatalog";

const OPEN_TAG = "<a2ui-json>";
const CLOSE_TAG = "</a2ui-json>";

/** 将未覆写的 `@a2ui/web_core` Web Components 样式变量全量映射至 Mio 主题 Token。 */
const A2UI_MIO_THEME_VARS = {
  "--a2ui-color-background": "var(--mio-bg)",
  "--a2ui-color-on-background": "var(--mio-text)",
  "--a2ui-color-surface": "var(--mio-surface)",
  "--a2ui-color-on-surface": "var(--mio-text)",
  "--a2ui-color-primary": "var(--mio-accent)",
  "--a2ui-color-primary-hover": "var(--mio-accent)",
  "--a2ui-color-on-primary": "var(--mio-accent-fg)",
  "--a2ui-color-secondary": "var(--mio-surface-container)",
  "--a2ui-color-secondary-hover": "var(--mio-hover-fill-strong)",
  "--a2ui-color-on-secondary": "var(--mio-text)",
  "--a2ui-color-border": "var(--mio-hairline)",
  "--a2ui-border-width": "var(--mio-border-hairline)",
  "--a2ui-border": "var(--mio-border-hairline) solid var(--mio-hairline)",
  "--a2ui-border-radius": "var(--mio-radius-sm)",
  "--a2ui-color-input": "var(--mio-field-bg)",
  "--a2ui-color-on-input": "var(--mio-text)",
  "--a2ui-font-family-title": "var(--mio-font-ui)",
  "--a2ui-font-family-monospace": "var(--mio-font-mono)",
  "--a2ui-font-size": "var(--mio-text-base)",
  "--a2ui-font-size-xs": "var(--mio-text-xs)",
  "--a2ui-font-size-s": "var(--mio-text-sm)",
  "--a2ui-font-size-m": "var(--mio-text-base)",
  "--a2ui-font-size-l": "var(--mio-text-lg)",
  "--a2ui-font-size-xl": "var(--mio-text-xl)",
  "--a2ui-font-size-2xl": "var(--mio-text-2xl)",
  "--a2ui-spacing-xs": "var(--mio-space-xs)",
  "--a2ui-spacing-s": "var(--mio-space-sm)",
  "--a2ui-spacing-m": "var(--mio-space-md)",
  "--a2ui-spacing-l": "var(--mio-space-base)",
  "--a2ui-spacing-xl": "var(--mio-space-lg)",
  "--a2ui-text-color": "var(--mio-text)",
  "--a2ui-text-color-text": "var(--mio-text)",
  "--a2ui-text-caption-color": "var(--mio-text-muted)",
  "--a2ui-text-a-color": "var(--mio-accent)",
  "--a2ui-icon-color": "var(--mio-text)",
  "--a2ui-image-border-radius": "var(--mio-radius-sm)",
  "--a2ui-video-border-radius": "var(--mio-radius-sm)",
  "--a2ui-audioplayer-background": "var(--mio-surface-container)",
  "--a2ui-audioplayer-border-radius": "var(--mio-radius-md)",
  "--a2ui-audioplayer-description-color": "var(--mio-text-muted)",
  "--a2ui-datetimeinput-background": "var(--mio-field-bg)",
  "--a2ui-datetimeinput-border": "var(--mio-border-hairline) solid var(--mio-hairline)",
  "--a2ui-datetimeinput-border-radius": "var(--mio-radius-sm)",
  "--a2ui-datetimeinput-color": "var(--mio-text)",
  "--a2ui-datetimeinput-color-error": "var(--mio-danger)",
  "--a2ui-modal-backdrop-bg": "var(--mio-scrim)",
  "--a2ui-modal-background": "var(--mio-slot-dialog-surface-bg)",
  "--a2ui-modal-border-radius": "var(--mio-radius-lg)",
  "--a2ui-modal-box-shadow": "var(--mio-slot-dialog-surface-shadow)",
  "--a2ui-card-box-shadow": "var(--mio-shadow-card)",
  "--a2ui-slider-thumb-color": "var(--mio-slider-thumb-bg)",
  "--a2ui-slider-track-color": "var(--mio-slider-track-bg)",
} as CSSProperties;

/** 载荷安全上限：缓解不可信深层/超大 JSON 触发 `@a2ui/web_core` 传递依赖 `zod` 递归校验 DoS（CVE-2023-54404）。 */
export const A2UI_MAX_PAYLOAD_BYTES = 256 * 1024;
export const A2UI_MAX_NESTING_DEPTH = 32;
export const A2UI_MAX_ARRAY_LENGTH = 512;
export const A2UI_MAX_TOTAL_NODES = 4096;

interface A2uiCardProps {
  raw: string;
  streaming?: boolean;
  onAction?: (actionText: string) => void;
  onEnterReading?: () => void;
}

export interface ParsedA2uiEnvelopes {
  closed: boolean;
  envelopes: unknown[];
  error?: string;
  guardBlocked?: boolean;
}

const UTF8_ENCODER = typeof TextEncoder !== "undefined" ? new TextEncoder() : null;

function measureUtf8Bytes(text: string): number {
  return UTF8_ENCODER ? UTF8_ENCODER.encode(text).byteLength : text.length * 3;
}

function validateA2uiStructure(root: unknown): string | null {
  const stack: Array<{ value: unknown; depth: number }> = [{ value: root, depth: 0 }];
  let visited = 0;
  while (stack.length > 0) {
    const current = stack.pop()!;
    visited += 1;
    if (visited > A2UI_MAX_TOTAL_NODES) {
      return `A2UI 载荷节点数超过安全上限（${A2UI_MAX_TOTAL_NODES}）`;
    }
    if (current.depth > A2UI_MAX_NESTING_DEPTH) {
      return `A2UI 载荷嵌套深度超过安全上限（${A2UI_MAX_NESTING_DEPTH} 层）`;
    }
    const val = current.value;
    if (Array.isArray(val)) {
      if (val.length > A2UI_MAX_ARRAY_LENGTH) {
        return `A2UI 载荷数组长度超过安全上限（${A2UI_MAX_ARRAY_LENGTH} 项）`;
      }
      for (let i = 0; i < val.length; i++) {
        stack.push({ value: val[i], depth: current.depth + 1 });
      }
    } else if (val !== null && typeof val === "object") {
      const entries = Object.values(val as Record<string, unknown>);
      if (entries.length > A2UI_MAX_ARRAY_LENGTH) {
        return `A2UI 载荷对象字段数超过安全上限（${A2UI_MAX_ARRAY_LENGTH} 项）`;
      }
      for (let i = 0; i < entries.length; i++) {
        stack.push({ value: entries[i], depth: current.depth + 1 });
      }
    }
  }
  return null;
}

export function parseA2uiEnvelopes(raw: string, streaming = false): ParsedA2uiEnvelopes {
  const trimmed = raw.trim();
  const closed = trimmed.endsWith(CLOSE_TAG);
  let inner = trimmed;
  if (inner.startsWith(OPEN_TAG)) inner = inner.slice(OPEN_TAG.length);
  if (inner.endsWith(CLOSE_TAG)) inner = inner.slice(0, -CLOSE_TAG.length);
  inner = inner.trim();
  if (!inner) {
    return { closed, envelopes: [] };
  }
  if (
    inner.length > A2UI_MAX_PAYLOAD_BYTES ||
    ((!streaming || closed || inner.length * 3 > A2UI_MAX_PAYLOAD_BYTES) &&
      measureUtf8Bytes(inner) > A2UI_MAX_PAYLOAD_BYTES)
  ) {
    return {
      closed,
      envelopes: [],
      guardBlocked: true,
      error: "A2UI 载荷体积超过安全上限（256 KB），已拒绝解析",
    };
  }
  if (streaming && !closed) {
    return { closed: false, envelopes: [] };
  }
  try {
    const parsed: unknown = JSON.parse(inner);
    const structureError = validateA2uiStructure(parsed);
    if (structureError) {
      return {
        closed,
        envelopes: [],
        guardBlocked: true,
        error: structureError,
      };
    }
    const list = Array.isArray(parsed) ? parsed : [parsed];
    return { closed, envelopes: list };
  } catch (err) {
    return {
      closed,
      envelopes: [],
      error: err instanceof Error ? err.message : String(err),
    };
  }
}

/**
 * 基于 Google 官方 `@a2ui/react` + `@a2ui/web_core` 的 A2UI 卡片渲染槽：
 * - 同时装载 v0.9 与 v1.0 Basic Catalog（对齐安卓端与另一会话 Rust `core:a2ui`）；
 * - 入口强制执行 256 KB 体积与 JSON 嵌套深度/数组长度守卫，阻断恶意载荷 DoS；
 * - 按钮 action 统一回传 `[a2ui-action] {...}`；
 * - 未闭合或解析异常时优雅降级并支持「查看原文」。
 */
export const A2uiCard = memo(function A2uiCard({
  raw,
  streaming = false,
  onAction,
  onEnterReading,
}: A2uiCardProps) {
  const [showRaw, setShowRaw] = useState(false);
  const parsed = useMemo(() => parseA2uiEnvelopes(raw, streaming), [raw, streaming]);
  const [surfaces, setSurfaces] = useState<SurfaceModel<ReactCatalogComponent>[]>([]);
  const [renderError, setRenderError] = useState<string | null>(null);

  useEffect(() => {
    if (parsed.envelopes.length === 0) {
      setSurfaces([]);
      setRenderError((parsed.closed || parsed.guardBlocked) && parsed.error ? parsed.error : null);
      return;
    }

    let cancelled = false;
    let sub1: { unsubscribe: () => void } | null = null;
    let sub2: { unsubscribe: () => void } | null = null;
    try {
      const processor = new MessageProcessor(
        [MIO_A2UI_CATALOG_V09, MIO_A2UI_CATALOG_V1],
        (payload: ActionPayload) => {
          if (!onAction) return;
          const serialized = JSON.stringify({
            name: payload.name,
            context: payload.context ?? {},
          });
          onAction(`[a2ui-action] ${serialized}`);
        },
      );

      const sync = () => {
        if (!cancelled) {
          setSurfaces(Array.from(processor.model.surfacesMap.values()));
        }
      };

      sub1 = processor.onSurfaceCreated(sync);
      sub2 = processor.onSurfaceDeleted(sync);

      processor.processMessages(parsed.envelopes as never);
      sync();
      setRenderError(null);

      return () => {
        cancelled = true;
        sub1?.unsubscribe();
        sub2?.unsubscribe();
      };
    } catch (err) {
      sub1?.unsubscribe();
      sub2?.unsubscribe();
      setSurfaces([]);
      setRenderError(err instanceof Error ? err.message : String(err));
      return () => {
        cancelled = true;
      };
    }
  }, [parsed, onAction]);

  return (
    <Surface
      slot="controlInset"
      radius="md"
      style={A2UI_MIO_THEME_VARS}
      onFocusCapture={() => onEnterReading?.()}
      className="my-2.5 overflow-hidden"
    >
      <div className="flex select-none items-center justify-between border-b-mio-hairline border-[var(--mio-hairline)] px-3.5 py-2 text-mio-sm text-[var(--mio-text-muted)]">
        <span className="flex items-center gap-1.5 font-medium text-[var(--mio-text)]">
          <AppIcons.Layers className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
          <span>A2UI 交互卡</span>
        </span>
        <Button
          variant="ghost"
          size="xs"
          onClick={() => {
            if (!showRaw) onEnterReading?.();
            setShowRaw((v) => !v);
          }}
        >
          {showRaw ? "收起原文" : "查看原文"}
        </Button>
      </div>

      <div className="overflow-x-auto p-3.5">
        {surfaces.length > 0 ? (
          <div className="flex min-w-0 flex-col gap-3">
            {surfaces.map((surface) => (
              <A2uiSurface key={surface.id} surface={surface} />
            ))}
          </div>
        ) : streaming && !parsed.closed && !parsed.guardBlocked ? (
          <div className="flex select-none items-center gap-2 text-mio-sm text-[var(--mio-text-muted)]">
            <AppIcons.Loading className="h-3.5 w-3.5 animate-spin text-[var(--mio-accent)]" />
            <span>正在生成交互卡片…</span>
          </div>
        ) : (
          <div className="text-mio-sm text-[var(--mio-text-muted)]">
            {renderError ? `卡片解析降级：${renderError}` : "卡片内容尚未闭合，可展开原文查看。"}
          </div>
        )}

        <ContentReveal visible={showRaw} releaseWhenClosed>
          <Surface as="pre" slot="codeBlock" radius="sm" className="mt-3 max-h-60 overflow-auto p-2.5 font-mono text-mio-xs text-[var(--mio-text-muted)]">
            {raw}
          </Surface>
        </ContentReveal>
      </div>
    </Surface>
  );
});
