import { useEffect, useMemo, useState } from "react";
import type { ToolCatalogItem, ToolSettings } from "@/api/configTypes";
import {
  CardGroup,
  DetailPanelHeader,
  EmptyState,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  IconButton,
  ListRow,
  MasterDetailLayout,
  PRIMARY_BTN_CLS,
  StatusBanner,
  showToast,
} from "@/designsystem";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { groupLocalToolCatalog, type GroupedToolSet } from "@/shared/tools/localToolMeta";
import { useNodeStore } from "@/store/nodeStore";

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
    if (!client) return;
    let cancelled = false;
    Promise.all([client.getToolDescriptions(), client.getToolSettings()])
      .then(([map, settings]) => {
        if (cancelled) return;
        setOverrides(map);
        setToolSettings(settings);
        setVercelKeyDraft(settings.vercelGatewayApiKey ?? "");
        setHanimeCookieDraft(settings.hanimeCookie ?? "");
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, [client]);

  async function handleSaveDesc() {
    if (!client || !editingTool) return;
    setSaving(true);
    setError(null);
    setNotice(null);
    try {
      await client.setToolDescription(editingTool.name, editingTool.value.trim());
      const next = await client.getToolDescriptions();
      setOverrides(next);
      setEditingTool(null);
      setNotice(`已更新工具「${editingTool.name}」的描述`);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSaving(false);
    }
  }

  async function handleSaveGroupSecret(kind: "vercel" | "hanime") {
    if (!client) return;
    setSavingSecret(true);
    setError(null);
    setNotice(null);
    try {
      if (kind === "vercel") {
        await client.setVercelGatewayKey(vercelKeyDraft.trim());
        showToast(
          vercelKeyDraft.trim() ? "Gateway API Key 已保存" : "Gateway API Key 已清空",
          "success",
        );
      } else {
        await client.setHanimeCookie(hanimeCookieDraft.trim());
        showToast(
          hanimeCookieDraft.trim() ? "Hanime1 Cookie 已保存" : "Hanime1 Cookie 已清空",
          "success",
        );
      }
      const latest = await client.getToolSettings();
      setToolSettings(latest);
      setVercelKeyDraft(latest.vercelGatewayApiKey ?? "");
      setHanimeCookieDraft(latest.hanimeCookie ?? "");
      onCatalogChanged?.();
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSavingSecret(false);
    }
  }

  async function handleTestVercel(kind: "search" | "fetch") {
    if (!client || testingVercel) return;
    setTestingVercel(true);
    setError(null);
    setNotice(null);
    try {
      const res =
        kind === "search"
          ? await client.testVercelSearch("Model Context Protocol")
          : await client.testVercelFetch("https://example.com");
      if (res.ok) {
        setNotice(
          kind === "search"
            ? `Vercel 搜索测试成功（返回 ${res.sourceUrls.length} 个来源）`
            : `Vercel 抓取测试成功（${res.text.slice(0, 80)}…）`,
        );
      } else {
        setError(res.failure || "Vercel Gateway 连通测试失败");
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setTestingVercel(false);
    }
  }

  const ActiveIcon = activeGroup ? AppIcons[activeGroup.meta.icon] : AppIcons.Tool;

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner error={error} notice={notice} />

      <MasterDetailLayout
        listTitle={`工具分组（${allGroups.length}）`}
        listEmpty={sections.length === 0}
        listContent={
          <div className="flex flex-col gap-2.5">
            {sections.map((sec) => (
              <div key={sec.id} className="flex flex-col gap-0.5">
                <div className="px-2.5 pb-0.5 pt-1 text-[11px] font-medium text-[var(--mio-text-muted)]">
                  {sec.title}
                </div>
                {sec.groups.map(({ meta, tools }) => {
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
                        <span className="flex h-7 w-7 items-center justify-center rounded-full bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent)]">
                          <GroupIcon className="h-3.5 w-3.5" />
                        </span>
                      }
                      title={meta.name}
                      badge={
                        <span className="rounded-full bg-[var(--mio-surface-container)] px-1.5 py-0.5 text-[10px] text-[var(--mio-text-muted)]">
                          {tools.length > 0 ? tools.length : "—"}
                        </span>
                      }
                    />
                  );
                })}
              </div>
            ))}
          </div>
        }
        detailContent={
          !activeGroup ? (
            <CardGroup title="工具详情">
              <EmptyState className="py-10" />
            </CardGroup>
          ) : (
            <CardGroup bodyClassName="flex flex-col gap-3.5">
              <DetailPanelHeader
                leading={
                  <span className="flex h-9 w-9 items-center justify-center rounded-full bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent)]">
                    <ActiveIcon className="h-[18px] w-[18px]" />
                  </span>
                }
                title={`${activeGroup.meta.name}（${activeGroup.tools.length}）`}
                subtitle={activeGroup.meta.subtitle}
              />

              {activeGroup.meta.id === "vercel_gateway" && (
                <div className="flex flex-col gap-2 rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 p-3.5">
                  <FieldLabel label="Vercel Gateway API Key">
                    <input
                      type="password"
                      value={vercelKeyDraft}
                      onChange={(e) => setVercelKeyDraft(e.target.value)}
                      placeholder="粘贴 Vercel AI Gateway API Key（留空保存即清空）"
                      className={FIELD_CLS}
                    />
                  </FieldLabel>
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="text-[11.5px] text-[var(--mio-text-muted)]">
                      {toolSettings?.vercelGatewayApiKey ? "已配置密钥" : "尚未配置密钥"}
                    </span>
                    <div className="flex items-center gap-2">
                      <button
                        type="button"
                        disabled={testingVercel || !toolSettings?.vercelGatewayApiKey}
                        onClick={() => void handleTestVercel("search")}
                        className={GHOST_BTN_CLS}
                      >
                        {testingVercel ? "测试中…" : "测搜索"}
                      </button>
                      <button
                        type="button"
                        disabled={testingVercel || !toolSettings?.vercelGatewayApiKey}
                        onClick={() => void handleTestVercel("fetch")}
                        className={GHOST_BTN_CLS}
                      >
                        测抓取
                      </button>
                      <button
                        type="button"
                        disabled={savingSecret}
                        onClick={() => void handleSaveGroupSecret("vercel")}
                        className={PRIMARY_BTN_CLS}
                      >
                        {savingSecret ? "保存中…" : "保存密钥"}
                      </button>
                    </div>
                  </div>
                </div>
              )}

              {activeGroup.meta.id === "hanime" && (
                <div className="flex flex-col gap-2 rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 p-3.5">
                  <FieldLabel label="Hanime1 Cookie（可选，被 Cloudflare 拦截时填写）">
                    <textarea
                      rows={2}
                      value={hanimeCookieDraft}
                      onChange={(e) => setHanimeCookieDraft(e.target.value)}
                      placeholder="粘贴浏览器完整 Cookie 串（含 cf_clearance），留空保存即清除"
                      className={`${FIELD_CLS} resize-y font-mono text-[11.5px]`}
                    />
                  </FieldLabel>
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-[11.5px] text-[var(--mio-text-muted)]">
                      {toolSettings?.hanimeCookie ? "已配置 Cookie" : "未配置 Cookie"}
                    </span>
                    <button
                      type="button"
                      disabled={savingSecret}
                      onClick={() => void handleSaveGroupSecret("hanime")}
                      className={PRIMARY_BTN_CLS}
                    >
                      {savingSecret ? "保存中…" : "保存 Cookie"}
                    </button>
                  </div>
                </div>
              )}

              {activeGroup.tools.length === 0 ? (
                <EmptyState className="py-8" />
              ) : (
                <div className="flex flex-col gap-2.5">
                  {activeGroup.tools.map((tool) => {
                    const customDesc = overrides[tool.name];
                    const shownDesc =
                      customDesc !== undefined && customDesc.length > 0
                        ? customDesc
                        : tool.description;
                    const isEditing = editingTool?.name === tool.name;
                    return (
                      <div
                        key={tool.name}
                        className="flex flex-col gap-2 rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/30 px-3.5 py-3"
                      >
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
                            <textarea
                              rows={3}
                              value={editingTool.value}
                              onChange={(e) =>
                                setEditingTool({ ...editingTool, value: e.target.value })
                              }
                              placeholder="留空保存可恢复默认描述"
                              className={`${FIELD_CLS} resize-y`}
                            />
                            <div className="flex justify-end gap-2">
                              <button
                                type="button"
                                onClick={() => setEditingTool(null)}
                                className={GHOST_BTN_CLS}
                              >
                                取消
                              </button>
                              <button
                                type="button"
                                disabled={saving}
                                onClick={() => void handleSaveDesc()}
                                className={PRIMARY_BTN_CLS}
                              >
                                {saving ? "保存中…" : "保存描述"}
                              </button>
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
