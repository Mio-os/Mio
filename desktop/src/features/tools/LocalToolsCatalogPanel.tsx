import { useEffect, useMemo, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type { ToolCatalogItem } from "@/api/configTypes";
import {
  AppIcons,
  Button,
  CardGroup,
  DetailPanelHeader,
  EmptyState,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  StatusBanner,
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
 * 工具集合 · 本地工具（左小栏按 9 大分区列出全部 20 个标准工具组，右主区展示选中分组的工具详情）：
 * 纯展示与描述配置，不含启用开关（开关统一收口于主聊天配置盒与自动化任务）。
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
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (initialGroupId) {
      setSelectedGroupId(initialGroupId);
      if (initialGroupId === "web_search") {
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
    setError(null);
  }, [client, scope]);

  useEffect(() => {
    const run = scope.beginChannel("load");
    if (!run) return;
    run.client
      .getToolDescriptions()
      .then((map) => {
        run.apply(() => {
          setOverrides(map);
        });
      })
      .catch((e) => {
        run.apply(() => {
          setError(e instanceof Error ? e.message : String(e));
        });
      });
  }, [client, scope, scopeRev]);

  const ActiveIcon = activeGroup ? AppIcons[activeGroup.meta.icon] : AppIcons.Tool;
  const isWebSearchGroup =
    activeGroup?.meta.id === "web_search" && hasNodeCapability(serverInfo, "web_search");

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner error={error} onDismiss={() => setError(null)} />

      <MasterDetailLayout
        leftWidth={204}
        listTitle={`工具分组（${allGroups.length}）`}
        emptyIcon="Tool"
        listEmpty={sections.length === 0}
        listContent={
          <div className="flex flex-col gap-2.5">
            {sections.map((sec) => (
              <div key={sec.id} className="flex flex-col gap-0.5">
                <div className="px-2.5 pb-0.5 pt-1 text-mio-xs font-medium text-[var(--mio-text-muted)]">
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
                        setError(null);
                      }}
                      leading={
                        <span className="flex h-7 w-7 items-center justify-center rounded-mio-pill bg-[var(--mio-accent-soft)]/55 text-[var(--mio-accent)]">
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
                  <span className="flex h-9 w-9 items-center justify-center rounded-mio-pill bg-[var(--mio-accent-soft)]/60 text-[var(--mio-accent)]">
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

              {isWebSearchGroup && webSearchTab === "services" ? (
                <WebSearchPanel
                  embedded
                  createSignal={webSearchCreateSignal}
                  onChanged={onCatalogChanged}
                />
              ) : isWebSearchGroup && activeGroup.tools.length === 0 ? (
                <div className="flex flex-col items-center gap-3 py-6">
                  <EmptyState className="py-2" />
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
