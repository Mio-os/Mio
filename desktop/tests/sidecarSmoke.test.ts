import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { useChatStore } from "@/store/chatStore";
import {
  isRealSidecarAvailable,
  startRealSidecar,
  type RealSidecarInstance,
} from "./helpers/sidecarHarness";

const describeIfSidecar = isRealSidecarAvailable() ? describe : describe.skip;

describeIfSidecar("真实 Rust Sidecar 端到端联调冒烟", () => {
  let sidecar: RealSidecarInstance;

  beforeAll(async () => {
    sidecar = await startRealSidecar();
  });

  afterAll(async () => {
    if (sidecar) await sidecar.stop();
  });

  it("健康检查、节点能力与首次冷启动播种 1:1 对齐", async () => {
    const health = await sidecar.client.health();
    expect(health.ok).toBe(true);

    const info = await sidecar.client.info();
    expect(info.name).toBe("DesktopTestNode");
    expect(info.capabilities).toContain("core.chat");
    expect(info.capabilities).toContain("observability.flow");

    const presets = await sidecar.client.listPresets();
    const presetIds = presets.map((p) => p.id);
    expect(presetIds).toContain("builtin_default");
    expect(presetIds).toContain("builtin_zcode");
    expect(presetIds).toContain("builtin_memory");

    const usage = await sidecar.client.getUsageStats();
    expect(usage.today.promptTokens).toBe(0);
    expect(Array.isArray(usage.dailySeries)).toBe(true);
  });

  it("空白新对话修改配置直接写全局默认，绝不偷偷创建空会话", async () => {
    const beforeSessions = await sidecar.client.listSessions();
    useChatStore.getState().resetForNodeSwitch();
    await useChatStore.getState().hydrateFromClient(sidecar.client);
    useChatStore.getState().startNewChat();
    expect(useChatStore.getState().activeSessionId).toBeNull();

    const saved = await useChatStore
      .getState()
      .updateSessionConfig(sidecar.client, { localTools: ["workenv", "search"] });
    expect(saved?.localTools).toEqual(["workenv", "search"]);

    const afterSessions = await sidecar.client.listSessions();
    expect(afterSessions.length).toBe(beforeSessions.length);

    const globalCfg = await sidecar.client.getGlobalConfig();
    expect(globalCfg.localTools).toEqual(["workenv", "search"]);
  });
});
