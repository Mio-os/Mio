import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { InstalledPlugin, ToolCatalogItem, ToolSettings } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { ModelInfo, Provider } from "@/api/types";
import { SessionAutomationTab } from "@/features/chat/composer/sessionConfig/SessionAutomationTab";
import { SessionMemoryTab } from "@/features/chat/composer/sessionConfig/SessionMemoryTab";
import { ProvidersSection } from "@/features/provider/ProvidersSection";
import { LocalToolsCatalogPanel } from "@/features/tools/LocalToolsCatalogPanel";
import { PluginConfigPanel } from "@/features/tools/PluginConfigPanel";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";

function deferred<T>() {
  let resolve!: (v: T) => void;
  let reject!: (err: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function makeProvider(id: string, name: string, apiKey: string): Provider {
  return {
    id,
    name,
    type: "OpenAI",
    baseUrl: "https://api.openai.com/v1",
    apiKey,
    path: "",
    enabled: true,
    kind: "MODEL",
    thinkingPassback: true,
    protocolConfig: "",
  };
}

function makeModel(id: string, providerId: string): ModelInfo {
  return {
    id,
    wireId: "gpt-4o",
    name: "GPT-4o",
    providerId,
    providerName: "NodeA OpenAI",
    type: "CHAT",
    inputModalities: ["TEXT"],
    outputModalities: ["TEXT"],
    contextTokens: 128000,
    capabilityConfig: "",
  };
}

function makePlugin(id: string): InstalledPlugin {
  return {
    enabled: true,
    manifest: {
      id,
      name: `Plugin ${id}`,
      version: "1.0.0",
      description: "",
      settings: [
        {
          key: "api_secret",
          label: "API Secret",
          type: "secret",
        },
      ],
    },
    parsedSettings: [
      {
        key: "api_secret",
        label: "API Secret",
        type: "secret",
      },
    ],
  } as unknown as InstalledPlugin;
}

const VERCEL_CATALOG: ToolCatalogItem[] = [
  {
    name: "vercel_search",
    description: "Vercel Gateway Search",
    groupId: "vercel_gateway",
  } as unknown as ToolCatalogItem,
];

beforeEach(() => {
  vi.clearAllMocks();
  usePageCacheStore.getState().switchNode("node-a");
  useChatStore.setState({
    providers: [],
    models: [],
    workspaces: [],
    sessions: [],
    assistants: [],
    activeSessionId: null,
    selectedModelId: null,
  });
});

afterEach(() => {
  cleanup();
  useNodeStore.setState({ client: null, activeNodeId: "", serverInfo: null });
});

describe("Slice 24: Desktop multi-node secret & state isolation", () => {
  it("ProvidersSection clears Node A draft/apiKey immediately when switching to empty Node B and ignores late Node A response", async () => {
    const provA = makeProvider("prov-a", "NodeA OpenAI", "sk-secret-node-a-999");
    const modelA = makeModel("m-a", "prov-a");
    const lateProvidersA = deferred<Provider[]>();
    const lateModelsA = deferred<ModelInfo[]>();

    let callCountA = 0;
    const clientA = {
      listProviders: vi.fn().mockImplementation(() => {
        callCountA += 1;
        return callCountA === 1 ? Promise.resolve([provA]) : lateProvidersA.promise;
      }),
      listModels: vi.fn().mockImplementation(() => {
        return callCountA === 1 ? Promise.resolve([modelA]) : lateModelsA.promise;
      }),
    } as unknown as MioBackendClient;

    const clientB = {
      listProviders: vi.fn().mockResolvedValue([]),
      listModels: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: clientA, activeNodeId: "node-a" });
    render(<ProvidersSection createSignal={0} />);

    // Node A provider & secret apiKey loaded
    await screen.findByDisplayValue("NodeA OpenAI");
    expect(screen.getByDisplayValue("sk-secret-node-a-999")).toBeInTheDocument();

    // Trigger an in-flight Node A reload via scope revision bump, then immediately switch to Node B
    act(() => {
      usePageCacheStore.getState().bumpScope("providers");
    });
    act(() => {
      usePageCacheStore.getState().switchNode("node-b");
      useNodeStore.setState({ client: clientB, activeNodeId: "node-b" });
    });

    await waitFor(() => {
      expect(screen.queryByDisplayValue("sk-secret-node-a-999")).not.toBeInTheDocument();
      expect(screen.queryByDisplayValue("NodeA OpenAI")).not.toBeInTheDocument();
    });

    // Resolve stale Node A reload after switch — must NOT repopulate UI or chatStore
    await act(async () => {
      lateProvidersA.resolve([provA]);
      lateModelsA.resolve([modelA]);
      await Promise.resolve();
    });

    expect(screen.queryByDisplayValue("sk-secret-node-a-999")).not.toBeInTheDocument();
    expect(useChatStore.getState().providers).toEqual([]);
  });

  it("LocalToolsCatalogPanel clears Node A secrets when switching to Node B and surfaces load errors instead of keeping stale secrets", async () => {
    const settingsA: ToolSettings = {
      vercelGatewayApiKey: "vck-node-a-secret",
      hanimeCookie: "cf_clearance=node-a-cookie",
    } as ToolSettings;

    const clientA = {
      getToolDescriptions: vi.fn().mockResolvedValue({ vercel_search: "Node A custom desc" }),
      getToolSettings: vi.fn().mockResolvedValue(settingsA),
    } as unknown as MioBackendClient;

    const clientB = {
      getToolDescriptions: vi.fn().mockRejectedValue(new Error("node B tools unreachable")),
      getToolSettings: vi.fn().mockRejectedValue(new Error("node B tools unreachable")),
    } as unknown as MioBackendClient;

    useNodeStore.setState({ client: clientA, activeNodeId: "node-a" });
    render(<LocalToolsCatalogPanel catalog={VERCEL_CATALOG} />);

    // Select Vercel Gateway group to inspect secret input
    const vercelRow = await screen.findByText(/Vercel/i);
    fireEvent.click(vercelRow);
    await screen.findByDisplayValue("vck-node-a-secret");

    // Switch to Node B whose fetch fails
    act(() => {
      usePageCacheStore.getState().switchNode("node-b");
      useNodeStore.setState({ client: clientB, activeNodeId: "node-b" });
    });

    // Node A secret must be cleared immediately and Node B error must be shown
    await waitFor(() => {
      expect(screen.queryByDisplayValue("vck-node-a-secret")).not.toBeInTheDocument();
    });
    expect(await screen.findByText(/node B tools unreachable/)).toBeInTheDocument();
  });

  it("PluginConfigPanel clears previous node/plugin secret values immediately while new node config is pending", async () => {
    const pendingB = deferred<Record<string, string>>();
    const clientA = {
      getPluginConfig: vi.fn().mockResolvedValue({ api_secret: "plug-secret-node-a" }),
    } as unknown as MioBackendClient;
    const clientB = {
      getPluginConfig: vi.fn().mockReturnValue(pendingB.promise),
    } as unknown as MioBackendClient;

    const onNotice = vi.fn();
    const onError = vi.fn();
    const plugin = makePlugin("demo-plugin");

    useNodeStore.setState({ client: clientA, activeNodeId: "node-a" });
    render(<PluginConfigPanel plugin={plugin} onNotice={onNotice} onError={onError} />);

    await screen.findByDisplayValue("plug-secret-node-a");

    // Switch to Node B (whose getPluginConfig is still pending)
    act(() => {
      useNodeStore.setState({ client: clientB, activeNodeId: "node-b" });
    });

    // Node A's secret must NOT linger on screen while Node B is loading
    await waitFor(() => {
      expect(screen.queryByDisplayValue("plug-secret-node-a")).not.toBeInTheDocument();
    });

    await act(async () => {
      pendingB.resolve({ api_secret: "plug-secret-node-b" });
      await Promise.resolve();
    });

    expect(await screen.findByDisplayValue("plug-secret-node-b")).toBeInTheDocument();
  });

  it("SessionMemoryTab and SessionAutomationTab drop stale Node A responses after switching to Node B", async () => {
    const slowMemA = deferred<{ category: string; name: string; content: string }[]>();
    const slowAutoA = deferred<{ id: string; title: string; kind: string; enabled: boolean; triggers: []; anchorType: string; anchorId: string }[]>();
    const clientA = {
      listMemoryFiles: vi.fn().mockReturnValue(slowMemA.promise),
      listPresets: vi.fn().mockResolvedValue([]),
      listAutomations: vi.fn().mockReturnValue(slowAutoA.promise),
    } as unknown as MioBackendClient;
    const clientB = {
      listMemoryFiles: vi.fn().mockResolvedValue([]),
      listPresets: vi.fn().mockResolvedValue([]),
      listAutomations: vi.fn().mockResolvedValue([]),
    } as unknown as MioBackendClient;

    const onStatus = vi.fn();
    useNodeStore.setState({ client: clientA, activeNodeId: "node-a" });
    render(
      <>
        <SessionMemoryTab workspaceId="ws-1" workspaceName="WS1" onStatus={onStatus} />
        <SessionAutomationTab onStatus={onStatus} />
      </>,
    );

    act(() => {
      useNodeStore.setState({ client: clientB, activeNodeId: "node-b" });
    });

    await act(async () => {
      slowMemA.resolve([{ category: "PROFILE", name: "node-a-only.md", content: "secret" }]);
      slowAutoA.resolve([
        {
          id: "auto-a",
          title: "NodeA Secret Task",
          kind: "USER",
          enabled: true,
          triggers: [],
          anchorType: "GLOBAL",
          anchorId: "",
        },
      ]);
      await Promise.resolve();
    });

    await waitFor(() => {
      expect(screen.queryByText("node-a-only.md")).not.toBeInTheDocument();
      expect(screen.queryByText("NodeA Secret Task")).not.toBeInTheDocument();
    });
  });
});
