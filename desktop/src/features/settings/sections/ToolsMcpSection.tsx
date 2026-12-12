import { useEffect, useState } from "react";
import type { ToolCatalogItem } from "@/api/configTypes";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";
import { useNodeStore } from "@/store/nodeStore";
import { LocalToolsCatalogPanel } from "./LocalToolsCatalogPanel";
import { McpServersPanel } from "./McpServersPanel";
import { WebSearchPanel } from "./WebSearchPanel";

interface ToolsMcpSectionProps {
  mode: "mcp" | "catalog" | "search";
  createSignal: number;
}

/**
 * 工具与 MCP 子页簇：由左侧树形二级展开拆为 MCP 服务 / 本地工具目录 / 联网搜索。
 */
export function ToolsMcpSection({ mode, createSignal }: ToolsMcpSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [catalog, setCatalog] = useState<ToolCatalogItem[]>([]);

  async function reloadCatalog() {
    if (!client) return;
    setCatalog(await client.listToolCatalog().catch(() => []));
  }

  useEffect(() => {
    if (!client) return;
    void reloadCatalog();
  }, [client]);

  if (!client) return <DisconnectedCard />;

  if (mode === "mcp") {
    return <McpServersPanel createSignal={createSignal} onChanged={() => void reloadCatalog()} />;
  }

  if (mode === "catalog") {
    return <LocalToolsCatalogPanel catalog={catalog} onCatalogChanged={() => void reloadCatalog()} />;
  }

  return <WebSearchPanel createSignal={createSignal} onChanged={() => void reloadCatalog()} />;
}
