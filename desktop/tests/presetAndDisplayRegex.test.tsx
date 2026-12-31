import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { RegexGroupWithCount, RegexScript, TavernPreset } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { ChatMessage, ChatSession, SessionConfig } from "@/api/types";
import { ChatPage } from "@/features/chat/ChatPage";
import { SessionBindingTab } from "@/features/chat/composer/sessionConfig/SessionBindingTab";
import { ListAnchorProvider } from "@/features/chat/timeline/ListAnchorContext";
import { MessageBubble } from "@/features/chat/timeline/MessageBubble";
import { PresetEditorPanel } from "@/features/prompts/PresetEditorPanel";
import { PromptsSection } from "@/features/prompts/PromptsSection";
import { GlobalConfigSection } from "@/features/settings/GlobalConfigSection";
import {
  applyDisplayRegex,
  computeReorderedRegexScripts,
  DISPLAY_REGEX_SLOW_THRESHOLD_MS,
  isDisplayRegexQuarantined,
  resetDisplayRegexQuarantine,
  selectActiveDisplayRegexScripts,
  transformDisplayMessageParts,
  UNGROUPED_REGEX_GROUP_ID,
} from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";

const NOOP_ANCHOR = {
  enterReading: () => {},
  onManualExpand: () => {},
  onManualCollapse: () => {},
};

function makeScript(overrides: Partial<RegexScript> & Pick<RegexScript, "id" | "findRegex">): RegexScript {
  return {
    name: overrides.id,
    ownerAssistantId: null,
    groupId: null,
    scope: "GLOBAL",
    replaceString: "",
    trimStrings: [],
    placement: ["AI_OUTPUT"],
    disabled: false,
    minDepth: null,
    maxDepth: null,
    sortOrder: 0,
    ...overrides,
  };
}

