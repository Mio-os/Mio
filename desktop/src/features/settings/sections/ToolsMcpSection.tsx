import { useEffect, useState } from "react";
import type {
  McpServer,
  McpTransport,
  PluginListResponse,
  ToolCatalogItem,
  WebSearchSettings,
} from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  FIELD_CLS,
  FieldLabel,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "./SocketGuard";

type ToolTab = "mcp" | "catalog" | "search" | "plugins";
const TAB_OPTIONS: readonly SegmentedOption<ToolTab>[] = [
  { value: "mcp", label: "MCP 服务" },
  { value: "catalog", label: "工具目录" },
  { value: "search", label: "联网搜索" },
  { value: "plugins", label: "插件" },
];

/**
 * 设置分区：工具集合、MCP、联网搜索与插件（直连总插座 `/api/v1/mcp-servers` `/tools/*` `/web-search/*` `/plugins`）。
 */
export function ToolsMcpSection() {
  const client = useNodeStore((s) => s.client);
  const [tab, setTab] = useState<ToolTab>("mcp");
  const [servers, setServers] = useState<McpServer[]>([]);
  const [catalog, setCatalog] = useState<ToolCatalogItem[]>([]);
  const [webSearch, setWebSearch] = useState<WebSearchSettings>({ services: [] });
  const [plugins, setPlugins] = useState<PluginListResponse>({ plugins: [], broken: [] });
  const [newName, setNewName] = useState("");
  const [newTransport, setNewTransport] = useState<McpTransport>("HTTP");
  const [newUrl, setNewUrl] = useState("");
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function reload() {
    if (!client) return;
    const [m, c, w, p] = await Promise.all([
      client.listMcpServers(),
      client.listToolCatalog(),
      client.getWebSearchSettings(),
      client.listPlugins(),
    ]);
    setServers(m);
    setCatalog(c);
    setWebSearch(w);
    setPlugins(p);
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  if (!client) return <DisconnectedCard />;

  async function handleAddMcp() {
    if (!client || !newName.trim() || !newUrl.trim()) return;
    try {
      await client.upsertMcpServer({
        id: `mcp-${Date.now()}`,
        name: newName.trim(),
        transport: newTransport,
        url: newTransport === "STDIO" ? "" : newUrl.trim(),
        command: newTransport === "STDIO" ? newUrl.trim() : "",
        args: [],
        headersJson: "",
        enabled: true,
      });
      setNewName("");
      setNewUrl("");
      await reload();
      setNotice("MCP 服务器已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <SegmentedPill value={tab} options={TAB_OPTIONS} onChange={setTab} size="md" />
      <StatusBanner error={error} notice={notice} />

      {tab === "mcp" && (
        <>
          <EntityCard className="flex flex-col gap-3">
            <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">新增 MCP 服务器</div>
            <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-[1fr_110px_1.5fr_auto]">
              <FieldLabel label="名称">
                <input value={newName} onChange={(e) => setNewName(e.target.value)} className={FIELD_CLS} />
              </FieldLabel>
              <FieldLabel label="协议">
                <select
                  value={newTransport}
                  onChange={(e) => setNewTransport(e.target.value as McpTransport)}
                  className={FIELD_CLS}
                >
                  <option value="HTTP">HTTP</option>
                  <option value="SSE">SSE</option>
                  <option value="STDIO">STDIO</option>
                </select>
              </FieldLabel>
              <FieldLabel label={newTransport === "STDIO" ? "启动命令" : "服务 URL"}>
                <input
                  value={newUrl}
                  onChange={(e) => setNewUrl(e.target.value)}
                  placeholder={newTransport === "STDIO" ? "npx -y @modelcontextprotocol/..." : "http://127.0.0.1:3100/mcp"}
                  className={`${FIELD_CLS} font-mono`}
                />
              </FieldLabel>
              <div className="flex items-end">
                <button
                  type="button"
                  disabled={!newName.trim() || !newUrl.trim()}
                  onClick={() => void handleAddMcp()}
                  className={PRIMARY_BTN_CLS}
                >
                  添加
                </button>
              </div>
            </div>
          </EntityCard>

          <EntityCard className="flex flex-col gap-2">
            {servers.length === 0 ? (
              <EmptyState className="py-6" />
            ) : (
              servers.map((s) => (
                <div
                  key={s.id}
                  className="flex items-center justify-between gap-3 rounded-[10px] border border-[var(--mio-border)]/70 px-3 py-2.5"
                >
                  <div className="min-w-0">
                    <div className="flex items-center gap-2">
                      <span className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                        {s.name}
                      </span>
                      <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px] text-[var(--mio-text-muted)]">
                        {s.transport}
                      </span>
                    </div>
                    <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                      {s.url || s.command}
                    </div>
                  </div>
                  <div className="flex shrink-0 items-center gap-2">
                    <TactileSwitch
                      checked={s.enabled}
                      onChange={(enabled) =>
                        void client.upsertMcpServer({ ...s, enabled }).then(() => reload())
                      }
                      label={s.name}
                    />
                    <IconButton
                      label="删除 MCP"
                      size="sm"
                      danger
                      onClick={() => void client.deleteMcpServer(s.id).then(() => reload())}
                    >
                      <AppIcons.Delete className="h-3.5 w-3.5" />
                    </IconButton>
                  </div>
                </div>
              ))
            )}
          </EntityCard>
        </>
      )}

      {tab === "catalog" && (
        <EntityCard className="flex flex-col gap-2">
          {catalog.length === 0 ? (
            <EmptyState className="py-6" />
          ) : (
            catalog.map((t) => (
              <div key={t.name} className="rounded-[10px] border border-[var(--mio-border)]/65 px-3 py-2">
                <div className="font-mono text-[12.5px] font-semibold text-[var(--mio-text)]">
                  {t.name}
                </div>
                <div className="mt-0.5 text-[12px] text-[var(--mio-text-muted)]">{t.description}</div>
              </div>
            ))
          )}
        </EntityCard>
      )}

      {tab === "search" && (
        <EntityCard className="flex flex-col gap-2">
          {webSearch.services.length === 0 ? (
            <EmptyState className="py-6" />
          ) : (
            webSearch.services.map((svc) => (
              <div
                key={svc.id}
                className="flex items-center justify-between rounded-[10px] border border-[var(--mio-border)]/70 px-3 py-2.5"
              >
                <div>
                  <div className="text-[13px] font-medium text-[var(--mio-text)]">{svc.name}</div>
                  <div className="text-[11px] text-[var(--mio-text-muted)]">{svc.type}</div>
                </div>
                <TactileSwitch
                  checked={svc.enabled}
                  onChange={(enabled) =>
                    void client.toggleWebSearchService(svc.id, enabled).then(() => reload())
                  }
                  label={svc.name}
                />
              </div>
            ))
          )}
        </EntityCard>
      )}

      {tab === "plugins" && (
        <EntityCard className="flex flex-col gap-2">
          {plugins.plugins.length === 0 ? (
            <EmptyState className="py-6" />
          ) : (
            plugins.plugins.map((p) => {
              let id = p.dirPath;
              try {
                const parsed = JSON.parse(p.manifestJson) as { id?: string; name?: string };
                id = parsed.name || parsed.id || p.dirPath;
              } catch {
                // fallback to dirPath
              }
              return (
                <div
                  key={p.dirPath}
                  className="flex items-center justify-between rounded-[10px] border border-[var(--mio-border)]/70 px-3 py-2.5"
                >
                  <div className="min-w-0">
                    <div className="truncate text-[13px] font-medium text-[var(--mio-text)]">{id}</div>
                    <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                      {p.dirPath}
                    </div>
                  </div>
                  <TactileSwitch
                    checked={p.enabled}
                    onChange={(enabled) =>
                      void client.togglePlugin(id, enabled).then(() => reload())
                    }
                    label={id}
                  />
                </div>
              );
            })
          )}
        </EntityCard>
      )}
    </div>
  );
}
