import { useEffect, useState } from "react";
import type { RegexGroupWithCount, RegexPlacement, RegexScript } from "@/api/configTypes";
import {
  AppIcons,
  Button,
  CardGroup,
  DetailPanelHeader,
  FieldLabel,
  Select,
  TactileSwitch,
  TextArea,
  TextInput,
} from "@/designsystem";
import { validateRegexPattern } from "@/shared";

export function createNewRegexDraft(groupId: string | null, sortOrder: number): RegexScript {
  return {
    id: `rx-${Date.now()}`,
    name: "",
    groupId,
    scope: "GLOBAL",
    findRegex: "",
    replaceString: "",
    trimStrings: [],
    placement: ["AI_OUTPUT"],
    disabled: false,
    minDepth: null,
    maxDepth: null,
    sortOrder,
  };
}

const PLACEMENT_OPTIONS: { value: RegexPlacement; label: string }[] = [
  { value: "USER_INPUT", label: "用户输入" },
  { value: "AI_OUTPUT", label: "AI 输出" },
  { value: "REASONING", label: "思考过程" },
];

interface RegexEditorPanelProps {
  script: RegexScript;
  isNew: boolean;
  groups: RegexGroupWithCount[];
  onSave: (next: RegexScript) => Promise<void>;
  onError?: (msg: string | null) => void;
  onCancel?: () => void;
  onRequestDelete?: () => void;
}

function parseOptionalNonNegInt(
  raw: string,
  label: string,
): { ok: true; value: number | null } | { ok: false; error: string } {
  const trimmed = raw.trim();
  if (!trimmed) return { ok: true, value: null };
  if (!/^\d+$/.test(trimmed)) {
    return { ok: false, error: `${label}必须为非负整数` };
  }
  const n = Number(trimmed);
  if (!Number.isInteger(n) || n < 0) {
    return { ok: false, error: `${label}必须为非负整数` };
  }
  return { ok: true, value: n };
}

/**
 * 显示正则右侧原位编辑器（替代旧 `RegexEditorModal`）：
 * 支持分组挂载、作用位置多选、修剪词、深度范围与启用开关，零弹窗。
 */
