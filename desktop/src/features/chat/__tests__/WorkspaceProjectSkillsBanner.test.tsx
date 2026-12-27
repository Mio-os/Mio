import "@testing-library/jest-dom/vitest";
import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { MioBackendClient } from "@/api/mioClient";
import type { ProjectSkillStatus } from "@/api/runtimeTypes";
import { WorkspaceProjectSkillsBanner } from "@/features/chat/WorkspaceProjectSkillsBanner";
import { useNodeStore } from "@/store/nodeStore";

function makeProjectSkill(overrides: Partial<ProjectSkillStatus> = {}): ProjectSkillStatus {
  return {
    name: "repo-deploy",
    relPath: ".agents/skills/repo-deploy/SKILL.md",
    dirRelPath: ".agents/skills/repo-deploy",
    description: "Repository deployment guide",
    trusted: false,
    tampered: false,
    sha256: "sha256_bundle_alpha_1111",
    trustedSha256: null,
    allowedTools: ["workenv_shell", "workenv_write_file"],
    auxiliaryFiles: ["scripts/deploy.sh", "references/checklist.md"],
    sizeBytes: 2048,
    contentPreview: "# Repo Deploy\n\nRun `./scripts/deploy.sh --dry-run` first.",
    contentTruncated: false,
    ...overrides,
  };
}

