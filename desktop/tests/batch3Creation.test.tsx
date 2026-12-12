import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { AdvancedImageProfile, VideoProfile } from "@/api/configTypes";
import type { ComfyWorkflow, VideoTask } from "@/api/creationTypes";
import type { MioBackendClient } from "@/api/mioClient";
import {
  allowedRatiosForProtocol,
  hasComfyPromptParam,
  serializeComfyArguments,
  visibleComfyParams,
} from "@/features/creation/comfyFormUtils";
import { CreationPage } from "@/features/creation/CreationPage";
import { ImageComposerCard } from "@/features/creation/ImageComposerCard";
import { VideoComposerCard } from "@/features/creation/VideoComposerCard";
import { useCreationStore } from "@/features/creation/creationStore";
import { useNodeStore } from "@/store/nodeStore";

const SAMPLE_WORKFLOW: ComfyWorkflow = {
  output: "9",
  parameters: [
    { key: "prompt", type: "string", description: "主提示词" },
    { key: "steps", type: "integer", default: 28, description: "采样步数" },
    { key: "cfg", type: "number", default: 7.5, description: "CFG" },
    { key: "upscale", type: "boolean", default: false, description: "开启高清放大" },
    { key: "ref_image", type: "image", description: "参考垫图" },
  ],
};

const PROMPTLESS_WORKFLOW: ComfyWorkflow = {
  output: "9",
  parameters: [{ key: "seed", type: "integer", default: 42 }],
};

describe("Batch 3 创作库 ComfyUI 强类型序列化与协议比例约束", () => {
  it("serializeComfyArguments 强转整数/浮点/布尔，过滤重复 prompt，无 prompt 工作流不乱注 prompt", () => {
    expect(visibleComfyParams(SAMPLE_WORKFLOW).map((p) => p.key)).toEqual([
      "steps",
      "cfg",
      "upscale",
      "ref_image",
    ]);

    const typed = serializeComfyArguments(
      SAMPLE_WORKFLOW,
      { steps: "32", cfg: "6.5", upscale: "true", ref_image: "mio-image://ref1" },
      "一只蓝蝶",
    );
    expect(typed).toEqual({
      prompt: "一只蓝蝶",
      steps: 32,
      cfg: 6.5,
      upscale: true,
      ref_image: "mio-image://ref1",
    });
    expect(typeof typed.steps).toBe("number");
    expect(typeof typed.upscale).toBe("boolean");

    expect(hasComfyPromptParam(PROMPTLESS_WORKFLOW)).toBe(false);
    const noPromptArgs = serializeComfyArguments(PROMPTLESS_WORKFLOW, { seed: "100" }, "不应注入");
    expect(noPromptArgs).toEqual({ seed: 100 });
    expect("prompt" in noPromptArgs).toBe(false);
  });

  it("按协议严格约束高级生图宽高比（OpenAI Images 仅 3 项，Gemini 10 项）", () => {
    expect(allowedRatiosForProtocol("OPENAI_IMAGES")).toEqual(["1:1", "3:2", "2:3"]);
    expect(allowedRatiosForProtocol("GEMINI")).toContain("21:9");
  });
});