describe("BUG-0034 纯显示正则引擎：串行链式、位置/深度/分组隔离与异常容错", () => {
  it("按 (sortOrder, id) 确定性串行链式执行：Mio-Mock -> STAGE_ONE -> CHAINED_DISPLAY_OK", () => {
    // 故意倒序传入，验证引擎按 sortOrder 升序链式执行而非依赖原始数组顺序
    const rule2 = makeScript({
      id: "rx-stage-2",
      findRegex: "/STAGE_ONE/g",
      replaceString: "CHAINED_DISPLAY_OK",
      sortOrder: 2,
    });
    const rule1 = makeScript({
      id: "rx-stage-1",
      findRegex: "/Mio-Mock/g",
      replaceString: "STAGE_ONE",
      sortOrder: 1,
    });

    const out = applyDisplayRegex("Hello Mio-Mock!", [rule2, rule1], "AI_OUTPUT", 0);
    expect(out).toBe("Hello CHAINED_DISPLAY_OK!");

    // 颠倒 sortOrder 后链断开：rule2 先跑未命中 STAGE_ONE，rule1 后跑停在 STAGE_ONE
    const reversedOut = applyDisplayRegex(
      "Hello Mio-Mock!",
      [{ ...rule1, sortOrder: 2 }, { ...rule2, sortOrder: 1 }],
      "AI_OUTPUT",
      0,
    );
    expect(reversedOut).toBe("Hello STAGE_ONE!");
  });

  it("USER_INPUT / AI_OUTPUT / REASONING 位置隔离、深度闭区间与捕获组/trimStrings 语义", () => {
    const userOnly = makeScript({
      id: "u1",
      findRegex: "/secret/gi",
      replaceString: "[USER-MASK]",
      placement: ["USER_INPUT"],
      sortOrder: 0,
    });
    const aiOnly = makeScript({
      id: "a1",
      findRegex: "/<tag>(?<inner>.+?)</tag>/g",
      replaceString: "[$<inner>]",
      trimStrings: ["DROP:"],
      placement: ["AI_OUTPUT"],
      minDepth: 0,
      maxDepth: 1,
      sortOrder: 1,
    });
    const reasoningOnly = makeScript({
      id: "r1",
      findRegex: "/raw/g",
      replaceString: "CLEAN",
      placement: ["REASONING"],
      sortOrder: 2,
    });
    const scripts = [userOnly, aiOnly, reasoningOnly];

    // 用户消息仅触发 USER_INPUT，绝不触发 AI_OUTPUT
    expect(applyDisplayRegex("secret <tag>DROP:ok</tag>", scripts, "USER_INPUT", 0)).toBe(
      "[USER-MASK] <tag>DROP:ok</tag>",
    );
    // AI 消息仅触发 AI_OUTPUT，不触发 USER_INPUT，且裁剪 trimStrings
    expect(applyDisplayRegex("secret <tag>DROP:ok</tag>", scripts, "AI_OUTPUT", 0)).toBe(
      "secret [ok]",
    );
    // 超出 maxDepth=1（depth=2）不生效
    expect(applyDisplayRegex("<tag>DROP:ok</tag>", scripts, "AI_OUTPUT", 2)).toBe(
      "<tag>DROP:ok</tag>",
    );
    // 推理块仅触发 REASONING
    const rawParts = [
      { type: "thinking" as const, content: "raw thought" },
      { type: "text" as const, content: "<tag>DROP:hello</tag>" },
    ];
    const transformed = transformDisplayMessageParts("Assistant", rawParts, 0, scripts);
    expect(transformed[0]).toMatchObject({ type: "thinking", content: "CLEAN thought" });
    expect(transformed[1]).toMatchObject({ type: "text", content: "[hello]" });
    // 原数组与原对象绝对不被原地修改
    expect(rawParts[0].content).toBe("raw thought");
    expect(rawParts[1].content).toBe("<tag>DROP:hello</tag>");
  });

  it("正反例：命名分组、UNGROUPED_REGEX_GROUP_ID、禁用开关与坏正则容错", () => {
    const namedG1 = makeScript({ id: "g1-rule", groupId: "g1", findRegex: "A", replaceString: "1" });
    const namedG2 = makeScript({ id: "g2-rule", groupId: "g2", findRegex: "B", replaceString: "2" });
    const ungrouped = makeScript({ id: "ug-rule", groupId: null, findRegex: "C", replaceString: "3" });
    const disabled = makeScript({
      id: "off-rule",
      groupId: "g1",
      findRegex: "D",
      replaceString: "4",
      disabled: true,
    });
    const all = [namedG1, namedG2, ungrouped, disabled];

    // 1. regexEnabled=false 跳过所有规则
    expect(
      selectActiveDisplayRegexScripts(all, {
        regexEnabled: false,
        regexGroupIds: ["g1", UNGROUPED_REGEX_GROUP_ID],
      }),
    ).toEqual([]);

    // 2. regexGroupIds 为空时，未挂载分组与未分组均跳过
    expect(
      selectActiveDisplayRegexScripts(all, { regexEnabled: true, regexGroupIds: [] }),
    ).toEqual([]);

    // 3. 仅挂载 g1：包含 g1 启用规则，跳过 disabled、未挂载的 g2 与未分组
    expect(
      selectActiveDisplayRegexScripts(all, { regexEnabled: true, regexGroupIds: ["g1"] }).map(
        (s) => s.id,
      ),
    ).toEqual(["g1-rule"]);

    // 4. 挂载 UNGROUPED_REGEX_GROUP_ID：精确命中 groupId=null 脚本
    expect(
      selectActiveDisplayRegexScripts(all, {
        regexEnabled: true,
        regexGroupIds: [UNGROUPED_REGEX_GROUP_ID],
      }).map((s) => s.id),
    ).toEqual(["ug-rule"]);

    // 5. 非法正则语法/标志绝不抛错崩溃，跳过坏规则并继续执行后续合法规则
    const badSyntax = makeScript({
      id: "bad-1",
      findRegex: "[unclosed(",
      replaceString: "BROKEN",
      sortOrder: 0,
    });
    const badFlag = makeScript({
      id: "bad-2",
      findRegex: "/foo/z",
      replaceString: "BROKEN",
      sortOrder: 1,
    });
    const goodNext = makeScript({
      id: "good-3",
      findRegex: "/foo/g",
      replaceString: "BAR",
      sortOrder: 2,
    });
    expect(() =>
      applyDisplayRegex("foo", [badSyntax, badFlag, goodNext], "AI_OUTPUT", 0),
    ).not.toThrow();
    expect(applyDisplayRegex("foo", [badSyntax, badFlag, goodNext], "AI_OUTPUT", 0)).toBe("BAR");
  });
});

