import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { AutomationTask, Container, KnowledgeBase, MemoryFile, SkillSummary } from "@/api/configTypes";
import { MioApiError } from "@/api/httpTransport";
import type { MioBackendClient } from "@/api/mioClient";
import type { SavedNodeProfile } from "@/api/types";
import { SettingsCreateActionProvider } from "@/designsystem";
import { AutomationSection } from "@/features/automation/AutomationSection";
import { KnowledgeSection } from "@/features/knowledge/KnowledgeSection";
import { MemorySection } from "@/features/memory/MemorySection";
import { NodesSection } from "@/features/settings/NodesSection";
import { SkillsSection } from "@/features/skill/SkillsSection";
import { ContainerSection } from "@/features/container/ContainerSection";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";

function makeClient(overrides: Partial<Record<keyof MioBackendClient, unknown>> = {}): MioBackendClient {
  return {
    listSkills: vi.fn().mockResolvedValue({ summaries: [], errorMessage: null }),
    listBundledSkills: vi.fn().mockResolvedValue([]),
    listWorkspaces: vi.fn().mockResolvedValue([]),
    getWorkspaceProjectSkills: vi.fn().mockResolvedValue([]),
    listUnifiedSkillsCatalog: vi.fn().mockResolvedValue([]),
    createSkill: vi.fn().mockResolvedValue(true),
    deleteSkill: vi.fn().mockResolvedValue(true),
    listSkillTree: vi.fn().mockResolvedValue([{ relPath: "SKILL.md", name: "SKILL.md", isDir: false, sizeBytes: 24 }]),
    readSkillText: vi.fn().mockResolvedValue("# skill"),
    writeSkillText: vi.fn().mockResolvedValue(true),
    createSkillFolder: vi.fn().mockResolvedValue(true),
    deleteSkillEntry: vi.fn().mockResolvedValue(true),
    listKnowledgeBases: vi.fn().mockResolvedValue([]),
    listModels: vi.fn().mockResolvedValue([]),
    listPresets: vi.fn().mockResolvedValue([]),
    upsertKnowledgeBase: vi.fn().mockImplementation(async (kb: KnowledgeBase) => kb),
    deleteKnowledgeBase: vi.fn().mockResolvedValue(undefined),
    listKnowledgeDocuments: vi.fn().mockResolvedValue([]),
    getKnowledgeStaleCount: vi.fn().mockResolvedValue(0),
    searchKnowledgeBase: vi.fn().mockResolvedValue([]),
    rebuildKnowledgeBase: vi.fn().mockResolvedValue(undefined),
    listMemoryFiles: vi.fn().mockResolvedValue([]),
    listNonGlobalMemoryScopes: vi.fn().mockResolvedValue([]),
    getGlobalConfig: vi.fn().mockResolvedValue({}),
    writeMemoryFile: vi.fn().mockResolvedValue(undefined),
    deleteMemoryFile: vi.fn().mockResolvedValue(undefined),
    listContainers: vi.fn().mockResolvedValue([]),
    getContainerCapabilities: vi.fn().mockResolvedValue({ supportsContainer: false }),
    createContainer: vi.fn(),
    deleteContainer: vi.fn().mockResolvedValue(undefined),
    listContainerFiles: vi.fn().mockResolvedValue([]),
    getContainerStats: vi.fn().mockResolvedValue({ fileCount: 0, totalBytes: 0 }),
    createContainerEntry: vi.fn().mockResolvedValue(true),
    deleteContainerFile: vi.fn().mockResolvedValue(true),
    listAutomations: vi.fn().mockResolvedValue([]),
    upsertAutomation: vi.fn().mockImplementation(async (t: AutomationTask) => t),
    deleteAutomation: vi.fn().mockResolvedValue(undefined),
    runAutomation: vi.fn().mockResolvedValue("run-1"),
    ...overrides,
  } as unknown as MioBackendClient;
}

