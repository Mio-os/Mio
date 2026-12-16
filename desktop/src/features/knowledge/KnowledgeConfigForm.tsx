import type { FocusEvent } from "react";
import type { KnowledgeBase } from "@/api/configTypes";
import type { ModelInfo } from "@/api/types";
import { Button, FieldLabel, Select, TextInput } from "@/designsystem";
import type { KnowledgeConfigFieldErrors } from "@/shared";

export interface KnowledgeFormDraft {
  id: string;
  name: string;
  embeddingModelId: string;
  rerankModelId: string;
  topK: string;
  threshold: string;
  dimensions: string;
  createdAt: number;
}

export function toKnowledgeFormDraft(kb: KnowledgeBase): KnowledgeFormDraft {
  return {
    id: kb.id,
    name: kb.name,
    embeddingModelId: kb.embeddingModelId,
    rerankModelId: kb.rerankModelId,
    topK: String(kb.topK),
    threshold: String(kb.threshold),
    dimensions: kb.dimensions == null ? "" : String(kb.dimensions),
    createdAt: kb.createdAt,
  };
}

interface KnowledgeConfigFormProps {
  draft: KnowledgeFormDraft;
  creating: boolean;
  saving: boolean;
  embeddingModels: ModelInfo[];
  rerankModels: ModelInfo[];
  fieldErrors: KnowledgeConfigFieldErrors;
  onChange: (next: KnowledgeFormDraft, clearField?: keyof KnowledgeConfigFieldErrors) => void;
  onBlurField: (field: keyof KnowledgeConfigFieldErrors) => void;
  onCancel?: () => void;
  onDelete?: () => void;
  onSave: () => void;
}

/**
 * 知识库新建 / 配置编辑表单：
 * 数值字段一律采用字符串草稿态（支持 Backspace 彻底清空重输，不回弹默认值），
 * 失焦与提交统一走 `parseAndValidateKnowledgeConfig` 严格校验并展示字段级错误。
 */
export function KnowledgeConfigForm({
  draft,
  creating,
  saving,
  embeddingModels,
  rerankModels,
  fieldErrors,
  onChange,
  onBlurField,
  onCancel,
  onDelete,
  onSave,
}: KnowledgeConfigFormProps) {
  function handleInputBlur(
    field: keyof KnowledgeConfigFieldErrors,
    e: FocusEvent<HTMLInputElement>,
  ) {
    if (
      e.relatedTarget instanceof HTMLElement &&
      e.relatedTarget.dataset.skipBlurValidate === "true"
    ) {
      return;
    }
    onBlurField(field);
  }

  return (
    <div className="flex flex-col gap-3.5">
      <FieldLabel label="知识库名称" error={fieldErrors.name}>
        <TextInput
          autoFocus={creating}
          value={draft.name}
          invalid={Boolean(fieldErrors.name)}
          onChange={(e) => onChange({ ...draft, name: e.target.value }, "name")}
          onBlur={(e) => handleInputBlur("name", e)}
          placeholder="如：产品文档"
        />
      </FieldLabel>
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        <FieldLabel label="Embedding 嵌入模型">
          <Select
            value={draft.embeddingModelId}
            onChange={(e) => onChange({ ...draft, embeddingModelId: e.target.value })}
          >
            <option value="">未绑定</option>
            {embeddingModels.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name || m.wireId}
              </option>
            ))}
          </Select>
        </FieldLabel>
        <FieldLabel label="Rerank 重排模型">
          <Select
            value={draft.rerankModelId}
            onChange={(e) => onChange({ ...draft, rerankModelId: e.target.value })}
          >
            <option value="">不使用重排</option>
            {rerankModels.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name || m.wireId}
              </option>
            ))}
          </Select>
        </FieldLabel>
      </div>
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
        <FieldLabel label="召回 TopK" error={fieldErrors.topK}>
          <TextInput
            type="text"
            inputMode="numeric"
            value={draft.topK}
            invalid={Boolean(fieldErrors.topK)}
            onChange={(e) => onChange({ ...draft, topK: e.target.value }, "topK")}
            onBlur={(e) => handleInputBlur("topK", e)}
            placeholder="1–50"
            mono
          />
        </FieldLabel>
        <FieldLabel label="相似度阈值 (0-1)" error={fieldErrors.threshold}>
          <TextInput
            type="text"
            inputMode="decimal"
            value={draft.threshold}
            invalid={Boolean(fieldErrors.threshold)}
            onChange={(e) => onChange({ ...draft, threshold: e.target.value }, "threshold")}
            onBlur={(e) => handleInputBlur("threshold", e)}
            placeholder="0.5"
            mono
          />
        </FieldLabel>
        <FieldLabel label="向量维度（可选）" error={fieldErrors.dimensions}>
          <TextInput
            type="text"
            inputMode="numeric"
            value={draft.dimensions}
            invalid={Boolean(fieldErrors.dimensions)}
            onChange={(e) => onChange({ ...draft, dimensions: e.target.value }, "dimensions")}
            onBlur={(e) => handleInputBlur("dimensions", e)}
            placeholder="模型默认"
            mono
          />
        </FieldLabel>
      </div>
      <div className="flex flex-wrap items-center justify-between gap-2 border-t border-[var(--mio-border)]/60 pt-3">
        <div>
          {!creating && onDelete && (
            <Button
              data-skip-blur-validate="true"
              onMouseDown={(e) => e.preventDefault()}
              onClick={onDelete}
              variant="danger"
            >
              删除知识库
            </Button>
          )}
        </div>
        <div className="flex items-center gap-2">
          {creating && onCancel && (
            <Button
              data-skip-blur-validate="true"
              onMouseDown={(e) => e.preventDefault()}
              onClick={onCancel}
              variant="secondary"
            >
              取消
            </Button>
          )}
          <Button
            data-skip-blur-validate="true"
            disabled={saving}
            onMouseDown={(e) => e.preventDefault()}
            onClick={onSave}
            variant="primary"
          >
            {saving ? "保存中…" : creating ? "创建知识库" : "保存配置"}
          </Button>
        </div>
      </div>
    </div>
  );
}
