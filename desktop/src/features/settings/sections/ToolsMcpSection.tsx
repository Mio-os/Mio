import { useEffect, useRef, useState } from "react";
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
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "./SocketGuard";

interface ToolsMcpSectionProps {
  mode: "mcp" | "catalog" | "search" | "plugins";
  createSignal: number;
}

/**
 * 工具与 MCP 子页簇：由左侧树形二级展开拆为 MCP 服务 / 工具目录 / 联网搜索 / 插件管理。
 */
export function ToolsMcpSection({ mode, createSignal }: ToolsMcpSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [servers, setServers] = useState<McpServer[]>([]);
  const [catalog, setCatalog] = useState<ToolCatalogItem[]>([]);
  const [webSearch, setWebSearch] = useState<WebSearchSettings>({ services: [] });
  const [plugins, setPlugins] = useState<PluginListResponse>({ plugins: [], broken: [] });
  const [createOpen, setCreateOpen] = useState(false);
  const [newName, setNewName] = useState("");
  const [newTransport, setNewTransport] = useState<McpTransport>("HTTP");
  const [newUrl, setNewUrl] = useState("");
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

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

  useEffect(() => {
    if (mode === "mcp" && createSignal > lastSignalRef.current) {
      setNewName("");
      setNewTransport("HTTP");
      setNewUrl("");
      setCreateOpen(true);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal, mode]);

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
      setCreateOpen(false);
      await reload();
      setNotice("MCP 服务器已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  if (mode === "mcp") {
    return (
      <div className="flex flex-col gap-4">
        <StatusBanner error={error} notice={notice} />
        <EntityCard className="flex flex-col gap-2.5">
          <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
            MCP 服务（{servers.length}）
          </div>
          {servers.length === 0 ? (
            <EmptyState className="py-8" />
          ) : (
            <div className="flex flex-col gap-2">
              {servers.map((s) => (
                <div
                  key={s.id}
                  className="flex items-center justify-between gap-3 rounded-[13px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3.5 py-3"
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
              ))}
            </div>
          )}
        </EntityCard>

        <ModalDialog open={createOpen} onClose={() => setCreateOpen(false)} maxWidthClass="max-w-[440px]">
          <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
            <span className="text-[15px] font-semibold text-[var(--mio-text)]">新建 MCP 服务</span>
            <IconButton label="关闭" size="sm" onClick={() => setCreateOpen(false)}>
              <AppIcons.Close className="h-4 w-4" />
            </IconButton>
          </div>
          <div className="flex flex-col gap-3.5 p-5">
            <FieldLabel label="名称">
              <input autoFocus value={newName} onChange={(e) => setNewName(e.target.value)} className={FIELD_CLS} />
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
            <div className="flex justify-end gap-2 pt-1">
              <button type="button" onClick={() => setCreateOpen(false)} className={GHOST_BTN_CLS}>
                取消
              </button>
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
        </ModalDialog>
      </div>
    );
  }

  if (mode === "catalog") {
    return (
      <EntityCard className="flex flex-col gap-2.5">
        <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
          工具目录（{catalog.length}）
        </div>
        {catalog.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          <div className="flex flex-col gap-2">
            {catalog.map((t) => (
              <div
                key={t.name}
                className="rounded-[13px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/30 px-3.5 py-2.5"
              >
                <div className="font-mono text-[12.5px] font-semibold text-[var(--mio-text)]">
                  {t.name}
                </div>
                <div className="mt-0.5 text-[12px] text-[var(--mio-text-muted)]">{t.description}</div>
              </div>
            ))}
          </div>
        )}
      </EntityCard>
    );
  }

  if (mode === "search") {
    return (
      <EntityCard className="flex flex-col gap-2.5">
        <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">联网搜索</div>
        {webSearch.services.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          <div className="flex flex-col gap-2">
            {webSearch.services.map((svc) => (
              <div
                key={svc.id}
                className="flex items-center justify-between rounded-[13px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3.5 py-3"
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
            ))}
          </div>
        )}
      </EntityCard>
    );
  }

  return (
    <EntityCard className="flex flex-col gap-2.5">
      <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
        已安装插件（{plugins.plugins.length}）
      </div>
      {plugins.plugins.length === 0 ? (
        <EmptyState className="py-8" />
      ) : (
        <div className="flex flex-col gap-2">
          {plugins.plugins.map((p) => {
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
                className="flex items-center justify-between rounded-[13px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3.5 py-3"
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
          })}
        </div>
      )}
    </EntityCard>
  );
}
