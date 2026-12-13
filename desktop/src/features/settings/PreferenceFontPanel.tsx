import { useShallow } from "zustand/react/shallow";
import {
  Button,
  CardGroup,
  DEFAULT_CHAT_FONT_SIZE,
  DEFAULT_CHAT_FONT_WEIGHT,
  DEFAULT_FONT_FAMILY_ID,
  FONT_FAMILY_PRESETS,
  FONT_WEIGHT_OPTIONS,
  INK_PACK_LIST,
  Slider,
  Surface,
} from "@/designsystem";
import { usePreferencesStore } from "@/store/preferencesStore";
import { useThemeStore } from "@/store/themeStore";

/**
 * 偏好设置 · 外观分区子卡：字体家族、字号、字重与全局文字墨水风格（含渐变文字）。
 */
export function PreferenceFontPanel() {
  const prefs = usePreferencesStore(
    useShallow((s) => ({
      fontFamilyId: s.fontFamilyId,
      fontSize: s.fontSize,
      fontWeight: s.fontWeight,
      update: s.update,
    })),
  );
  const inkPackId = useThemeStore((s) => s.inkPackId);
  const setInkPackId = useThemeStore((s) => s.setInkPackId);

  return (
    <div className="flex flex-col gap-4">
      <CardGroup
        title="字体设置"
        titleAction={
          <Button
            onClick={() => {
              prefs.update("fontFamilyId", DEFAULT_FONT_FAMILY_ID);
              prefs.update("fontSize", DEFAULT_CHAT_FONT_SIZE);
              prefs.update("fontWeight", DEFAULT_CHAT_FONT_WEIGHT);
              setInkPackId("standard");
            }}
            variant="secondary"
          >
            恢复默认
          </Button>
        }
        bodyClassName="flex flex-col gap-4"
      >
        <div className="flex flex-col gap-2">
          <span className="text-[12px] text-[var(--mio-text-muted)]">字体家族</span>
          <div className="flex flex-wrap gap-2">
            {FONT_FAMILY_PRESETS.map((f) => {
              const active = prefs.fontFamilyId === f.id;
              return (
                <button
                  key={f.id}
                  type="button"
                  style={{ fontFamily: f.css }}
                  onClick={() => prefs.update("fontFamilyId", f.id)}
                  className={`mio-pressable cursor-pointer rounded-[11px] border px-3 py-1.5 text-[12.5px] ${
                    active
                      ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/60 font-medium text-[var(--mio-accent-soft-fg)]"
                      : "border-[var(--mio-border)] bg-[var(--mio-surface-container)]/40 text-[var(--mio-text)]"
                  }`}
                >
                  {f.label}
                </button>
              );
            })}
          </div>
        </div>

        <div className="flex flex-wrap items-center justify-between gap-3">
          <span className="text-[13px] text-[var(--mio-text)]">
            字号大小：<span className="font-mono">{prefs.fontSize}px</span>
          </span>
          <Slider
            label="字号大小"
            min={12}
            max={22}
            step={0.5}
            value={prefs.fontSize}
            onChange={(val) => prefs.update("fontSize", val)}
          />
        </div>

        <div className="flex flex-col gap-2">
          <span className="text-[12px] text-[var(--mio-text-muted)]">字体粗细</span>
          <div className="flex flex-wrap gap-2">
            {FONT_WEIGHT_OPTIONS.map((w) => {
              const active = prefs.fontWeight === w.value;
              return (
                <button
                  key={w.value}
                  type="button"
                  onClick={() => prefs.update("fontWeight", w.value)}
                  className={`mio-pressable cursor-pointer rounded-[11px] border px-3 py-1.5 text-[12px] ${
                    active
                      ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/60 font-medium text-[var(--mio-accent-soft-fg)]"
                      : "border-[var(--mio-border)] bg-[var(--mio-surface-container)]/40 text-[var(--mio-text)]"
                  }`}
                >
                  {w.label}
                </button>
              );
            })}
          </div>
        </div>
      </CardGroup>

      <CardGroup
        title="文字墨水风格（含渐变文字）"
        titleAction={
          <span className="text-[11.5px] text-[var(--mio-text-muted)]">
            全局派发至标题、指标、正文与思考流
          </span>
        }
        bodyClassName="flex flex-col gap-4"
      >
        <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-4">
          {INK_PACK_LIST.map((pack) => {
            const active = inkPackId === pack.id;
            return (
              <button
                key={pack.id}
                type="button"
                onClick={() => setInkPackId(pack.id)}
                className={`mio-pressable flex cursor-pointer flex-col gap-2 rounded-[14px] border p-3 text-left transition-colors ${
                  active
                    ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/50"
                    : "border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35"
                }`}
              >
                <span
                  aria-hidden="true"
                  style={{ background: pack.previewCss }}
                  className="h-2.5 w-full rounded-full"
                />
                <span className="text-[12.5px] font-medium text-[var(--mio-text)]">
                  {pack.label}
                </span>
              </button>
            );
          })}
        </div>

        <Surface
          style={{
            fontFamily: "var(--mio-chat-font-family)",
            fontSize: "var(--mio-chat-font-size)",
            fontWeight: "var(--mio-chat-font-weight)" as never,
          }}
          slot="inset" className="flex flex-col gap-2.5 rounded-[14px] px-4 py-3.5"
        >
          <div className="flex items-baseline justify-between gap-3">
            <span className="mio-ink-heading text-[15px] font-semibold">
              Mio 桌面端排版与墨水预览
            </span>
            <span className="mio-ink-metric font-mono text-[20px] font-semibold tabular-nums">
              128.4K
            </span>
          </div>
          <div className="mio-ink-assistant leading-relaxed">
            所有标题、指标与长段回复正文均通过统一墨水引擎派发，代码片段{" "}
            <code className="rounded bg-[var(--mio-surface-elevated)] px-1.5 py-0.5 font-mono text-[0.88em] text-[var(--mio-accent)]">
              SurfaceEngine
            </code>{" "}
            自动保持高对比可读。
          </div>
          <div className="mio-ink-thinking text-[12.5px] leading-relaxed">
            思考流预览：正在按材质槽位与文字墨水包同步渲染全站表面…
          </div>
        </Surface>
      </CardGroup>
    </div>
  );
}