describe("BUG-0033 预设新建自动携带 chatHistory 槽位与缺失补插 UI", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("PromptsSection 新建提示预设同时包含 main 与结构性 chatHistory 槽位并落库", async () => {
    const upsertPreset = vi.fn().mockImplementation(async (p: TavernPreset) => p);
    const client = {
      listPresets: vi.fn().mockResolvedValue([]),
      listRegexScripts: vi.fn().mockResolvedValue([]),
      listRegexGroups: vi.fn().mockResolvedValue([]),
      upsertPreset,
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client, activeNodeId: "n1" });

    const { rerender } = render(<PromptsSection mode="presets" createSignal={0} />);
    await waitFor(() => expect(client.listPresets).toHaveBeenCalled());

    rerender(<PromptsSection mode="presets" createSignal={1} />);

    expect(await screen.findByText("槽位 · 对话历史")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "+ 插入对话历史槽位" })).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "保存预设" }));
    await waitFor(() => expect(upsertPreset).toHaveBeenCalledTimes(1));

    const saved = upsertPreset.mock.calls[0][0] as TavernPreset;
    expect(saved.entries.map((e) => e.identifier)).toEqual(["main", "chatHistory"]);
    expect(saved.entries[1]).toMatchObject({
      identifier: "chatHistory",
      marker: true,
      enabled: true,
      mounted: true,
    });
  });

  it("PresetEditorPanel 对缺失 chatHistory 的旧预设显示一键补插按钮并插入槽位", () => {
    let current: TavernPreset = {
      id: "legacy-1",
      name: "旧预设",
      squashSystemMessages: false,
      entries: [
        {
          entryIndex: 0,
          identifier: "main",
          name: "主指令",
          enabled: true,
          role: "system",
          content: "只写系统提示",
          mounted: true,
        },
      ],
    };
    const onChange = vi.fn((next: TavernPreset) => {
      current = next;
    });

    const { rerender } = render(
      <PresetEditorPanel
        preset={current}
        isBuiltin={false}
        isSaved={true}
        onChange={onChange}
        onSave={vi.fn()}
      />,
    );

    const insertBtn = screen.getByRole("button", { name: "+ 插入对话历史槽位" });
    fireEvent.click(insertBtn);
    expect(onChange).toHaveBeenCalledTimes(1);
    expect(current.entries.map((e) => e.identifier)).toEqual(["main", "chatHistory"]);
    expect(current.entries[1].marker).toBe(true);

    rerender(
      <PresetEditorPanel
        preset={current}
        isBuiltin={false}
        isSaved={true}
        onChange={onChange}
        onSave={vi.fn()}
      />,
    );
    expect(screen.getByText("槽位 · 对话历史")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "+ 插入对话历史槽位" })).not.toBeInTheDocument();
  });
});

