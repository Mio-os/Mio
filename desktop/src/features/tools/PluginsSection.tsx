import { useCallback, useEffect, useRef, useState } from "react";
import type { InstalledPlugin, PluginPermissionTier, StagedPlugin } from "@/api/configTypes";
import { extractPluginSettings, extractPluginUi } from "@/api/pluginAdapter";
import type { PluginRuntimeStatus } from "@/api/runtimeTypes";
import {
  AppIcons,
  Badge,
  Button,
  CardGroup,
  Checkbox,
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
import { DisconnectedCard } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { PluginConfigPanel } from "./PluginConfigPanel";
import { PluginUiPanel } from "./PluginUiPanel";

type PluginDetailTab = "overview" | "config" | "ui";

interface PluginsSectionProps {
  createSignal: number;
}

const TIER_META: Record<
  PluginPermissionTier,
  { label: string; badgeCls: string; bannerCls: string; desc: string }
> = {
  TIER1_ROUTINE: {
    label: "一级常规",
    badgeCls: "bg-[var(--mio-success)]/15 text-[var(--mio-success)]",
    bannerCls: "border-[var(--mio-success)]/25 bg-[var(--mio-success)]/10 text-[var(--mio-success)]",
    desc: "常规能力范围，未申请敏感权限。",
  },
  TIER2_PRIVACY: {
    label: "二级隐私提醒",
    badgeCls: "bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]",
    bannerCls:
      "border-[var(--mio-accent)]/30 bg-[var(--mio-accent-soft)]/55 text-[var(--mio-accent-soft-fg)]",
    desc: "申请了外网或读取类隐私权限，请确认来源可信。",
  },
  TIER3_HIGH_RISK: {
    label: "三级高敏",
    badgeCls: "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]",
    bannerCls:
      "border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)]/80 text-[var(--mio-danger)]",
    desc: "申请了系统命令、写文件或设备控制等高敏感权限，须二次确认后方可安装。",
  },
};

function tierMetaOf(tier: PluginPermissionTier | undefined) {
  return TIER_META[tier ?? "TIER1_ROUTINE"] ?? TIER_META.TIER1_ROUTINE;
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
  const [uninstallTarget, setUninstallTarget] = useState<InstalledPlugin | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const fileInputRef = useRef<HTMLInputElement>(null);
  const lastSignalRef = useRef(createSignal);

  const handleNotice = useCallback((msg: string) => setNotice(msg), []);
  const handleError = useCallback((msg: string) => setError(msg), []);

  async function reload(preferId?: string | null) {
    if (!client) return;
    const [list, statuses] = await Promise.all([
      client.listPlugins(),
      client.listPluginRuntimeStatuses(),
    ]);
    setPlugins(list);
    const map: Record<string, PluginRuntimeStatus> = {};
    for (const st of statuses) map[st.pluginId] = st;
    setRuntimeMap(map);
    const targetId = preferId === undefined ? selectedId : preferId;
    const hit = list.find((p) => (p.manifest?.id || p.dirPath) === targetId) ?? list[0] ?? null;
    setSelectedId(hit ? hit.manifest?.id || hit.dirPath : null);
  }

  function closeStaged() {
    if (installing) return;
    const cur = staged;
    setStaged(null);
    if (cur && client) {
      void client.cancelPluginStage(cur.stagingPath).catch(() => {});
    }
  }

  useEffect(() => {
    if (!client) return;
    reload(null).catch((e) => setError(e instanceof Error ? e.message : String(e)));
  }, [client]);

  useEffect(() => {
    if (!client || scopeRev === 0) return;
    reload().catch((e) => setError(e instanceof Error ? e.message : String(e)));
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
    if (!client) return;
    setStagingBusy(true);
    setError(null);
    setNotice(null);
    try {
      const result = await client.stagePluginZip(file);
      setStaged(result);
      setConfirmHighRisk(false);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setStagingBusy(false);
    }
  }

  async function handleInstallConfirm() {
    if (!client || !staged) return;
    setInstalling(true);
    setError(null);
    try {
      const installedManifest = await client.installPlugin({
        stagingPath: staged.stagingPath,
        confirmHighRisk: staged.risk.requiresSecondConfirm ? confirmHighRisk : false,
        removeSource: true,
      });
      const fallbackName = staged.manifest.name || staged.manifest.id;
      const installedId = installedManifest.id || staged.manifest.id;
      setStaged(null);
      setConfirmHighRisk(false);
      await reload(installedId);
      setNotice(`已安装插件：${installedManifest.name || installedId || fallbackName}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setInstalling(false);
    }
  }

  const stagedTier = staged ? tierMetaOf(staged.risk.tier) : null;
  const needsSecondConfirm = Boolean(staged?.risk.requiresSecondConfirm);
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
      />

      <MasterDetailLayout
        listTitle={`已安装插件（${plugins.length}）`}
        emptyIcon="Layers"
        listEmpty={plugins.length === 0 && !staged}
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
                  <span className="rounded-full bg-[var(--mio-accent-soft)] px-1.5 py-0.5 text-[10px] font-medium text-[var(--mio-accent-soft-fg)]">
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
                    <span className={`rounded-full px-1.5 py-0.5 text-[10px] font-medium ${tier.badgeCls}`}>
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
          staged && stagedTier ? (
            <CardGroup bodyClassName="flex flex-col gap-3.5">
              <DetailPanelHeader
                leading={<AppIcons.Plugin className="h-5 w-5 text-[var(--mio-accent)]" />}
                title={`安装插件预检：${staged.manifest.name || staged.manifest.id}`}
                subtitle={`${staged.manifest.id} · v${staged.manifest.version}`}
                actions={
                  <span className={`rounded-full px-2.5 py-0.5 text-[11px] font-medium ${stagedTier.badgeCls}`}>
                    {stagedTier.label}
                  </span>
                }
              />

              <div className={`rounded-[12px] border px-3.5 py-2.5 text-[12px] leading-relaxed ${stagedTier.bannerCls}`}>
                <div className="font-medium">{stagedTier.desc}</div>
                {staged.risk.warnings.length > 0 && (
                  <ul className="mt-1.5 list-disc pl-4">
                    {staged.risk.warnings.map((w, i) => (
                      <li key={i}>{w}</li>
                    ))}
                  </ul>
                )}
              </div>

              {(staged.manifest.permissions ?? []).length > 0 && (
                <div className="flex flex-wrap gap-1.5">
                  {staged.manifest.permissions.map((perm) => (
                    <Badge key={perm} tone="neutral" mono>
                      {perm}
                    </Badge>
                  ))}
                </div>
              )}

              <div className="flex flex-wrap items-center gap-1.5">
                <Badge tone={staged.manifest.hasMioExtension ? "accent" : "success"} size="sm">
                  {staged.manifest.hasMioExtension
                    ? "Mio QuickJS 扩展"
                    : "Agent Plugins 1.0 · 纯社区包"}
                </Badge>
                {(staged.skillNames?.length ?? 0) > 0 && (
                  <Badge tone="neutral" size="sm">
                    附带 {staged.skillNames!.length} 个技能
                  </Badge>
                )}
                {(staged.manifest.mcpServers?.length ?? 0) > 0 && (
                  <Badge tone="neutral" size="sm">
                    声明 {staged.manifest.mcpServers!.length} 个 MCP 服务
                  </Badge>
                )}
              </div>

              {needsSecondConfirm && (
                <label className="flex cursor-pointer items-center gap-2 text-[12.5px] text-[var(--mio-danger)]">
                  <Checkbox
                    checked={confirmHighRisk}
                    onChange={setConfirmHighRisk}
                    className="accent-[var(--mio-danger)]"
                  />
                  <span>我已了解上述三级高敏权限风险，确认安装此插件</span>
                </label>
              )}

              <div className="flex justify-end gap-2 border-t border-[var(--mio-border)]/60 pt-3">
                <Button
                  disabled={installing}
                  onClick={closeStaged}
                  variant="secondary"
                >
                  取消安装
                </Button>
                <Button
                  disabled={installing || (needsSecondConfirm && !confirmHighRisk)}
                  onClick={() => void handleInstallConfirm()}
                  variant="primary"
                >
                  {installing ? "安装中…" : "确认安装"}
                </Button>
              </div>
            </CardGroup>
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
                      className={`rounded-full px-2.5 py-0.5 text-[11px] font-medium ${tierMetaOf(activePlugin.risk?.tier).badgeCls}`}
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
                          className={`rounded-full px-2.5 py-0.5 text-[11px] font-medium ${rt.cls}`}
                        >
                          {rt.label}
                        </span>
                      );
                    })()}
                  </div>

                  {activePlugin.manifest?.description && (
                    <div className="text-[12.5px] leading-relaxed text-[var(--mio-text-muted)]">
                      {activePlugin.manifest.description}
                    </div>
                  )}

                  {(activePlugin.skillNames?.length ?? 0) > 0 && (
                    <div className="flex flex-col gap-1.5">
                      <span className="text-[11.5px] font-medium text-[var(--mio-text-muted)]">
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
                      <span className="text-[11.5px] font-medium text-[var(--mio-text-muted)]">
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
                      <span className="text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                        声明权限
                      </span>
                      <div className="flex flex-wrap gap-1.5">
                        {activePlugin.manifest.permissions.map((perm) => (
                          <span
                            key={perm}
                            className="rounded-md bg-[var(--mio-surface-container)] px-2 py-0.5 font-mono text-[11px] text-[var(--mio-text-muted)]"
                          >
                            {perm}
                          </span>
                        ))}
                      </div>
                    </div>
                  )}

                  <div className="divide-y divide-[var(--mio-hairline)] rounded-[11px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3.5">
                    <div className="flex items-center justify-between py-2.5 text-[13px]">
                      <span className="font-medium text-[var(--mio-text)]">启用插件</span>
                      <TactileSwitch
                        checked={activePlugin.enabled}
                        onChange={(enabled) =>
                          void client
                            .togglePlugin(activeId, enabled)
                            .then(() => reload(activeId))
                            .catch((e) => setError(e instanceof Error ? e.message : String(e)))
                        }
                        label={activePlugin.manifest?.name || activeId}
                      />
                    </div>
                    {activeHasUi && (
                      <div className="flex items-center justify-between py-2.5 text-[13px]">
                        <span className="font-medium text-[var(--mio-text)]">允许插件界面展示</span>
                        <TactileSwitch
                          checked={activePlugin.uiEnabled !== false}
                          onChange={(v) =>
                            void client
                              .togglePluginUi(activeId, v)
                              .then(() => reload(activeId))
                              .catch((e) => setError(e instanceof Error ? e.message : String(e)))
                          }
                          label="允许插件界面展示"
                        />
                      </div>
                    )}
                  </div>

                  <div className="flex flex-wrap items-center justify-between gap-2 border-t border-[var(--mio-border)]/60 pt-3">
                    <Button
                      onClick={() => setUninstallTarget(activePlugin)}
                      variant="danger"
                    >
                      卸载插件
                    </Button>
                    <div className="flex items-center gap-2">
                      {activeHasUi && activePlugin.enabled && (
                        <Button
                          disabled={activePlugin.uiEnabled === false}
                          onClick={() => setDetailTab("ui")}
                          variant="secondary" className="disabled:opacity-45"
                        >
                          打开界面
                        </Button>
                      )}
                      {activeHasConfig && (
                        <Button
                          onClick={() => setDetailTab("config")}
                          variant="primary"
                        >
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

              {resolvedTab === "ui" && activeHasUi && (
                activePlugin.uiEnabled === false ? (
                  <EmptyState className="py-8" />
                ) : (
                  <PluginUiPanel plugin={activePlugin} />
                )
              )}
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
          if (!client || !uninstallTarget) return;
          const id = uninstallTarget.manifest.id;
          const label = uninstallTarget.manifest.name || id;
          setError(null);
          try {
            await client.uninstallPlugin(id);
            setUninstallTarget(null);
            await reload(null);
            setNotice(`已卸载插件：${label}`);
          } catch (e) {
            setError(e instanceof Error ? e.message : String(e));
          }
        }}
      />
    </div>
  );
}