export function RegexEditorPanel({
  script,
  isNew,
  groups,
  onSave,
  onError,
  onCancel,
  onRequestDelete,
}: RegexEditorPanelProps) {
  const [draft, setDraft] = useState<RegexScript>({
    ...script,
    placement: [...script.placement],
    trimStrings: [...script.trimStrings],
  });
  const [trimText, setTrimText] = useState((script.trimStrings ?? []).join("\n"));
  const [minDepthText, setMinDepthText] = useState(
    script.minDepth === null || script.minDepth === undefined ? "" : String(script.minDepth),
  );
  const [maxDepthText, setMaxDepthText] = useState(
    script.maxDepth === null || script.maxDepth === undefined ? "" : String(script.maxDepth),
  );
  const [regexError, setRegexError] = useState<string | null>(null);
  const [depthError, setDepthError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    setDraft({
      ...script,
      placement: [...script.placement],
      trimStrings: [...script.trimStrings],
    });
    setTrimText((script.trimStrings ?? []).join("\n"));
    setMinDepthText(
      script.minDepth === null || script.minDepth === undefined ? "" : String(script.minDepth),
    );
    setMaxDepthText(
      script.maxDepth === null || script.maxDepth === undefined ? "" : String(script.maxDepth),
    );
    setRegexError(null);
    setDepthError(null);
  }, [script]);

  function togglePlacement(p: RegexPlacement) {
    const has = draft.placement.includes(p);
    const next = has ? draft.placement.filter((x) => x !== p) : [...draft.placement, p];
    setDraft({ ...draft, placement: next.length > 0 ? next : [p] });
  }

  async function handleSubmit() {
    if (saving) return;
    if (!draft.name.trim()) {
      onError?.("请填写显示正则名称");
      return;
    }
    const patternErr = validateRegexPattern(draft.findRegex);
    if (patternErr) {
      setRegexError(patternErr);
      onError?.(patternErr);
      return;
    }
    const parsedMin = parseOptionalNonNegInt(minDepthText, "最小深度");
    if (!parsedMin.ok) {
      setDepthError(parsedMin.error);
      onError?.(parsedMin.error);
      return;
    }
    const parsedMax = parseOptionalNonNegInt(maxDepthText, "最大深度");
    if (!parsedMax.ok) {
      setDepthError(parsedMax.error);
      onError?.(parsedMax.error);
      return;
    }
    if (parsedMin.value !== null && parsedMax.value !== null && parsedMin.value > parsedMax.value) {
      const msg = "最小深度不能大于最大深度";
      setDepthError(msg);
      onError?.(msg);
      return;
    }
    setRegexError(null);
    setDepthError(null);
    onError?.(null);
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
        minDepth: parsedMin.value,
        maxDepth: parsedMax.value,
      });
    } finally {
      setSaving(false);
    }
  }

  return (
    <CardGroup bodyClassName="flex flex-col gap-3.5">
      <DetailPanelHeader
        leading={<AppIcons.Layers className="h-5 w-5 text-[var(--mio-accent)]" />}
        title={isNew ? "新建显示正则" : draft.name.trim() || "编辑显示正则"}
        subtitle={<span className="font-mono">{draft.findRegex || "待填写匹配模式"}</span>}
        actions={
          <div className="flex items-center gap-2.5">
            <span className="text-[12px] text-[var(--mio-text-muted)]">启用</span>
            <TactileSwitch
              checked={!draft.disabled}
              onChange={(v) => setDraft({ ...draft, disabled: !v })}
              label="启用此正则脚本"
            />
            {!isNew && onRequestDelete && (
              <Button onClick={onRequestDelete} variant="danger">
                删除
              </Button>
            )}
          </div>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        <FieldLabel label="名称">
          <TextInput
            value={draft.name}
            onChange={(e) => setDraft({ ...draft, name: e.target.value })}
          />
        </FieldLabel>
        <FieldLabel label="所属分组">
          <Select
            value={draft.groupId ?? ""}
            onChange={(e) => setDraft({ ...draft, groupId: e.target.value || null })}
          >
            <option value="">未分组</option>
            {groups.map((g) => (
              <option key={g.id} value={g.id}>
                {g.name}
              </option>
            ))}
          </Select>
        </FieldLabel>
      </div>

      <FieldLabel label="查找正则" error={regexError}>
        <TextInput
          value={draft.findRegex}
          invalid={Boolean(regexError)}
          onChange={(e) => {
            setDraft({ ...draft, findRegex: e.target.value });
            if (regexError) setRegexError(null);
          }}
          placeholder="/pattern/g"
          mono
        />
      </FieldLabel>

      <FieldLabel label="替换为">
        <TextArea
          rows={2}
          value={draft.replaceString}
          onChange={(e) => setDraft({ ...draft, replaceString: e.target.value })}
          mono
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
        <TextArea
          rows={2}
          value={trimText}
          onChange={(e) => setTrimText(e.target.value)}
          placeholder="可选"
          mono className="text-[12px]"
        />
      </FieldLabel>

      <div className="grid grid-cols-2 gap-3">
        <FieldLabel label="最小深度（可选）" error={depthError}>
          <TextInput
            type="number"
            min={0}
            step={1}
            invalid={Boolean(depthError)}
            value={minDepthText}
            onChange={(e) => {
              setMinDepthText(e.target.value);
              if (depthError) setDepthError(null);
            }}
            placeholder="不限"
          />
        </FieldLabel>
        <FieldLabel label="最大深度（可选）">
          <TextInput
            type="number"
            min={0}
            step={1}
            invalid={Boolean(depthError)}
            value={maxDepthText}
            onChange={(e) => {
              setMaxDepthText(e.target.value);
              if (depthError) setDepthError(null);
            }}
            placeholder="不限"
          />
        </FieldLabel>
      </div>

      <div className="flex justify-end gap-2 border-t border-[var(--mio-border)]/60 pt-3">
        {isNew && onCancel && (
          <Button disabled={saving} onClick={onCancel} variant="secondary">
            取消
          </Button>
        )}
        <Button
          disabled={saving || !draft.name.trim() || !draft.findRegex.trim()}
          onClick={() => void handleSubmit()}
          variant="primary"
        >
          {saving ? "保存中…" : isNew ? "添加脚本" : "保存修改"}
        </Button>
      </div>
    </CardGroup>
  );
}