describe("BUG-0035 统一未分组切换芯片（全局 + 会话）与正则 sortOrder 重排", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    usePageCacheStore.getState().switchNode("n-bug35");
  });

  it("GlobalConfigSection 始终展示统一「未分组」芯片并写入 UNGROUPED_REGEX_GROUP_ID", async () => {
    let savedCfg: SessionConfig = { regexEnabled: true, regexGroupIds: [] };
    const ungroupedScript = makeScript({ id: "ug-1", findRegex: "x", groupId: null });
    const client = {
      getGlobalConfig: vi.fn().mockResolvedValue(savedCfg),
      updateGlobalConfig: vi.fn().mockImplementation(async (next: SessionConfig) => {
        savedCfg = next;
        return next;
      }),
      listModels: vi.fn().mockResolvedValue([]),
      listAssistants: vi.fn().mockResolvedValue([]),
      listPresets: vi.fn().mockResolvedValue([]),
      listKnowledgeBases: vi.fn().mockResolvedValue([]),
      listContainers: vi.fn().mockResolvedValue([]),
      listImageProfiles: vi.fn().mockResolvedValue([]),
      listVideoProfiles: vi.fn().mockResolvedValue([]),
      listRegexGroups: vi.fn().mockResolvedValue([]),
      listRegexScripts: vi.fn().mockResolvedValue([ungroupedScript]),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-bug35" });
    render(<GlobalConfigSection />);

    const chip = await screen.findByRole("button", { name: "未分组 (1)" });
    expect(chip).toHaveAttribute("aria-pressed", "false");

    fireEvent.click(chip);
    await waitFor(() => expect(chip).toHaveAttribute("aria-pressed", "true"));
    await waitFor(() =>
      expect(savedCfg.regexGroupIds).toEqual([UNGROUPED_REGEX_GROUP_ID]),
    );
  });

  it("SessionBindingTab 在无命名分组时仍展示「未分组」芯片并写回会话配置", async () => {
    const updateSessionConfig = vi.fn().mockResolvedValue({
      regexEnabled: true,
      regexGroupIds: [UNGROUPED_REGEX_GROUP_ID],
    });
    const session: ChatSession = {
      id: "s-1",
      title: "测试会话",
      assistantId: "",
      createdAt: 1,
      updatedAt: 1,
      pinned: false,
      config: { regexEnabled: true, regexGroupIds: [] },
    };
    const client = {
      listAssistants: vi.fn().mockResolvedValue([]),
      listPresets: vi.fn().mockResolvedValue([]),
      listRegexGroups: vi.fn().mockResolvedValue([]),
      listRegexScripts: vi.fn().mockResolvedValue([
        makeScript({ id: "ug-1", findRegex: "a", groupId: null }),
        makeScript({ id: "ug-2", findRegex: "b", groupId: null }),
      ]),
      listKnowledgeBases: vi.fn().mockResolvedValue([]),
      listContainers: vi.fn().mockResolvedValue([]),
      listImageProfiles: vi.fn().mockResolvedValue([]),
      listVideoProfiles: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-bug35" });
    useChatStore.setState({
      activeSessionId: "s-1",
      sessions: [session],
      globalConfig: { regexEnabled: true, regexGroupIds: [] },
      models: [],
      assistants: [],
      updateSessionConfig,
    });

    render(<SessionBindingTab onStatus={vi.fn()} />);

    const chip = await screen.findByRole("button", { name: "未分组 (2)" });
    fireEvent.click(chip);

    await waitFor(() =>
      expect(updateSessionConfig).toHaveBeenCalledWith(client, {
        regexGroupIds: [UNGROUPED_REGEX_GROUP_ID],
      }),
    );
  });

  it("PromptsSection 显示正则列表支持上移/下移重排并持久化更新 sortOrder", async () => {
    const initial: RegexScript[] = [
      makeScript({ id: "rx-first", name: "规则一", findRegex: "/A/g", sortOrder: 0 }),
      makeScript({ id: "rx-second", name: "规则二", findRegex: "/B/g", sortOrder: 1 }),
    ];
    let storeScripts = [...initial];
    const upsertRegexScript = vi.fn().mockImplementation(async (next: RegexScript) => {
      storeScripts = storeScripts.map((s) => (s.id === next.id ? next : s));
      return next;
    });
    const client = {
      listPresets: vi.fn().mockResolvedValue([]),
      listRegexScripts: vi.fn().mockImplementation(async () => storeScripts),
      listRegexGroups: vi.fn().mockResolvedValue([] as RegexGroupWithCount[]),
      upsertRegexScript,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client, activeNodeId: "n-bug35" });
    render(<PromptsSection mode="regex" createSignal={0} />);

    await waitFor(() => expect(screen.getAllByText("规则一").length).toBeGreaterThan(0));

    // 点击第二条的「上移正则」，将规则二移到 sortOrder=0、规则一移到 sortOrder=1
    const moveUpBtn = screen.getByRole("button", { name: "上移正则" });
    fireEvent.click(moveUpBtn);

    await waitFor(() => expect(upsertRegexScript).toHaveBeenCalledTimes(2));
    const byId = new Map(storeScripts.map((s) => [s.id, s.sortOrder]));
    expect(byId.get("rx-second")).toBe(0);
    expect(byId.get("rx-first")).toBe(1);

    // 验证纯函数对相等 sortOrder 同样能归一化翻序
    const equalPlan = computeReorderedRegexScripts(
      [
        makeScript({ id: "a", findRegex: "a", sortOrder: 0 }),
        makeScript({ id: "b", findRegex: "b", sortOrder: 0 }),
      ],
      ["a", "b"],
      "b",
      -1,
    );
    expect(equalPlan?.nextAll.map((s) => [s.id, s.sortOrder])).toEqual([
      ["b", 0],
      ["a", 1],
    ]);
  });
});