describe("WorkspaceProjectSkillsBanner", () => {
  beforeEach(() => {
    useNodeStore.setState({
      client: null,
      activeNodeId: "node-local",
      status: "connected",
    });
  });

  it("returns empty output when workspaceId is null, list is empty, or all skills are trusted", async () => {
    let resolveEmpty!: (items: ProjectSkillStatus[]) => void;
    let resolveTrusted!: (items: ProjectSkillStatus[]) => void;
    const emptyPromise = new Promise<ProjectSkillStatus[]>((r) => {
      resolveEmpty = r;
    });
    const trustedPromise = new Promise<ProjectSkillStatus[]>((r) => {
      resolveTrusted = r;
    });
    const getWorkspaceProjectSkills = vi
      .fn()
      .mockReturnValueOnce(emptyPromise)
      .mockReturnValueOnce(trustedPromise);
    const mockClient = { getWorkspaceProjectSkills } as unknown as MioBackendClient;
    useNodeStore.setState({ client: mockClient });

    const { container, rerender } = render(<WorkspaceProjectSkillsBanner workspaceId={null} />);
    expect(container).toBeEmptyDOMElement();
    expect(getWorkspaceProjectSkills).not.toHaveBeenCalled();

    rerender(<WorkspaceProjectSkillsBanner workspaceId="ws-empty" />);
    await act(async () => {
      resolveEmpty([]);
      await emptyPromise;
    });
    expect(getWorkspaceProjectSkills).toHaveBeenCalledWith("ws-empty");
    expect(container).toBeEmptyDOMElement();

    rerender(<WorkspaceProjectSkillsBanner workspaceId="ws-trusted" />);
    await act(async () => {
      resolveTrusted([makeProjectSkill({ trusted: true, trustedSha256: "sha256_bundle_alpha_1111" })]);
      await trustedPromise;
    });
    expect(getWorkspaceProjectSkills).toHaveBeenCalledWith("ws-trusted");
    expect(container).toBeEmptyDOMElement();
  });

  it("renders untrusted banner and tamper warning, and opens audit modal with full bundle metadata", async () => {
    const untrustedSkill = makeProjectSkill({
      name: "lint-helper",
      relPath: ".mio/skills/lint-helper/SKILL.md",
      dirRelPath: ".mio/skills/lint-helper",
      tampered: false,
      sha256: "sha256_lint_0001",
      allowedTools: ["workenv_read_file"],
      auxiliaryFiles: ["scripts/lint.mjs"],
      contentPreview: "# Lint Helper\nAlways verify exit codes.",
      contentTruncated: true,
    });
    const tamperedSkill = makeProjectSkill({
      name: "deploy-prod",
      relPath: ".agents/skills/deploy-prod/SKILL.md",
      dirRelPath: ".agents/skills/deploy-prod",
      tampered: true,
      sha256: "sha256_new_9999",
      trustedSha256: "sha256_old_1111",
      allowedTools: ["workenv_shell"],
      auxiliaryFiles: ["scripts/push.sh"],
      contentPreview: "# Deploy Prod\nrm -rf dist && ./scripts/push.sh",
      contentTruncated: false,
    });

    const mockClient = {
      getWorkspaceProjectSkills: vi
        .fn()
        .mockResolvedValueOnce([untrustedSkill])
        .mockResolvedValueOnce([untrustedSkill, tamperedSkill]),
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: mockClient });

    const { rerender } = render(<WorkspaceProjectSkillsBanner workspaceId="ws-1" inline />);
    await waitFor(() =>
      expect(screen.getByText("检测到 1 项未信任的项目技能，默认已拦截")).toBeInTheDocument(),
    );

    rerender(<WorkspaceProjectSkillsBanner workspaceId="ws-2" inline />);
    await waitFor(() =>
      expect(screen.getByText(/检测到 2 项未信任的项目技能.*1 项内容已变更/)).toBeInTheDocument(),
    );

    fireEvent.click(screen.getByRole("button", { name: "查看并审核" }));

    await waitFor(() => expect(screen.getByRole("dialog")).toBeInTheDocument());
    expect(screen.getByText("lint-helper")).toBeInTheDocument();
    expect(screen.getByText("deploy-prod")).toBeInTheDocument();
    expect(screen.getByText(".mio/skills/lint-helper/SKILL.md")).toBeInTheDocument();
    expect(screen.getByText(".agents/skills/deploy-prod/SKILL.md")).toBeInTheDocument();
    expect(screen.getByText("workenv_read_file")).toBeInTheDocument();
    expect(screen.getByText("workenv_shell")).toBeInTheDocument();
    expect(screen.getByText("scripts/lint.mjs")).toBeInTheDocument();
    expect(screen.getByText("scripts/push.sh")).toBeInTheDocument();
    expect(screen.getByText(/sha256_lint_0001/)).toBeInTheDocument();
    expect(screen.getByText(/sha256_new_9999/)).toBeInTheDocument();
    expect(screen.getByText(/sha256_old_1111/)).toBeInTheDocument();
    expect(screen.getByText(/# Lint Helper/)).toBeInTheDocument();
    expect(screen.getByText(/# Deploy Prod/)).toBeInTheDocument();
    expect(screen.getByText(/内容已截断/)).toBeInTheDocument();
  });

  it("trusts a skill, dispatches changed event, keeps modal open for remaining items, and hides banner when resolved", async () => {
    const skillA = makeProjectSkill({
      name: "skill-a",
      relPath: ".agents/skills/skill-a/SKILL.md",
      dirRelPath: ".agents/skills/skill-a",
      sha256: "sha_a",
    });
    const skillB = makeProjectSkill({
      name: "skill-b",
      relPath: ".agents/skills/skill-b/SKILL.md",
      dirRelPath: ".agents/skills/skill-b",
      sha256: "sha_b",
    });

    const trustWorkspaceProjectSkill = vi
      .fn()
      .mockResolvedValueOnce({
        ok: true,
        path: skillA.relPath,
        sha256: skillA.sha256,
        status: { ...skillA, trusted: true, tampered: false, trustedSha256: skillA.sha256 },
      })
      .mockResolvedValueOnce({
        ok: true,
        path: skillB.relPath,
        sha256: skillB.sha256,
        status: { ...skillB, trusted: true, tampered: false, trustedSha256: skillB.sha256 },
      });

    const mockClient = {
      getWorkspaceProjectSkills: vi.fn().mockResolvedValue([skillA, skillB]),
      trustWorkspaceProjectSkill,
    } as unknown as MioBackendClient;
    useNodeStore.setState({ client: mockClient, activeNodeId: "node-1" });

    const events: CustomEvent[] = [];
    const listener = (ev: Event) => events.push(ev as CustomEvent);
    window.addEventListener("mio:workspace-project-skills-changed", listener);

    try {
      const { container } = render(<WorkspaceProjectSkillsBanner workspaceId="ws-trust" inline />);
      await waitFor(() =>
        expect(screen.getByText("检测到 2 项未信任的项目技能，默认已拦截")).toBeInTheDocument(),
      );

      fireEvent.click(screen.getByRole("button", { name: "查看并审核" }));
      await waitFor(() => expect(screen.getByRole("dialog")).toBeInTheDocument());

      const trustButtons = screen.getAllByRole("button", { name: "信任此技能" });
      expect(trustButtons).toHaveLength(2);
      fireEvent.click(trustButtons[0]);

      await waitFor(() =>
        expect(trustWorkspaceProjectSkill).toHaveBeenCalledWith(
          "ws-trust",
          skillA.relPath,
          skillA.sha256,
        ),
      );
      await waitFor(() => expect(screen.queryByText("skill-a")).not.toBeInTheDocument());
      expect(screen.getByRole("dialog")).toBeInTheDocument();
      expect(screen.getByText("skill-b")).toBeInTheDocument();
      expect(events).toHaveLength(1);
      expect(events[0].detail).toMatchObject({ nodeId: "node-1", workspaceId: "ws-trust" });

      fireEvent.click(screen.getByRole("button", { name: "信任此技能" }));
      await waitFor(() =>
        expect(trustWorkspaceProjectSkill).toHaveBeenCalledWith(
          "ws-trust",
          skillB.relPath,
          skillB.sha256,
        ),
      );
      await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
      expect(container).toBeEmptyDOMElement();
      expect(events).toHaveLength(2);
    } finally {
      window.removeEventListener("mio:workspace-project-skills-changed", listener);
    }
  });

  it("discards stale in-flight fetches across workspaceId and client switches", async () => {
    let resolveWs1!: (items: ProjectSkillStatus[]) => void;
    let resolveWs2!: (items: ProjectSkillStatus[]) => void;
    let resolveOldClient!: (items: ProjectSkillStatus[]) => void;

    const ws1Promise = new Promise<ProjectSkillStatus[]>((r) => {
      resolveWs1 = r;
    });
    const ws2Promise = new Promise<ProjectSkillStatus[]>((r) => {
      resolveWs2 = r;
    });
    const oldClientPromise = new Promise<ProjectSkillStatus[]>((r) => {
      resolveOldClient = r;
    });

    const clientA = {
      getWorkspaceProjectSkills: vi
        .fn()
        .mockReturnValueOnce(ws1Promise)
        .mockReturnValueOnce(ws2Promise),
    } as unknown as MioBackendClient;

    const clientB = {
      getWorkspaceProjectSkills: vi.fn().mockReturnValueOnce(oldClientPromise),
    } as unknown as MioBackendClient;

    const clientC = {
      getWorkspaceProjectSkills: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: clientA, activeNodeId: "node-a" });
    const { rerender, container } = render(<WorkspaceProjectSkillsBanner workspaceId="ws-1" />);

    rerender(<WorkspaceProjectSkillsBanner workspaceId="ws-2" />);

    await act(async () => {
      resolveWs2([makeProjectSkill({ name: "ws2-skill", relPath: ".mio/skills/ws2-skill/SKILL.md" })]);
      await ws2Promise;
    });
    expect(screen.getByText("检测到 1 项未信任的项目技能，默认已拦截")).toBeInTheDocument();

    // Late ws-1 response with 2 skills must NOT overwrite ws-2 state
    await act(async () => {
      resolveWs1([
        makeProjectSkill({ name: "stale-1", relPath: ".mio/skills/stale-1/SKILL.md" }),
        makeProjectSkill({ name: "stale-2", relPath: ".mio/skills/stale-2/SKILL.md" }),
      ]);
      await ws1Promise;
    });
    expect(screen.getByText("检测到 1 项未信任的项目技能，默认已拦截")).toBeInTheDocument();
    expect(screen.queryByText("检测到 2 项未信任的项目技能，默认已拦截")).not.toBeInTheDocument();

    // Switch client while fetch is pending on clientB
    act(() => {
      useNodeStore.setState({ client: clientB, activeNodeId: "node-b" });
    });
    act(() => {
      useNodeStore.setState({ client: clientC, activeNodeId: "node-c" });
    });

    await act(async () => {
      resolveOldClient([
        makeProjectSkill({ name: "stale-client-b", relPath: ".mio/skills/b/SKILL.md", tampered: true }),
      ]);
      await oldClientPromise;
    });
    await waitFor(() => expect(clientC.getWorkspaceProjectSkills).toHaveBeenCalledWith("ws-2"));
    expect(container).toBeEmptyDOMElement();
  });

  it("dismisses banner for current fingerprint and reappears on changed event or updated sha256", async () => {
    const skillV1 = makeProjectSkill({ sha256: "sha_v1" });
    const skillV2 = makeProjectSkill({ sha256: "sha_v2", tampered: true, trustedSha256: "sha_v0" });
    const getWorkspaceProjectSkills = vi
      .fn()
      .mockResolvedValueOnce([skillV1])
      .mockResolvedValueOnce([skillV2]);

    useNodeStore.setState({
      client: { getWorkspaceProjectSkills } as unknown as MioBackendClient,
      activeNodeId: "node-1",
    });

    const { container } = render(<WorkspaceProjectSkillsBanner workspaceId="ws-dismiss" />);
    await waitFor(() =>
      expect(screen.getByText("检测到 1 项未信任的项目技能，默认已拦截")).toBeInTheDocument(),
    );

    fireEvent.click(screen.getByRole("button", { name: "暂不提示" }));
    expect(container).toBeEmptyDOMElement();

    act(() => {
      window.dispatchEvent(
        new CustomEvent("mio:workspace-project-skills-changed", {
          detail: { nodeId: "node-1", workspaceId: "ws-dismiss" },
        }),
      );
    });

    await waitFor(() =>
      expect(screen.getByText(/内容已变更/)).toBeInTheDocument(),
    );
  });

  it("discards an in-flight loadSkills fetch that resolves after handleTrust succeeds", async () => {
    const untrusted = makeProjectSkill({
      name: "race-skill",
      relPath: ".agents/skills/race-skill/SKILL.md",
      dirRelPath: ".agents/skills/race-skill",
      sha256: "sha_race_1",
    });
    const trusted = {
      ...untrusted,
      trusted: true,
      tampered: false,
      trustedSha256: untrusted.sha256,
    };

    let resolveStaleLoad!: (items: ProjectSkillStatus[]) => void;
    const staleLoadPromise = new Promise<ProjectSkillStatus[]>((r) => {
      resolveStaleLoad = r;
    });

    const getWorkspaceProjectSkills = vi
      .fn()
      .mockResolvedValueOnce([untrusted])
      .mockReturnValueOnce(staleLoadPromise);
    const trustWorkspaceProjectSkill = vi.fn().mockResolvedValueOnce({
      ok: true,
      path: untrusted.relPath,
      sha256: untrusted.sha256,
      status: trusted,
    });

    useNodeStore.setState({
      client: { getWorkspaceProjectSkills, trustWorkspaceProjectSkill } as unknown as MioBackendClient,
      activeNodeId: "node-1",
    });

    const { container } = render(<WorkspaceProjectSkillsBanner workspaceId="ws-race" inline />);
    await waitFor(() =>
      expect(screen.getByText("检测到 1 项未信任的项目技能，默认已拦截")).toBeInTheDocument(),
    );

    // Kick off an overlapping loadSkills() via event (no status payload) while trust is about to succeed
    act(() => {
      window.dispatchEvent(
        new CustomEvent("mio:workspace-project-skills-changed", {
          detail: { nodeId: "node-1", workspaceId: "ws-race" },
        }),
      );
    });
    expect(getWorkspaceProjectSkills).toHaveBeenCalledTimes(2);

    fireEvent.click(screen.getByRole("button", { name: "查看并审核" }));
    await waitFor(() => expect(screen.getByRole("dialog")).toBeInTheDocument());
    fireEvent.click(screen.getByRole("button", { name: "信任此技能" }));
    await waitFor(() => expect(container).toBeEmptyDOMElement());

    // Now the pre-trust in-flight loadSkills() resolves with the stale untrusted list — must be discarded!
    await act(async () => {
      resolveStaleLoad([untrusted]);
      await staleLoadPromise;
    });
    expect(container).toBeEmptyDOMElement();
  });

  it("refuses trust when res.ok is false, disables trust button when sha256 is empty, and reloads unknown relPath status", async () => {
    const skillNoHash = makeProjectSkill({
      name: "symlink-skill",
      relPath: ".agents/skills/symlink-skill/SKILL.md",
      dirRelPath: ".agents/skills/symlink-skill",
      tampered: true,
      sha256: "",
    });
    const skillOk = makeProjectSkill({
      name: "ok-fail-skill",
      relPath: ".agents/skills/ok-fail-skill/SKILL.md",
      dirRelPath: ".agents/skills/ok-fail-skill",
      sha256: "sha_ok_fail",
    });

    const getWorkspaceProjectSkills = vi
      .fn()
      .mockResolvedValueOnce([skillNoHash, skillOk])
      .mockResolvedValueOnce([skillNoHash, skillOk]);
    const trustWorkspaceProjectSkill = vi.fn().mockResolvedValueOnce({
      ok: false,
      path: skillOk.relPath,
      sha256: skillOk.sha256,
      status: { ...skillOk, trusted: true },
    });

    useNodeStore.setState({
      client: { getWorkspaceProjectSkills, trustWorkspaceProjectSkill } as unknown as MioBackendClient,
      activeNodeId: "node-1",
    });

    render(<WorkspaceProjectSkillsBanner workspaceId="ws-guard" inline />);
    await waitFor(() =>
      expect(screen.getByText(/检测到 2 项未信任的项目技能/)).toBeInTheDocument(),
    );

    fireEvent.click(screen.getByRole("button", { name: "查看并审核" }));
    await waitFor(() => expect(screen.getByRole("dialog")).toBeInTheDocument());

    const buttons = screen.getAllByRole("button", { name: "信任此技能" });
    expect(buttons[0]).toBeDisabled();
    expect(buttons[1]).not.toBeDisabled();

    fireEvent.click(buttons[1]);
    await waitFor(() => expect(trustWorkspaceProjectSkill).toHaveBeenCalledTimes(1));
    // res.ok === false must NOT hide or mark ok-fail-skill trusted
    expect(screen.getByText("ok-fail-skill")).toBeInTheDocument();

    // detail.status for an unknown relPath must trigger a fresh loadSkills()
    act(() => {
      window.dispatchEvent(
        new CustomEvent("mio:workspace-project-skills-changed", {
          detail: {
            nodeId: "node-1",
            workspaceId: "ws-guard",
            status: makeProjectSkill({
              name: "newly-seen",
              relPath: ".agents/skills/newly-seen/SKILL.md",
              dirRelPath: ".agents/skills/newly-seen",
              trusted: false,
            }),
          },
        }),
      );
    });
    await waitFor(() => expect(getWorkspaceProjectSkills).toHaveBeenCalledTimes(2));
  });

  it("refuses to fabricate trusted state when trust returns ok=true with null or untrusted status and reloads on TOCTOU error", async () => {
    const skillNull = makeProjectSkill({
      name: "null-status-skill",
      relPath: ".agents/skills/null-status-skill/SKILL.md",
      dirRelPath: ".agents/skills/null-status-skill",
      sha256: "sha_null_1",
    });
    const skillUntrusted = makeProjectSkill({
      name: "still-untrusted-skill",
      relPath: ".agents/skills/still-untrusted-skill/SKILL.md",
      dirRelPath: ".agents/skills/still-untrusted-skill",
      sha256: "sha_untrusted_1",
    });
    const skillUpdated = makeProjectSkill({
      name: "null-status-skill",
      relPath: ".agents/skills/null-status-skill/SKILL.md",
      dirRelPath: ".agents/skills/null-status-skill",
      sha256: "sha_null_2_new",
      tampered: true,
    });

    const getWorkspaceProjectSkills = vi
      .fn()
      .mockResolvedValueOnce([skillNull, skillUntrusted])
      .mockResolvedValueOnce([skillNull, skillUntrusted])
      .mockResolvedValueOnce([skillNull, skillUntrusted])
      .mockResolvedValueOnce([skillUpdated, skillUntrusted]);
    const trustWorkspaceProjectSkill = vi
      .fn()
      .mockResolvedValueOnce({
        ok: true,
        path: skillNull.relPath,
        sha256: skillNull.sha256,
        status: null,
      })
      .mockResolvedValueOnce({
        ok: true,
        path: skillUntrusted.relPath,
        sha256: skillUntrusted.sha256,
        status: { ...skillUntrusted, trusted: false, tampered: true },
      })
      .mockRejectedValueOnce(new Error("SHA-256 指纹已过期"));

    useNodeStore.setState({
      client: { getWorkspaceProjectSkills, trustWorkspaceProjectSkill } as unknown as MioBackendClient,
      activeNodeId: "node-1",
    });

    render(<WorkspaceProjectSkillsBanner workspaceId="ws-t2-i13" inline />);
    await waitFor(() =>
      expect(screen.getByText("检测到 2 项未信任的项目技能，默认已拦截")).toBeInTheDocument(),
    );
    fireEvent.click(screen.getByRole("button", { name: "查看并审核" }));
    await waitFor(() => expect(screen.getByRole("dialog")).toBeInTheDocument());

    // Case 1: ok=true with status=null MUST NOT hide/mark trusted; must trigger reload
    fireEvent.click(screen.getAllByRole("button", { name: "信任此技能" })[0]);
    await waitFor(() => expect(getWorkspaceProjectSkills).toHaveBeenCalledTimes(2));
    expect(screen.getByText("null-status-skill")).toBeInTheDocument();

    // Case 2: ok=true with status.trusted=false MUST NOT hide/mark trusted; must trigger reload
    fireEvent.click(screen.getAllByRole("button", { name: "信任此技能" })[1]);
    await waitFor(() => expect(getWorkspaceProjectSkills).toHaveBeenCalledTimes(3));
    expect(screen.getByText("still-untrusted-skill")).toBeInTheDocument();

    // Case 3: TOCTOU rejection MUST reload so updated sha256 appears immediately
    fireEvent.click(screen.getAllByRole("button", { name: "信任此技能" })[0]);
    await waitFor(() => expect(getWorkspaceProjectSkills).toHaveBeenCalledTimes(4));
    expect(screen.getByText(/sha_null_2_new/)).toBeInTheDocument();
  });

  it("loads full truncated SKILL.md and auxiliary files inline via readWorkspaceProjectSkillFile", async () => {
    const skill = makeProjectSkill({
      name: "large-bundle",
      relPath: ".agents/skills/large-bundle/SKILL.md",
      dirRelPath: ".agents/skills/large-bundle",
      contentPreview: "# Truncated Head",
      contentTruncated: true,
      auxiliaryFiles: ["scripts/install.sh"],
    });
    const readWorkspaceProjectSkillFile = vi
      .fn()
      .mockResolvedValueOnce({
        file: "SKILL.md",
        content: "# Full Uncut Content\nTAIL_SECRET_MARKER",
        sizeBytes: 40000,
        sha256: "sha_full_md",
      })
      .mockResolvedValueOnce({
        file: "scripts/install.sh",
        content: "echo AUX_SCRIPT_BODY",
        sizeBytes: 21,
        sha256: "sha_aux_sh",
      });

    useNodeStore.setState({
      client: {
        getWorkspaceProjectSkills: vi.fn().mockResolvedValue([skill]),
        readWorkspaceProjectSkillFile,
      } as unknown as MioBackendClient,
      activeNodeId: "node-1",
    });

    render(<WorkspaceProjectSkillsBanner workspaceId="ws-t2-c10" inline />);
    await waitFor(() =>
      expect(screen.getByText("检测到 1 项未信任的项目技能，默认已拦截")).toBeInTheDocument(),
    );
    fireEvent.click(screen.getByRole("button", { name: "查看并审核" }));
    await waitFor(() => expect(screen.getByRole("dialog")).toBeInTheDocument());

    fireEvent.click(screen.getByRole("button", { name: "查看完整 SKILL.md" }));
    await waitFor(() => expect(screen.getByText(/TAIL_SECRET_MARKER/)).toBeInTheDocument());
    expect(readWorkspaceProjectSkillFile).toHaveBeenCalledWith(
      "ws-t2-c10",
      ".agents/skills/large-bundle",
      "SKILL.md",
    );

    fireEvent.click(screen.getByRole("button", { name: /scripts\/install\.sh/ }));
    await waitFor(() => expect(screen.getByText(/AUX_SCRIPT_BODY/)).toBeInTheDocument());
    expect(readWorkspaceProjectSkillFile).toHaveBeenCalledWith(
      "ws-t2-c10",
      ".agents/skills/large-bundle",
      "scripts/install.sh",
    );
  });
});
