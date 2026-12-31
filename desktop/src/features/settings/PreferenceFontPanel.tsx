import { useShallow } from "zustand/react/shallow";
import {
  Button,
  CardGroup,
  ChoiceChip,
  DEFAULT_CHAT_FONT_SIZE,
  DEFAULT_CHAT_FONT_WEIGHT,
  FONT_WEIGHT_OPTIONS,
  Slider,
  Surface,
} from "@/designsystem";
import { usePreferencesStore } from "@/store/preferencesStore";

/**
 * 偏好设置 · 外观分区子卡：个人阅读排版无障碍调节（字号 / 字重）。
 * 1 风格包 = 1 字体家族：字体家族由当前激活 UI 风格包统一决定，此处不再提供外部字体家族切换或导入入口。
 */
export function PreferenceFontPanel() {
  const prefs = usePreferencesStore(
    useShallow((s) => ({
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
      <p className="m-0 text-mio-xs leading-relaxed text-[var(--mio-text-muted)]">
        字体家族由当前 UI 风格包统一决定，此处仅调节个人无障碍阅读字号与字重。
      </p>

      <div className="flex flex-wrap items-center justify-between gap-3">
        <span className="text-mio-base text-[var(--mio-text)]">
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
        <span className="text-mio-sm text-[var(--mio-text-muted)]">字体粗细</span>
        <div className="flex flex-wrap gap-2">
          {FONT_WEIGHT_OPTIONS.map((w) => {
            const active = prefs.fontWeight === w.value;
            return (
              <ChoiceChip
                key={w.value}
                selected={active}
                shape="rounded"
                size="sm"
                onClick={() => prefs.update("fontWeight", w.value)}
              >
                {w.label}
              </ChoiceChip>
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
        slot="controlInset"
        radius="md"
        className="px-4 py-3 text-[var(--mio-text)]"
      >
        <div className="mio-ink-assistant leading-relaxed">
          字体排版预览：Mio 对话正文与代码块{" "}
          <code className="rounded-mio-xs bg-[var(--mio-surface-elevated)] px-1.5 py-0.5 font-mono text-[0.88em] text-[var(--mio-accent)]">
            128.4K
          </code>{" "}
          保持稳定舒适的阅读节奏。
        </div>
      </Surface>
    </CardGroup>
  );
}