describe("Wave 3 [P0 #1] 技能新建非法名零未捕获异常与行内/横幅反馈", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("拦截 ../evil-path 与 bundled 保留草稿不抛异常；兜底捕获后端 400 MioApiError；合法名创建成功", async () => {
    const createdSkill: SkillSummary = {
      name: "qa-wave3-skill",
      description: "",
      fileCount: 1,
      hasSkillMd: true,
      lastModifiedMillis: Date.now(),
    };
    const listSkills = vi
      .fn()
      .mockResolvedValueOnce({ summaries: [], errorMessage: null })
      .mockResolvedValue({ summaries: [createdSkill], errorMessage: null });
    const createSkill = vi
      .fn()
      .mockRejectedValueOnce(new MioApiError("技能名称非法（需 kebab-case 格式）", { status: 400, code: "BAD_REQUEST" }))
      .mockResolvedValueOnce(true);

    const client = makeClient({ listSkills, createSkill });
    useNodeStore.setState({ client, activeNodeId: "n1" });

    const { rerender } = render(<SkillsSection createSignal={0} />);
    await waitFor(() => expect(listSkills).toHaveBeenCalled());

    rerender(<SkillsSection createSignal={1} />);

    // 反例 1：前置拦截 ../evil-path
    const input = await screen.findByLabelText(/技能名称/);
    fireEvent.change(input, { target: { value: "../evil-path" } });
    fireEvent.click(screen.getByRole("button", { name: "创建技能" }));

    const banner = await screen.findByRole("status");
    expect(banner).toHaveAttribute("data-status", "error");
    expect(banner.textContent).toContain("kebab-case");
    expect(banner.textContent).not.toContain('{"code"');
    expect(input).toHaveValue("../evil-path");
    expect(createSkill).not.toHaveBeenCalled();

    // 反例 2：前置拦截保留名 bundled
    fireEvent.change(input, { target: { value: "bundled" } });
    fireEvent.click(screen.getByRole("button", { name: "创建技能" }));
    expect(await screen.findByRole("status")).toHaveTextContent("bundled");
    expect(createSkill).not.toHaveBeenCalled();

    // 反例 3：兜底捕获后端 400 MioApiError（零未捕获 rejection、无裸 JSON）
    fireEvent.change(input, { target: { value: "server-reject" } });
    fireEvent.click(screen.getByRole("button", { name: "创建技能" }));
    await waitFor(() => expect(createSkill).toHaveBeenCalledTimes(1));
    const errBanner = await screen.findByRole("status");
    expect(errBanner).toHaveTextContent("技能名称非法（需 kebab-case 格式）");
    expect(errBanner.textContent).not.toContain("MioApiError");
    expect(input).toHaveValue("server-reject");

    // 正例：合法 kebab-case 创建成功并切换至 SKILL.md 编辑页（文件树与编辑器标题均展示 SKILL.md）
    fireEvent.change(input, { target: { value: "qa-wave3-skill" } });
    fireEvent.click(screen.getByRole("button", { name: "创建技能" }));
    await waitFor(() => expect(createSkill).toHaveBeenCalledWith("qa-wave3-skill"));
    expect(await screen.findByRole("status")).toHaveTextContent("已新建技能：qa-wave3-skill");
    await waitFor(() => expect(screen.getAllByText("SKILL.md").length).toBeGreaterThanOrEqual(2));
  });
});

