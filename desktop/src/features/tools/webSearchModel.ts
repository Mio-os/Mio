import type {
  WebSearchConnection,
  WebSearchEngine,
  WebSearchServiceConfig,
} from "@/api/configTypes";
import type { SegmentedOption } from "@/designsystem";

export const ENGINE_OPTIONS: { id: WebSearchEngine; label: string }[] = [
  { id: "ZHIPU", label: "智谱搜索 (Zhipu)" },
  { id: "BRAVE", label: "Brave Search" },
  { id: "EXA", label: "Exa Search" },
  { id: "DEEPSEEK", label: "DeepSeek Search" },
  { id: "SEARXNG", label: "SearXNG（自建实例）" },
];

export type SearchDetailTab = "config" | "test";

export const DEFAULT_SEARCH_DETAIL_TABS: readonly SegmentedOption<SearchDetailTab>[] = [
  { value: "config", label: "引擎配置" },
  { value: "test", label: "检索测试" },
];

export function defaultConnection(engine: WebSearchEngine = "ZHIPU"): WebSearchConnection {
  return { engine, apiKey: "", instanceUrl: "", zhipuEngine: "search_pro" };
}

export function normalizeService(svc: WebSearchServiceConfig): WebSearchServiceConfig {
  return {
    ...svc,
    connection: {
      engine: (svc.connection?.engine as WebSearchEngine) || "ZHIPU",
      apiKey: svc.connection?.apiKey ?? "",
      instanceUrl: svc.connection?.instanceUrl ?? "",
      zhipuEngine: svc.connection?.zhipuEngine || "search_pro",
    },
  };
}
