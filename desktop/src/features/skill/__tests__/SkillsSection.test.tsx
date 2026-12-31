import "@testing-library/jest-dom/vitest";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import type { ProjectSkillStatus } from "@/api/runtimeTypes";
import { ProjectSkillDetailPanel } from "@/features/skill/ProjectSkillDetailPanel";
import { SkillsSection } from "@/features/skill/SkillsSection";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

function makeSkill(overrides: Partial<ProjectSkillStatus> = {}): ProjectSkillStatus {
  return {
    name: "audit-demo",
    relPath: ".agents/skills/audit-demo/SKILL.md",
    dirRelPath: ".agents/skills/audit-demo",
    description: "Audit demo",
    trusted: false,
    tampered: false,
    sha256: "sha256_demo_1234",
    trustedSha256: null,
    allowedTools: [],
    auxiliaryFiles: [],
    sizeBytes: 128,
    contentPreview: "# Demo",
    contentTruncated: false,
    ...overrides,
  };
}

describe("SkillsSection error surfacing and ProjectSkillDetailPanel guards", () => {
  beforeEach(() => {
    useNodeStore.setState({
      client: null,
      activeNodeId: "node-local",
      status: "connected",
    });
    useChatStore.setState({ activeWorkspaceId: "ws-1" });
  });

  it("surfaces listWorkspaces and getWorkspaceProjectSkills errors in StatusBanner", async () => {
    const mockClient = {
      listSkills: vi.fn().mockResolvedValue({ summaries: [], errorMessage: null }),
      listBundledSkills: vi.fn().mockResolvedValue([]),
      listWorkspaces: vi.fn().mockRejectedValueOnce(new Error("workspaces 500")),
      listUnifiedSkillsCatalog: vi.fn().mockResolvedValue([]),
      getWorkspaceProjectSkills: vi.fn().mockRejectedValueOnce(new Error("project skills 403")),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: mockClient });

    const { rerender } = render(<SkillsSection createSignal={0} />);
    await waitFor(() =>
      expect(screen.getByText(/工作区列表加载失败：workspaces 500/)).toBeInTheDocument(),
    );

    const mockClient2 = {
      listSkills: vi.fn().mockResolvedValue({ summaries: [], errorMessage: null }),
      listBundledSkills: vi.fn().mockResolvedValue([]),
      listWorkspaces: vi.fn().mockResolvedValueOnce([{ id: "ws-1", name: "Main", path: "/repo" }]),
      listUnifiedSkillsCatalog: vi.fn().mockResolvedValue([]),
      getWorkspaceProjectSkills: vi.fn().mockRejectedValueOnce(new Error("project skills 403")),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: mockClient2 });
    rerender(<SkillsSection createSignal={0} />);
    await waitFor(() =>
      expect(screen.getByText(/项目技能加载失败：project skills 403/)).toBeInTheDocument(),
    );
  });

  it("disables trust button when sha256 is empty and reports error when res.ok is false", async () => {
    const onChanged = vi.fn();
    const onError = vi.fn();
    const trustWorkspaceProjectSkill = vi.fn().mockResolvedValueOnce({
      ok: false,
      path: ".agents/skills/audit-demo/SKILL.md",
      sha256: "sha256_demo_1234",
      status: { ...makeSkill(), trusted: true },
    });
    useNodeStore.setState({
      client: { trustWorkspaceProjectSkill } as unknown as MioBackendClient,
    });

    const { rerender } = render(
      <ProjectSkillDetailPanel
        skill={makeSkill({ sha256: "", tampered: true })}
        workspaceId="ws-1"
        onChanged={onChanged}
        onError={onError}
      />,
    );
    expect(screen.getByRole("button", { name: "信任此技能" })).toBeDisabled();
    expect(screen.getByText(/无法校验整包指纹/)).toBeInTheDocument();

    rerender(
      <ProjectSkillDetailPanel
        skill={makeSkill()}
        workspaceId="ws-1"
        onChanged={onChanged}
        onError={onError}
      />,
    );
    fireEvent.click(screen.getByRole("button", { name: "信任此技能" }));
    await waitFor(() =>
      expect(onError).toHaveBeenCalledWith("信任项目技能「audit-demo」失败"),
    );
    expect(onChanged).not.toHaveBeenCalled();
  });

  it("rejects ok=true with null/untrusted status, passes revoked status optimistically, and supports inline file inspection", async () => {
    const onChanged = vi.fn();
    const onError = vi.fn();
    const trustWorkspaceProjectSkill = vi
      .fn()
      .mockResolvedValueOnce({
        ok: true,
        path: ".agents/skills/audit-demo/SKILL.md",
        sha256: "sha256_demo_1234",
        status: null,
      })
      .mockResolvedValueOnce({
        ok: true,
        path: ".agents/skills/audit-demo/SKILL.md",
        sha256: "sha256_demo_1234",
        status: { ...makeSkill(), trusted: false, tampered: true },
      });
    const revokeWorkspaceProjectSkill = vi.fn().mockResolvedValueOnce(true);
    const readWorkspaceProjectSkillFile = vi.fn().mockResolvedValueOnce({
      file: "scripts/run.sh",
      content: "echo DETAIL_AUX_MARKER",
      sizeBytes: 22,
      sha256: "sha_run",
    });

    useNodeStore.setState({
      client: {
        trustWorkspaceProjectSkill,
        revokeWorkspaceProjectSkill,
        readWorkspaceProjectSkillFile,
      } as unknown as MioBackendClient,
    });

    const { rerender } = render(
      <ProjectSkillDetailPanel
        skill={makeSkill({ auxiliaryFiles: ["scripts/run.sh"] })}
        workspaceId="ws-1"
        onChanged={onChanged}
        onError={onError}
      />,
    );

    // Inline aux file inspection
    fireEvent.click(screen.getByRole("button", { name: /scripts\/run\.sh/ }));
    await waitFor(() => expect(screen.getByText(/DETAIL_AUX_MARKER/)).toBeInTheDocument());

    // ok=true with status=null MUST call onError and NOT onChanged
    fireEvent.click(screen.getByRole("button", { name: "信任此技能" }));
    await waitFor(() => expect(onError).toHaveBeenCalledTimes(1));
    expect(onChanged).not.toHaveBeenCalled();

    // ok=true with status.trusted=false MUST call onError and NOT onChanged
    fireEvent.click(screen.getByRole("button", { name: "信任此技能" }));
    await waitFor(() => expect(onError).toHaveBeenCalledTimes(2));
    expect(onChanged).not.toHaveBeenCalled();

    // Revoke MUST pass optimistic untrusted status to onChanged so panel never gets stuck on "已信任"
    rerender(
      <ProjectSkillDetailPanel
        skill={makeSkill({ trusted: true, trustedSha256: "sha256_demo_1234" })}
        workspaceId="ws-1"
        onChanged={onChanged}
        onError={onError}
      />,
    );
    fireEvent.click(screen.getByRole("button", { name: "撤销信任" }));
    await waitFor(() => expect(onChanged).toHaveBeenCalledTimes(1));
    expect(onChanged.mock.calls[0][1]).toMatchObject({
      relPath: ".agents/skills/audit-demo/SKILL.md",
      trusted: false,
      tampered: false,
      trustedSha256: null,
    });
  });

  it("tracks updated activeWorkspaceId when mounted and switches project skills without stale closure", async () => {
    const ws1Skill = makeSkill({ name: "ws1-only", relPath: ".agents/skills/ws1-only/SKILL.md" });
    const ws2Skill = makeSkill({ name: "ws2-only", relPath: ".agents/skills/ws2-only/SKILL.md" });
    const getWorkspaceProjectSkills = vi.fn().mockImplementation(async (wsId: string) =>
      wsId === "ws-2" ? [ws2Skill] : [ws1Skill],
    );
    const mockClient = {
      listSkills: vi.fn().mockResolvedValue({ summaries: [], errorMessage: null }),
      listBundledSkills: vi.fn().mockResolvedValue([]),
      listWorkspaces: vi.fn().mockResolvedValue([
        { id: "ws-1", name: "WS1", path: "/r1" },
        { id: "ws-2", name: "WS2", path: "/r2" },
      ]),
      listUnifiedSkillsCatalog: vi.fn().mockResolvedValue([]),
      getWorkspaceProjectSkills,
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: mockClient });
    useChatStore.setState({ activeWorkspaceId: "ws-1" });

    render(<SkillsSection createSignal={0} />);
    await waitFor(() => expect(screen.getAllByText("ws1-only").length).toBeGreaterThan(0));

    // Switch active workspace in chat store while SkillsSection stays mounted
    useChatStore.setState({ activeWorkspaceId: "ws-2" });
    await waitFor(() => expect(getWorkspaceProjectSkills).toHaveBeenCalledWith("ws-2"));
    await waitFor(() => expect(screen.getAllByText("ws2-only").length).toBeGreaterThan(0));
  });
});