describe("Batch 3 创作库组件交互与草稿保活", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    useCreationStore.getState().resetForNodeSwitch();
  });

  it("图片 ComfyUI 渲染动态参数并在提交时发出原生强类型 JSON", async () => {
    const profile: AdvancedImageProfile = {
      id: "comfy-img-1",
      name: "本地 ComfyUI",
      baseUrl: "http://127.0.0.1:8188",
      wireId: "",
      aspectRatio: "1:1",
      protocol: "COMFYUI",
      path: "",
      workflow: SAMPLE_WORKFLOW,
    };
    const onGenerate = vi.fn().mockResolvedValue(undefined);
    const mockClient = { uploadMediaImage: vi.fn() } as unknown as MioBackendClient;

    render(
      <ImageComposerCard
        client={mockClient}
        imageModels={[]}
        imageProfiles={[profile]}
        comfyJobs={[]}
        busy={false}
        onGenerate={onGenerate}
        onResumeComfy={vi.fn()}
      />,
    );

    // 不应出现两个 prompt 框，且应渲染出 boolean 开关与整数参数框
    expect(screen.getAllByPlaceholderText(/描述你想生成的画面/)).toHaveLength(1);
    expect(screen.getByRole("switch", { name: "开启高清放大" })).toBeInTheDocument();

    fireEvent.change(screen.getByPlaceholderText(/描述你想生成的画面/), {
      target: { value: "水墨蝴蝶" },
    });
    fireEvent.click(screen.getByRole("switch", { name: "开启高清放大" }));
    fireEvent.click(screen.getByRole("button", { name: "生成图片" }));

    await waitFor(() =>
      expect(onGenerate).toHaveBeenCalledWith(
        { mode: "ADVANCED", id: "comfy-img-1" },
        "水墨蝴蝶",
        "1:1",
        expect.objectContaining({ prompt: "水墨蝴蝶", steps: 28, cfg: 7.5, upscale: true }),
      ),
    );
  });

  it("视频队列仅 PAUSED 显示恢复按钮，删除任务必先弹 ConfirmDialog", async () => {
    const profile: VideoProfile = {
      id: "v-1",
      name: "Seedance",
      baseUrl: "https://ark.example",
      wireId: "seedance-1",
      aspectRatio: "16:9",
      protocol: "SEEDANCE",
      duration: 5,
      resolution: "720p",
      path: "",
    };
    const tasks: VideoTask[] = [
      { id: "t-fail", owner: "library", prompt: "失败任务", profileName: "Seedance", phase: "FAILED", detail: "err", updated: 1, durationMs: 0, width: 0, height: 0 },
      { id: "t-pause", owner: "library", prompt: "暂停任务", profileName: "Seedance", phase: "PAUSED", detail: "", updated: 2, durationMs: 0, width: 0, height: 0 },
    ];
    const onDelete = vi.fn().mockResolvedValue(undefined);
    const mockClient = {} as unknown as MioBackendClient;

    render(
      <VideoComposerCard
        client={mockClient}
        videoProfiles={[profile]}
        videoTasks={tasks}
        busy={false}
        loadWorkflow={vi.fn().mockResolvedValue(null)}
        onSubmit={vi.fn()}
        onStop={vi.fn()}
        onResume={vi.fn()}
        onDelete={onDelete}
      />,
    );

    // 只有 PAUSED 任务显示「恢复任务」，FAILED 不显示
    expect(screen.getAllByRole("button", { name: "恢复任务" })).toHaveLength(1);

    // 点删除按钮应弹二次确认而非立即删除
    fireEvent.click(screen.getAllByRole("button", { name: "删除任务" })[0]);
    expect(onDelete).not.toHaveBeenCalled();
    expect(screen.getByText("删除视频任务？")).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "删除" }));
    await waitFor(() => expect(onDelete).toHaveBeenCalledWith("t-fail"));
  });

  it("切模式（图片 <-> 视频）绝不丢失已输入的提示词草稿", async () => {
    const mockClient = {
      listModels: vi.fn().mockResolvedValue([]),
      listProviders: vi.fn().mockResolvedValue([]),
      listImageProfiles: vi.fn().mockResolvedValue([]),
      listVideoProfiles: vi.fn().mockResolvedValue([]),
      listMediaImages: vi.fn().mockResolvedValue([]),
      listComfyImageJobs: vi.fn().mockResolvedValue([]),
      listVideoTasks: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: mockClient, activeNodeId: "n1" });

    render(<CreationPage visible={true} />);
    const imgBox = screen.getByPlaceholderText(/描述你想生成的画面/);
    fireEvent.change(imgBox, { target: { value: "切模式也不能丢的草稿" } });

    fireEvent.click(screen.getByRole("tab", { name: "视频创作" }));
    fireEvent.click(screen.getByRole("tab", { name: "图片创作" }));

    expect(screen.getByDisplayValue("切模式也不能丢的草稿")).toBeInTheDocument();
  });
});
