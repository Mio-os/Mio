import { useCallback, useEffect, useRef, useState } from "react";
import type { InstalledPlugin, StagedPlugin } from "@/api/configTypes";
import { extractPluginSettings, extractPluginUi } from "@/api/pluginAdapter";
import type { PluginRuntimeStatus } from "@/api/runtimeTypes";
import {
  AppIcons,
  Badge,
  Button,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  EmptyState,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  StatusBanner,
  TactileSwitch,
  type SegmentedOption,
} from "@/designsystem";
import { DisconnectedCard, useClientScope } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { PluginConfigPanel } from "./PluginConfigPanel";
import { PluginStagePreviewCard, tierMetaOf } from "./PluginStagePreviewCard";
import { PluginUiPanel } from "./PluginUiPanel";
import { ToolDescriptionList } from "./ToolDescriptionCard";

type PluginDetailTab = "overview" | "config" | "ui";

interface PluginsSectionProps {
  createSignal: number;
}

function formatRuntimeState(state: string): { label: string; cls: string } {
  const upper = state.toUpperCase();
  if (upper === "RUNNING") {
    return { label: "运行中", cls: "bg-[var(--mio-accent-soft)] text-[var(--mio-success)]" };
  }
  if (upper === "ERROR") {
    return { label: "异常", cls: "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]" };
  }
  if (upper === "IDLE") {
    return { label: "待机", cls: "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]" };
  }
  if (upper === "STOPPED") {
    return { label: "已停止", cls: "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]" };
  }
  return { label: state, cls: "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]" };
}

/**
 * 工具集合 · 插件管理（主从双栏原位展示三档权限、配置 Schema、插件界面与安装预检，零编辑弹窗）。
 */
