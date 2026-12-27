import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { formatSandboxBackendLabel, hasNodeCapability } from "@/api/capabilities";
import type { InstalledPlugin, McpServer } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import { parsePluginManifestJson } from "@/api/pluginAdapter";
import type { ServerInfoResponse, SessionConfig } from "@/api/types";
import { SessionCheckpointsDialog } from "@/features/chat/background/SessionCheckpointsDialog";
import { buildTraceTurns } from "@/features/chat/views/traceModel";
import { WorkspaceHooksBanner } from "@/features/chat/WorkspaceHooksBanner";
import { GlobalConfigSection } from "@/features/settings/GlobalConfigSection";
import { SkillsSection } from "@/features/skill/SkillsSection";
import { McpPromptsTab, McpResourcesTab, McpSkillsTab } from "@/features/tools/McpExtrasTabs";
import { PluginsSection } from "@/features/tools/PluginsSection";
import { useNodeStore } from "@/store/nodeStore";

const SAMPLE_SERVER_INFO: ServerInfoResponse = {
  nodeId: "node-win",
  name: "Mio Local",
  osName: "windows",
  arch: "x86_64",
  protocolVersion: 1,
  capabilities: ["core.chat", "workenv", "skills", "plugins", "sandbox"],
  platform: "windows",
  runtimeMode: "server",
  sandboxBackend: "windows-appcontainer",
  sandboxReady: true,
};

const SAMPLE_MCP_SERVER: McpServer = {
  id: "mcp-docs",
  name: "Docs MCP",
  transport: "HTTP",
  url: "http://127.0.0.1:9000/mcp",
  command: "",
  args: [],
  headersJson: "",
  enabled: true,
};