describe("Wave 3 [P1 #12/#13/#14 + P2 #28] 知识库草稿退格、维度校验、检索态与空态取消", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("空态新建可取消返回、TopK/阈值可退格彻底清空、负维度拦截不夹紧、检索测试具备加载态与 0 命中提示", async () => {
    const savedKb: KnowledgeBase = {
      id: "kb-1",
      name: "QA知识库",
      embeddingModelId: "",
      rerankModelId: "",
      topK: 10,
      threshold: 0.75,
      dimensions: null,
      createdAt: 1000,
    };
    let resolveSearch: ((hits: { chunkId: string; docName: string; text: string; score: number }[]) => void) | null = null;
    const searchKnowledgeBase = vi
      .fn()
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            resolveSearch = resolve;
          }),
      )
      .mockResolvedValueOnce([
        { chunkId: "c1", docName: "guide.md", text: "Rust 混合检索片段", score: 0.88 },
      ]);
    const listKnowledgeBases = vi
      .fn()
      .mockResolvedValueOnce([])
      .mockResolvedValue([savedKb]);
    const upsertKnowledgeBase = vi.fn().mockResolvedValue(savedKb);
    const client = makeClient({ listKnowledgeBases, upsertKnowledgeBase, searchKnowledgeBase });
    useNodeStore.setState({ client, activeNodeId: "n1" });

    const { rerender } = render(
      <SettingsCreateActionProvider value={{ label: "新建知识库", onClick: () => {} }}>
        <KnowledgeSection createSignal={0} />
      </SettingsCreateActionProvider>,
    );
    await waitFor(() => expect(listKnowledgeBases).toHaveBeenCalled());

    // #28：0 条空态进入新建 -> 点取消干净回到空态
    rerender(
      <SettingsCreateActionProvider value={{ label: "新建知识库", onClick: () => {} }}>
        <KnowledgeSection createSignal={1} />
      </SettingsCreateActionProvider>,
    );
    expect(await screen.findByRole("button", { name: "取消" })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "取消" }));
    expect(screen.queryByLabelText("知识库名称")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "新建知识库" })).toBeInTheDocument();

    // 重新进入新建，验证 #13 退格清空不回弹默认值
    rerender(
      <SettingsCreateActionProvider value={{ label: "新建知识库", onClick: () => {} }}>
        <KnowledgeSection createSignal={2} />
      </SettingsCreateActionProvider>,
    );
    const topKInput = await screen.findByLabelText("召回 TopK");
    const thresholdInput = screen.getByLabelText("相似度阈值 (0-1)");
    const dimInput = screen.getByLabelText("向量维度（可选）");

    expect(topKInput).toHaveValue("5");
    fireEvent.change(topKInput, { target: { value: "" } });
    expect(topKInput).toHaveValue("");

    expect(thresholdInput).toHaveValue("0.5");
    fireEvent.change(thresholdInput, { target: { value: "" } });
    expect(thresholdInput).toHaveValue("");

    // #12 反例：非法 TopK / 阈值 / 负维度拦截且绝不静默 clamp
    fireEvent.change(screen.getByLabelText("知识库名称"), { target: { value: "QA知识库" } });
    fireEvent.change(topKInput, { target: { value: "-5" } });
    fireEvent.change(thresholdInput, { target: { value: "9.9" } });
    fireEvent.change(dimInput, { target: { value: "-10" } });
    fireEvent.click(screen.getByRole("button", { name: "创建知识库" }));

    expect(await screen.findByRole("status")).toHaveTextContent("召回 TopK 必须是 1 到 50 之间的正整数");
    expect(screen.getByText(/向量维度必须是 1 到 65536/)).toBeInTheDocument();
    expect(upsertKnowledgeBase).not.toHaveBeenCalled();

    // #12 正例：合法边界正常保存
    fireEvent.change(topKInput, { target: { value: "10" } });
    fireEvent.change(thresholdInput, { target: { value: "0.75" } });
    fireEvent.change(dimInput, { target: { value: "" } });
    fireEvent.click(screen.getByRole("button", { name: "创建知识库" }));

    await waitFor(() => expect(upsertKnowledgeBase).toHaveBeenCalledTimes(1));
    expect(upsertKnowledgeBase).toHaveBeenCalledWith(
      expect.objectContaining({
        name: "QA知识库",
        topK: 10,
        threshold: 0.75,
        dimensions: null,
      }),
    );

    // #14 检索测试：空关键词禁用 -> 加载态 -> 0 命中明确提示 -> 命中正常展示
    const searchBtn = await screen.findByRole("button", { name: "检索" });
    expect(searchBtn).toBeDisabled();

    const searchInput = screen.getByPlaceholderText("输入检索关键词");
    fireEvent.change(searchInput, { target: { value: "   " } });
    expect(searchBtn).toBeDisabled();

    fireEvent.change(searchInput, { target: { value: "未命中测试词" } });
    expect(searchBtn).not.toBeDisabled();
    fireEvent.click(searchBtn);

    expect(await screen.findByRole("button", { name: "检索中…" })).toBeDisabled();
    resolveSearch?.([]);
    expect(await screen.findByText("暂无匹配片段（关键词：「未命中测试词」）")).toBeInTheDocument();

    fireEvent.change(searchInput, { target: { value: "Rust" } });
    fireEvent.click(screen.getByRole("button", { name: "检索" }));
    expect(await screen.findByText("命中 1 条匹配片段")).toBeInTheDocument();
    expect(screen.getByText("Rust 混合检索片段")).toBeInTheDocument();
  });

  it("[#28 回归] 新建知识库 autoFocus 空名时按真实 mouseDown -> blur -> click 顺序点击「取消」绝不因失焦报错跳移吞点击", async () => {
    const listKnowledgeBases = vi.fn().mockResolvedValue([]);
    const client = makeClient({ listKnowledgeBases });
    useNodeStore.setState({ client, activeNodeId: "n1" });

    const { rerender } = render(
      <SettingsCreateActionProvider value={{ label: "新建知识库", onClick: () => {} }}>
        <KnowledgeSection createSignal={0} />
      </SettingsCreateActionProvider>,
    );
    await waitFor(() => expect(listKnowledgeBases).toHaveBeenCalled());

    // 场景 A：空态进入新建，名称框默认 autoFocus 且未编辑过（pristine）
    rerender(
      <SettingsCreateActionProvider value={{ label: "新建知识库", onClick: () => {} }}>
        <KnowledgeSection createSignal={1} />
      </SettingsCreateActionProvider>,
    );
    const nameInput = await screen.findByLabelText("知识库名称");
    const cancelBtn = screen.getByRole("button", { name: "取消" });
    expect(nameInput).toHaveFocus();

    // 1) 反例守卫：真实鼠标按下「取消」必须 preventDefault 阻止聚焦抢跑，避免触发失焦布局跳变
    expect(fireEvent.mouseDown(cancelBtn)).toBe(false);
    // 2) 即使失焦切到空白或取消按钮（如键盘 Tab / 触控），未编辑过的空名称也不得插入必填报错把按钮顶下去
    fireEvent.blur(nameInput, { relatedTarget: null });
    expect(screen.queryByText("请填写知识库名称")).not.toBeInTheDocument();
    fireEvent.blur(nameInput, { relatedTarget: cancelBtn });
    expect(screen.queryByText("请填写知识库名称")).not.toBeInTheDocument();

    // 3) 正例：首次点击「取消」直接退出新建表单回到空态
    fireEvent.click(cancelBtn);
    expect(screen.queryByLabelText("知识库名称")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "新建知识库" })).toBeInTheDocument();

    // 场景 B：用户编辑过字段并置为非法值（dirty）后，失焦到其他输入仍正常行内报错，但按「取消」/「创建知识库」不抢跑跳移
    rerender(
      <SettingsCreateActionProvider value={{ label: "新建知识库", onClick: () => {} }}>
        <KnowledgeSection createSignal={2} />
      </SettingsCreateActionProvider>,
    );
    const nameInput2 = await screen.findByLabelText("知识库名称");
    const topKInput2 = screen.getByLabelText("召回 TopK");
    const thresholdInput2 = screen.getByLabelText("相似度阈值 (0-1)");
    const cancelBtn2 = screen.getByRole("button", { name: "取消" });
    const createBtn2 = screen.getByRole("button", { name: "创建知识库" });

    // 故意改脏名称后清空，并改脏 TopK 为非法值
    fireEvent.change(nameInput2, { target: { value: "临时名" } });
    fireEvent.change(nameInput2, { target: { value: "" } });
    fireEvent.change(topKInput2, { target: { value: "-5" } });

    // 正例：脏字段失焦切到其他输入框时仍正常展示行内校验错误
    fireEvent.blur(topKInput2, { relatedTarget: thresholdInput2 });
    expect(screen.getByText("召回 TopK 必须是 1 到 50 之间的正整数")).toBeInTheDocument();

    // 反例守卫：脏名称按真实鼠标点击「取消」或「创建知识库」均 preventDefault，且失焦目标为操作按钮时不插入报错跳移
    expect(fireEvent.mouseDown(cancelBtn2)).toBe(false);
    expect(fireEvent.mouseDown(createBtn2)).toBe(false);
    fireEvent.blur(nameInput2, { relatedTarget: cancelBtn2 });
    expect(screen.queryByText("请填写知识库名称")).not.toBeInTheDocument();

    // 点击「创建知识库」依然对全部字段统一校验并报出必填错误（横幅 + 行内两处同时展示）
    fireEvent.click(createBtn2);
    expect((await screen.findAllByText("请填写知识库名称")).length).toBe(2);
    expect(screen.getByRole("status")).toHaveTextContent("请填写知识库名称");

    // 点击「取消」彻底退出并清空残留报错
    fireEvent.click(cancelBtn2);
    expect(screen.queryByLabelText("知识库名称")).not.toBeInTheDocument();
    expect(screen.queryByText("请填写知识库名称")).not.toBeInTheDocument();
  });
});

