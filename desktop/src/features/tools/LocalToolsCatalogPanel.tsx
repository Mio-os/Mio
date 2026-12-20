import { useEffect, useMemo, useState } from "react";
import type { ToolCatalogItem, ToolSettings } from "@/api/configTypes";
import {
  AppIcons,
  Button,
  CardGroup,
  DetailPanelHeader,
  EmptyState,
  FieldLabel,
  IconButton,
  ListRow,
  MasterDetailLayout,
  showToast,
  StatusBanner,
  TextArea,
  TextInput,
} from "@/designsystem";
import { groupLocalToolCatalog, useClientScope, type GroupedToolSet } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";

interface LocalToolsCatalogPanelProps {
  catalog: ToolCatalogItem[];
  onCatalogChanged?: () => void;
}

/**
 * 工具集合 · 本地工具（左小栏按安卓 10 大分区列出全部 25 个标准工具组，右主区展示选中分组的工具详情与密钥配置）：
 * 纯展示与描述/凭据配置，不含启用开关（开关统一收口于主聊天配置盒与自动化任务）。
 */
export function LocalToolsCatalogPanel({
  catalog,
  onCatalogChanged,
}: LocalToolsCatalogPanelProps) {
  const client = useNodeStore((s) => s.client);
  const scope = useClientScope(client);
  const scopeRev = useScopeRevision("tools", "tool_catalog", "mcp", "mcp_runtime", "plugins", "web_search");
  const sections = useMemo(
    () => groupLocalToolCatalog(catalog, { includeAllCanonical: true }),
    [catalog],
  );
  const allGroups = useMemo(() => sections.flatMap((s) => s.groups), [sections]);

  const [selectedGroupId, setSelectedGroupId] = useState<string | null>(
    () => allGroups[0]?.meta.id ?? null,
  );
  const [overrides, setOverrides] = useState<Record<string, string>>({});
  const [toolSettings, setToolSettings] = useState<ToolSettings | null>(null);
  const [vercelKeyDraft, setVercelKeyDraft] = useState("");
  const [hanimeCookieDraft, setHanimeCookieDraft] = useState("");
  const [editingTool, setEditingTool] = useState<{ name: string; value: string } | null>(null);
  const [saving, setSaving] = useState(false);
  const [savingSecret, setSavingSecret] = useState(false);
  const [testingVercel, setTestingVercel] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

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
    setEditingTool(null);
    setSaving(false);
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

  async function handleSaveDesc() {
    if (saving) return;
    const run = scope.begin();
    if (!run || !editingTool) return;
    const targetName = editingTool.name;
    const targetVal = editingTool.value.trim();
    setSaving(true);
    setError(null);
    setNotice(null);
    try {
      await run.client.setToolDescription(targetName, targetVal);
      if (!run.isCurrent()) return;
      const next = await run.client.getToolDescriptions();
      run.apply(() => {
        setOverrides(next);
        setEditingTool(null);
        setNotice(`已更新工具「${targetName}」的描述`);
      });
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setSaving(false));
    }
  }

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
                        setEditingTool(null);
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

              {activeGroup.tools.length === 0 ? (
                <EmptyState className="py-8" />
              ) : (
                <div className="divide-y divide-[var(--mio-hairline)] overflow-hidden rounded-[11px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)]">
                  {activeGroup.tools.map((tool) => {
                    const customDesc = overrides[tool.name];
                    const shownDesc =
                      customDesc !== undefined && customDesc.length > 0
                        ? customDesc
                        : tool.description;
                    const isEditing = editingTool?.name === tool.name;
                    return (
                      <div key={tool.name} className="flex flex-col gap-2 px-3.5 py-2.5">
                        <div className="flex items-center justify-between gap-2">
                          <div className="flex min-w-0 items-center gap-2">
                            <span className="truncate font-mono text-[12.5px] font-semibold text-[var(--mio-text)]">
                              {tool.name}
                            </span>
                            {customDesc && (
                              <span className="rounded-full bg-[var(--mio-accent-soft)]/70 px-2 py-0.5 text-[10px] font-medium text-[var(--mio-accent-soft-fg)]">
                                已自定义
                              </span>
                            )}
                          </div>
                          {!isEditing && (
                            <IconButton
                              label="编辑工具描述"
                              size="sm"
                              onClick={() => setEditingTool({ name: tool.name, value: shownDesc })}
                            >
                              <AppIcons.Edit className="h-3.5 w-3.5" />
                            </IconButton>
                          )}
                        </div>

                        {isEditing ? (
                          <div className="flex flex-col gap-2">
                            <TextArea
                              rows={3}
                              value={editingTool.value}
                              onChange={(e) =>
                                setEditingTool({ ...editingTool, value: e.target.value })
                              }
                              placeholder="留空保存可恢复默认描述"
                            />
                            <div className="flex justify-end gap-2">
                              <Button
                                onClick={() => setEditingTool(null)}
                                variant="secondary"
                              >
                                取消
                              </Button>
                              <Button
                                disabled={saving}
                                onClick={() => void handleSaveDesc()}
                                variant="primary"
                              >
                                {saving ? "保存中…" : "保存描述"}
                              </Button>
                            </div>
                          </div>
                        ) : (
                          <div className="text-[12px] leading-relaxed text-[var(--mio-text-muted)]">
                            {shownDesc || "无描述"}
                          </div>
                        )}
                      </div>
                    );
                  })}
                </div>
              )}
            </CardGroup>
          )
        }
      />
    </div>
  );
}
