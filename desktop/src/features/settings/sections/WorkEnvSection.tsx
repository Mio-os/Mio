import { useEffect, useState } from "react";
import type { WorkEnv } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  FIELD_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "./SocketGuard";

/**
 * 设置分区：工作环境（纯隔离脚本运行容器管理，直连 `/api/v1/workenvs/*`）。
 * 宿主机项目目录由工作区管理，本页仅负责创建与维护独立脚本运行容器环境。
 */
export function WorkEnvSection() {
  const client = useNodeStore((s) => s.client);
  const [list, setList] = useState<WorkEnv[]>([]);
  const [supportsContainer, setSupportsContainer] = useState<boolean | null>(null);
  const [name, setName] = useState("");
  const [creating, setCreating] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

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

  if (!client) return <DisconnectedCard />;

  async function handleCreate() {
    if (!client || !name.trim()) return;
    setCreating(true);
    setError(null);
    setNotice(null);
    try {
      await client.createWorkEnv(name.trim());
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

      <EntityCard className="flex flex-col gap-3">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <AppIcons.WorkEnv className="h-4 w-4 text-[var(--mio-accent)]" />
            <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">
              新建脚本运行容器
            </span>
          </div>
          {supportsContainer !== null && (
            <span className="rounded-full bg-[var(--mio-surface-container)] px-2.5 py-0.5 text-[11px] text-[var(--mio-text-muted)]">
              {supportsContainer ? "容器运行时就绪" : "独立隔离目录"}
            </span>
          )}
        </div>

        <div className="flex items-center gap-2.5">
          <input
            value={name}
            onChange={(e) => setName(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter") void handleCreate();
            }}
            placeholder="输入容器名称（如 python-sandbox）"
            className={`${FIELD_CLS} flex-1`}
          />
          <button
            type="button"
            disabled={!name.trim() || creating}
            onClick={() => void handleCreate()}
            className={PRIMARY_BTN_CLS}
          >
            {creating ? "创建中…" : "新建"}
          </button>
        </div>
      </EntityCard>

      <EntityCard className="flex flex-col gap-2">
        <div className="text-[13px] font-semibold text-[var(--mio-text)]">
          容器列表（{list.length}）
        </div>
        {list.length === 0 ? (
          <EmptyState className="py-6" />
        ) : (
          list.map((w) => (
            <div
              key={w.id}
              className="flex items-center justify-between gap-2 rounded-[10px] border border-[var(--mio-border)]/70 px-3 py-2.5"
            >
              <div className="flex min-w-0 items-center gap-2.5">
                <AppIcons.WorkEnv className="h-4 w-4 shrink-0 text-[var(--mio-text-muted)]" />
                <div className="min-w-0">
                  <div className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                    {w.name}
                  </div>
                  <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                    {w.id}
                  </div>
                </div>
              </div>
              <IconButton
                label="删除容器"
                size="sm"
                danger
                onClick={() => void client.deleteWorkEnv(w.id).then(() => reload())}
              >
                <AppIcons.Delete className="h-3.5 w-3.5" />
              </IconButton>
            </div>
          ))
        )}
      </EntityCard>
    </div>
  );
}
