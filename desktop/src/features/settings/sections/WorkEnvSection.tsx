import { useEffect, useRef, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type { WorkEnv } from "@/api/configTypes";
import type { WorkEnvExtension } from "@/api/runtimeTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";
import { WorkEnvFilesModal } from "./WorkEnvFilesModal";

interface WorkEnvSectionProps {
  createSignal: number;
}

/**
 * 设置分区：工作环境（纯脚本运行容器列表 + 右上角 `+` 弹窗新建容器）。
 */
export function WorkEnvSection({ createSignal }: WorkEnvSectionProps) {
  const client = useNodeStore((s) => s.client);
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const hasProot = hasNodeCapability(serverInfo, "workenv.proot");
  const [list, setList] = useState<WorkEnv[]>([]);
  const [supportsContainer, setSupportsContainer] = useState<boolean | null>(null);
  const [browsingEnv, setBrowsingEnv] = useState<WorkEnv | null>(null);
  const [extEnv, setExtEnv] = useState<WorkEnv | null>(null);
  const [extValue, setExtValue] = useState<WorkEnvExtension>({ global: false, nativeShell: false });
  const [loadingExt, setLoadingExt] = useState(false);
  const [savingExt, setSavingExt] = useState(false);
  const [createOpen, setCreateOpen] = useState(false);
  const [name, setName] = useState("");
  const [creating, setCreating] = useState(false);
  const [renamingEnv, setRenamingEnv] = useState<{ id: string; name: string } | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<WorkEnv | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function reload() {
    if (!client) return;
    const [envs, cap] = await Promise.all([
      client.listWorkEnvs(),
      client.getWorkEnvCapabilities().catch(() => null),
    ]);
    setList(envs.filter((e) => e.kind !== "HOST_DIRECT"));
    setSupportsContainer(cap ? cap.supportsContainer : null);
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setName("");
      setCreateOpen(true);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return <DisconnectedCard />;

  async function openExtModal(env: WorkEnv) {
    if (!client) return;
    setExtEnv(env);
    setLoadingExt(true);
    setError(null);
    try {
      setExtValue(await client.getWorkEnvExtension(env.id));
    } catch (e) {
      setError(`读取容器扩展配置失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setLoadingExt(false);
    }
  }

  async function handleSaveExt() {
    if (!client || !extEnv) return;
    setSavingExt(true);
    setError(null);
    try {
      const ok = await client.putWorkEnvExtension(extEnv.id, extValue);
      if (!ok) throw new Error("保存失败");
      setExtEnv(null);
      setNotice(`已更新容器「${extEnv.name}」的扩展选项`);
    } catch (e) {
      setError(`保存扩展选项失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setSavingExt(false);
    }
  }

  async function handleCreate() {
    if (!client || !name.trim()) return;
    setCreating(true);
    setError(null);
    setNotice(null);
    try {
      await client.createWorkEnv(name.trim());
      setCreateOpen(false);
      setName("");
      await reload();
      setNotice("已新建脚本容器环境");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setCreating(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <CardGroup
        title={`脚本容器（${list.length}）`}
        titleAction={
          supportsContainer !== null ? (
            <span className="rounded-full bg-[var(--mio-surface-container)] px-2.5 py-0.5 text-[11px] text-[var(--mio-text-muted)]">
              {hasProot
                ? "PRoot 容器运行时"
                : supportsContainer
                  ? "宿主机容器就绪"
                  : "独立隔离目录"}
            </span>
          ) : undefined
        }
        padding="list"
        divided
      >
        {list.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          list.map((w) => (
            <ListRow
              key={w.id}
              appearance="grouped"
              stopTrailingPropagation
              onClick={() => setBrowsingEnv(w)}
              leading={<AppIcons.WorkEnv className="h-[18px] w-[18px] text-[var(--mio-accent)]" />}
              title={w.name}
              subtitle={<span className="font-mono">{w.id}</span>}
              trailing={
                <>
                  <IconButton
                    label="重命名容器"
                    size="sm"
                    onClick={() => setRenamingEnv({ id: w.id, name: w.name })}
                  >
                    <AppIcons.Edit className="h-3.5 w-3.5" />
                  </IconButton>
                  <button
                    type="button"
                    onClick={() => void openExtModal(w)}
                    className={GHOST_BTN_CLS}
                  >
                    扩展
                  </button>
                  <button
                    type="button"
                    onClick={() => setBrowsingEnv(w)}
                    className={GHOST_BTN_CLS}
                  >
                    文件
                  </button>
                  <IconButton
                    label="删除容器"
                    size="sm"
                    danger
                    onClick={() => setDeleteTarget(w)}
                  >
                    <AppIcons.Delete className="h-3.5 w-3.5" />
                  </IconButton>
                </>
              }
            />
          ))
        )}
      </CardGroup>

      <ModalDialog open={createOpen} onClose={() => setCreateOpen(false)} maxWidthClass="max-w-[400px]">
        <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
          <span className="text-[15px] font-semibold text-[var(--mio-text)]">新建脚本容器</span>
          <IconButton label="关闭" size="sm" onClick={() => setCreateOpen(false)}>
            <AppIcons.Close className="h-4 w-4" />
          </IconButton>
        </div>
        <div className="flex flex-col gap-4 p-5">
          <FieldLabel label="容器名称">
            <input
              autoFocus
              value={name}
              onChange={(e) => setName(e.target.value)}
              onKeyDown={(e) => e.key === "Enter" && void handleCreate()}
              placeholder="如：python-sandbox"
              className={FIELD_CLS}
            />
          </FieldLabel>
          <div className="flex justify-end gap-2">
            <button type="button" onClick={() => setCreateOpen(false)} className={GHOST_BTN_CLS}>
              取消
            </button>
            <button
              type="button"
              disabled={!name.trim() || creating}
              onClick={() => void handleCreate()}
              className={PRIMARY_BTN_CLS}
            >
              {creating ? "创建中…" : "创建"}
            </button>
          </div>
        </div>
      </ModalDialog>
      <WorkEnvFilesModal workEnv={browsingEnv} onClose={() => setBrowsingEnv(null)} />

      <ModalDialog open={extEnv !== null} onClose={() => setExtEnv(null)} maxWidthClass="max-w-[440px]">
        {extEnv && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="truncate text-[15px] font-semibold text-[var(--mio-text)]">
                容器扩展 · {extEnv.name}
              </span>
              <IconButton label="关闭" size="sm" onClick={() => setExtEnv(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="flex flex-col gap-4 p-5">
              {loadingExt ? (
                <div className="py-6 text-center text-[12.5px] text-[var(--mio-text-muted)]">
                  读取扩展配置…
                </div>
              ) : (
                <>
                  <div className="flex items-center justify-between gap-3 rounded-[12px] border border-[var(--mio-border)]/70 px-3.5 py-2.5">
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
                  <div className="flex items-center justify-between gap-3 rounded-[12px] border border-[var(--mio-border)]/70 px-3.5 py-2.5">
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
                </>
              )}
              <div className="flex justify-end gap-2">
                <button type="button" onClick={() => setExtEnv(null)} className={GHOST_BTN_CLS}>
                  取消
                </button>
                <button
                  type="button"
                  disabled={loadingExt || savingExt}
                  onClick={() => void handleSaveExt()}
                  className={PRIMARY_BTN_CLS}
                >
                  {savingExt ? "保存中…" : "保存"}
                </button>
              </div>
            </div>
          </>
        )}
      </ModalDialog>

      <ModalDialog
        open={renamingEnv !== null}
        onClose={() => setRenamingEnv(null)}
        maxWidthClass="max-w-[400px]"
      >
        {renamingEnv && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="text-[15px] font-semibold text-[var(--mio-text)]">重命名脚本容器</span>
              <IconButton label="关闭" size="sm" onClick={() => setRenamingEnv(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="flex flex-col gap-4 p-5">
              <FieldLabel label="新名称">
                <input
                  autoFocus
                  value={renamingEnv.name}
                  onChange={(e) => setRenamingEnv({ ...renamingEnv, name: e.target.value })}
                  className={FIELD_CLS}
                />
              </FieldLabel>
              <div className="flex justify-end gap-2">
                <button type="button" onClick={() => setRenamingEnv(null)} className={GHOST_BTN_CLS}>
                  取消
                </button>
                <button
                  type="button"
                  disabled={!renamingEnv.name.trim()}
                  onClick={async () => {
                    if (!client || !renamingEnv.name.trim()) return;
                    try {
                      await client.renameWorkEnv(renamingEnv.id, renamingEnv.name.trim());
                      setRenamingEnv(null);
                      await reload();
                      setNotice("容器名称已更新");
                    } catch (e) {
                      setError(e instanceof Error ? e.message : String(e));
                    }
                  }}
                  className={PRIMARY_BTN_CLS}
                >
                  保存
                </button>
              </div>
            </div>
          </>
        )}
      </ModalDialog>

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
          await reload();
          setNotice(`已删除脚本容器：${target.name}`);
        }}
      />
    </div>
  );
}
