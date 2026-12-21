import { useEffect, useMemo, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type { ToolCatalogItem, ToolSettings } from "@/api/configTypes";
import {
  AppIcons,
  Button,
  CardGroup,
  DetailPanelHeader,
  EmptyState,
  FieldLabel,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  showToast,
  StatusBanner,
  TextArea,
  TextInput,
} from "@/designsystem";
import { groupLocalToolCatalog, useClientScope, type GroupedToolSet } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { ToolDescriptionList } from "./ToolDescriptionCard";
import { WebSearchPanel } from "./WebSearchPanel";

type WebSearchGroupTab = "tools" | "services";

interface LocalToolsCatalogPanelProps {
  catalog: ToolCatalogItem[];
  onCatalogChanged?: () => void;
  initialGroupId?: string | null;
  initialWebSearchTab?: WebSearchGroupTab;
}

/**
 * 工具集合 · 本地工具（左小栏按安卓 10 大分区列出全部 25 个标准工具组，右主区展示选中分组的工具详情与密钥配置）：
 * 纯展示与描述/凭据配置，不含启用开关（开关统一收口于主聊天配置盒与自动化任务）。
 */
export function LocalToolsCatalogPanel({
  catalog,
  onCatalogChanged,
  initialGroupId,
  initialWebSearchTab = "tools",
}: LocalToolsCatalogPanelProps) {
  const client = useNodeStore((s) => s.client);
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const scope = useClientScope(client);
  const scopeRev = useScopeRevision("tools", "tool_catalog", "mcp", "mcp_runtime", "plugins", "web_search");
  const sections = useMemo(
    () => groupLocalToolCatalog(catalog, { includeAllCanonical: true }),
    [catalog],
  );
  const allGroups = useMemo(() => sections.flatMap((s) => s.groups), [sections]);

  const [selectedGroupId, setSelectedGroupId] = useState<string | null>(
    () => initialGroupId ?? allGroups[0]?.meta.id ?? null,
  );
  const [webSearchTab, setWebSearchTab] = useState<WebSearchGroupTab>(initialWebSearchTab);
  const [webSearchCreateSignal, setWebSearchCreateSignal] = useState(0);
  const [overrides, setOverrides] = useState<Record<string, string>>({});
  const [toolSettings, setToolSettings] = useState<ToolSettings | null>(null);
  const [vercelKeyDraft, setVercelKeyDraft] = useState("");
  const [hanimeCookieDraft, setHanimeCookieDraft] = useState("");
  const [savingSecret, setSavingSecret] = useState(false);
  const [testingVercel, setTestingVercel] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (initialGroupId) {
      setSelectedGroupId(initialGroupId);
      if (initialGroupId === "web_search_api") {
        setWebSearchTab(initialWebSearchTab);
      }
    }
  }, [initialGroupId, initialWebSearchTab]);

  useEffect(() => {
    if (!selectedGroupId && allGroups.length > 0) {
      setSelectedGroupId(allGroups[0].meta.id);
    }
  }, [allGroups, selectedGroupId]);

  const activeGroup: GroupedToolSet | null = useMemo(
    () => allGroups.find((g) => g.meta.id === selectedGroupId) ?? allGroups[0] ?? null,
    [allGroups, selectedGroupId],
  );

  useEffect(() => {
    scope.invalidateChannel("load");
    setOverrides({});
    setToolSettings(null);
    setVercelKeyDraft("");
    setHanimeCookieDraft("");
    setSavingSecret(false);
    setTestingVercel(false);
    setNotice(null);
    setError(null);
  }, [client, scope]);

  useEffect(() => {
    const run = scope.beginChannel("load");
    if (!run) return;
    Promise.all([run.client.getToolDescriptions(), run.client.getToolSettings()])
      .then(([map, settings]) => {
        run.apply(() => {
          setOverrides(map);
          setToolSettings(settings);
          setVercelKeyDraft(settings.vercelGatewayApiKey ?? "");
          setHanimeCookieDraft(settings.hanimeCookie ?? "");
        });
      })
      .catch((e) => {
        run.apply(() => {
          setError(e instanceof Error ? e.message : String(e));
        });
      });
  }, [client, scope, scopeRev]);

  async function handleSaveGroupSecret(kind: "vercel" | "hanime") {
    if (savingSecret) return;
    const run = scope.begin();
    if (!run) return;
    const vercelVal = vercelKeyDraft.trim();
    const hanimeVal = hanimeCookieDraft.trim();
    setSavingSecret(true);
    setError(null);
    setNotice(null);
    try {
      if (kind === "vercel") {
        await run.client.setVercelGatewayKey(vercelVal);
        if (!run.isCurrent()) return;
        showToast(
          vercelVal ? "Gateway API Key 已保存" : "Gateway API Key 已清空",
          "success",
        );
      } else {
        await run.client.setHanimeCookie(hanimeVal);
        if (!run.isCurrent()) return;
        showToast(
          hanimeVal ? "Hanime1 Cookie 已保存" : "Hanime1 Cookie 已清空",
          "success",
        );
      }
      const latest = await run.client.getToolSettings();
      run.apply(() => {
        setToolSettings(latest);
        setVercelKeyDraft(latest.vercelGatewayApiKey ?? "");
        setHanimeCookieDraft(latest.hanimeCookie ?? "");
        onCatalogChanged?.();
      });
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setSavingSecret(false));
    }
  }

  async function handleTestVercel(kind: "search" | "fetch") {
    const run = scope.begin();
    if (!run || testingVercel) return;
    setTestingVercel(true);
    setError(null);
    setNotice(null);
    try {
      const res =
        kind === "search"
          ? await run.client.testVercelSearch("Model Context Protocol")
          : await run.client.testVercelFetch("https://example.com");
      run.apply(() => {
        if (res.ok) {
          setNotice(
            kind === "search"
              ? `Vercel 搜索测试成功（返回 ${res.sourceUrls.length} 个来源）`
              : `Vercel 抓取测试成功（${res.text.slice(0, 80)}…）`,
          );
        } else {
          setError(res.failure || "Vercel Gateway 连通测试失败");
        }
      });
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setTestingVercel(false));
    }
  }

  const ActiveIcon = activeGroup ? AppIcons[activeGroup.meta.icon] : AppIcons.Tool;
  const isWebSearchGroup =
    activeGroup?.meta.id === "web_search_api" && hasNodeCapability(serverInfo, "web_search");

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner error={error} notice={notice} />

      <MasterDetailLayout
        leftWidth={204}
        listTitle={`工具分组（${allGroups.length}）`}
        emptyIcon="Tool"
        listEmpty={sections.length === 0}
        listContent={
          <div className="flex flex-col gap-2.5">
            {sections.map((sec) => (
              <div key={sec.id} className="flex flex-col gap-0.5">
                <div className="px-2.5 pb-0.5 pt-1 text-[11px] font-medium text-[var(--mio-text-muted)]">
                  {sec.title}
                </div>
                {sec.groups.map(({ meta }) => {
                  const GroupIcon = AppIcons[meta.icon];
                  const active = activeGroup?.meta.id === meta.id;
                  return (
                    <ListRow
                      key={meta.id}
                      appearance="grouped"
                      active={active}
                      onClick={() => {
                        setSelectedGroupId(meta.id);
                        setNotice(null);
                        setError(null);
                      }}
                      leading={
                        <span
                          className={`flex h-7 w-7 items-center justify-center rounded-full text-[var(--mio-accent)] ${
                            active
                              ? "bg-[var(--mio-accent)]/18"
                              : "bg-[var(--mio-accent-soft)]/55"
                          }`}
                        >
                          <GroupIcon className="h-4 w-4" />
                        </span>
                      }
                      title={meta.name}
                    />
                  );
                })}
              </div>
            ))}
          </div>
        }
        detailContent={
          !activeGroup ? null : (
            <CardGroup bodyClassName="flex flex-col gap-3.5">
              <DetailPanelHeader
                leading={
                  <span className="flex h-9 w-9 items-center justify-center rounded-full bg-[var(--mio-accent-soft)]/60 text-[var(--mio-accent)]">
                    <ActiveIcon className="h-5 w-5" />
                  </span>
                }
                title={`${activeGroup.meta.name}（${activeGroup.tools.length}）`}
                subtitle={activeGroup.meta.subtitle}
                actions={
                  isWebSearchGroup ? (
                    <SegmentedPill
                      size="sm"
                      value={webSearchTab}
                      onChange={setWebSearchTab}
                      options={[
                        { value: "tools", label: `已注册工具（${activeGroup.tools.length}）` },
                        { value: "services", label: "搜索服务" },
                      ]}
                    />
                  ) : undefined
                }
              />

              {activeGroup.meta.id === "vercel_gateway" && (
                <div className="flex flex-col gap-2 rounded-[11px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] p-3.5">
                  <FieldLabel label="Vercel Gateway API Key">
                    <TextInput
                      type="password"
                      value={vercelKeyDraft}
                      onChange={(e) => setVercelKeyDraft(e.target.value)}
                      placeholder="粘贴 Vercel AI Gateway API Key（留空保存即清空）"
                    />
                  </FieldLabel>
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="text-[11.5px] text-[var(--mio-text-muted)]">
                      {toolSettings?.vercelGatewayApiKey ? "已配置密钥" : "尚未配置密钥"}
                    </span>
                    <div className="flex items-center gap-2">
                      <Button
                        disabled={testingVercel || !toolSettings?.vercelGatewayApiKey}
                        onClick={() => void handleTestVercel("search")}
                        variant="secondary"
                      >
                        {testingVercel ? "测试中…" : "测搜索"}
                      </Button>
                      <Button
                        disabled={testingVercel || !toolSettings?.vercelGatewayApiKey}
                        onClick={() => void handleTestVercel("fetch")}
                        variant="secondary"
                      >
                        测抓取
                      </Button>
                      <Button
                        disabled={savingSecret}
                        onClick={() => void handleSaveGroupSecret("vercel")}
                        variant="primary"
                      >
                        {savingSecret ? "保存中…" : "保存密钥"}
                      </Button>
                    </div>
                  </div>
                </div>
              )}

              {activeGroup.meta.id === "hanime" && (
                <div className="flex flex-col gap-2 rounded-[11px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] p-3.5">
                  <FieldLabel label="Hanime1 Cookie（可选，被 Cloudflare 拦截时填写）">
                    <TextArea
                      rows={2}
                      value={hanimeCookieDraft}
                      onChange={(e) => setHanimeCookieDraft(e.target.value)}
                      placeholder="粘贴浏览器完整 Cookie 串（含 cf_clearance），留空保存即清除"
                      mono className="text-[11.5px]"
                    />
                  </FieldLabel>
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-[11.5px] text-[var(--mio-text-muted)]">
                      {toolSettings?.hanimeCookie ? "已配置 Cookie" : "未配置 Cookie"}
                    </span>
                    <Button
                      disabled={savingSecret}
                      onClick={() => void handleSaveGroupSecret("hanime")}
                      variant="primary"
                    >
                      {savingSecret ? "保存中…" : "保存 Cookie"}
                    </Button>
                  </div>
                </div>
              )}

              {isWebSearchGroup && webSearchTab === "services" ? (
                <WebSearchPanel
                  embedded
                  createSignal={webSearchCreateSignal}
                  onChanged={onCatalogChanged}
                />
              ) : isWebSearchGroup && activeGroup.tools.length === 0 ? (
                <div className="flex flex-col items-center gap-3 py-6">
                  <EmptyState className="py-2" />
                  <p className="text-[length:var(--mio-text-xs)] text-[var(--mio-text-muted)]">
                    添加并启用联网搜索服务后，每条服务会自动动态注册为本分组下的独立工具
                  </p>
                  <Button
                    size="sm"
                    variant="primary"
                    onClick={() => {
                      setWebSearchTab("services");
                      setWebSearchCreateSignal((s) => s + 1);
                    }}
                  >
                    <AppIcons.Add className="h-3.5 w-3.5" />
                    添加搜索服务
                  </Button>
                </div>
              ) : (
                <ToolDescriptionList
                  items={activeGroup.tools.map((t) => ({
                    name: t.name,
                    defaultDescription: t.description,
                  }))}
                  overrides={overrides}
                  onOverridesChange={setOverrides}
                  onError={setError}
                />
              )}
            </CardGroup>
          )
        }
      />
    </div>
  );
}
