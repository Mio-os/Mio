import { useEffect, useRef, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type { WorkEnv } from "@/api/configTypes";
import type { WorkEnvExtension } from "@/api/runtimeTypes";
import {
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  IconButton,
  ListRow,
  MasterDetailLayout,
  PRIMARY_BTN_CLS,
  SegmentedPill,
  StatusBanner,
  TactileSwitch,
  type SegmentedOption,
} from "@/designsystem";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";
import { useNodeStore } from "@/store/nodeStore";
import { WorkEnvFilesPanel } from "./WorkEnvFilesPanel";

type WorkEnvDetailTab = "config" | "files";

const WORKENV_TABS: readonly SegmentedOption<WorkEnvDetailTab>[] = [
  { value: "config", label: "基础与扩展" },
  { value: "files", label: "容器文件" },
];

interface WorkEnvSectionProps {
  createSignal: number;
}

/**
 * 设置模块：工作环境（主从双栏直出，零编辑弹窗；左侧容器列表，右侧基础/扩展设置与内联文件浏览）。
 */
export function WorkEnvSection({ createSignal }: WorkEnvSectionProps) {
  const client = useNodeStore((s) => s.client);
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const hasProot = hasNodeCapability(serverInfo, "workenv.proot");
  const [list, setList] = useState<WorkEnv[]>([]);
  const [supportsContainer, setSupportsContainer] = useState<boolean | null>(null);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [detailTab, setDetailTab] = useState<WorkEnvDetailTab>("config");

  const [creatingMode, setCreatingMode] = useState(false);
  const [newName, setNewName] = useState("");
  const [creating, setCreating] = useState(false);

  const [editName, setEditName] = useState("");
  const [extValue, setExtValue] = useState<WorkEnvExtension>({ global: false, nativeShell: false });
  const [loadingExt, setLoadingExt] = useState(false);
  const [savingConfig, setSavingConfig] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<WorkEnv | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function reload(preferId?: string | null) {
    if (!client) return;
    const [envs, cap] = await Promise.all([
      client.listWorkEnvs(),
      client.getWorkEnvCapabilities().catch(() => null),
    ]);
    const filtered = envs.filter((e) => e.kind !== "HOST_DIRECT");
    setList(filtered);
    setSupportsContainer(cap ? cap.supportsContainer : null);
    setSelectedId((prev) => {
      const target = preferId !== undefined ? preferId : prev;
      if (target && filtered.some((w) => w.id === target)) return target;
      return filtered[0]?.id ?? null;
    });
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setNewName("");
      setCreatingMode(true);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  const selected = list.find((w) => w.id === selectedId) ?? null;

  useEffect(() => {
    if (!client || creatingMode || !selected) return;
    setEditName(selected.name);
    setLoadingExt(true);
    setError(null);
    let cancelled = false;
    void client
      .getWorkEnvExtension(selected.id)
      .then((ext) => {
        if (!cancelled) setExtValue(ext);
      })
      .catch((e) => {
        if (!cancelled) {
          setError(`读取容器扩展配置失败：${e instanceof Error ? e.message : String(e)}`);
        }
      })
      .finally(() => {
        if (!cancelled) setLoadingExt(false);
      });
    return () => {
      cancelled = true;
    };
  }, [client, creatingMode, selected?.id]);

  if (!client) return <DisconnectedCard />;

  async function handleCreate() {
    if (!client || !newName.trim()) return;
    setCreating(true);
    setError(null);
    setNotice(null);
    try {
      const created = await client.createWorkEnv(newName.trim());
      setCreatingMode(false);
      setNewName("");
      await reload(created?.id ?? null);
      setDetailTab("config");
      setNotice("已新建脚本容器环境");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setCreating(false);
    }
  }

  async function handleSaveConfig() {
    if (!client || !selected || !editName.trim()) return;
    setSavingConfig(true);
    setError(null);
    setNotice(null);
    try {
      if (editName.trim() !== selected.name) {
        await client.renameWorkEnv(selected.id, editName.trim());
      }
      const ok = await client.putWorkEnvExtension(selected.id, extValue);
      if (!ok) throw new Error("保存扩展选项失败");
      await reload(selected.id);
      setNotice(`已保存容器「${editName.trim()}」的配置`);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSavingConfig(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <MasterDetailLayout
        leftWidth={256}
        listTitle={`脚本容器（${list.length}）`}
        emptyIcon="WorkEnv"
        emptyAction={
          supportsContainer !== null ? (
            <span className="rounded-full bg-[var(--mio-surface-container)] px-2.5 py-0.5 text-[11px] text-[var(--mio-text-muted)]">
              {hasProot ? "PRoot" : supportsContainer ? "容器就绪" : "隔离目录"}
            </span>
          ) : undefined
        }
        listTitleAction={
          supportsContainer !== null ? (
            <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px] text-[var(--mio-text-muted)]">
              {hasProot ? "PRoot" : supportsContainer ? "容器就绪" : "隔离目录"}
            </span>
          ) : undefined
        }
        listEmpty={list.length === 0}
        listContent={list.map((w) => {
          const active = !creatingMode && w.id === selected?.id;
          return (
            <ListRow
              key={w.id}
              appearance="grouped"
              active={active}
              onClick={() => {
                setCreatingMode(false);
                setSelectedId(w.id);
              }}
              leading={<AppIcons.WorkEnv className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />}
              title={w.name}
              subtitle={<span className="font-mono">{w.id}</span>}
            />
          );
        })}
        detailContent={
          creatingMode ? (
            <CardGroup>
              <DetailPanelHeader title="新建脚本容器" subtitle="独立的脚本运行隔离目录与环境" />
              <div className="mt-4 flex flex-col gap-4">
                <FieldLabel label="容器名称">
                  <input
                    autoFocus
                    value={newName}
                    onChange={(e) => setNewName(e.target.value)}
                    onKeyDown={(e) => e.key === "Enter" && void handleCreate()}
                    placeholder="如：python-sandbox"
                    className={FIELD_CLS}
                  />
                </FieldLabel>
                <div className="flex justify-end gap-2">
                  <button
                    type="button"
                    onClick={() => setCreatingMode(false)}
                    className={GHOST_BTN_CLS}
                  >
                    取消
                  </button>
                  <button
                    type="button"
                    disabled={!newName.trim() || creating}
                    onClick={() => void handleCreate()}
                    className={PRIMARY_BTN_CLS}
                  >
                    {creating ? "创建中…" : "创建容器"}
                  </button>
                </div>
              </div>
            </CardGroup>
          ) : selected ? (
            <CardGroup>
              <DetailPanelHeader
                title={selected.name}
                subtitle={<span className="font-mono">{selected.id}</span>}
                actions={
                  <div className="flex items-center gap-2">
                    <SegmentedPill
                      value={detailTab}
                      options={WORKENV_TABS}
                      onChange={setDetailTab}
                      size="sm"
                    />
                    <IconButton
                      label="删除容器"
                      size="sm"
                      danger
                      onClick={() => setDeleteTarget(selected)}
                    >
                      <AppIcons.Delete className="h-3.5 w-3.5" />
                    </IconButton>
                  </div>
                }
              />

              <div className="mt-4">
                {detailTab === "config" ? (
                  <div className="flex flex-col gap-4">
                    <FieldLabel label="容器名称">
                      <input
                        value={editName}
                        onChange={(e) => setEditName(e.target.value)}
                        className={FIELD_CLS}
                      />
                    </FieldLabel>
                    {loadingExt ? (
                      <div className="py-4 text-center text-[12.5px] text-[var(--mio-text-muted)]">
                        读取扩展配置…
                      </div>
                    ) : (
                      <div className="divide-y divide-[var(--mio-hairline)] rounded-[11px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3.5">
                        <div className="flex items-center justify-between gap-3 py-2.5">
                          <div>
                            <div className="text-[13px] font-medium text-[var(--mio-text)]">
                              全局共享容器
                            </div>
                            <div className="text-[11.5px] text-[var(--mio-text-muted)]">
                              允许跨工作区复用该脚本容器环境
                            </div>
                          </div>
                          <TactileSwitch
                            checked={extValue.global}
                            onChange={(global) => setExtValue((v) => ({ ...v, global }))}
                            label="全局共享容器"
                          />
                        </div>
                        <div className="flex items-center justify-between gap-3 py-2.5">
                          <div>
                            <div className="text-[13px] font-medium text-[var(--mio-text)]">
                              宿主机原生终端
                            </div>
                            <div className="text-[11.5px] text-[var(--mio-text-muted)]">
                              优先使用宿主机原生 Shell 执行命令
                            </div>
                          </div>
                          <TactileSwitch
                            checked={extValue.nativeShell}
                            onChange={(nativeShell) => setExtValue((v) => ({ ...v, nativeShell }))}
                            label="宿主机原生终端"
                          />
                        </div>
                      </div>
                    )}
                    <div className="flex justify-end">
                      <button
                        type="button"
                        disabled={!editName.trim() || loadingExt || savingConfig}
                        onClick={() => void handleSaveConfig()}
                        className={PRIMARY_BTN_CLS}
                      >
                        {savingConfig ? "保存中…" : "保存配置"}
                      </button>
                    </div>
                  </div>
                ) : (
                  <WorkEnvFilesPanel workEnv={selected} />
                )}
              </div>
            </CardGroup>
          ) : null
        }
      />

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除脚本容器？"
        description={
          deleteTarget
            ? `确定删除脚本容器「${deleteTarget.name}」及其内部隔离文件？此操作不可撤销。`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={async () => {
          if (!client || !deleteTarget) return;
          const target = deleteTarget;
          setDeleteTarget(null);
          await client.deleteWorkEnv(target.id);
          await reload(selectedId === target.id ? null : selectedId);
          setNotice(`已删除脚本容器：${target.name}`);
        }}
      />
    </div>
  );
}
