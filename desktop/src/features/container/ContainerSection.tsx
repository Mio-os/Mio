import { useEffect, useId, useRef, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type { Container, ContainerCapability } from "@/api/configTypes";
import type { ContainerRuntimeSnapshot } from "@/api/runtimeTypes";
import {
  AppIcons,
  Button,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  EmptyState,
  FieldLabel,
  IconButton,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  StatusBanner,
  TextInput,
  type SegmentedOption,
} from "@/designsystem";
import { DisconnectedCard, useClientScope } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { ContainerFilesPanel } from "./ContainerFilesPanel";
import {
  ContainerRuntimePanel,
  formatContainerRuntimeStatus,
} from "./ContainerRuntimePanel";

type ContainerDetailTab = "config" | "files";

const CONTAINER_TABS: readonly SegmentedOption<ContainerDetailTab>[] = [
  { value: "config", label: "配置" },
  { value: "files", label: "文件" },
];

interface ContainerSectionProps {
  createSignal: number;
}

/**
 * 设置模块：Linux 容器（主从双栏直出，零编辑弹窗；对齐 ADR-0003，已移除废弃拓展开关，
 * 仅在声明 `linux_container` 能力的节点上管理独立 Linux rootfs 容器与容器内部文件）。
 */
export function ContainerSection({ createSignal }: ContainerSectionProps) {
  const editNameInputId = useId();
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("containers");
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const hasLinuxContainer = hasNodeCapability(serverInfo, "linux_container");
  const hasProot = hasNodeCapability(serverInfo, "linux_container.proot");
  const [list, setList] = useState<Container[]>([]);
  const [capability, setCapability] = useState<ContainerCapability | null>(null);
  const [runtimeSnapshot, setRuntimeSnapshot] = useState<ContainerRuntimeSnapshot | null>(null);
  const [containerPath, setContainerPath] = useState("");
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [detailTab, setDetailTab] = useState<ContainerDetailTab>("config");

  const [creatingMode, setCreatingMode] = useState(false);
  const [newName, setNewName] = useState("");
  const [creating, setCreating] = useState(false);

  const [editName, setEditName] = useState("");
  const [savingName, setSavingName] = useState(false);
  const [deletingId, setDeletingId] = useState<string | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<Container | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const deletingIdRef = useRef<string | null>(null);
  const scope = useClientScope(client);

  async function reload(preferId?: string | null) {
    if (!hasLinuxContainer) return;
    const run = scope.beginChannel("load");
    if (!run) return;
    const [containersRes, capRes] = await Promise.allSettled([
      run.client.listContainers(),
      run.client.getContainerCapabilities(),
    ]);
    if (!run.isCurrent()) return;
    if (containersRes.status === "rejected") throw containersRes.reason;
    const containers = containersRes.value;
    const errs: string[] = [];
    const cap = capRes.status === "fulfilled" ? capRes.value : null;
    if (capRes.status === "rejected") {
      errs.push(
        `读取容器能力失败：${capRes.reason instanceof Error ? capRes.reason.message : String(capRes.reason)}`,
      );
    }
    const activeDeletingId = deletingIdRef.current;
    const filtered = containers.filter((c) => c.id !== activeDeletingId);
    setList(filtered);
    setCapability(cap);
    if (cap?.supportsContainer) {
      try {
        const snap = await run.client.getContainerRuntimeSnapshot();
        run.apply(() => setRuntimeSnapshot(snap));
      } catch (e) {
        run.apply(() => {
          setRuntimeSnapshot(null);
          errs.push(`读取容器状态失败：${e instanceof Error ? e.message : String(e)}`);
        });
      }
    } else {
      setRuntimeSnapshot(null);
    }
    run.apply(() => {
      setSelectedId((prev) => {
        const target = preferId !== undefined ? preferId : prev;
        if (target && filtered.some((c) => c.id === target)) return target;
        return filtered[0]?.id ?? null;
      });
      if (errs.length > 0) setError(errs.join("；"));
    });
  }

  useEffect(() => {
    scope.invalidateChannel("load");
    scope.invalidateChannel("loadEffect");
    deletingIdRef.current = null;
    setList([]);
    setCapability(null);
    setRuntimeSnapshot(null);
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
  }, [client, hasLinuxContainer, scope]);

  useEffect(() => {
    if (!hasLinuxContainer) {
      scope.invalidateChannel("loadEffect");
      return;
    }
    const run = scope.beginChannel("loadEffect");
    if (!run) return;
    reload().catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
    return () => {
      scope.invalidateChannel("loadEffect");
    };
  }, [client, hasLinuxContainer, scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current && hasLinuxContainer) {
      setNewName("");
      setCreatingMode(true);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal, hasLinuxContainer]);

  const selected = list.find((c) => c.id === selectedId) ?? null;
  const supportsContainer = capability ? capability.supportsContainer : null;
  const selectedStatus = selected
    ? (runtimeSnapshot?.statuses[selected.id] ?? { type: "not_installed" as const })
    : null;
  const selectedContainerReady = selectedStatus?.type === "installed";

  useEffect(() => {
    if (!client || !hasLinuxContainer || creatingMode || !selected) {
      setContainerPath("");
      return;
    }
    setEditName(selected.name);
    if (!supportsContainer) {
      setContainerPath("");
      return;
    }
    const run = scope.beginChannel("containerPath");
    if (!run) return;
    void run.client
      .getContainerPath(selected.id)
      .then((path) => {
        run.apply(() => setContainerPath(path));
      })
      .catch((e) => {
        run.apply(() => {
          setContainerPath("");
          setError(`读取容器路径失败：${e instanceof Error ? e.message : String(e)}`);
        });
      });
    return () => {
      scope.invalidateChannel("containerPath");
    };
  }, [client, hasLinuxContainer, creatingMode, selected?.id, supportsContainer, selectedContainerReady]);

  if (!client) return <DisconnectedCard />;
  if (!hasLinuxContainer) {
    return (
      <CardGroup>
        <EmptyState
          size="panel"
          icon="Container"
          label="当前节点不支持独立 Linux 容器"
        />
      </CardGroup>
    );
  }

  const capabilityBadge =
    supportsContainer !== null ? (
      <span className="rounded-mio-pill bg-[var(--mio-surface-container)] px-2.5 py-0.5 text-mio-2xs text-[var(--mio-text-muted)]">
        {hasProot ? "PRoot 容器" : supportsContainer ? "容器就绪" : "宿主机环境"}
      </span>
    ) : undefined;

  async function handleCreate() {
    if (!newName.trim() || creating) return;
    const run = scope.begin();
    if (!run) return;
    setCreating(true);
    setError(null);
    setNotice(null);
    try {
      const created = await run.client.createContainer(newName.trim());
      if (!run.isCurrent()) return;
      setCreatingMode(false);
      setNewName("");
      await reload(created?.id ?? null);
      run.apply(() => {
        setDetailTab("config");
        setNotice("已新建容器");
      });
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setCreating(false));
    }
  }

  async function handleSaveName() {
    if (!selected || !editName.trim() || savingName) return;
    const run = scope.begin();
    if (!run) return;
    const trimmed = editName.trim();
    const targetId = selected.id;
    const prevName = selected.name;
    setSavingName(true);
    setError(null);
    setNotice(null);
    try {
      if (trimmed !== prevName) {
        await run.client.renameContainer(targetId, trimmed);
        if (!run.isCurrent()) return;
        await reload(targetId);
      }
      run.apply(() => setNotice(`已保存容器「${trimmed}」`));
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setSavingName(false));
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner
        error={error}
        notice={notice}
        onDismiss={() => {
          setError(null);
          setNotice(null);
        }}
      />

      <MasterDetailLayout
        leftWidth={256}
        listTitle={`Linux 容器（${list.length}）`}
        emptyIcon="Container"
        emptyAction={capabilityBadge}
        listTitleAction={capabilityBadge}
        listEmpty={list.length === 0}
        listContent={list.map((c) => {
          const active = !creatingMode && c.id === selected?.id;
          const rowStatus = supportsContainer ? runtimeSnapshot?.statuses[c.id] : null;
          return (
            <ListRow
              key={c.id}
              appearance="grouped"
              active={active}
              onClick={() => {
                setCreatingMode(false);
                setSelectedId(c.id);
              }}
              leading={<AppIcons.Container className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />}
              title={c.name}
              subtitle={
                rowStatus ? (
                  <span>{formatContainerRuntimeStatus(rowStatus)}</span>
                ) : (
                  <span className="font-mono">{c.id}</span>
                )
              }
            />
          );
        })}
        detailContent={
          creatingMode ? (
            <CardGroup>
              <DetailPanelHeader title="新建容器" subtitle="独立 Linux 容器与运行环境" />
              <div className="mt-4 flex flex-col gap-4">
                <FieldLabel label="容器名称">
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
                      options={CONTAINER_TABS}
                      onChange={setDetailTab}
                      size="sm"
                    />
                    <IconButton
                      label="删除容器"
                      size="sm"
                      danger
                      disabled={deletingId !== null}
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
                    <FieldLabel label="容器名称" htmlFor={editNameInputId}>
                      <div className="flex items-center gap-2">
                        <TextInput
                          id={editNameInputId}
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

                    <ContainerRuntimePanel
                      containerId={selected.id}
                      containerName={selected.name}
                      capability={capability}
                      runtimeSnapshot={runtimeSnapshot}
                      containerPath={containerPath}
                      onChanged={() => reload(selected.id)}
                      onNotice={setNotice}
                      onError={setError}
                    />
                  </div>
                ) : deletingId !== selected.id ? (
                  <ContainerFilesPanel
                    container={selected}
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
        title="删除容器？"
        description={
          deleteTarget
            ? `确定删除 Linux 容器「${deleteTarget.name}」及其内部文件？此操作不可撤销。`
            : undefined
        }
        confirmLabel="删除"
        danger
        busy={deletingId !== null}
        onClose={() => setDeleteTarget(null)}
        onConfirm={async () => {
          if (!deleteTarget || deletingIdRef.current) return;
          const run = scope.begin();
          if (!run) return;
          const target = deleteTarget;
          const wasSelected = selectedId === target.id;
          const remaining = list.filter((c) => c.id !== target.id);
          const nextSelectedId = wasSelected ? (remaining[0]?.id ?? null) : selectedId;
          setError(null);
          setNotice(null);
          // 删除请求发出前即刻卸载文件子面板并移除已删容器，杜绝 SSE invalidate(containers) 触发对已删 ID 的 404 脏请求
          deletingIdRef.current = target.id;
          setDeletingId(target.id);
          setList(remaining);
          if (wasSelected) {
            setDetailTab("config");
            setSelectedId(nextSelectedId);
          }
          try {
            await run.client.deleteContainer(target.id);
          } catch (e) {
            if (!run.isCurrent()) return;
            if (deletingIdRef.current === target.id) deletingIdRef.current = null;
            setDeletingId((cur) => (cur === target.id ? null : cur));
            setDeleteTarget(null);
            setError(e instanceof Error ? e.message : String(e));
            await reload(target.id).catch((err) => {
              run.apply(() => setError(err instanceof Error ? err.message : String(err)));
            });
            return;
          }
          if (!run.isCurrent()) return;
          if (deletingIdRef.current === target.id) deletingIdRef.current = null;
          setDeletingId((cur) => (cur === target.id ? null : cur));
          setDeleteTarget(null);
          setNotice(`已删除容器：${target.name}`);
          await reload(nextSelectedId).catch((err) => {
            run.apply(() => setError(err instanceof Error ? err.message : String(err)));
          });
        }}
      />
    </div>
  );
}
