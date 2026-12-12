import type { ThinkingConfig, ThinkingLevelItem } from "@/api/types";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { defaultThinkingForProvider } from "@/store/chatModelHelpers";
import { FIELD_CLS, GHOST_BTN_CLS } from "@/designsystem";
import { renderThinkingBody } from "./providerModelHelpers";

interface ModelThinkingEditorProps {
  providerType: string;
  isChatModel: boolean;
  thinking: ThinkingConfig | null | undefined;
  onChange: (next: ThinkingConfig) => void;
}

/**
 * 模型「思考映射」编辑面板（1:1 对齐安卓 `ModelThinkingContent.kt`）：
 * 支持编辑请求体 JSON 模板（`$think` 占位符）、增删改档位映射表、切换默认档位与实时 JSON 预览。
 */
export function ModelThinkingEditor({
  providerType,
  isChatModel,
  thinking,
  onChange,
}: ModelThinkingEditorProps) {
  if (!isChatModel) {
    return (
      <CardGroup title="思考映射" bodyClassName="text-[12.5px] text-[var(--mio-text-muted)]">
        仅「聊天」类型模型支持思考参数映射配置。
      </CardGroup>
    );
  }

  const fallback = defaultThinkingForProvider(providerType);
  const current: ThinkingConfig = thinking ?? fallback;
  const safeSelected = Math.max(0, Math.min(current.selectedIndex, Math.max(0, current.levels.length - 1)));
  const normalized: ThinkingConfig = { ...current, selectedIndex: safeSelected };

  function updateLevel(index: number, patch: Partial<ThinkingLevelItem>) {
    const nextLevels = normalized.levels.map((lv, i) =>
      i === index ? { ...lv, ...patch } : lv,
    );
    onChange({ ...normalized, levels: nextLevels });
  }

  function addLevel() {
    const nextLevels = [
      ...normalized.levels,
      { label: `档位 ${normalized.levels.length + 1}`, value: "" },
    ];
    onChange({ ...normalized, levels: nextLevels, selectedIndex: nextLevels.length - 1 });
  }

  function removeLevel(index: number) {
    if (normalized.levels.length <= 1) return;
    const nextLevels = normalized.levels.filter((_, i) => i !== index);
    let nextSelected = normalized.selectedIndex;
    if (nextSelected >= nextLevels.length) nextSelected = nextLevels.length - 1;
    else if (index < nextSelected) nextSelected -= 1;
    onChange({ ...normalized, levels: nextLevels, selectedIndex: nextSelected });
  }

  const previewJson = renderThinkingBody(normalized);
  let jsonValid = true;
  try {
    const parsed = JSON.parse(previewJson);
    jsonValid = Boolean(parsed && typeof parsed === "object" && !Array.isArray(parsed));
  } catch {
    jsonValid = false;
  }

  return (
    <div className="flex flex-col gap-4">
      <CardGroup
        title="请求体模板"
        titleAction={
          <button
            type="button"
            onClick={() => onChange({ ...normalized, template: fallback.template })}
            className={GHOST_BTN_CLS}
          >
            恢复默认模板
          </button>
        }
        bodyClassName="flex flex-col gap-2.5"
      >
        <div className="text-[11px] text-[var(--mio-text-muted)]">
          使用 <code className="font-mono">$think</code> 占位，空档位值会被替换为 <code className="font-mono">null</code> 并自动移除该键
        </div>
        <textarea
          rows={5}
          value={normalized.template}
          onChange={(e) => onChange({ ...normalized, template: e.target.value })}
          spellCheck={false}
          className={`${FIELD_CLS} resize-y font-mono text-[12px] leading-relaxed`}
        />
      </CardGroup>

      <CardGroup
        title={`档位映射（${normalized.levels.length}）`}
        titleAction={
          <>
            <button
              type="button"
              onClick={() => onChange({ ...normalized, levels: fallback.levels, selectedIndex: 0 })}
              className={GHOST_BTN_CLS}
            >
              恢复默认档位
            </button>
            <button type="button" onClick={addLevel} className={GHOST_BTN_CLS}>
              <AppIcons.Add className="h-3.5 w-3.5" />
              <span>新增档位</span>
            </button>
          </>
        }
        bodyClassName="flex flex-col gap-2"
      >
        {normalized.levels.map((lv, idx) => {
          const active = idx === normalized.selectedIndex;
          return (
            <div
              key={idx}
              className={`flex items-center gap-2 rounded-[11px] border px-2.5 py-2 ${
                active
                  ? "border-[var(--mio-accent)]/55 bg-[var(--mio-accent-soft)]/35"
                  : "border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/30"
              }`}
            >
              <button
                type="button"
                title="设为当前默认档位"
                aria-label={`将「${lv.label || `档位 ${idx + 1}`}」设为当前默认档位`}
                aria-pressed={active}
                onClick={() => onChange({ ...normalized, selectedIndex: idx })}
                className={`mio-tactile flex h-6 w-6 shrink-0 cursor-pointer items-center justify-center rounded-full border ${
                  active
                    ? "border-[var(--mio-accent)] bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]"
                    : "border-[var(--mio-border)] text-transparent"
                }`}
              >
                <AppIcons.Copied className="h-3.5 w-3.5" />
              </button>
              <input
                value={lv.label}
                onChange={(e) => updateLevel(idx, { label: e.target.value })}
                placeholder="档位显示名"
                className={`${FIELD_CLS} w-[116px] shrink-0`}
              />
              <input
                value={lv.value}
                onChange={(e) => updateLevel(idx, { value: e.target.value })}
                placeholder="留空 = null（不发送）"
                className={`${FIELD_CLS} flex-1 font-mono`}
              />
              <IconButton
                label="删除档位"
                size="sm"
                danger
                disabled={normalized.levels.length <= 1}
                onClick={() => removeLevel(idx)}
              >
                <AppIcons.Delete className="h-3.5 w-3.5" />
              </IconButton>
            </div>
          );
        })}
      </CardGroup>

      <CardGroup
        title={`生效请求体预览（当前档位：${normalized.levels[normalized.selectedIndex]?.label || "默认"}）`}
        titleAction={
          !jsonValid ? (
            <span className="text-[11.5px] font-medium text-[var(--mio-danger)]">
              JSON 格式无效，发送时将跳过注入
            </span>
          ) : undefined
        }
        bodyClassName="flex flex-col gap-2"
      >
        <pre className="m-0 select-text overflow-x-auto rounded-[10px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/45 p-3 font-mono text-[11.5px] leading-relaxed text-[var(--mio-text)]">
          {previewJson}
        </pre>
      </CardGroup>
    </div>
  );
}
