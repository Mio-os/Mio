import { useEffect, useRef, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type { WorkEnv, WorkEnvCapability } from "@/api/configTypes";
import type { LinuxEnvSnapshot } from "@/api/runtimeTypes";
import {
  AppIcons,
  Button,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  FieldLabel,
  IconButton,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  StatusBanner,
  TextInput,
  type SegmentedOption,
} from "@/designsystem";
import { DisconnectedCard } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import {
  formatLinuxEnvStatus,
  WorkEnvContainerPanel,
} from "./WorkEnvContainerPanel";
import { WorkEnvFilesPanel } from "./WorkEnvFilesPanel";

type WorkEnvDetailTab = "config" | "files";

const WORKENV_TABS: readonly SegmentedOption<WorkEnvDetailTab>[] = [
  { value: "config", label: "配置" },
  { value: "files", label: "文件" },
];

interface WorkEnvSectionProps {
  createSignal: number;
}

/**
 * 设置模块：工作环境（主从双栏直出，零编辑弹窗；对齐 ADR-0003，已移除废弃拓展开关，
 * 容器节点展示独立 Linux rootfs 状态/装卸与容器内部文件，非容器节点展示宿主机能力与隔离目录）。
 */
export function WorkEnvSection({ createSignal }: WorkEnvSectionProps) {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("workenv", "linux_env");
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const hasProot = hasNodeCapability(serverInfo, "workenv.proot");
  const [list, setList] = useState<WorkEnv[]>([]);
  const [capability, setCapability] = useState<WorkEnvCapability | null>(null);
  const [linuxEnvSnapshot, setLinuxEnvSnapshot] = useState<LinuxEnvSnapshot | null>(null);
  const [containerPath, setContainerPath] = useState("");
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [detailTab, setDetailTab] = useState<WorkEnvDetailTab>("config");

  const [creatingMode, setCreatingMode] = useState(false);
  const [newName, setNewName] = useState("");
  const [creating, setCreating] = useState(false);

  const [editName, setEditName] = useState("");
  const [savingName, setSavingName] = useState(false);
  const [deletingId, setDeletingId] = useState<string | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<WorkEnv | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const deletingIdRef = useRef<string | null>(null);
  const clientRef = useRef(client);
  clientRef.current = client;
  const loadSeqRef = useRef(0);

  async function reload(preferId?: string | null) {
    if (!client) return;
    const reqClient = client;
    const seq = ++loadSeqRef.current;
    const [envsRes, capRes] = await Promise.allSettled([
      reqClient.listWorkEnvs(),
      reqClient.getWorkEnvCapabilities(),
    ]);
    if (seq !== loadSeqRef.current || clientRef.current !== reqClient) return;
    if (envsRes.status === "rejected") throw envsRes.reason;
    const envs = envsRes.value;
    const errs: string[] = [];
    const cap = capRes.status === "fulfilled" ? capRes.value : null;
    if (capRes.status === "rejected") {
      errs.push(
        `读取环境能力失败：${capRes.reason instanceof Error ? capRes.reason.message : String(capRes.reason)}`,
      );
    }
    const activeDeletingId = deletingIdRef.current;
    const filtered = envs.filter(
      (e) => e.kind !== "HOST_DIRECT" && e.id !== activeDeletingId,
    );
    setList(filtered);
    setCapability(cap);
    if (cap?.supportsContainer) {
      try {
        const snap = await reqClient.getLinuxEnvSnapshot();
        if (seq !== loadSeqRef.current || clientRef.current !== reqClient) return;
        setLinuxEnvSnapshot(snap);
      } catch (e) {
        if (seq !== loadSeqRef.current || clientRef.current !== reqClient) return;
        setLinuxEnvSnapshot(null);
        errs.push(`读取容器状态失败：${e instanceof Error ? e.message : String(e)}`);
      }
    } else {
      setLinuxEnvSnapshot(null);
    }
    setSelectedId((prev) => {
      const target = preferId !== undefined ? preferId : prev;
      if (target && filtered.some((w) => w.id === target)) return target;
      return filtered[0]?.id ?? null;
    });
    if (errs.length > 0) setError(errs.join("；"));
  }

  useEffect(() => {
    loadSeqRef.current += 1;
    deletingIdRef.current = null;
    setList([]);
    setCapability(null);
    setLinuxEnvSnapshot(null);
    setContainerPath("");
    setSelectedId(null);
    setDetailTab("config");
    setCreatingMode(false);
    setNewName("");
    setCreating(false);
    setEditName("");
    setSavingName(false);
    setDeletingId(null);
    setDeleteTarget(null);
    setNotice(null);
    setError(null);
  }, [client]);

  useEffect(() => {
    if (!client) return;
    let cancelled = false;
    const reqClient = client;
    reload().catch((e) => {
      if (!cancelled && clientRef.current === reqClient) {
        setError(e instanceof Error ? e.message : String(e));
      }
    });
    return () => {
      cancelled = true;
    };
  }, [client, scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setNewName("");
      setCreatingMode(true);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  const selected = list.find((w) => w.id === selectedId) ?? null;
  const supportsContainer = capability ? capability.supportsContainer : null;
  const selectedStatus = selected
    ? (linuxEnvSnapshot?.statuses[selected.id] ?? { type: "not_installed" as const })
    : null;
  const selectedContainerReady = selectedStatus?.type === "installed";

  useEffect(() => {
    if (!client || creatingMode || !selected) {
      setContainerPath("");
      return;
    }
    setEditName(selected.name);
    if (!supportsContainer) {
      setContainerPath("");
      return;
    }
    let cancelled = false;
    const reqClient = client;
    void reqClient
      .getLinuxEnvPath(selected.id)
      .then((path) => {
        if (!cancelled && clientRef.current === reqClient) setContainerPath(path);
      })
      .catch((e) => {
        if (!cancelled && clientRef.current === reqClient) {
          setContainerPath("");
          setError(`读取容器路径失败：${e instanceof Error ? e.message : String(e)}`);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [client, creatingMode, selected?.id, supportsContainer, selectedContainerReady]);

  if (!client) return <DisconnectedCard />;

  const capabilityBadge =
    supportsContainer !== null ? (
      <span className="rounded-full bg-[var(--mio-surface-container)] px-2.5 py-0.5 text-[10.5px] text-[var(--mio-text-muted)]">
        {hasProot ? "PRoot 容器" : supportsContainer ? "容器就绪" : "宿主机环境"}
      </span>
    ) : undefined;

  async function handleCreate() {
    if (!client || !newName.trim() || creating) return;
    const reqClient = client;
    setCreating(true);
    setError(null);
    setNotice(null);
    try {
      const created = await reqClient.createWorkEnv(newName.trim());
      if (clientRef.current !== reqClient) return;
      setCreatingMode(false);
      setNewName("");
      await reload(created?.id ?? null);
      if (clientRef.current === reqClient) {
        setDetailTab("config");
        setNotice("已新建工作环境");
      }
    } catch (e) {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (clientRef.current === reqClient) setCreating(false);
    }
  }

  async function handleSaveName() {
    if (!client || !selected || !editName.trim() || savingName) return;
    const reqClient = client;
    const trimmed = editName.trim();
    const targetId = selected.id;
    const prevName = selected.name;
    setSavingName(true);
    setError(null);
    setNotice(null);
    try {
      if (trimmed !== prevName) {
        await reqClient.renameWorkEnv(targetId, trimmed);
        if (clientRef.current !== reqClient) return;
        await reload(targetId);
      }
      if (clientRef.current === reqClient) setNotice(`已保存工作环境「${trimmed}」`);
    } catch (e) {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (clientRef.current === reqClient) setSavingName(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <MasterDetailLayout
        leftWidth={256}
        listTitle={`工作环境（${list.length}）`}
        emptyIcon="WorkEnv"
        emptyAction={capabilityBadge}
        listTitleAction={capabilityBadge}
        listEmpty={list.length === 0}
        listContent={list.map((w) => {
          const active = !creatingMode && w.id === selected?.id;
          const rowStatus = supportsContainer ? linuxEnvSnapshot?.statuses[w.id] : null;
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
              subtitle={
                rowStatus ? (
                  <span>{formatLinuxEnvStatus(rowStatus)}</span>
                ) : (
                  <span className="font-mono">{w.id}</span>
                )
              }
            />
          );
        })}
        detailContent={
          creatingMode ? (
            <CardGroup>
              <DetailPanelHeader title="新建工作环境" subtitle="独立容器与运行环境" />
              <div className="mt-4 flex flex-col gap-4">
                <FieldLabel label="环境名称">
                  <TextInput
                    autoFocus
                    value={newName}
                    onChange={(e) => setNewName(e.target.value)}
                    onKeyDown={(e) => e.key === "Enter" && void handleCreate()}
                    placeholder="如：Python 容器"
                  />
                </FieldLabel>
                <div className="flex justify-end gap-2">
                  <Button onClick={() => setCreatingMode(false)} variant="secondary">
                    取消
                  </Button>
                  <Button
                    disabled={!newName.trim() || creating}
                    onClick={() => void handleCreate()}
                    variant="primary"
                  >
                    {creating ? "创建中…" : "创建"}
                  </Button>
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
                      label="删除工作环境"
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
                    <FieldLabel label="名称">
                      <div className="flex items-center gap-2">
                        <TextInput
                          value={editName}
                          onChange={(e) => setEditName(e.target.value)}
                          onKeyDown={(e) => e.key === "Enter" && void handleSaveName()}
                          className="flex-1"
                        />
                        <Button
                          disabled={
                            !editName.trim() ||
                            editName.trim() === selected.name ||
                            savingName
                          }
                          onClick={() => void handleSaveName()}
                          variant="primary"
                        >
                          {savingName ? "保存中…" : "保存"}
                        </Button>
                      </div>
                    </FieldLabel>

                    <WorkEnvContainerPanel
                      workEnvId={selected.id}
                      workEnvName={selected.name}
                      capability={capability}
                      linuxEnvSnapshot={linuxEnvSnapshot}
                      containerPath={containerPath}
                      onChanged={() => reload(selected.id)}
                      onNotice={setNotice}
                      onError={setError}
                    />
                  </div>
                ) : deletingId !== selected.id ? (
                  <WorkEnvFilesPanel
                    workEnv={selected}
                    supportsContainer={supportsContainer}
                    containerReady={selectedContainerReady}
                  />
                ) : null}
              </div>
            </CardGroup>
          ) : null
        }
      />

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除工作环境？"
        description={
          deleteTarget
            ? `确定删除工作环境「${deleteTarget.name}」及其内部容器文件？此操作不可撤销。`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={async () => {
          if (!client || !deleteTarget) return;
          const reqClient = client;
          const target = deleteTarget;
          const wasSelected = selectedId === target.id;
          const remaining = list.filter((w) => w.id !== target.id);
          const nextSelectedId = wasSelected ? (remaining[0]?.id ?? null) : selectedId;
          setDeleteTarget(null);
          setError(null);
          setNotice(null);
          // 删除请求发出前即刻卸载文件子面板并移除已删容器，杜绝 SSE invalidate(WORKENV) 触发对已删 ID 的 404 脏请求
          deletingIdRef.current = target.id;
          setDeletingId(target.id);
          setList(remaining);
          if (wasSelected) {
            setDetailTab("config");
            setSelectedId(nextSelectedId);
          }
          try {
            await reqClient.deleteWorkEnv(target.id);
          } catch (e) {
            if (clientRef.current !== reqClient) return;
            deletingIdRef.current = null;
            setDeletingId(null);
            setError(e instanceof Error ? e.message : String(e));
            await reload(target.id).catch((err) => {
              if (clientRef.current === reqClient) {
                setError(err instanceof Error ? err.message : String(err));
              }
            });
            return;
          }
          if (clientRef.current !== reqClient) return;
          deletingIdRef.current = null;
          setDeletingId(null);
          setNotice(`已删除工作环境：${target.name}`);
          await reload(nextSelectedId).catch((err) => {
            if (clientRef.current === reqClient) {
              setError(err instanceof Error ? err.message : String(err));
            }
          });
        }}
      />
    </div>
  );
}
