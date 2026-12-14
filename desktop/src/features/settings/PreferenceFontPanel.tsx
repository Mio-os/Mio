import { useShallow } from "zustand/react/shallow";
import {
  Button,
  CardGroup,
  DEFAULT_CHAT_FONT_SIZE,
  DEFAULT_CHAT_FONT_WEIGHT,
  DEFAULT_FONT_FAMILY_ID,
  FONT_FAMILY_PRESETS,
  FONT_WEIGHT_OPTIONS,
  Slider,
  Surface,
} from "@/designsystem";
import { usePreferencesStore } from "@/store/preferencesStore";

/**
 * 偏好设置 · 外观分区子卡：个人阅读字体排版（家族 / 字号 / 字重），独立于 UI 风格包保存。
 * （文字墨水已收口进 UI 风格包，避免与字体设置双处重复。）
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

  return (
    <CardGroup
      title="字体排版"
      titleAction={
        <Button
          size="xs"
          onClick={() => {
            prefs.update("fontFamilyId", DEFAULT_FONT_FAMILY_ID);
            prefs.update("fontSize", DEFAULT_CHAT_FONT_SIZE);
            prefs.update("fontWeight", DEFAULT_CHAT_FONT_WEIGHT);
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
                className={`mio-pressable cursor-pointer rounded-[var(--mio-radius-md)] border px-3 py-1.5 text-[12.5px] ${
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
                className={`mio-pressable cursor-pointer rounded-[var(--mio-radius-md)] border px-3 py-1.5 text-[12px] ${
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

      <Surface
        style={{
          fontFamily: "var(--mio-chat-font-family)",
          fontSize: "var(--mio-chat-font-size)",
          fontWeight: "var(--mio-chat-font-weight)" as never,
        }}
        slot="inset"
        radius="md"
        className="px-4 py-3 text-[var(--mio-text)]"
      >
        <div className="mio-ink-assistant leading-relaxed">
          字体排版预览：Mio 对话正文与代码块{" "}
          <code className="rounded bg-[var(--mio-surface-elevated)] px-1.5 py-0.5 font-mono text-[0.88em] text-[var(--mio-accent)]">
            128.4K
          </code>{" "}
          保持稳定舒适的阅读节奏。
        </div>
      </Surface>
    </CardGroup>
  );
}
