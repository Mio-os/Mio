import { useEffect, useState } from "react";
import type { RegexGroupWithCount, RegexPlacement, RegexScript } from "@/api/configTypes";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS } from "@/designsystem";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";

const PLACEMENT_OPTIONS: { value: RegexPlacement; label: string }[] = [
  { value: "USER_INPUT", label: "用户输入" },
  { value: "AI_OUTPUT", label: "AI 输出" },
  { value: "REASONING", label: "思考过程" },
];

interface RegexEditorModalProps {
  script: RegexScript | null;
  isNew: boolean;
  groups: RegexGroupWithCount[];
  onClose: () => void;
  onSave: (next: RegexScript) => Promise<void>;
}

/**
 * 显示正则完整新建 / 编辑弹窗（对齐安卓 `RegexDetailScreen.kt`）：
 * 支持分组挂载、作用位置多选、修剪词、深度范围与启用开关。
 */
export function RegexEditorModal({
  script,
  isNew,
  groups,
  onClose,
  onSave,
}: RegexEditorModalProps) {
  const [draft, setDraft] = useState<RegexScript | null>(null);
  const [trimText, setTrimText] = useState("");
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    if (!script) {
      setDraft(null);
      return;
    }
    setDraft({ ...script, placement: [...script.placement], trimStrings: [...script.trimStrings] });
    setTrimText((script.trimStrings ?? []).join("\n"));
  }, [script]);

  function togglePlacement(p: RegexPlacement) {
    if (!draft) return;
    const has = draft.placement.includes(p);
    const next = has ? draft.placement.filter((x) => x !== p) : [...draft.placement, p];
    setDraft({ ...draft, placement: next.length > 0 ? next : [p] });
  }

  async function handleSubmit() {
    if (!draft || !draft.name.trim() || !draft.findRegex.trim()) return;
    setSaving(true);
    try {
      const trimStrings = trimText
        .split(/\r?\n/)
        .map((s) => s.trim())
        .filter(Boolean);
      await onSave({
        ...draft,
        name: draft.name.trim(),
        trimStrings,
      });
    } finally {
      setSaving(false);
    }
  }

  return (
    <ModalDialog open={draft !== null} onClose={onClose} maxWidthClass="max-w-[520px]">
      {draft && (
        <>
          <div className="flex h-[52px] shrink-0 items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
            <span className="text-[15px] font-semibold text-[var(--mio-text)]">
              {isNew ? "新建显示正则" : "编辑显示正则"}
            </span>
            <IconButton label="关闭" size="sm" onClick={onClose}>
              <AppIcons.Close className="h-4 w-4" />
            </IconButton>
          </div>
          <div className="mio-scroll-reserved flex min-h-0 flex-1 flex-col gap-3.5 py-4 pl-5 pr-[14px]">
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <FieldLabel label="名称">
                <input
                  autoFocus
                  value={draft.name}
                  onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                  className={FIELD_CLS}
                />
              </FieldLabel>
              <FieldLabel label="所属分组">
                <select
                  value={draft.groupId ?? ""}
                  onChange={(e) => setDraft({ ...draft, groupId: e.target.value || null })}
                  className={FIELD_CLS}
                >
                  <option value="">未分组</option>
                  {groups.map((g) => (
                    <option key={g.id} value={g.id}>
                      {g.name}
                    </option>
                  ))}
                </select>
              </FieldLabel>
            </div>

            <FieldLabel label="查找正则">
              <input
                value={draft.findRegex}
                onChange={(e) => setDraft({ ...draft, findRegex: e.target.value })}
                placeholder="/pattern/g"
                className={`${FIELD_CLS} font-mono`}
              />
            </FieldLabel>

            <FieldLabel label="替换为">
              <textarea
                rows={2}
                value={draft.replaceString}
                onChange={(e) => setDraft({ ...draft, replaceString: e.target.value })}
                className={`${FIELD_CLS} resize-y font-mono`}
              />
            </FieldLabel>

            <div className="flex flex-col gap-1.5">
              <span className="text-[12px] text-[var(--mio-text-muted)]">生效位置（可多选）</span>
              <div className="flex flex-wrap gap-1.5">
                {PLACEMENT_OPTIONS.map((opt) => {
                  const active = draft.placement.includes(opt.value);
                  return (
                    <button
                      key={opt.value}
                      type="button"
                      onClick={() => togglePlacement(opt.value)}
                      className={`mio-tactile cursor-pointer rounded-full border px-3 py-1 text-[12px] ${
                        active
                          ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                          : "border-[var(--mio-border)] text-[var(--mio-text-muted)]"
                      }`}
                    >
                      {opt.label}
                    </button>
                  );
                })}
              </div>
            </div>

            <FieldLabel label="修剪词（每行一条，匹配后先剔除）">
              <textarea
                rows={2}
                value={trimText}
                onChange={(e) => setTrimText(e.target.value)}
                placeholder="可选"
                className={`${FIELD_CLS} resize-y font-mono text-[12px]`}
              />
            </FieldLabel>

            <div className="grid grid-cols-2 gap-3">
              <FieldLabel label="最小深度（可选）">
                <input
                  type="number"
                  min={0}
                  value={draft.minDepth ?? ""}
                  onChange={(e) =>
                    setDraft({
                      ...draft,
                      minDepth: e.target.value === "" ? null : Math.max(0, Number(e.target.value)),
                    })
                  }
                  placeholder="不限"
                  className={FIELD_CLS}
                />
              </FieldLabel>
              <FieldLabel label="最大深度（可选）">
                <input
                  type="number"
                  min={0}
                  value={draft.maxDepth ?? ""}
                  onChange={(e) =>
                    setDraft({
                      ...draft,
                      maxDepth: e.target.value === "" ? null : Math.max(0, Number(e.target.value)),
                    })
                  }
                  placeholder="不限"
                  className={FIELD_CLS}
                />
              </FieldLabel>
            </div>

            <div className="flex items-center justify-between pt-0.5">
              <span className="text-[12.5px] text-[var(--mio-text)]">启用此正则脚本</span>
              <TactileSwitch
                checked={!draft.disabled}
                onChange={(v) => setDraft({ ...draft, disabled: !v })}
                label="启用此正则脚本"
              />
            </div>
          </div>
          <div className="flex shrink-0 justify-end gap-2 border-t border-[var(--mio-border)]/70 px-5 py-3">
            <button type="button" onClick={onClose} className={GHOST_BTN_CLS}>
              取消
            </button>
            <button
              type="button"
              disabled={saving || !draft.name.trim() || !draft.findRegex.trim()}
              onClick={() => void handleSubmit()}
              className={PRIMARY_BTN_CLS}
            >
              {saving ? "保存中…" : isNew ? "添加脚本" : "保存修改"}
            </button>
          </div>
        </>
      )}
    </ModalDialog>
  );
}