describe("Wave 3 [P1 #15/#16] Linux 容器非法路径保留编辑态与文件页签删容器零 404", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    usePageCacheStore.setState({ revisions: {} });
  });

  it("非法路径 ../escape.py 报错并保留草稿；同名冲突 ok=false 报错留草稿；文件页签删容器不触发已删 ID 404 脏请求", async () => {
    const ctr: Container = {
      id: "ctr-qa-1",
      name: "QA容器",
      createdAt: 100,
      updatedAt: 100,
    };
    const listContainers = vi.fn().mockResolvedValueOnce([ctr]).mockResolvedValue([]);
    const listContainerFiles = vi.fn().mockResolvedValue([]);
    const getContainerStats = vi.fn().mockResolvedValue({ fileCount: 0, totalBytes: 0 });
    const createContainerEntry = vi.fn().mockResolvedValueOnce(false).mockResolvedValueOnce(true);
    let resolveDelete: (() => void) | null = null;
    const deleteContainer = vi.fn().mockImplementation(
      () =>
        new Promise<void>((resolve) => {
          resolveDelete = resolve;
        }),
    );

    const client = makeClient({
      listContainers,
      listContainerFiles,
      getContainerStats,
      createContainerEntry,
      deleteContainer,
    });
    useNodeStore.setState({
      client,
      activeNodeId: "n1",
      serverInfo: { capabilities: ["core.chat", "workspace", "linux_container"] } as never,
    });

    render(<ContainerSection createSignal={0} />);
    await waitFor(() => expect(listContainers).toHaveBeenCalled());

    // 切到「文件」页签
    fireEvent.click(await screen.findByRole("tab", { name: "文件" }));
    await waitFor(() => expect(listContainerFiles).toHaveBeenCalledWith("ctr-qa-1", ""));
    const callsBeforeDelete = listContainerFiles.mock.calls.length;

    // #16 反例 1：输入 ../escape.py，前置拦截且保留草稿不收起
    fireEvent.click(screen.getByRole("button", { name: "+ 文件" }));
    const fileInput = screen.getByPlaceholderText("输入新文件名（如 script.py）…");
    fireEvent.change(fileInput, { target: { value: "../escape.py" } });
    fireEvent.click(screen.getByRole("button", { name: "创建" }));

    expect(await screen.findByRole("status")).toHaveTextContent("文件名非法");
    expect(screen.getByPlaceholderText("输入新文件名（如 script.py）…")).toHaveValue("../escape.py");
    expect(createContainerEntry).not.toHaveBeenCalled();

    // #16 反例 2：后端返回 ok=false（同名冲突）同样报错且保留草稿不收起
    fireEvent.change(fileInput, { target: { value: "dup.py" } });
    fireEvent.click(screen.getByRole("button", { name: "创建" }));
    await waitFor(() => expect(createContainerEntry).toHaveBeenCalledWith("ctr-qa-1", "", "dup.py", false));
    expect(await screen.findByRole("status")).toHaveTextContent("创建文件失败");
    expect(screen.getByPlaceholderText("输入新文件名（如 script.py）…")).toHaveValue("dup.py");

    // #16 正例：改为 hello.py 创建成功
    fireEvent.change(fileInput, { target: { value: "hello.py" } });
    fireEvent.click(screen.getByRole("button", { name: "创建" }));
    await waitFor(() => expect(createContainerEntry).toHaveBeenCalledWith("ctr-qa-1", "", "hello.py", false));
    await waitFor(() =>
      expect(screen.queryByPlaceholderText("输入新文件名（如 script.py）…")).not.toBeInTheDocument(),
    );

    const fileCallsAfterCreate = listContainerFiles.mock.calls.length;
    const statsCallsAfterCreate = getContainerStats.mock.calls.length;
    expect(fileCallsAfterCreate).toBeGreaterThan(callsBeforeDelete);

    // #15：停留在「文件」页签直接删除容器，并在删除中途模拟 SSE invalidate(containers)
    fireEvent.click(screen.getByRole("button", { name: "删除容器" }));
    fireEvent.click(await screen.findByRole("button", { name: "删除" }));

    await waitFor(() => expect(deleteContainer).toHaveBeenCalledWith("ctr-qa-1"));
    // 模拟服务端在删除期间广播 SSE invalidate(containers)
    usePageCacheStore.getState().bumpScope("containers");
    resolveDelete?.();

    expect(await screen.findByRole("status")).toHaveTextContent("已删除容器：QA容器");
    // 断言删除启动后绝不再对已删除 ID 发起 listContainerFiles / getContainerStats 请求
    expect(listContainerFiles.mock.calls.length).toBe(fileCallsAfterCreate);
    expect(getContainerStats.mock.calls.length).toBe(statsCallsAfterCreate);
  });
});