export function PluginsSection({ createSignal }: PluginsSectionProps) {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("plugins");
  const [plugins, setPlugins] = useState<InstalledPlugin[]>([]);
  const [runtimeMap, setRuntimeMap] = useState<Record<string, PluginRuntimeStatus>>({});
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [detailTab, setDetailTab] = useState<PluginDetailTab>("overview");
  const [staged, setStaged] = useState<StagedPlugin | null>(null);
  const [confirmHighRisk, setConfirmHighRisk] = useState(false);
  const [installing, setInstalling] = useState(false);
  const [stagingBusy, setStagingBusy] = useState(false);
  const [stagedOpenSignal, setStagedOpenSignal] = useState(0);
  const [uninstallTarget, setUninstallTarget] = useState<InstalledPlugin | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const fileInputRef = useRef<HTMLInputElement>(null);
  const lastSignalRef = useRef(createSignal);
  const selectedIdRef = useRef(selectedId);
  selectedIdRef.current = selectedId;
  const scope = useClientScope(client);

  const handleNotice = useCallback((msg: string) => {
    setError(null);
    setNotice(msg);
  }, []);
  const handleError = useCallback((msg: string) => {
    setNotice(null);
    setError(msg);
  }, []);

  async function reload(preferId?: string | null) {
    const run = scope.beginChannel("load");
    if (!run) return;
    const res = await run.awaitCurrent(
      Promise.all([
        run.client.listPlugins(),
        run.client.listPluginRuntimeStatuses(),
      ]),
    );
    if (!res.ok) return;
    const [list, statuses] = res.value;
    run.apply(() => {
      setPlugins(list);
      const map: Record<string, PluginRuntimeStatus> = {};
      for (const st of statuses) map[st.pluginId] = st;
      setRuntimeMap(map);
      const targetId = preferId === undefined ? selectedIdRef.current : preferId;
      const hit = list.find((p) => (p.manifest?.id || p.dirPath) === targetId) ?? list[0] ?? null;
      setSelectedId(hit ? hit.manifest?.id || hit.dirPath : null);
    });
  }

  function closeStaged() {
    if (installing) return;
    const cur = staged;
    setStaged(null);
    setConfirmHighRisk(false);
    const run = cur ? scope.begin() : null;
    if (cur && run) {
      void run.client.cancelPluginStage(cur.stagingPath).catch((e) => {
        run.apply(() =>
          setError(`清理预检临时包失败：${e instanceof Error ? e.message : String(e)}`),
        );
      });
    }
  }

  useEffect(() => {
    scope.invalidateChannel("load");
    setPlugins([]);
    setRuntimeMap({});
    setSelectedId(null);
    setDetailTab("overview");
    setStaged(null);
    setConfirmHighRisk(false);
    setInstalling(false);
    setStagingBusy(false);
    setUninstallTarget(null);
    setNotice(null);
    setError(null);
    const run = scope.begin();
    if (!run) return;
    reload(null).catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
  }, [client]);

  useEffect(() => {
    if (scopeRev === 0) return;
    const run = scope.begin();
    if (!run) return;
    reload().catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
  }, [scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      fileInputRef.current?.click();
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return <DisconnectedCard />;

  const activePlugin =
    plugins.find((p) => (p.manifest?.id || p.dirPath) === selectedId) ?? plugins[0] ?? null;

  async function handlePickZip(file: File) {
    if (stagingBusy || installing) return;
    const run = scope.begin();
    if (!run) return;
    const previousStaged = staged;
    setStagingBusy(true);
    setError(null);
    setNotice(null);
    try {
      const result = await run.client.stagePluginZip(file);
      if (
        previousStaged &&
        previousStaged.stagingPath &&
        previousStaged.stagingPath !== result.stagingPath
      ) {
        void run.client.cancelPluginStage(previousStaged.stagingPath).catch((err) => {
          console.warn("[PluginsSection] 清理上一预检临时包失败:", err);
        });
      }
      run.apply(() => {
        setStaged(result);
        setConfirmHighRisk(false);
        setStagedOpenSignal((n) => n + 1);
      });
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setStagingBusy(false));
    }
  }

  async function handleInstallConfirm() {
    if (!staged || installing) return;
    const run = scope.begin();
    if (!run) return;
    const snapStaged = staged;
    setInstalling(true);
    setError(null);
    try {
      const installedManifest = await run.client.installPlugin({
        stagingPath: snapStaged.stagingPath,
        confirmHighRisk: snapStaged.risk.requiresSecondConfirm ? confirmHighRisk : false,
        removeSource: true,
      });
      if (!run.isCurrent()) return;
      const fallbackName = snapStaged.manifest.name || snapStaged.manifest.id;
      const installedId = installedManifest.id || snapStaged.manifest.id;
      setStaged(null);
      setConfirmHighRisk(false);
      await reload(installedId);
      run.apply(() =>
        setNotice(`已安装插件：${installedManifest.name || installedId || fallbackName}`),
      );
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setInstalling(false));
    }
  }

  const activeId = activePlugin ? activePlugin.manifest?.id || activePlugin.dirPath : "";
  const activeUi = activePlugin
    ? (activePlugin.parsedUi ?? extractPluginUi(activePlugin.manifest))
    : null;
  const activeSettings = activePlugin
    ? (activePlugin.parsedSettings ?? extractPluginSettings(activePlugin.manifest))
    : [];
  const activeHasUi = Boolean(activeUi);
  const activeHasConfig = Boolean(
    activePlugin?.manifest?.hasMioExtension !== false || activeSettings.length > 0,
  );
  const activeDetailTabs: SegmentedOption<PluginDetailTab>[] = [
    { value: "overview", label: "概览与权限" },
    ...(activeHasConfig ? [{ value: "config" as const, label: "插件配置" }] : []),
    ...(activeHasUi ? [{ value: "ui" as const, label: "界面" }] : []),
  ];
  const resolvedTab: PluginDetailTab =
    (detailTab === "ui" && !activeHasUi) || (detailTab === "config" && !activeHasConfig)
      ? "overview"
      : detailTab;

  return (
    <div className="flex flex-col gap-3.5">
      <input
        ref={fileInputRef}
        type="file"
        accept=".zip,application/zip"
        className="hidden"
        onChange={(e) => {
          const f = e.target.files?.[0];
          e.target.value = "";
          if (f) void handlePickZip(f);
        }}
      />

      <StatusBanner
        error={error}
        notice={stagingBusy ? "正在解析插件包并做风险预检…" : notice}
        onDismiss={() => {
          setError(null);
          setNotice(null);
        }}
      />

      <MasterDetailLayout
        listTitle={`已安装插件（${plugins.length}）`}
        emptyIcon="Layers"
        listEmpty={plugins.length === 0 && !staged}
        suppressAutoDetailOnCreate
        openDetailSignal={stagedOpenSignal}
        listContent={
          <>
            {staged && (
              <ListRow
                appearance="grouped"
                active
                onClick={() => {}}
                leading={<AppIcons.Add className="h-4 w-4 text-[var(--mio-accent)]" />}
                title={staged.manifest.name || staged.manifest.id}
                badge={
                  <span className="rounded-mio-pill bg-[var(--mio-accent-soft)] px-1.5 py-0.5 text-mio-2xs font-medium text-[var(--mio-accent-soft-fg)]">
                    待安装
                  </span>
                }
                subtitle={`v${staged.manifest.version}`}
              />
            )}
            {plugins.map((p) => {
              const id = p.manifest?.id || p.dirPath;
              const name = p.manifest?.name || id;
              const tier = tierMetaOf(p.risk?.tier);
              return (
                <ListRow
                  key={id}
                  appearance="grouped"
                  active={!staged && activeId === id}
                  dimmed={!p.enabled}
                  onClick={() => {
                    if (staged) closeStaged();
                    setSelectedId(id);
                    setDetailTab("overview");
                  }}
                  leading={<AppIcons.Layers className="h-4 w-4 text-[var(--mio-accent)]" />}
                  title={name}
                  badge={
                    <span className={`rounded-mio-pill px-1.5 py-0.5 text-mio-2xs font-medium ${tier.badgeCls}`}>
                      {tier.label}
                    </span>
                  }
                  subtitle={`v${p.manifest?.version || "1.0.0"}`}
                />
              );
            })}
          </>
        }
        detailContent={
          staged ? (
            <PluginStagePreviewCard
              staged={staged}
              confirmHighRisk={confirmHighRisk}
              installing={installing}
              onChangeConfirmHighRisk={setConfirmHighRisk}
              onCancel={closeStaged}
              onInstall={() => void handleInstallConfirm()}
            />
          ) : !activePlugin ? null : (
            <CardGroup bodyClassName="flex flex-col gap-3.5">
              <DetailPanelHeader
                leading={<AppIcons.Layers className="h-5 w-5 text-[var(--mio-accent)]" />}
                title={activePlugin.manifest?.name || activeId}
                subtitle={`${activeId} · v${activePlugin.manifest?.version || "1.0.0"}`}
                actions={
                  <SegmentedPill
                    value={resolvedTab}
                    options={activeDetailTabs}
                    onChange={setDetailTab}
                    size="sm"
                  />
                }
              />

              {resolvedTab === "overview" && (
                <>
                  <div className="flex flex-wrap items-center gap-2">
                    <span
                      className={`rounded-mio-pill px-2.5 py-0.5 text-mio-xs font-medium ${tierMetaOf(activePlugin.risk?.tier).badgeCls}`}
                    >
                      {tierMetaOf(activePlugin.risk?.tier).label}
                    </span>
                    <Badge
                      tone={activePlugin.manifest?.hasMioExtension ? "accent" : "success"}
                      size="sm"
                    >
                      {activePlugin.manifest?.hasMioExtension
                        ? "Mio QuickJS 扩展"
                        : "纯社区插件 (Skills/MCP)"}
                    </Badge>
                    {(activePlugin.manifest?.tools?.length ?? 0) > 0 && (
                      <Badge tone="neutral" size="sm">
                        {activePlugin.manifest.tools.length} 个工具
                      </Badge>
                    )}
                    {(activePlugin.skillNames?.length ?? 0) > 0 && (
                      <Badge tone="neutral" size="sm">
                        {activePlugin.skillNames!.length} 个技能
                      </Badge>
                    )}
                    {(activePlugin.manifest?.mcpServers?.length ?? 0) > 0 && (
                      <Badge tone="neutral" size="sm">
                        {activePlugin.manifest.mcpServers!.length} 个 MCP 服务
                      </Badge>
                    )}
                    {runtimeMap[activeId] && (() => {
                      const rt = formatRuntimeState(runtimeMap[activeId].state);
                      return (
                        <span
                          title={runtimeMap[activeId].detail || runtimeMap[activeId].state}
                          className={`rounded-mio-pill px-2.5 py-0.5 text-mio-xs font-medium ${rt.cls}`}
                        >
                          {rt.label}
                        </span>
                      );
                    })()}
                  </div>

                  {activePlugin.manifest?.description && (
                    <div className="text-mio-sm leading-relaxed text-[var(--mio-text-muted)]">
                      {activePlugin.manifest.description}
                    </div>
                  )}

                  {(activePlugin.manifest?.tools?.length ?? 0) > 0 && (
                    <div className="flex flex-col gap-2">
                      <span className="text-[length:var(--mio-text-xs)] font-medium text-[var(--mio-text-muted)]">
                        插件工具（{activePlugin.manifest.tools.length}）
                      </span>
                      <ToolDescriptionList
                        items={activePlugin.manifest.tools.map((t) => ({
                          name: t.name,
                          defaultDescription: t.description ?? "",
                        }))}
                        onError={setError}
                      />
                    </div>
                  )}

                  {(activePlugin.skillNames?.length ?? 0) > 0 && (
                    <div className="flex flex-col gap-1.5">
                      <span className="text-mio-xs font-medium text-[var(--mio-text-muted)]">
                        内附技能（自动并入统一技能目录）
                      </span>
                      <div className="flex flex-wrap gap-1.5">
                        {activePlugin.skillNames!.map((sn) => (
                          <Badge key={sn} tone="accent" mono>
                            {sn}
                          </Badge>
                        ))}
                      </div>
                    </div>
                  )}

                  {(activePlugin.manifest?.mcpServers?.length ?? 0) > 0 && (
                    <div className="flex flex-col gap-1.5">
                      <span className="text-mio-xs font-medium text-[var(--mio-text-muted)]">
                        附带 MCP 服务（mcp.json）
                      </span>
                      <div className="flex flex-wrap gap-1.5">
                        {activePlugin.manifest.mcpServers!.map((srv) => (
                          <Badge key={srv.id || srv.name} tone="neutral" mono>
                            {srv.name} · {srv.transport}
                          </Badge>
                        ))}
                      </div>
                    </div>
                  )}

                  {(activePlugin.manifest?.permissions?.length ?? 0) > 0 && (
                    <div className="flex flex-col gap-1.5">
                      <span className="text-mio-xs font-medium text-[var(--mio-text-muted)]">
                        声明权限
                      </span>
                      <div className="flex flex-wrap gap-1.5">
                        {activePlugin.manifest.permissions.map((perm) => (
                          <span
                            key={perm}
                            className="rounded-mio-xs bg-[var(--mio-surface-container)] px-2 py-0.5 font-mono text-mio-xs text-[var(--mio-text-muted)]"
                          >
                            {perm}
                          </span>
                        ))}
                      </div>
                    </div>
                  )}

                  <div className="divide-y-mio-hairline divide-[var(--mio-hairline)] rounded-mio-md border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3.5">
                    <div className="flex items-center justify-between py-2.5 text-mio-base">
                      <span className="font-medium text-[var(--mio-text)]">启用插件</span>
                      <TactileSwitch
                        checked={activePlugin.enabled}
                        onChange={(enabled) => {
                          const run = scope.begin();
                          if (!run) return;
                          setError(null);
                          setNotice(null);
                          void run.client
                            .togglePlugin(activeId, enabled)
                            .then(() => (run.isCurrent() ? reload(activeId) : undefined))
                            .catch((e) => {
                              run.apply(() => setError(e instanceof Error ? e.message : String(e)));
                            });
                        }}
                        label={activePlugin.manifest?.name || activeId}
                      />
                    </div>
                    {activeHasUi && (
                      <div className="flex items-center justify-between py-2.5 text-mio-base">
                        <span className="font-medium text-[var(--mio-text)]">允许插件界面展示</span>
                        <TactileSwitch
                          checked={activePlugin.uiEnabled !== false}
                          onChange={(v) => {
                            const run = scope.begin();
                            if (!run) return;
                            setError(null);
                            setNotice(null);
                            void run.client
                              .togglePluginUi(activeId, v)
                              .then(() => (run.isCurrent() ? reload(activeId) : undefined))
                              .catch((e) => {
                                run.apply(() => setError(e instanceof Error ? e.message : String(e)));
                              });
                          }}
                          label="允许插件界面展示"
                        />
                      </div>
                    )}
                  </div>

                  <div className="flex flex-wrap items-center justify-between gap-2 border-t-mio-hairline border-[var(--mio-border)]/60 pt-3">
                    <Button onClick={() => setUninstallTarget(activePlugin)} variant="danger">
                      卸载插件
                    </Button>
                    <div className="flex items-center gap-2">
                      {activeHasUi && activePlugin.enabled && (
                        <Button
                          disabled={activePlugin.uiEnabled === false}
                          onClick={() => setDetailTab("ui")}
                          variant="secondary"
                          className="disabled:opacity-45"
                        >
                          打开界面
                        </Button>
                      )}
                      {activeHasConfig && (
                        <Button onClick={() => setDetailTab("config")} variant="primary">
                          配置参数
                        </Button>
                      )}
                    </div>
                  </div>
                </>
              )}

              {resolvedTab === "config" && activeHasConfig && (
                <PluginConfigPanel
                  plugin={activePlugin}
                  onNotice={handleNotice}
                  onError={handleError}
                />
              )}

              {resolvedTab === "ui" &&
                activeHasUi &&
                (activePlugin.uiEnabled === false ? (
                  <EmptyState className="py-8" />
                ) : (
                  <PluginUiPanel plugin={activePlugin} />
                ))}
            </CardGroup>
          )
        }
      />

      <ConfirmDialog
        open={uninstallTarget !== null}
        title="卸载插件？"
        description={
          uninstallTarget
            ? `确定卸载插件「${uninstallTarget.manifest.name || uninstallTarget.manifest.id}」？`
            : undefined
        }
        confirmLabel="卸载"
        danger
        onClose={() => setUninstallTarget(null)}
        onConfirm={async () => {
          if (!uninstallTarget) return;
          const run = scope.begin();
          if (!run) return;
          const id = uninstallTarget.manifest.id;
          const label = uninstallTarget.manifest.name || id;
          setError(null);
          try {
            await run.client.uninstallPlugin(id);
          } catch (e) {
            if (!run.isCurrent()) return;
            throw e;
          }
          if (!run.isCurrent()) return;
          setUninstallTarget(null);
          setNotice(`已卸载插件：${label}`);
          await reload(null).catch((e) => {
            run.apply(() => setError(e instanceof Error ? e.message : String(e)));
          });
        }}
      />
    </div>
  );
}
