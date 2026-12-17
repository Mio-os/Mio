import { describe, expect, it } from "vitest";
import {
  IMAGE_PROTOCOL_LIST,
  IMAGE_PROTOCOL_SPECS,
  MEDIA_PROTOCOL_SPECS,
  VIDEO_PROTOCOL_LIST,
  VIDEO_PROTOCOL_SPECS,
  allowedImageRatiosForProtocol,
  getImageProtocolSpec,
  getVideoProtocolSpec,
  isWorkflowMediaProtocol,
} from "@/shared";
import {
  IMAGE_ASPECT_RATIOS_BY_PROTOCOL,
  allowedRatiosForProtocol,
} from "@/features/creation/comfyFormUtils";

describe("MEDIA_PROTOCOL_SPECS single source of truth", () => {
  it("exposes consistent image & video protocol specs and ratio tables", () => {
    expect(IMAGE_PROTOCOL_LIST).toHaveLength(5);
    expect(VIDEO_PROTOCOL_LIST).toHaveLength(3);
    expect(MEDIA_PROTOCOL_SPECS.image).toBe(IMAGE_PROTOCOL_SPECS);
    expect(MEDIA_PROTOCOL_SPECS.video).toBe(VIDEO_PROTOCOL_SPECS);

    for (const spec of IMAGE_PROTOCOL_LIST) {
      expect(IMAGE_ASPECT_RATIOS_BY_PROTOCOL[spec.value]).toEqual(spec.ratios);
      expect(allowedRatiosForProtocol(spec.value)).toEqual(spec.ratios);
      expect(allowedImageRatiosForProtocol(spec.value)).toEqual(spec.ratios);
      expect(spec.defaultBaseUrl.startsWith("http")).toBe(true);
    }

    expect(getImageProtocolSpec("GEMINI").ratios).toContain("21:9");
    expect(getVideoProtocolSpec("HAPPYHORSE").resolutions).toContain("1080P");
    expect(getVideoProtocolSpec("SEEDANCE").durations).toEqual([5, 10]);
  });

  it("identifies workflow-driven media protocols positively and rejects non-workflow or invalid values", () => {
    // 正例：大小写与空白容忍
    expect(isWorkflowMediaProtocol("COMFYUI")).toBe(true);
    expect(isWorkflowMediaProtocol(" comfyui ")).toBe(true);

    // 反例：非工作流协议与脏入参必返回 false
    expect(isWorkflowMediaProtocol("GEMINI")).toBe(false);
    expect(isWorkflowMediaProtocol("OPENAI_IMAGES")).toBe(false);
    expect(isWorkflowMediaProtocol("SEEDANCE")).toBe(false);
    expect(isWorkflowMediaProtocol("HAPPYHORSE")).toBe(false);
    expect(isWorkflowMediaProtocol("UNKNOWN_PROTO")).toBe(false);
    expect(isWorkflowMediaProtocol("")).toBe(false);
    expect(isWorkflowMediaProtocol(null)).toBe(false);
    expect(isWorkflowMediaProtocol(undefined)).toBe(false);

    // 未知生图协议优雅回退默认比例，不抛错
    expect(allowedImageRatiosForProtocol("UNKNOWN")).toEqual(
      IMAGE_PROTOCOL_SPECS.OPENAI_IMAGES.ratios,
    );
    expect(getImageProtocolSpec("UNKNOWN").value).toBe("GEMINI");
    expect(getVideoProtocolSpec("UNKNOWN").value).toBe("SEEDANCE");
  });
});
