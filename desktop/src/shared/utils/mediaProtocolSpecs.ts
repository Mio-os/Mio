import type { AdvancedImageProtocol, VideoProtocol } from "@/api/configTypes";

/** 高级生图协议声明式规格描述符（单一真相源，对齐安卓 `AdvancedImageFormat.kt`）。 */
export interface ImageProtocolSpec {
  readonly value: AdvancedImageProtocol;
  readonly label: string;
  readonly ratios: readonly string[];
  readonly defaultBaseUrl: string;
  readonly isWorkflowDriven: boolean;
}

/** 视频生成协议声明式规格描述符（单一真相源，对齐安卓 `VideoProfile.kt`）。 */
export interface VideoProtocolSpec {
  readonly value: VideoProtocol;
  readonly label: string;
  readonly ratios: readonly string[];
  readonly durations: readonly number[];
  readonly resolutions: readonly string[];
  readonly defaultBaseUrl: string;
  readonly isWorkflowDriven: boolean;
}

export const IMAGE_PROTOCOL_SPECS: Record<AdvancedImageProtocol, ImageProtocolSpec> = {
  GEMINI: {
    value: "GEMINI",
    label: "Gemini 生图",
    ratios: ["1:1", "3:4", "4:3", "9:16", "16:9", "21:9", "4:5", "5:4", "2:3", "3:2"],
    defaultBaseUrl: "https://generativelanguage.googleapis.com",
    isWorkflowDriven: false,
  },
  OPENAI_IMAGES: {
    value: "OPENAI_IMAGES",
    label: "OpenAI Images",
    ratios: ["1:1", "3:2", "2:3"],
    defaultBaseUrl: "https://api.openai.com/v1",
    isWorkflowDriven: false,
  },
  ARK_SEEDREAM: {
    value: "ARK_SEEDREAM",
    label: "火山方舟 Seedream",
    ratios: ["1:1", "4:3", "3:4", "16:9", "9:16", "21:9", "3:2", "2:3"],
    defaultBaseUrl: "https://ark.cn-beijing.volces.com/api/v3",
    isWorkflowDriven: false,
  },
  DASHSCOPE_QWEN_IMAGE: {
    value: "DASHSCOPE_QWEN_IMAGE",
    label: "通义万相",
    ratios: ["1:1", "4:3", "3:4", "16:9", "9:16"],
    defaultBaseUrl: "https://dashscope.aliyuncs.com/api/v1",
    isWorkflowDriven: false,
  },
  COMFYUI: {
    value: "COMFYUI",
    label: "ComfyUI",
    ratios: ["1:1"],
    defaultBaseUrl: "http://127.0.0.1:8188",
    isWorkflowDriven: true,
  },
};

export const IMAGE_PROTOCOL_LIST: readonly ImageProtocolSpec[] = [
  IMAGE_PROTOCOL_SPECS.GEMINI,
  IMAGE_PROTOCOL_SPECS.OPENAI_IMAGES,
  IMAGE_PROTOCOL_SPECS.ARK_SEEDREAM,
  IMAGE_PROTOCOL_SPECS.DASHSCOPE_QWEN_IMAGE,
  IMAGE_PROTOCOL_SPECS.COMFYUI,
];

export const VIDEO_PROTOCOL_SPECS: Record<VideoProtocol, VideoProtocolSpec> = {
  SEEDANCE: {
    value: "SEEDANCE",
    label: "火山 Seedance",
    ratios: ["16:9", "9:16", "1:1"],
    durations: [5, 10],
    resolutions: ["480p", "720p"],
    defaultBaseUrl: "https://ark.cn-beijing.volces.com/api/v3",
    isWorkflowDriven: false,
  },
  HAPPYHORSE: {
    value: "HAPPYHORSE",
    label: "阿里云通义视频",
    ratios: ["16:9", "9:16", "1:1", "4:3", "3:4"],
    durations: [5, 8, 10, 15],
    resolutions: ["480P", "720P", "1080P"],
    defaultBaseUrl: "https://dashscope.aliyuncs.com/api/v1",
    isWorkflowDriven: false,
  },
  COMFYUI: {
    value: "COMFYUI",
    label: "ComfyUI",
    ratios: ["16:9"],
    durations: [],
    resolutions: [],
    defaultBaseUrl: "http://127.0.0.1:8188",
    isWorkflowDriven: true,
  },
};

export const VIDEO_PROTOCOL_LIST: readonly VideoProtocolSpec[] = [
  VIDEO_PROTOCOL_SPECS.SEEDANCE,
  VIDEO_PROTOCOL_SPECS.HAPPYHORSE,
  VIDEO_PROTOCOL_SPECS.COMFYUI,
];

/** 图像与视频渠道声明式协议描述符总表。 */
export const MEDIA_PROTOCOL_SPECS = {
  image: IMAGE_PROTOCOL_SPECS,
  video: VIDEO_PROTOCOL_SPECS,
} as const;

function normalizeProtocolKey(protocol?: string | null): string {
  return (protocol ?? "").trim().toUpperCase();
}

export function getImageProtocolSpec(
  protocol?: AdvancedImageProtocol | string | null,
): ImageProtocolSpec {
  const key = normalizeProtocolKey(protocol) as AdvancedImageProtocol;
  return IMAGE_PROTOCOL_SPECS[key] ?? IMAGE_PROTOCOL_SPECS.GEMINI;
}

export function getVideoProtocolSpec(
  protocol?: VideoProtocol | string | null,
): VideoProtocolSpec {
  const key = normalizeProtocolKey(protocol) as VideoProtocol;
  return VIDEO_PROTOCOL_SPECS[key] ?? VIDEO_PROTOCOL_SPECS.SEEDANCE;
}

export function allowedImageRatiosForProtocol(
  protocol?: AdvancedImageProtocol | string | null,
): readonly string[] {
  const key = normalizeProtocolKey(protocol) as AdvancedImageProtocol;
  return IMAGE_PROTOCOL_SPECS[key]?.ratios ?? IMAGE_PROTOCOL_SPECS.OPENAI_IMAGES.ratios;
}

/** 判别图像/视频协议是否为工作流驱动型（如 ComfyUI），取代各处散落的 `protocol === "COMFYUI"` 硬编码。 */
export function isWorkflowMediaProtocol(
  protocol?: AdvancedImageProtocol | VideoProtocol | string | null,
): boolean {
  const key = normalizeProtocolKey(protocol);
  if (!key) return false;
  const img = IMAGE_PROTOCOL_SPECS[key as AdvancedImageProtocol];
  if (img) return img.isWorkflowDriven;
  const vid = VIDEO_PROTOCOL_SPECS[key as VideoProtocol];
  if (vid) return vid.isWorkflowDriven;
  return false;
}
