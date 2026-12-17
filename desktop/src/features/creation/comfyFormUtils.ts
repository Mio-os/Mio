import type { AdvancedImageProtocol } from "@/api/configTypes";
import type { ComfyWorkflow, ComfyWorkflowField } from "@/api/creationTypes";
import type { JsonValue } from "@/api/generated/mioModel.generated";
import { IMAGE_PROTOCOL_SPECS, allowedImageRatiosForProtocol } from "@/shared";

/** 从单一真相 `MEDIA_PROTOCOL_SPECS` 派生的生图协议宽高比映射，避免与提供商标单重复维护。 */
export const IMAGE_ASPECT_RATIOS_BY_PROTOCOL: Record<AdvancedImageProtocol, readonly string[]> = {
  GEMINI: IMAGE_PROTOCOL_SPECS.GEMINI.ratios,
  OPENAI_IMAGES: IMAGE_PROTOCOL_SPECS.OPENAI_IMAGES.ratios,
  ARK_SEEDREAM: IMAGE_PROTOCOL_SPECS.ARK_SEEDREAM.ratios,
  DASHSCOPE_QWEN_IMAGE: IMAGE_PROTOCOL_SPECS.DASHSCOPE_QWEN_IMAGE.ratios,
  COMFYUI: IMAGE_PROTOCOL_SPECS.COMFYUI.ratios,
};

export function allowedRatiosForProtocol(
  protocol?: AdvancedImageProtocol | string,
): readonly string[] {
  return allowedImageRatiosForProtocol(protocol);
}

/** 判别该 ComfyUI 工作流是否包含主 `prompt(string)` 参数；若无则自动隐藏主提示词框并允许无 prompt 提交。 */
export function hasComfyPromptParam(workflow: ComfyWorkflow | null | undefined): boolean {
  if (!workflow) return true;
  const params = workflow.parameters;
  if (!Array.isArray(params) || params.length === 0) return true;
  return params.some(
    (p) => p.key === "prompt" && (p.type || "string").toLowerCase() === "string",
  );
}

/** 过滤掉主 `prompt(string)` 参数，避免与上方主提示词框重复出现双 prompt 框。 */
export function visibleComfyParams(workflow: ComfyWorkflow | null | undefined): ComfyWorkflowField[] {
  const params = workflow?.parameters ?? [];
  return params.filter(
    (p) => !(p.key === "prompt" && (p.type || "string").toLowerCase() === "string"),
  );
}

/**
 * 1:1 对齐安卓 `ComfyWorkflow.formArguments()` 强类型序列化：
 * - `integer`/`int`、`number`/`float`、`boolean`/`bool` 转为原生 JSON 数值/布尔，防止 JVM `compile()` 报类型错；
 * - 仅在工作流声明了 `prompt(string)` 时才注入 `prompt`，防止无 prompt 工作流报「模板参数不存在」。
 */
export function serializeComfyArguments(
  workflow: ComfyWorkflow | null | undefined,
  rawFields: Record<string, string>,
  rawPrompt: string,
): Record<string, JsonValue> {
  const out: Record<string, JsonValue> = {};
  const prompt = rawPrompt.trim();
  const params = workflow?.parameters ?? [];

  if (prompt && hasComfyPromptParam(workflow)) {
    out.prompt = prompt;
  }

  for (const field of visibleComfyParams(workflow)) {
    const raw = rawFields[field.key];
    const effective =
      raw !== undefined && raw !== ""
        ? raw
        : field.default !== undefined && field.default !== null
          ? String(field.default)
          : "";
    if (effective === "" && !field.required) continue;

    const kind = (field.type || "string").toLowerCase();
    if (kind === "integer" || kind === "int") {
      const n = Number(effective);
      if (Number.isFinite(n)) out[field.key] = Math.round(n);
    } else if (kind === "number" || kind === "float") {
      const n = Number(effective);
      if (Number.isFinite(n)) out[field.key] = n;
    } else if (kind === "boolean" || kind === "bool") {
      out[field.key] = effective.toLowerCase() === "true";
    } else {
      out[field.key] = effective;
    }
  }

  // 若无声明 parameters，仍透传调用方手工填写的扩展键
  if (params.length === 0) {
    for (const [k, v] of Object.entries(rawFields)) {
      if (v !== "") out[k] = v;
    }
  }

  return out;
}

export function extFromMime(mime?: string | null, fallback = "png"): string {
  const m = (mime ?? "").toLowerCase();
  if (m.includes("jpeg") || m.includes("jpg")) return "jpg";
  if (m.includes("webp")) return "webp";
  if (m.includes("gif")) return "gif";
  if (m.includes("png")) return "png";
  if (m.includes("mp4")) return "mp4";
  if (m.includes("webm")) return "webm";
  return fallback;
}