describe("BUG-0034 Chat 渲染端集成：仅换肤展示，绝不篡改原始消息与编辑草稿", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    usePageCacheStore.getState().switchNode("n-chat");
  });

  it("MessageBubble 对 AI/User 渲染换肤文本，且原 message 对象与用户编辑草稿保持原文不变", () => {
    const scripts: RegexScript[] = [
      makeScript({
        id: "chain-1",
        findRegex: "/Mio-Mock/g",
        replaceString: "STAGE_ONE",
        placement: ["AI_OUTPUT"],
        sortOrder: 0,
      }),
      makeScript({
        id: "chain-2",
        findRegex: "/STAGE_ONE/g",
        replaceString: "CHAINED_DISPLAY_OK",
        placement: ["AI_OUTPUT"],
        sortOrder: 1,
      }),
      makeScript({
        id: "user-mask",
        findRegex: "/raw-user-token/g",
        replaceString: "MASKED_USER_VIEW",
        placement: ["USER_INPUT"],
        sortOrder: 2,
      }),
    ];

    const assistantMsg: ChatMessage = {
      id: "m-ai",
      role: "Assistant",
      parts: [{ type: "text", content: "Reply from Mio-Mock" }],
      createdAt: 1000,
    };
    const userMsg: ChatMessage = {
      id: "m-user",
      role: "User",
      parts: [{ type: "text", content: "My raw-user-token text" }],
      createdAt: 900,
    };

    render(
      <ListAnchorProvider value={NOOP_ANCHOR}>
        <MessageBubble
          message={userMsg}
          displayRegexScripts={scripts}
          messageDepth={1}
          onEditMessage={vi.fn().mockResolvedValue(true)}
        />
        <MessageBubble
          message={assistantMsg}
          displayRegexScripts={scripts}
          messageDepth={0}
        />
      </ListAnchorProvider>,
    );

    // 渲染结果命中链式显示正则与用户输入显示正则
    expect(screen.getByText("Reply from CHAINED_DISPLAY_OK")).toBeInTheDocument();
    expect(screen.getByText("My MASKED_USER_VIEW text")).toBeInTheDocument();
    expect(screen.queryByText(/Mio-Mock/)).not.toBeInTheDocument();

    // 原始消息对象零篡改
    expect(assistantMsg.parts[0]).toEqual({ type: "text", content: "Reply from Mio-Mock" });
    expect(userMsg.parts[0]).toEqual({ type: "text", content: "My raw-user-token text" });

    // 点击「编辑消息」必须打开未换肤的原始文本，绝不把显示正则产物写回数据库
    fireEvent.click(screen.getByRole("button", { name: "编辑消息" }));
    expect(screen.getByDisplayValue("My raw-user-token text")).toBeInTheDocument();
  });

  it("ChatPage 拉取显示正则并响应 SSE regex 域失效即时刷新，同时 chatStore.messages 保持原文", async () => {
    let remoteScripts: RegexScript[] = [
      makeScript({
        id: "rx-live-1",
        groupId: null,
        findRegex: "/Mio-Mock/g",
        replaceString: "STAGE_ONE",
        placement: ["AI_OUTPUT"],
        sortOrder: 0,
      }),
    ];
    const client = {
      getUserProfile: vi.fn().mockResolvedValue({
        name: "Tester",
        persona: "",
        hasAvatar: false,
        avatarVersion: "",
      }),
      listRegexScripts: vi.fn().mockImplementation(async () => remoteScripts),
      getWorkspaceHooks: vi.fn().mockResolvedValue({ exists: false, trusted: false, hooks: [] }),
      getWorkspaceProjectSkills: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    const rawAssistantMessage: ChatMessage = {
      id: "m-live-ai",
      role: "Assistant",
      parts: [{ type: "text", content: "Hello Mio-Mock" }],
      createdAt: 2000,
    };

    useNodeStore.setState({ client, activeNodeId: "n-chat", serverInfo: null });
    useChatStore.setState({
      activeSessionId: "s-live",
      activeWorkspaceId: null,
      sessions: [
        {
          id: "s-live",
          title: "Live",
          assistantId: "",
          createdAt: 1,
          updatedAt: 1,
          pinned: false,
          config: { regexEnabled: true, regexGroupIds: [UNGROUPED_REGEX_GROUP_ID] },
        },
      ],
      globalConfig: { regexEnabled: true, regexGroupIds: [] },
      models: [],
      assistants: [],
      messages: [rawAssistantMessage],
      versions: {},
      liveReply: null,
      liveStats: null,
      liveView: null,
      loadingTimeline: false,
      generatingSessions: {},
      activeSubagents: [],
      viewedSubagent: null,
      bannerError: null,
      bannerErrorRetry: null,
      pendingApprovals: [],
      pendingQuestions: [],
      activeGoal: null,
      todos: [],
      pendingQueue: [],
      sessionPermission: "GUARDED",
    });

    render(<ChatPage connected={true} visible={true} />);

    // 初始加载即执行未分组规则
    await waitFor(() => expect(screen.getByText("Hello STAGE_ONE")).toBeInTheDocument());
    expect(useChatStore.getState().messages[0].parts[0]).toEqual({
      type: "text",
      content: "Hello Mio-Mock",
    });

    // 模拟在设置页新增第二条链式规则并触发 regex 域失效
    remoteScripts = [
      ...remoteScripts,
      makeScript({
        id: "rx-live-2",
        groupId: null,
        findRegex: "/STAGE_ONE/g",
        replaceString: "CHAINED_DISPLAY_OK",
        placement: ["AI_OUTPUT"],
        sortOrder: 1,
      }),
    ];
    usePageCacheStore.getState().bumpScope("regex");

    await waitFor(() =>
      expect(screen.getByText("Hello CHAINED_DISPLAY_OK")).toBeInTheDocument(),
    );
    // chatStore 内存原始消息依旧保持未换肤原文
    expect(useChatStore.getState().messages[0].parts[0]).toEqual({
      type: "text",
      content: "Hello Mio-Mock",
    });
  });

  it("全局放大显示正则在单次替换期触顶 MAX_OUTPUT_CHARS 即时熔断并返回原文", () => {
    const bomb = makeScript({
      id: "rx-bomb",
      findRegex: "/a/g",
      replaceString: "X".repeat(2000),
      placement: ["AI_OUTPUT"],
    });
    const input = "a".repeat(1000);
    const out = applyDisplayRegex(input, [bomb], "AI_OUTPUT", 0);
    expect(out).toBe(input);
  });

  it("quarantineVersion 单调递增：熔断后 reset 或换规则熔断绝不命中旧 WeakMap 脏缓存", () => {
    resetDisplayRegexQuarantine();
    const slowA = makeScript({
      id: "rx-slow-a",
      findRegex: "/FOO/g",
      replaceString: "BAR",
      placement: ["AI_OUTPUT"],
      sortOrder: 0,
    });
    const slowB = makeScript({
      id: "rx-slow-b",
      findRegex: "/BAZ/g",
      replaceString: "QUX",
      placement: ["AI_OUTPUT"],
      sortOrder: 1,
    });
    const scripts = [slowA, slowB];
    const part = { type: "text" as const, content: "FOO BAZ" };
    const parts = [part];

    let fakeNow = 0;
    const nowSpy = vi.spyOn(performance, "now");
    const warnSpy = vi.spyOn(console, "warn").mockImplementation(() => {});
    try {
      // 第 1 次：slowA 超过慢阈值被熔断（size=1, version=1），slowB 正常执行 -> "FOO QUX"
      nowSpy
        .mockImplementationOnce(() => { fakeNow = 0; return fakeNow; })
        .mockImplementationOnce(() => { fakeNow = DISPLAY_REGEX_SLOW_THRESHOLD_MS + 10; return fakeNow; })
        .mockImplementationOnce(() => { fakeNow = 100; return fakeNow; })
        .mockImplementationOnce(() => { fakeNow = 101; return fakeNow; });

      const first = transformDisplayMessageParts("Assistant", parts, 0, scripts);
      expect(isDisplayRegexQuarantined(slowA)).toBe(true);
      expect(first[0]).toMatchObject({ type: "text", content: "FOO QUX" });

      // 复位熔断后，改为熔断 slowB（此时 quarantinedScripts.size 仍为 1，但集合内容已变化）
      resetDisplayRegexQuarantine();
      nowSpy
        .mockImplementationOnce(() => { fakeNow = 200; return fakeNow; })
        .mockImplementationOnce(() => { fakeNow = 200 + DISPLAY_REGEX_SLOW_THRESHOLD_MS + 10; return fakeNow; });
      applyDisplayRegex("BAZ", [slowB], "AI_OUTPUT", 0);
      expect(isDisplayRegexQuarantined(slowA)).toBe(false);
      expect(isDisplayRegexQuarantined(slowB)).toBe(true);

      // 使用同一 part 与 scripts 引用再次变换：必须穿透缓存重新求值，得到 "BAR BAZ" 而非脏缓存 "FOO QUX"
      nowSpy.mockImplementation(() => 300);
      const second = transformDisplayMessageParts("Assistant", parts, 0, scripts);
      expect(second[0]).toMatchObject({ type: "text", content: "BAR BAZ" });
    } finally {
      nowSpy.mockRestore();
      warnSpy.mockRestore();
      resetDisplayRegexQuarantine();
    }
  });
});
