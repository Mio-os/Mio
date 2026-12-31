import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import {
  isRealSidecarAvailable,
  startRealSidecar,
  type RealSidecarInstance,
} from "./helpers/sidecarHarness";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const CONTRACTS_PATH = path.resolve(__dirname, "..", "..", "docs", "specs", "contracts.json");
const describeIfSidecar = isRealSidecarAvailable() ? describe : describe.skip;

describeIfSidecar("桌面端 ↔ 真实最新 Rust Sidecar 跨端契约与脏数据回归", () => {
  let sidecar: RealSidecarInstance;

  beforeAll(async () => {
    sidecar = await startRealSidecar();
  });

  afterAll(async () => {
    if (sidecar) await sidecar.stop();
  });

  it("节点能力与默认限值与权威 contracts.json 100% 一致", async () => {
    const contracts = JSON.parse(fs.readFileSync(CONTRACTS_PATH, "utf8")) as {
      protocolVersion: number;
      nodeCapabilities: { core: string[]; platform: string[] };
      agentLimits: {
        defaultContextWindowTokens: number;
        defaultPrecompactPercent: number;
        defaultTriggerPercent: number;
      };
    };
    const allKnown = new Set([
      ...contracts.nodeCapabilities.core,
      ...contracts.nodeCapabilities.platform,
    ]);

    const info = await sidecar.client.info();
    expect(info.protocolVersion).toBe(contracts.protocolVersion);
    expect(contracts.agentLimits.defaultContextWindowTokens).toBe(162000);
    expect(contracts.agentLimits.defaultPrecompactPercent).toBe(50);
    expect(contracts.agentLimits.defaultTriggerPercent).toBe(75);
    for (const cap of info.capabilities) {
      expect(allKnown.has(cap), `Rust /info 返回未登记能力: ${cap}`).toBe(true);
    }
    expect(info.capabilities).not.toContain("linux_container");

    const globalCfg = await sidecar.client.getGlobalConfig();
    expect(globalCfg.compressPrecompactPercent).toBe(
      contracts.agentLimits.defaultPrecompactPercent,
    );
    expect(globalCfg.compressTriggerPercent).toBe(
      contracts.agentLimits.defaultTriggerPercent,
    );
  });

  it("空库修改全局配置与显式 JSON null 解绑字段绝不 500 或透出原始 null", async () => {
    const saved = await sidecar.client.updateGlobalConfig({
      presetId: "builtin_zcode",
      compressPrecompactPercent: 60,
      sandboxMode: "strict",
      sandboxNetwork: "deny",
      autoCheckpoints: true,
    });
    expect(saved.presetId).toBe("builtin_zcode");
    expect(saved.compressPrecompactPercent).toBe(60);
    expect(saved.sandboxMode).toBe("strict");
    expect(saved.sandboxNetwork).toBe("deny");
    expect(saved.autoCheckpoints).toBe(true);

    // 显式发带 null 的解绑载荷（复现历史跨核 overrides_json null 事故）
    const putResp = await fetch(`${sidecar.baseUrl}/api/v1/config`, {
      method: "PUT",
      headers: {
        Authorization: `Bearer ${sidecar.token}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        presetId: null,
        knowledgeBaseId: null,
        containerId: null,
        chatModelId: null,
        compressPrecompactPercent: 55,
        sandboxMode: "off",
        sandboxNetwork: "inherit",
        autoCheckpoints: false,
      }),
    });
    expect(putResp.status).toBe(200);

    const getResp = await fetch(`${sidecar.baseUrl}/api/v1/config`, {
      headers: { Authorization: `Bearer ${sidecar.token}` },
    });
    expect(getResp.status).toBe(200);
    const raw = (await getResp.json()) as Record<string, unknown>;
    for (const key of ["presetId", "knowledgeBaseId", "containerId", "chatModelId"]) {
      expect(raw[key], `字段 ${key} 不应返回原始 null`).not.toBeNull();
    }
    expect(raw.compressPrecompactPercent).toBe(55);
  });

  it("会话 / 非容器节点 501 契约 / 知识库 / 记忆 CRUD 与标准错误信封全闭环", async () => {
    // 会话 CRUD + 重置配置
    const session = await sidecar.client.createSession();
    await sidecar.client.renameSession(session.id, "契约回归会话");
    const updatedCfg = await sidecar.client.updateSessionConfig(session.id, {
      compressPrecompactPercent: 65,
    });
    expect(updatedCfg.compressPrecompactPercent).toBe(65);
    await sidecar.client.resetSessionConfig(session.id);
    await sidecar.client.deleteSession(session.id);

    // 桌面 Sidecar 非容器节点：POST /api/v1/containers 必须返回 501 NOT_IMPLEMENTED
    const createContainerResp = await fetch(`${sidecar.baseUrl}/api/v1/containers`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${sidecar.token}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ name: "桌面契约容器" }),
    });
    expect(createContainerResp.status).toBe(501);
    const createContainerBody = (await createContainerResp.json()) as { code?: string };
    expect(createContainerBody.code).toBe("NOT_IMPLEMENTED");
    await expect(sidecar.client.createContainer("桌面契约容器")).rejects.toMatchObject({
      status: 501,
      code: "NOT_IMPLEMENTED",
    });

    // 知识库 CRUD
    const kb = await sidecar.client.upsertKnowledgeBase({
      id: "kb-contract-1",
      name: "契约测试知识库",
      description: "wire test",
      embeddingModelId: "",
      rerankModelId: "",
      createdAt: Date.now(),
      updatedAt: Date.now(),
    });
    expect(kb.id).toBe("kb-contract-1");
    expect((await sidecar.client.listKnowledgeBases()).some((k) => k.id === kb.id)).toBe(true);
    await sidecar.client.deleteKnowledgeBase(kb.id);

    // 记忆写/置顶/查/删
    const scope = { type: "GLOBAL" as const, id: "" };
    await sidecar.client.writeMemoryFile(scope, "PROFILE", "contract_note.md", "# 契约测试记忆\n正常落盘");
    await sidecar.client.setMemoryPinned(scope, "PROFILE", "contract_note.md", true);
    const mems = await sidecar.client.listMemoryFiles(scope);
    expect(mems.some((m) => m.name === "contract_note.md" && m.pinned)).toBe(true);
    await sidecar.client.deleteMemoryFile(scope, "PROFILE", "contract_note.md");

    // 标准 401 / 404 错误信封校验
    const unauth = await fetch(`${sidecar.baseUrl}/api/v1/config`, {
      headers: { Authorization: "Bearer invalid-token" },
    });
    expect(unauth.status).toBe(401);
    const unauthBody = (await unauth.json()) as { code?: string };
    expect(unauthBody.code).toBe("UNAUTHORIZED");

    const missing = await fetch(`${sidecar.baseUrl}/api/v1/sessions/nonexistent-contract-id`, {
      headers: { Authorization: `Bearer ${sidecar.token}` },
    });
    expect(missing.status).toBe(404);
    const missingBody = (await missing.json()) as { code?: string };
    expect(missingBody.code).toBe("NOT_FOUND");
  });
});