describe("Wave 3 [P1 #17 + P2 #28/#26/#27] 记忆路径安全与取消、自动化中文报错、节点 URL 校验", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("[#17 + #28] 记忆空态新建可取消；拦截 ../evil.md 保留正文与文件名草稿；合法名正常保存", async () => {
    const savedFile: MemoryFile = {
      category: "PROFILE",
      name: "coding-style.md",
      content: "test content",
      description: "",
      aliases: [],
      body: "test content",
      updatedAt: 1000,
      version: "v1",
      pinned: false,
      sortOrder: 0,
    };
    const listMemoryFiles = vi.fn().mockResolvedValueOnce([]).mockResolvedValue([savedFile]);
    const writeMemoryFile = vi.fn().mockResolvedValue(undefined);
    const client = makeClient({ listMemoryFiles, writeMemoryFile });
    useNodeStore.setState({ client, activeNodeId: "n1" });

    const { rerender } = render(
      <SettingsCreateActionProvider value={{ label: "新建记忆", onClick: () => {} }}>
        <MemorySection createSignal={0} />
      </SettingsCreateActionProvider>,
    );
    await waitFor(() => expect(listMemoryFiles).toHaveBeenCalled());

    // #28 空态取消
    rerender(
      <SettingsCreateActionProvider value={{ label: "新建记忆", onClick: () => {} }}>
        <MemorySection createSignal={1} />
      </SettingsCreateActionProvider>,
    );
    expect(await screen.findByRole("button", { name: "取消" })).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "取消" }));
    expect(screen.queryByLabelText("记忆文件名")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "新建记忆" })).toBeInTheDocument();

    // #17 反例：../evil.md 拦截并保留草稿
    rerender(
      <SettingsCreateActionProvider value={{ label: "新建记忆", onClick: () => {} }}>
        <MemorySection createSignal={2} />
      </SettingsCreateActionProvider>,
    );
    const nameInput = await screen.findByLabelText("记忆文件名");
    const bodyInput = screen.getByLabelText("正文内容");
    fireEvent.change(nameInput, { target: { value: "../evil.md" } });
    fireEvent.change(bodyInput, { target: { value: "test content" } });
    fireEvent.click(screen.getByRole("button", { name: "创建并保存" }));

    expect(await screen.findByRole("status")).toHaveTextContent("记忆文件名非法");
    expect(nameInput).toHaveValue("../evil.md");
    expect(bodyInput).toHaveValue("test content");
    expect(writeMemoryFile).not.toHaveBeenCalled();

    // #17 正例：改为 coding-style.md 保存成功
    fireEvent.change(nameInput, { target: { value: "coding-style.md" } });
    fireEvent.click(screen.getByRole("button", { name: "创建并保存" }));
    await waitFor(() =>
      expect(writeMemoryFile).toHaveBeenCalledWith(
        { type: "GLOBAL", id: "" },
        "PROFILE",
        "coding-style.md",
        "test content",
      ),
    );
  });

  it("[#26] 自动化非法 Cron 显示清晰中文文案无裸 JSON，且兜底后端 400 MioApiError 同样无裸 JSON", async () => {
    const upsertAutomation = vi
      .fn()
      .mockRejectedValueOnce(
        new MioApiError("Cron 表达式必须是 5 段（分 时 日 月 周）：bad-backend", {
          status: 400,
          code: "BAD_REQUEST",
          retryable: false,
        }),
      )
      .mockImplementationOnce(async (t: AutomationTask) => t);
    const client = makeClient({ upsertAutomation });
    useNodeStore.setState({ client, activeNodeId: "n1" });

    const { rerender } = render(<AutomationSection createSignal={0} />);
    await waitFor(() => expect(client.listAutomations).toHaveBeenCalled());

    rerender(<AutomationSection createSignal={1} />);

    fireEvent.change(await screen.findByLabelText("任务标题"), { target: { value: "QA定时任务" } });
    fireEvent.click(screen.getByLabelText("触发器类型"));
    const cronOpt = screen
      .getAllByRole("option")
      .find((el) => el.getAttribute("data-value") === "cron");
    expect(cronOpt).toBeDefined();
    fireEvent.click(cronOpt!);
    fireEvent.change(screen.getByLabelText("Cron 表达式（5 段）"), {
      target: { value: "invalid-cron" },
    });
    fireEvent.change(screen.getByLabelText("执行提示词"), { target: { value: "ping" } });
    fireEvent.click(screen.getByRole("button", { name: "创建任务" }));

    const banner = await screen.findByRole("status");
    expect(banner).toHaveTextContent("Cron 表达式必须是 5 段（分 时 日 月 周）：invalid-cron");
    expect(banner.textContent).not.toContain("HTTP 400:");
    expect(banner.textContent).not.toContain('{"code"');
    expect(banner.textContent).not.toContain('"retryable"');
    expect(upsertAutomation).not.toHaveBeenCalled();

    // 后端 400 MioApiError 同样只展示可读中文
    fireEvent.change(screen.getByLabelText(/^Cron 表达式（5 段）/), {
      target: { value: "*/15 * * * *" },
    });
    fireEvent.click(screen.getByRole("button", { name: "创建任务" }));
    await waitFor(() => expect(upsertAutomation).toHaveBeenCalledTimes(1));
    const apiErrBanner = await screen.findByRole("status");
    expect(apiErrBanner).toHaveTextContent("Cron 表达式必须是 5 段（分 时 日 月 周）：bad-backend");
    expect(apiErrBanner.textContent).not.toContain('{"code"');
    expect(apiErrBanner.textContent).not.toContain("MioApiError");

    // 再次提交成功
    fireEvent.click(screen.getByRole("button", { name: "创建任务" }));
    await waitFor(() => expect(upsertAutomation).toHaveBeenCalledTimes(2));
  });

  it("[#27] 服务器节点拦截 not-a-url / ftp:// / http:// 不落库，合法 HTTP URL 正常保存", async () => {
    const existingNode: SavedNodeProfile = {
      id: "node-local",
      name: "本机节点",
      baseUrl: "http://127.0.0.1:8765",
      token: "",
    };
    const upsertNode = vi.fn();
    const selectNode = vi.fn();
    const onConnect = vi.fn();
    useNodeStore.setState({
      nodes: [existingNode],
      activeNodeId: existingNode.id,
      status: "connected",
      serverInfo: null,
      sidecarInfo: null,
      error: null,
      upsertNode,
      selectNode,
    });

    const { rerender } = render(<NodesSection onConnect={onConnect} createSignal={0} />);
    rerender(<NodesSection onConnect={onConnect} createSignal={1} />);

    const urlInput = await screen.findByLabelText("服务地址");
    for (const badUrl of ["not-a-url", "ftp://127.0.0.1:8765", "http://", "http://127.0.0.1:8765 bad"]) {
      fireEvent.change(urlInput, { target: { value: badUrl } });
      fireEvent.click(screen.getByRole("button", { name: "仅保存" }));
      expect(await screen.findByRole("status")).toHaveTextContent("服务地址 格式无效");
      expect(upsertNode).not.toHaveBeenCalled();

      fireEvent.click(screen.getByRole("button", { name: "保存并连接" }));
      expect(upsertNode).not.toHaveBeenCalled();
      expect(onConnect).not.toHaveBeenCalled();
    }

    // 正例：合法地址保存成功
    fireEvent.change(urlInput, { target: { value: "http://127.0.0.1:18765" } });
    fireEvent.click(screen.getByRole("button", { name: "仅保存" }));
    expect(upsertNode).toHaveBeenCalledWith(
      expect.objectContaining({ baseUrl: "http://127.0.0.1:18765" }),
    );
    expect(await screen.findByRole("status")).toHaveTextContent("节点配置已保存");
  });
});
