import { useEffect, useRef, useState } from "react";
import type { InstalledPlugin, PluginPermissionTier, StagedPlugin } from "@/api/configTypes";
import type { PluginRuntimeStatus } from "@/api/runtimeTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import { ConfirmDialog, FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";
import { PluginUiModal } from "./PluginUiModal";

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
    bannerCls: "border-[var(--mio-accent)]/30 bg-[var(--mio-accent-soft)]/55 text-[var(--mio-accent-soft-fg)]",
    desc: "申请了外网或读取类隐私权限，请确认来源可信。",
  },
  TIER3_HIGH_RISK: {
    label: "三级高敏",
    badgeCls: "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]",
    bannerCls: "border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)]/80 text-[var(--mio-danger)]",
    desc: "申请了系统命令、写文件或设备控制等高敏感权限，须二次确认后方可安装。",
  },
};

function tierMetaOf(tier: PluginPermissionTier | undefined) {
  return TIER_META[tier ?? "TIER1_ROUTINE"] ?? TIER_META.TIER1_ROUTINE;
}

/**
 * 设置分区：插件管理（列表 + ZIP 上传预检 + 三档安装期风险围栏二次确认 + 键值配置 + 启停与卸载）。
 */
export function PluginsSection({ createSignal }: PluginsSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [plugins, setPlugins] = useState<InstalledPlugin[]>([]);
  const [runtimeMap, setRuntimeMap] = useState<Record<string, PluginRuntimeStatus>>({});
  const [uiModalPlugin, setUiModalPlugin] = useState<InstalledPlugin | null>(null);
  const [staged, setStaged] = useState<StagedPlugin | null>(null);
  const [confirmHighRisk, setConfirmHighRisk] = useState(false);
  const [installing, setInstalling] = useState(false);
  const [stagingBusy, setStagingBusy] = useState(false);

  const [configTarget, setConfigTarget] = useState<InstalledPlugin | null>(null);
  const [configEntries, setConfigEntries] = useState<Array<{ key: string; value: string }>>([]);
  const [newKey, setNewKey] = useState("");
  const [newVal, setNewVal] = useState("");
  const [savingConfig, setSavingConfig] = useState(false);

  const [uninstallTarget, setUninstallTarget] = useState<InstalledPlugin | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const fileInputRef = useRef<HTMLInputElement>(null);
  const lastSignalRef = useRef(createSignal);

  async function reload() {
    if (!client) return;
    const [list, statuses] = await Promise.all([
      client.listPlugins(),
      client.listPluginRuntimeStatuses(),
    ]);
    setPlugins(list);
    const map: Record<string, PluginRuntimeStatus> = {};
    for (const st of statuses) map[st.pluginId] = st;
    setRuntimeMap(map);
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
    reload().catch((e) => setError(e instanceof Error ? e.message : String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      fileInputRef.current?.click();
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return <DisconnectedCard />;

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
      setStaged(null);
      setConfirmHighRisk(false);
      await reload();
      setNotice(`已安装插件：${installedManifest.name || installedManifest.id || fallbackName}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setInstalling(false);
    }
  }

  async function openConfig(plugin: InstalledPlugin) {
    if (!client) return;
    setError(null);
    setConfigTarget(plugin);
    setNewKey("");
    setNewVal("");
    try {
      const map = await client.getPluginConfig(plugin.manifest.id);
      setConfigEntries(Object.entries(map).map(([key, value]) => ({ key, value })));
    } catch (e) {
      setConfigEntries([]);
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function handleSaveConfigRow(key: string, value: string) {
    if (!client || !configTarget || !key.trim()) return;
    setSavingConfig(true);
    setError(null);
    try {
      await client.setPluginConfig(configTarget.manifest.id, key.trim(), value);
      const map = await client.getPluginConfig(configTarget.manifest.id);
      setConfigEntries(Object.entries(map).map(([k, v]) => ({ key: k, value: v })));
      setNewKey("");
      setNewVal("");
      setNotice(`已保存配置项：${key.trim()}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSavingConfig(false);
    }
  }

  async function handleConfirmUninstall() {
    if (!client || !uninstallTarget) return;
    const id = uninstallTarget.manifest.id;
    const label = uninstallTarget.manifest.name || id;
    setError(null);
    try {
      await client.uninstallPlugin(id);
      setUninstallTarget(null);
      await reload();
      setNotice(`已卸载插件：${label}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  const stagedTier = staged ? tierMetaOf(staged.risk.tier) : null;
  const needsSecondConfirm = Boolean(staged?.risk.requiresSecondConfirm);

  return (
    <div className="flex flex-col gap-4">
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

      <StatusBanner error={error} notice={stagingBusy ? "正在解析插件包并做风险预检…" : notice} />

      <CardGroup
        title={`已安装插件（${plugins.length}）`}
        titleAction={
          <button
            type="button"
            disabled={stagingBusy}
            onClick={() => fileInputRef.current?.click()}
            className={`${GHOST_BTN_CLS} inline-flex items-center gap-1.5`}
          >
            <AppIcons.Import className="h-3.5 w-3.5" />
            <span>从 ZIP 安装</span>
          </button>
        }
        bodyClassName="flex flex-col gap-2.5"
      >

        {plugins.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          <div className="flex flex-col gap-2">
            {plugins.map((p) => {
              const id = p.manifest?.id || p.dirPath;
              const name = p.manifest?.name || id;
              const version = p.manifest?.version || "1.0.0";
              const desc = p.manifest?.description || "";
              const tools = p.manifest?.tools ?? [];
              const perms = p.manifest?.permissions ?? [];
              const tier = tierMetaOf(p.risk?.tier);

              return (
                <div
                  key={id}
                  className="flex items-center justify-between gap-3 rounded-[13px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3.5 py-3"
                >
                  <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="truncate text-[13.5px] font-medium text-[var(--mio-text)]">
                        {name}
                      </span>
                      <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 font-mono text-[10.5px] text-[var(--mio-text-muted)]">
                        v{version}
                      </span>
                      <span className={`rounded-full px-2 py-0.5 text-[10.5px] font-medium ${tier.badgeCls}`}>
                        {tier.label}
                      </span>
                      {tools.length > 0 && (
                        <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px] text-[var(--mio-text-muted)]">
                          {tools.length} 个工具
                        </span>
                      )}
                      {runtimeMap[id] && (
                        <span
                          title={runtimeMap[id].detail || runtimeMap[id].state}
                          className={`rounded-full px-2 py-0.5 text-[10.5px] font-medium ${
                            runtimeMap[id].state.toUpperCase() === "ERROR"
                              ? "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]"
                              : runtimeMap[id].state.toUpperCase() === "RUNNING"
                                ? "bg-[var(--mio-accent-soft)] text-[var(--mio-success)]"
                                : "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]"
                          }`}
                        >
                          {runtimeMap[id].state}
                        </span>
                      )}
                    </div>
                    {desc && (
                      <div className="mt-1 line-clamp-2 text-[12px] text-[var(--mio-text-muted)]">
                        {desc}
                      </div>
                    )}
                    {perms.length > 0 && (
                      <div className="mt-1.5 flex flex-wrap gap-1">
                        {perms.map((perm) => (
                          <span
                            key={perm}
                            className="rounded-md bg-[var(--mio-surface)] px-1.5 py-0.5 font-mono text-[10.5px] text-[var(--mio-text-muted)]"
                          >
                            {perm}
                          </span>
                        ))}
                      </div>
                    )}
                  </div>

                  <div className="flex shrink-0 items-center gap-1.5">
                    {p.enabled && (
                      <button
                        type="button"
                        onClick={() => setUiModalPlugin(p)}
                        className={GHOST_BTN_CLS}
                      >
                        界面
                      </button>
                    )}
                    <button
                      type="button"
                      title={p.uiEnabled !== false ? "点击禁用插件界面" : "点击启用插件界面"}
                      onClick={() =>
                        void client
                          .togglePluginUi(id, p.uiEnabled === false)
                          .then(() => reload())
                          .catch((e) => setError(e instanceof Error ? e.message : String(e)))
                      }
                      className={GHOST_BTN_CLS}
                    >
                      {p.uiEnabled !== false ? "UI开" : "UI关"}
                    </button>
                    <IconButton label="插件配置" size="sm" onClick={() => void openConfig(p)}>
                      <AppIcons.ConfigBox className="h-4 w-4" />
                    </IconButton>
                    <TactileSwitch
                      checked={p.enabled}
                      onChange={(enabled) =>
                        void client
                          .togglePlugin(id, enabled)
                          .then(() => reload())
                          .catch((e) => setError(e instanceof Error ? e.message : String(e)))
                      }
                      label={name}
                    />
                    <IconButton
                      label="卸载插件"
                      size="sm"
                      danger
                      onClick={() => setUninstallTarget(p)}
                    >
                      <AppIcons.Delete className="h-3.5 w-3.5" />
                    </IconButton>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </CardGroup>

      {/* 三档安装围栏预检确认弹窗 */}
      <ModalDialog
        open={Boolean(staged)}
        onClose={closeStaged}
        maxWidthClass="max-w-[480px]"
      >
        {staged && stagedTier && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <div className="flex items-center gap-2">
                <span className="text-[15px] font-semibold text-[var(--mio-text)]">安装插件确认</span>
                <span className={`rounded-full px-2 py-0.5 text-[11px] font-medium ${stagedTier.badgeCls}`}>
                  {stagedTier.label}
                </span>
              </div>
              <IconButton label="关闭" size="sm" onClick={closeStaged}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="flex flex-col gap-3.5 p-5">
              <div className="rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/40 px-3.5 py-2.5">
                <div className="flex items-baseline gap-2">
                  <span className="text-[14px] font-semibold text-[var(--mio-text)]">
                    {staged.manifest.name || staged.manifest.id}
                  </span>
                  <span className="font-mono text-[11px] text-[var(--mio-text-muted)]">
                    {staged.manifest.id} · v{staged.manifest.version}
                  </span>
                </div>
                {staged.manifest.description && (
                  <div className="mt-1 text-[12px] text-[var(--mio-text-muted)]">
                    {staged.manifest.description}
                  </div>
                )}
              </div>

              <div className={`rounded-[12px] border px-3.5 py-2.5 text-[12px] leading-relaxed ${stagedTier.bannerCls}`}>
                <div className="font-medium">{stagedTier.desc}</div>
                {staged.risk.warnings.length > 0 && (
                  <ul className="mb-0 mt-1.5 list-disc pl-4">
                    {staged.risk.warnings.map((w, i) => (
                      <li key={i}>{w}</li>
                    ))}
                  </ul>
                )}
              </div>

              {staged.manifest.permissions.length > 0 && (
                <div>
                  <div className="mb-1 text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                    声明权限（{staged.manifest.permissions.length}）
                  </div>
                  <div className="flex flex-wrap gap-1.5">
                    {staged.manifest.permissions.map((perm) => (
                      <span
                        key={perm}
                        className="rounded-md border border-[var(--mio-border)] bg-[var(--mio-surface)] px-2 py-0.5 font-mono text-[11px] text-[var(--mio-text)]"
                      >
                        {perm}
                      </span>
                    ))}
                  </div>
                </div>
              )}

              {staged.manifest.tools.length > 0 && (
                <div>
                  <div className="mb-1 text-[11.5px] font-medium text-[var(--mio-text-muted)]">
                    注册工具（{staged.manifest.tools.length}）
                  </div>
                  <div className="flex flex-wrap gap-1.5">
                    {staged.manifest.tools.map((t) => (
                      <span
                        key={t.name}
                        className="rounded-md bg-[var(--mio-surface-container)] px-2 py-0.5 font-mono text-[11px] text-[var(--mio-text)]"
                      >
                        {t.name}
                      </span>
                    ))}
                  </div>
                </div>
              )}

              {needsSecondConfirm && (
                <label className="flex cursor-pointer items-start gap-2 rounded-[11px] border border-[var(--mio-danger)]/30 bg-[var(--mio-danger-soft)]/35 px-3 py-2.5 text-[12px] text-[var(--mio-text)]">
                  <input
                    type="checkbox"
                    checked={confirmHighRisk}
                    onChange={(e) => setConfirmHighRisk(e.target.checked)}
                    className="mt-0.5 shrink-0 accent-[var(--mio-danger)]"
                  />
                  <span>我已知晓上述三级高敏感权限风险，确认信任并安装此插件。</span>
                </label>
              )}

              <div className="flex justify-end gap-2 pt-1">
                <button
                  type="button"
                  disabled={installing}
                  onClick={closeStaged}
                  className={GHOST_BTN_CLS}
                >
                  取消
                </button>
                <button
                  type="button"
                  disabled={installing || (needsSecondConfirm && !confirmHighRisk)}
                  onClick={() => void handleInstallConfirm()}
                  className={PRIMARY_BTN_CLS}
                >
                  {installing ? "安装中…" : "确认安装"}
                </button>
              </div>
            </div>
          </>
        )}
      </ModalDialog>

      {/* 插件键值配置弹窗 */}
      <ModalDialog
        open={Boolean(configTarget)}
        onClose={() => setConfigTarget(null)}
        maxWidthClass="max-w-[480px]"
      >
        {configTarget && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="truncate text-[15px] font-semibold text-[var(--mio-text)]">
                配置：{configTarget.manifest.name || configTarget.manifest.id}
              </span>
              <IconButton label="关闭" size="sm" onClick={() => setConfigTarget(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="flex flex-col gap-3.5 p-5">
              {configEntries.length === 0 ? (
                <EmptyState className="py-4" />
              ) : (
                <div className="flex max-h-[220px] flex-col gap-2 overflow-y-auto">
                  {configEntries.map((row, idx) => (
                    <div key={row.key} className="flex items-center gap-2">
                      <span className="w-[120px] shrink-0 truncate font-mono text-[12px] text-[var(--mio-text-muted)]">
                        {row.key}
                      </span>
                      <input
                        value={row.value}
                        onChange={(e) => {
                          const v = e.target.value;
                          setConfigEntries((prev) =>
                            prev.map((it, i) => (i === idx ? { ...it, value: v } : it)),
                          );
                        }}
                        className={`${FIELD_CLS} font-mono`}
                      />
                      <button
                        type="button"
                        disabled={savingConfig}
                        onClick={() => void handleSaveConfigRow(row.key, row.value)}
                        className={GHOST_BTN_CLS}
                      >
                        保存
                      </button>
                    </div>
                  ))}
                </div>
              )}

              <div className="h-px bg-[var(--mio-border)]/70" />
              <div className="grid grid-cols-2 gap-2">
                <FieldLabel label="新增键名">
                  <input
                    value={newKey}
                    onChange={(e) => setNewKey(e.target.value)}
                    placeholder="api_key"
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
                <FieldLabel label="配置值">
                  <input
                    value={newVal}
                    onChange={(e) => setNewVal(e.target.value)}
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
              </div>
              <div className="flex justify-end gap-2">
                <button type="button" onClick={() => setConfigTarget(null)} className={GHOST_BTN_CLS}>
                  关闭
                </button>
                <button
                  type="button"
                  disabled={savingConfig || !newKey.trim()}
                  onClick={() => void handleSaveConfigRow(newKey, newVal)}
                  className={PRIMARY_BTN_CLS}
                >
                  添加配置
                </button>
              </div>
            </div>
          </>
        )}
      </ModalDialog>

      <ConfirmDialog
        open={Boolean(uninstallTarget)}
        title="卸载插件"
        description={
          uninstallTarget
            ? `确定卸载「${uninstallTarget.manifest.name || uninstallTarget.manifest.id}」？卸载后其注册工具将立即停用。`
            : undefined
        }
        confirmLabel="确认卸载"
        danger
        onConfirm={() => void handleConfirmUninstall()}
        onClose={() => setUninstallTarget(null)}
      />

      <PluginUiModal
        plugin={uiModalPlugin}
        onClose={() => setUiModalPlugin(null)}
      />
    </div>
  );
}
