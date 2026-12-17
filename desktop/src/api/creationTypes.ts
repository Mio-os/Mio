import type { AdvancedImageProfile } from "./configTypes";
import type * as Generated from "./generated/mioModel.generated";

export type {
  ImageCreationMode,
  ImageCreationSource,
  MediaSettingsDto,
} from "./generated/mioModel.generated";

export type PublishCreationRequest = Generated.MediaPublishCreationDtoInput;
export type ConnectR2Request = Generated.ConnectR2Dto;
export type ComfyImageJob = Generated.ComfyImageJobDto;
export type SimpleImageGenRequest = Generated.SimpleImageGenRequestDto;
export type VideoTask = Generated.VideoTaskDto;
export type VideoSubmitRequest = Generated.VideoSubmitDtoInput;
export type MediaUploadResult = Generated.MediaUploadResponseDto;

/** 细化 Rust `serde_json::Value` 列的 `profile` 字段（其余字段 100% 继承单源生成）。 */
export type AdvancedImageGenRequest = Omit<Generated.AdvancedImageGenRequestDtoInput, "profile"> & {
  profile: AdvancedImageProfile;
};

/** 细化 Rust `serde_json::Value` 列的 `source` 字段（其余字段 100% 继承单源生成）。 */
export type ComfyImageJobSubmitRequest = Omit<Generated.ComfyImageJobSubmitDtoInput, "source"> & {
  source: Generated.ImageCreationSource;
};

// ── ComfyUI 前端动态表单与工作流图解析结构（源自 `mio-llm/comfy_graph` JSON） ──

export interface ComfyTargetField {
  node: string;
  field: string;
}

/** 严格对齐双核 `ComfyParameter`（`key / type / targets / required / default / description / choices`）。 */
export interface ComfyWorkflowField {
  key: string;
  type: string;
  targets?: ComfyTargetField[];
  required?: boolean;
  default?: string | number | boolean | null;
  description?: string;
  choices?: string[];
  label?: string;
}

export interface ComfyWorkflow {
  output?: string;
  resultIndex?: number;
  parameters?: ComfyWorkflowField[];
  issues?: Record<string, string>;
  randomSeeds?: string[];
  [key: string]: unknown;
}

export type VideoPhase =
  | "PENDING"
  | "SUBMITTING"
  | "QUEUED"
  | "RUNNING"
  | "DOWNLOADING"
  | "DONE"
  | "FAILED"
  | "CANCELLED"
  | "EXPIRED"
  | "PAUSED"
  | "DELETING"
  | "DELETED"
  | "UNKNOWN";
