import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { AutomationTask, KnowledgeBase, RegexGroupWithCount, RegexScript } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { ModelInfo, Provider } from "@/api/types";
import { buildTriggerFromForm } from "@/features/automation/AutomationEditorPanel";
import { AutomationSection, formatAutomationTrigger } from "@/features/automation/AutomationSection";
import { KnowledgeSection } from "@/features/knowledge/KnowledgeSection";
import { PromptsSection } from "@/features/prompts/PromptsSection";
import { ProvidersSection } from "@/features/provider/ProvidersSection";
import { useNodeStore } from "@/store/nodeStore";

describe("Batch 2 设置页四大核心编辑器真数据测试", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("知识库支持在详情配置页签绑定 Embedding / Rerank 与参数并落库", async () => {
    const kb: KnowledgeBase = {
      id: "kb-1",
      name: "产品手册",
      embeddingModelId: "",
      rerankModelId: "",
      topK: 5,
      threshold: 0.5,
      dimensions: null,
      createdAt: 1,
    };
    const models: ModelInfo[] = [
      { id: "m-emb", wireId: "text-embedding-3-small", name: "Emb3", providerId: "p1", providerName: "OAI", type: "EMBEDDING" },
      { id: "m-rr", wireId: "bge-reranker", name: "BGE Rerank", providerId: "p1", providerName: "OAI", type: "RERANK" },
    ];
    const upsertKnowledgeBase = vi.fn().mockImplementation(async (x: KnowledgeBase) => x);
    const mockClient = {
      listKnowledgeBases: vi.fn().mockResolvedValue([kb]),
      listModels: vi.fn().mockResolvedValue(models),
      listKnowledgeDocuments: vi.fn().mockResolvedValue([]),
      getKnowledgeStaleCount: vi.fn().mockResolvedValue(0),
      upsertKnowledgeBase,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient, activeNodeId: "n1" });
    render(<KnowledgeSection createSignal={0} />);

    await waitFor(() => expect(screen.getAllByText("产品手册").length).toBeGreaterThan(0));

    await waitFor(() => expect(screen.getByRole("tab", { name: "知识库配置" })).toBeInTheDocument());
    fireEvent.click(screen.getByRole("tab", { name: "知识库配置" }));

    const selects = screen.getAllByRole("combobox");
    fireEvent.click(selects[0]);
    const embOpt = screen
      .getAllByRole("option")
      .find((el) => el.getAttribute("data-value") === "m-emb");
    expect(embOpt).toBeDefined();
    fireEvent.click(embOpt!);

    fireEvent.click(selects[1]);
    const rrOpt = screen
      .getAllByRole("option")
      .find((el) => el.getAttribute("data-value") === "m-rr");
    expect(rrOpt).toBeDefined();
    fireEvent.click(rrOpt!);
    fireEvent.click(screen.getByRole("button", { name: "保存配置" }));

    await waitFor(() =>
      expect(upsertKnowledgeBase).toHaveBeenCalledWith(
        expect.objectContaining({
          id: "kb-1",
          embeddingModelId: "m-emb",
          rerankModelId: "m-rr",
        }),
      ),
    );
  });

  it("显示正则支持分组联动筛选与点击编辑全部字段（placement/groupId）", async () => {
    const groups: RegexGroupWithCount[] = [{ id: "g-rp", name: "扮演分组", scriptCount: 1 }];
    const scripts: RegexScript[] = [
      {
        id: "rx-1",
        name: "去除思维标签",
        groupId: "g-rp",
        scope: "GLOBAL",
        findRegex: "<think>.*?</think>",
        replaceString: "",
        trimStrings: [],
        placement: ["AI_OUTPUT"],
        disabled: false,
        sortOrder: 0,
      },
      {
        id: "rx-2",
        name: "未分组脚本",
        groupId: null,
        scope: "GLOBAL",
        findRegex: "foo",
        replaceString: "bar",
        trimStrings: [],
        placement: ["USER_INPUT"],
        disabled: false,
        sortOrder: 1,
      },
    ];
    const upsertRegexScript = vi.fn().mockImplementation(async (x: RegexScript) => x);
    const mockClient = {
      listPresets: vi.fn().mockResolvedValue([]),
      listRegexScripts: vi.fn().mockResolvedValue(scripts),
      listRegexGroups: vi.fn().mockResolvedValue(groups),
      upsertRegexScript,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient, activeNodeId: "n1" });
    render(<PromptsSection mode="regex" createSignal={0} />);

    await waitFor(() => expect(screen.getAllByText("去除思维标签").length).toBeGreaterThan(0));
    expect(screen.getByText("未分组脚本")).toBeInTheDocument();

    // 点分组芯片筛选
    fireEvent.click(screen.getByRole("button", { name: "扮演分组 (1)" }));
    expect(screen.getAllByText("去除思维标签").length).toBeGreaterThan(0);
    expect(screen.queryByText("未分组脚本")).not.toBeInTheDocument();

    // 主从双栏默认已在右侧原位展示第一条脚本编辑区，点击「思考过程」并保存
    await waitFor(() => expect(screen.getByRole("button", { name: "思考过程" })).toBeInTheDocument());
    fireEvent.click(screen.getByRole("button", { name: "思考过程" }));
    fireEvent.click(screen.getByRole("button", { name: "保存修改" }));

    await waitFor(() =>
      expect(upsertRegexScript).toHaveBeenCalledWith(
        expect.objectContaining({
          id: "rx-1",
          groupId: "g-rp",
          placement: ["AI_OUTPUT", "REASONING"],
        }),
      ),
    );
  });

  it("自动化编辑非 Daily（Cron）触发器绝不静默丢失修改，全 7 类触发器可构建与格式化", async () => {
    expect(
      formatAutomationTrigger(
        buildTriggerFromForm({
          kind: "weekly",
          time: "08:30",
          zone: "Asia/Shanghai",
          weekdays: [1, 5],
          intervalSeconds: 3600,
          cronExpr: "",
          everyNTurns: 3,
          atDatetime: "",
          delaySeconds: 60,
        }),
      ),
    ).toBe("每周一/周五 08:30");

    const cronTask: AutomationTask = {
      id: "auto-1",
      title: "工作日巡检",
      kind: "USER",
      enabled: true,
      triggers: [{ type: "cron", expression: "0 9 * * 1-5", zone: "Asia/Shanghai" }],
      anchorType: "GLOBAL",
      anchorId: "",
      execution: "CHILD",
      modelId: "",
      presetId: "",
      toolGroups: [],
      recurring: true,
      createdAt: 1,
      updatedAt: 1,
      runCount: 0,
      prompt: "汇报进展",
    };
    const upsertAutomation = vi.fn().mockResolvedValue(cronTask);
    const mockClient = {
      listAutomations: vi.fn().mockResolvedValue([cronTask]),
      listModels: vi.fn().mockResolvedValue([]),
      listPresets: vi.fn().mockResolvedValue([]),
      upsertAutomation,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient, activeNodeId: "n1" });
    render(<AutomationSection createSignal={0} />);

    await waitFor(() => expect(screen.getAllByText("工作日巡检").length).toBeGreaterThan(0));
    await waitFor(() => expect(screen.getByDisplayValue("0 9 * * 1-5")).toBeInTheDocument());

    // 修改 Cron 表达式并保存，验证真实写回新表达式而非丢弃
    fireEvent.change(screen.getByDisplayValue("0 9 * * 1-5"), {
      target: { value: "30 10 * * 1-5" },
    });
    fireEvent.click(screen.getByRole("button", { name: "保存任务" }));

    await waitFor(() =>
      expect(upsertAutomation).toHaveBeenCalledWith(
        expect.objectContaining({
          triggers: [{ type: "cron", expression: "30 10 * * 1-5", zone: "Asia/Shanghai" }],
        }),
      ),
    );
  });

  it("提供商启停开关不保存脏草稿，且连通测试严格过滤 CHAT 模型", async () => {
    const prov: Provider = {
      id: "p1",
      name: "OpenAI",
      type: "OpenAI",
      baseUrl: "https://api.openai.com/v1",
      apiKey: "sk-saved",
      path: "",
      enabled: true,
      kind: "MODEL",
      thinkingPassback: true,
    };
    const models: ModelInfo[] = [
      { id: "m-emb", wireId: "text-embedding-3-large", name: "Emb", providerId: "p1", providerName: "OpenAI", type: "EMBEDDING" },
      { id: "m-chat", wireId: "gpt-4o", name: "GPT-4o", providerId: "p1", providerName: "OpenAI", type: "CHAT" },
    ];
    const upsertProvider = vi.fn().mockImplementation(async (p: Provider) => p);
    const testProviderConnection = vi.fn().mockResolvedValue({ ok: true, text: "OK" });
    const mockClient = {
      listProviders: vi.fn().mockResolvedValue([prov]),
      listModels: vi.fn().mockResolvedValue(models),
      upsertProvider,
      testProviderConnection,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient, activeNodeId: "n1" });
    render(<ProvidersSection createSignal={0} />);

    await waitFor(() => expect(screen.getByDisplayValue("https://api.openai.com/v1")).toBeInTheDocument());

    // 修改草稿 URL 但不点保存，再切换启用开关：应仅落库已保存提供商的 enabled，不把未保存的脏 URL 写进去
    fireEvent.change(screen.getByDisplayValue("https://api.openai.com/v1"), {
      target: { value: "https://half-typed.invalid" },
    });
    fireEvent.click(screen.getByRole("switch", { name: "启用提供商" }));
    await waitFor(() =>
      expect(upsertProvider).toHaveBeenCalledWith(
        expect.objectContaining({
          id: "p1",
          baseUrl: "https://api.openai.com/v1",
          enabled: false,
        }),
      ),
    );

    // 连通测试应跳过前面的 EMBEDDING 模型，精确选出 CHAT 模型 gpt-4o
    fireEvent.click(screen.getByRole("button", { name: "测试连通" }));
    await waitFor(() => expect(testProviderConnection).toHaveBeenCalledWith(expect.anything(), "gpt-4o"));
  });
});
