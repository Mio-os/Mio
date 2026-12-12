import { useEffect, useRef, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type { WorkEnv } from "@/api/configTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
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
  const [createOpen, setCreateOpen] = useState(false);
  const [name, setName] = useState("");
  const [creating, setCreating] = useState(false);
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
                    onClick={() => void client.deleteWorkEnv(w.id).then(() => reload())}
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
    </div>
  );
}