describe("Wave 1 / Wave 2 标准前端适配回归测试", () => {
  beforeEach(() => {
    useNodeStore.setState({
      client: null,
      activeNodeId: "node-win",
      serverInfo: SAMPLE_SERVER_INFO,
      status: "connected",
    });
  });

  it("能力表正确识别 sandbox 能力并格式化四平台 OS 沙箱底座名", () => {
    expect(hasNodeCapability(SAMPLE_SERVER_INFO, "sandbox")).toBe(true);
    expect(formatSandboxBackendLabel("windows-appcontainer")).toBe("Windows AppContainer");
    expect(formatSandboxBackendLabel("windows-low-il")).toBe("Windows 低权限令牌");
    expect(formatSandboxBackendLabel("linux-landlock")).toBe("Linux Landlock LSM");
    expect(formatSandboxBackendLabel("linux-bwrap")).toBe("Linux Bubblewrap");
    expect(formatSandboxBackendLabel("macos-seatbelt")).toBe("macOS Seatbelt");
    expect(formatSandboxBackendLabel("android-proot")).toBe("Android PRoot");
  });

  it("GlobalConfigSection 展示 OS 沙箱与自动快照开关，并在切换严格沙箱时显示断网策略", async () => {
    let savedCfg: SessionConfig = { sandboxMode: "off", autoCheckpoints: false };
    const mockClient = {
      getGlobalConfig: vi.fn().mockResolvedValue(savedCfg),
      updateGlobalConfig: vi.fn().mockImplementation(async (next: SessionConfig) => {
        savedCfg = next;
        return next;
      }),
      listModels: vi.fn().mockResolvedValue([]),
      listAssistants: vi.fn().mockResolvedValue([]),
      listPresets: vi.fn().mockResolvedValue([]),
      listKnowledgeBases: vi.fn().mockResolvedValue([]),
      listWorkEnvs: vi.fn().mockResolvedValue([]),
      listImageProfiles: vi.fn().mockResolvedValue([]),
      listVideoProfiles: vi.fn().mockResolvedValue([]),
      listRegexGroups: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient, serverInfo: SAMPLE_SERVER_INFO });
    render(<GlobalConfigSection />);

    await waitFor(() =>
      expect(screen.getByText("Windows AppContainer · 就绪")).toBeInTheDocument(),
    );

    const strictSwitch = screen.getByRole("switch", { name: "严格 OS 沙箱（Strict）" });
    expect(screen.queryByRole("switch", { name: "沙箱内允许联网" })).not.toBeInTheDocument();

    fireEvent.click(strictSwitch);
    await waitFor(() =>
      expect(screen.getByRole("switch", { name: "沙箱内允许联网" })).toBeInTheDocument(),
    );

    const cpSwitch = screen.getByRole("switch", { name: "回合自动代码快照（Shadow-Git）" });
    fireEvent.click(cpSwitch);

    await waitFor(() => {
      expect(mockClient.updateGlobalConfig).toHaveBeenCalled();
      expect(savedCfg.sandboxMode).toBe("strict");
      expect(savedCfg.autoCheckpoints).toBe(true);
    });
  });

  it("WorkspaceHooksBanner 对篡改后的 .mio/hooks.json 显示警告并支持逐条审核后信任", async () => {
    const untrustedStatus = {
      workspaceId: "ws-1",
      exists: true,
      trusted: false,
      sha256: "new_sha_abcdef123456",
      trustedSha256: "old_sha_999999",
      hooks: [
        {
          event: "PostToolUse",
          command: "pnpm lint --fix",
          matcher: "workenv_write_file",
          timeoutSeconds: 20,
        },
      ],
    };
    const trustedStatus = { ...untrustedStatus, trusted: true, trustedSha256: untrustedStatus.sha256 };

    let currentStatus = untrustedStatus;
    const mockClient = {
      getWorkspaceHooks: vi.fn().mockImplementation(async () => currentStatus),
      trustWorkspaceHooks: vi.fn().mockImplementation(async () => {
        currentStatus = trustedStatus;
        return trustedStatus;
      }),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient });
    render(<WorkspaceHooksBanner workspaceId="ws-1" />);

    await waitFor(() =>
      expect(screen.getByText("工作区 .mio/hooks.json 内容已变更，已自动重新拦截")).toBeInTheDocument(),
    );

    fireEvent.click(screen.getByRole("button", { name: "查看并审核" }));
    await waitFor(() => expect(screen.getByText("pnpm lint --fix")).toBeInTheDocument());

    fireEvent.click(screen.getByRole("button", { name: "信任此指纹并启用" }));
    await waitFor(() =>
      expect(mockClient.trustWorkspaceHooks).toHaveBeenCalledWith("ws-1", "new_sha_abcdef123456"),
    );
    await waitFor(() =>
      expect(
        screen.queryByText("工作区 .mio/hooks.json 内容已变更，已自动重新拦截"),
      ).not.toBeInTheDocument(),
    );
  });

  it("PluginsSection 正确识别纯社区 Agent Plugin 1.0.0（Skills + MCP）并隐藏空白配置页签", async () => {
    const pureCommunity: InstalledPlugin = {
      manifestJson: "{}",
      manifest: parsePluginManifestJson(
        JSON.stringify({
          schema: "https://agent-plugins.org/schemas/1.0.0/plugin.schema.json",
          id: "community.kit",
          name: "社区技能包",
          version: "1.0.0",
          entry: "",
          hasMioExtension: false,
          mcpServers: [SAMPLE_MCP_SERVER],
          permissions: ["http:api.github.com"],
        }),
      ),
      enabled: true,
      uiEnabled: true,
      dirPath: "/plugins/community.kit",
      skillNames: ["pr-reviewer"],
      risk: { tier: "TIER2_PRIVACY", requiresSecondConfirm: false, warnings: [] },
    };

    const mockClient = {
      listPlugins: vi.fn().mockResolvedValue([pureCommunity]),
      listPluginRuntimeStatuses: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient });
    render(<PluginsSection createSignal={0} />);

    await waitFor(() => expect(screen.getByText("纯社区插件 (Skills/MCP)")).toBeInTheDocument());
    expect(screen.getByText("pr-reviewer")).toBeInTheDocument();
    expect(screen.getByText("Docs MCP · HTTP")).toBeInTheDocument();
    expect(screen.queryByRole("tab", { name: "插件配置" })).not.toBeInTheDocument();
  });

  it("McpExtrasTabs 支持 Prompts 渲染、Resources 预览与 SEP-2640 Skills SHA-256 校验读取", async () => {
    const mockClient = {
      listMcpPrompts: vi.fn().mockResolvedValue([
        {
          name: "code_review",
          description: "审查 PR 变更",
          arguments: [{ name: "branch", required: true }],
        },
      ]),
      getMcpPrompt: vi.fn().mockResolvedValue({
        messages: [{ role: "user", content: { type: "text", text: "Review branch main" } }],
      }),
      listMcpResources: vi.fn().mockResolvedValue([
        { uri: "docs://guide.md", name: "Guide", mimeType: "text/markdown" },
      ]),
      readMcpResource: vi.fn().mockResolvedValue({
        uri: "docs://guide.md",
        html: "# Hello Guide",
        mimeType: "text/markdown",
        connectDomains: [],
        resourceDomains: [],
      }),
      listMcpSkills: vi.fn().mockResolvedValue({
        skills: [
          {
            uri: "skill://docs/audit",
            name: "audit",
            description: "远端安全审计技能",
            frontmatter: {},
            files: [{ path: "SKILL.md", sha256: "deadbeef12345678" }],
          },
        ],
      }),
      readMcpSkillFile: vi.fn().mockResolvedValue({
        uri: "skill://docs/audit/SKILL.md",
        text: "# Audit Playbook",
        sha256: "deadbeef12345678",
        verified: true,
      }),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient });

    const { unmount } = render(<McpPromptsTab server={SAMPLE_MCP_SERVER} onError={() => {}} />);
    await waitFor(() => expect(screen.getByText("code_review")).toBeInTheDocument());
    fireEvent.click(screen.getByRole("button", { name: "试渲染" }));
    fireEvent.click(screen.getByRole("button", { name: "拉取渲染结果" }));
    await waitFor(() => expect(screen.getByText("Review branch main")).toBeInTheDocument());
    unmount();

    const r = render(<McpResourcesTab server={SAMPLE_MCP_SERVER} onError={() => {}} />);
    await waitFor(() => expect(screen.getByText("Guide")).toBeInTheDocument());
    fireEvent.click(screen.getByRole("button", { name: "预览" }));
    await waitFor(() => expect(screen.getByText("# Hello Guide")).toBeInTheDocument());
    r.unmount();

    render(<McpSkillsTab server={SAMPLE_MCP_SERVER} onError={() => {}} />);
    await waitFor(() => expect(screen.getByText("audit")).toBeInTheDocument());
    fireEvent.click(screen.getByRole("button", { name: "校验并预览" }));
    await waitFor(() => expect(screen.getByText("SHA-256 校验通过")).toBeInTheDocument());
    expect(screen.getByText("# Audit Playbook")).toBeInTheDocument();
  });

  it("SkillsSection 聚合插件与 MCP 远端技能，且排除归属工具页的内置工具组", async () => {
    const mockClient = {
      listSkills: vi.fn().mockResolvedValue({ summaries: [] }),
      listBundledSkills: vi.fn().mockResolvedValue([]),
      listWorkspaces: vi.fn().mockResolvedValue([]),
      getWorkspaceProjectSkills: vi.fn().mockResolvedValue([]),
      listUnifiedSkillsCatalog: vi.fn().mockResolvedValue([
        {
          uri: "skill://plugin/community.kit/pr-reviewer",
          source: "plugin",
          name: "pr-reviewer",
          description: "插件内附代码审查",
          groupOrServer: "community.kit",
        },
        {
          uri: "skill://mcp/mcp-docs/audit",
          source: "mcp",
          name: "audit",
          description: "SEP-2640 远端审计",
          groupOrServer: "mcp-docs",
          toolNames: ["mcp_docs_search"],
        },
        {
          uri: "skill://builtin/workenv",
          source: "builtin",
          name: "workenv",
          description: "工作区文件与 Shell 工具",
          groupOrServer: "workenv",
          toolNames: ["workenv_read_file", "workenv_shell"],
        },
      ]),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient });
    render(<SkillsSection createSignal={0} />);

    await waitFor(() => expect(screen.getByText("统一技能目录（2）")).toBeInTheDocument());
    expect(screen.queryByText("内置工具组技能（1）")).not.toBeInTheDocument();
    expect(screen.queryByText("workenv")).not.toBeInTheDocument();
    fireEvent.click(screen.getByText("audit"));
    await waitFor(() => expect(screen.getByText("mcp_docs_search")).toBeInTheDocument());
  });

  it("SkillsSection 展示项目技能状态徽标、只读预览并支持信任与撤销信任", async () => {
    let projectSkill = {
      name: "repo-check",
      relPath: ".agents/skills/repo-check/SKILL.md",
      dirRelPath: ".agents/skills/repo-check",
      description: "仓库检查技能",
      trusted: false,
      tampered: true,
      sha256: "sha_proj_new",
      trustedSha256: "sha_proj_old",
      allowedTools: ["workenv_shell"],
      auxiliaryFiles: ["scripts/check.sh"],
      sizeBytes: 512,
      contentPreview: "# Repo Check\nVerify build.",
      contentTruncated: true,
    };

    const trustWorkspaceProjectSkill = vi.fn().mockImplementation(async () => {
      projectSkill = {
        ...projectSkill,
        trusted: true,
        tampered: false,
        trustedSha256: projectSkill.sha256,
      };
      return {
        ok: true,
        path: projectSkill.relPath,
        sha256: projectSkill.sha256,
        status: projectSkill,
      };
    });
    const revokeWorkspaceProjectSkill = vi.fn().mockImplementation(async () => {
      projectSkill = {
        ...projectSkill,
        trusted: false,
        tampered: false,
        trustedSha256: null,
      };
      return true;
    });

    const listSkills = vi.fn().mockResolvedValue({ summaries: [] });
    const getWorkspaceProjectSkills = vi
      .fn()
      .mockImplementation(async (wsId: string) => (wsId === "ws-1" ? [projectSkill] : []));
    const mockClient = {
      listSkills,
      listBundledSkills: vi.fn().mockResolvedValue([]),
      listWorkspaces: vi.fn().mockResolvedValue([
        { id: "ws-1", name: "主仓库", path: "/repo/main" },
        { id: "ws-2", name: "实验仓库", path: "/repo/lab" },
      ]),
      getWorkspaceProjectSkills,
      listUnifiedSkillsCatalog: vi.fn().mockResolvedValue([]),
      trustWorkspaceProjectSkill,
      revokeWorkspaceProjectSkill,
    } as unknown as MioBackendClient;

    const changedEvents: CustomEvent[] = [];
    const onChanged = (ev: Event) => changedEvents.push(ev as CustomEvent);
    window.addEventListener("mio:workspace-project-skills-changed", onChanged);

    try {
      useNodeStore.setState({ client: mockClient, activeNodeId: "node-win" });
      render(<SkillsSection createSignal={0} />);

      await waitFor(() => expect(screen.getByText("项目技能（1）")).toBeInTheDocument());
      expect(screen.getByLabelText("项目技能工作区")).toBeInTheDocument();
      expect(screen.getAllByText("已变更").length).toBeGreaterThanOrEqual(1);
      expect(screen.getByText(/# Repo Check/)).toBeInTheDocument();
      expect(screen.getByText(/内容已截断/)).toBeInTheDocument();
      expect(screen.getByText("scripts/check.sh")).toBeInTheDocument();
      expect(screen.getByText("workenv_shell")).toBeInTheDocument();
      expect(listSkills).toHaveBeenCalledTimes(1);
      expect(getWorkspaceProjectSkills).toHaveBeenCalledTimes(1);

      fireEvent.click(screen.getByRole("button", { name: "信任此技能" }));
      await waitFor(() =>
        expect(trustWorkspaceProjectSkill).toHaveBeenCalledWith(
          "ws-1",
          projectSkill.relPath,
          "sha_proj_new",
        ),
      );
      await waitFor(() =>
        expect(screen.getByRole("button", { name: "撤销信任" })).toBeInTheDocument(),
      );
      await waitFor(() => expect(getWorkspaceProjectSkills).toHaveBeenCalledTimes(2));
      expect(listSkills).toHaveBeenCalledTimes(2);
      expect(changedEvents).toHaveLength(1);
      expect(changedEvents[0].detail).toMatchObject({
        nodeId: "node-win",
        workspaceId: "ws-1",
        path: projectSkill.relPath,
      });

      fireEvent.click(screen.getByRole("button", { name: "撤销信任" }));
      await waitFor(() =>
        expect(revokeWorkspaceProjectSkill).toHaveBeenCalledWith("ws-1", projectSkill.relPath),
      );
      await waitFor(() =>
        expect(screen.getByRole("button", { name: "信任此技能" })).toBeInTheDocument(),
      );
      await waitFor(() => expect(getWorkspaceProjectSkills).toHaveBeenCalledTimes(3));
      expect(listSkills).toHaveBeenCalledTimes(3);
      expect(changedEvents).toHaveLength(2);
      expect(changedEvents[1].detail).toMatchObject({
        nodeId: "node-win",
        workspaceId: "ws-1",
        path: projectSkill.relPath,
      });
    } finally {
      window.removeEventListener("mio:workspace-project-skills-changed", onChanged);
    }
  });

  it("SkillsSection 切换工作区时立即清空旧项目技能，避免旧技能错配到新 workspaceId", async () => {
    const ws1Skill = {
      name: "ws1-only-skill",
      relPath: ".agents/skills/ws1-only-skill/SKILL.md",
      dirRelPath: ".agents/skills/ws1-only-skill",
      description: "仅属于主仓库",
      trusted: false,
      tampered: false,
      sha256: "sha_ws1",
      trustedSha256: null,
      allowedTools: [],
      auxiliaryFiles: [],
      sizeBytes: 128,
      contentPreview: "# WS1",
      contentTruncated: false,
    };
    const ws2Skill = {
      name: "ws2-only-skill",
      relPath: ".agents/skills/ws2-only-skill/SKILL.md",
      dirRelPath: ".agents/skills/ws2-only-skill",
      description: "仅属于实验仓库",
      trusted: false,
      tampered: false,
      sha256: "sha_ws2",
      trustedSha256: null,
      allowedTools: [],
      auxiliaryFiles: [],
      sizeBytes: 256,
      contentPreview: "# WS2",
      contentTruncated: false,
    };

    let resolveWs2!: (items: typeof ws2Skill[]) => void;
    const ws2Pending = new Promise<typeof ws2Skill[]>((resolve) => {
      resolveWs2 = resolve;
    });

    const trustWorkspaceProjectSkill = vi.fn();
    const mockClient = {
      listSkills: vi.fn().mockResolvedValue({ summaries: [] }),
      listBundledSkills: vi.fn().mockResolvedValue([]),
      listWorkspaces: vi.fn().mockResolvedValue([
        { id: "ws-1", name: "主仓库", path: "/repo/main" },
        { id: "ws-2", name: "实验仓库", path: "/repo/lab" },
      ]),
      getWorkspaceProjectSkills: vi
        .fn()
        .mockImplementation((wsId: string) =>
          wsId === "ws-1" ? Promise.resolve([ws1Skill]) : ws2Pending,
        ),
      listUnifiedSkillsCatalog: vi.fn().mockResolvedValue([]),
      trustWorkspaceProjectSkill,
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: mockClient, activeNodeId: "node-win" });
    render(<SkillsSection createSignal={0} />);

    await waitFor(() => expect(screen.getAllByText("ws1-only-skill").length).toBeGreaterThan(0));

    fireEvent.click(screen.getByLabelText("项目技能工作区"));
    fireEvent.click(screen.getByRole("option", { name: /实验仓库/ }));

    expect(screen.getByText("项目技能（0）")).toBeInTheDocument();
    expect(screen.queryByText("ws1-only-skill")).not.toBeInTheDocument();
    expect(trustWorkspaceProjectSkill).not.toHaveBeenCalled();

    resolveWs2([ws2Skill]);
    await waitFor(() => expect(screen.getByText("项目技能（1）")).toBeInTheDocument());
    expect(screen.getAllByText("ws2-only-skill").length).toBeGreaterThan(0);
    expect(screen.queryByText("ws1-only-skill")).not.toBeInTheDocument();
  });

  it("SessionCheckpointsDialog 展示快照并在二次确认后触发回滚", async () => {
    const onRefresh = vi.fn();
    const mockClient = {
      restoreSessionCheckpoint: vi.fn().mockResolvedValue({
        restoredCheckpointId: "cp-1",
        safetyCheckpointId: "cp-safe",
        restoredFiles: 3,
        removedFiles: 1,
      }),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: mockClient });

    render(
      <SessionCheckpointsDialog
        open
        onClose={() => {}}
        sessionId="s-1"
        loading={false}
        onRefresh={onRefresh}
        checkpoints={[
          {
            id: "cp-1",
            sessionId: "s-1",
            workspaceId: "ws-1",
            workspaceRoot: "D:/repo",
            step: 2,
            triggerTool: "workenv_write_file",
            label: "写入 main.ts 前快照",
            commitHash: "abc123456789",
            treeHash: "tree999",
            fileCount: 12,
            createdAt: Date.now(),
          },
        ]}
      />,
    );

    expect(screen.getByText("写入 main.ts 前快照")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "回滚到此" }));
    await waitFor(() => expect(screen.getByText("回滚工作区到此代码快照？")).toBeInTheDocument());
    fireEvent.click(screen.getByRole("button", { name: "确认回滚" }));
    await waitFor(() =>
      expect(mockClient.restoreSessionCheckpoint).toHaveBeenCalledWith("s-1", "cp-1"),
    );
    expect(onRefresh).toHaveBeenCalled();
  });

  it("traceModel 友好解析 turn/doom_loop 与 doom_loop_tripped 终止原因", () => {
    const turns = buildTraceTurns([
      { seq: 1, ts: 1000, type: "turn/start", payload: { model: "gpt-5" } },
      {
        seq: 2,
        ts: 1200,
        type: "turn/doom_loop",
        payload: { step: 4, action: "nudge", reason: "重复调用 workenv_read_file" },
      },
      {
        seq: 3,
        ts: 1500,
        type: "turn/doom_loop",
        payload: { step: 5, action: "break", reason: "连续 2 次命中死循环" },
      },
      { seq: 4, ts: 1600, type: "turn/end", payload: { reason: "doom_loop_tripped" } },
    ]);

    expect(turns).toHaveLength(1);
    expect(turns[0].reason).toBe("死循环已熔断");
    expect(turns[0].spans.map((s) => s.label)).toEqual([
      "死循环预警 · 注入纠偏",
      "死循环熔断 · 强制中止",
    ]);
    expect(turns[0].spans[0].isError).toBe(false);
    expect(turns[0].spans[1].isError).toBe(true);
  });
});
