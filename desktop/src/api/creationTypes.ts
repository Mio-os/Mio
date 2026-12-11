import type { AdvancedImageProfile } from "./configTypes";
import type { Provider } from "./types";

export type ImageCreationMode = "SIMPLE" | "ADVANCED";

export interface ImageCreationSource {
  mode: ImageCreationMode;
  bindingId: string;
  origin: "LIBRARY" | "CHAT";
  prompt: string;
}

export interface ComfyWorkflowField {
  key?: string;
  name?: string;
  label?: string;
  kind?: string;
  defaultValue?: string;
  options?: string[];
  required?: boolean;
}

export interface ComfyWorkflow {
  id?: string;
  name?: string;
  promptKey?: string;
  fields?: ComfyWorkflowField[];
  parameters?: ComfyWorkflowField[];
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
