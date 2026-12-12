import type { AdvancedImageProfile } from "./configTypes";
import type { Provider } from "./types";

export type ImageCreationMode = "SIMPLE" | "ADVANCED";

export interface ImageCreationSource {
  mode: ImageCreationMode;
  bindingId: string;
  origin: "LIBRARY" | "TOOLCALL";
  prompt: string;
  sessionId?: string | null;
  operationId?: string | null;
}

export interface PublishCreationRequest {
  base64: string;
  mime?: string;
  source: ImageCreationSource;
}

export interface MediaSettingsDto {
  cloudOutput: boolean;
  r2Endpoint: string;
  r2Bucket: string;
  connected: boolean;
}

export interface ConnectR2Request {
  endpoint: string;
  bucket: string;
  accessKey: string;
  secret: string;
}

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

export interface ComfyImageJob {
  id: string;
  owner: string;
  state: string;
  detail: string;
  image?: string | null;
}

export interface SimpleImageGenRequest {
  provider: Provider;
  modelName: string;
  prompt: string;
}

export interface AdvancedImageGenRequest {
  profile: AdvancedImageProfile;
  apiKey: string;
  prompt: string;
  aspectRatio: string;
}

export interface ComfyImageJobSubmitRequest {
  source: ImageCreationSource;
  args: Record<string, unknown>;
  owner: string;
  operation: string;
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

export interface VideoTask {
  id: string;
  owner: string;
  prompt: string;
  profileName: string;
  phase: VideoPhase | string;
  detail: string;
  updated: number;
  durationMs: number;
  width: number;
  height: number;
}

export interface VideoSubmitRequest {
  profileId: string;
  prompt: string;
  owner: string;
  operation: string;
  arguments?: Record<string, unknown> | null;
}

export interface MediaUploadResult {
  reference: string;
  signedPath: string;
}
