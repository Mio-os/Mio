import { useEffect, useState } from "react";
import type { WorkEnv, WorkEnvCapability } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  FIELD_CLS,
  FieldLabel,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "./SocketGuard";

/**
 * 设置分区：工作环境（直连总插座 `/api/v1/workenvs/*`）。
 */
export function WorkEnvSection() {
  const client = useNodeStore((s) => s.client);
  const [list, setList] = useState<WorkEnv[]>([]);
  const [cap, setCap] = useState<WorkEnvCapability | null>(null);
  const [name, setName] = useState("");
  const [hostPath, setHostPath] = useState("");
  const [directAccess, setDirectAccess] = useState(true);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function reload() {
    if (!client) return;
    const [w, c] = await Promise.all([client.listWorkEnvs(), client.getWorkEnvCapabilities()]);
    setList(w);
    setCap(c);
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  if (!client) return <DisconnectedCard />;

  async function handleCreate() {
    if (!client || !name.trim()) return;
    try {
      if (hostPath.trim()) {
        await client.createHostWorkEnv(name.trim(), hostPath.trim(), directAccess);
      } else {
        await client.createWorkEnv(name.trim());
      }
      setName("");
      setHostPath("");
      await reload();
      setNotice("已创建工作环境");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      {cap && (
        <EntityCard className="flex flex-wrap items-center justify-between gap-2 text-[12.5px]">
          <div className="flex items-center gap-2">
            <AppIcons.Terminal className="h-4 w-4 text-[var(--mio-accent)]" />
            <span className="font-semibold text-[var(--mio-text)]">宿主机能力探测</span>
            <span className="text-[var(--mio-text-muted)]">
              {cap.osName || cap.abi} · {cap.shellName || "shell"}
            </span>
          </div>
          <div className="flex items-center gap-2 text-[11.5px] text-[var(--mio-text-muted)]">
            <span>ripgrep: {cap.ripgrep ? "可用" : "无"}</span>
            <span>容器: {cap.supportsContainer ? "支持" : "宿主机模式"}</span>
          </div>
        </EntityCard>
      )}

      <EntityCard className="flex flex-col gap-3">
        <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">新建工作环境</div>
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <FieldLabel label="名称">
            <input value={name} onChange={(e) => setName(e.target.value)} className={FIELD_CLS} />
          </FieldLabel>
          <FieldLabel label="宿主机路径（留空则建隔离环境）">
            <input
              value={hostPath}
              onChange={(e) => setHostPath(e.target.value)}
              placeholder="D:\Mine\Project"
              className={`${FIELD_CLS} font-mono`}
            />
          </FieldLabel>
        </div>
        <div className="flex items-center justify-between">
          <span className="text-[12.5px] text-[var(--mio-text)]">宿主机直通读写</span>
          <div className="flex items-center gap-3">
            <TactileSwitch checked={directAccess} onChange={setDirectAccess} label="宿主机直通" />
            <button
              type="button"
              disabled={!name.trim()}
              onClick={() => void handleCreate()}
              className={PRIMARY_BTN_CLS}
            >
              创建
            </button>
          </div>
        </div>
      </EntityCard>

      <EntityCard className="flex flex-col gap-2">
        {list.length === 0 ? (
          <EmptyState className="py-6" />
        ) : (
          list.map((w) => (
            <div
              key={w.id}
              className="flex items-center justify-between gap-2 rounded-[10px] border border-[var(--mio-border)]/70 px-3 py-2.5"
            >
              <div className="min-w-0">
                <div className="flex items-center gap-2">
                  <span className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                    {w.name}
                  </span>
                  <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px] text-[var(--mio-text-muted)]">
                    {w.kind}
                  </span>
                </div>
                {w.hostPath && (
                  <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                    {w.hostPath}
                  </div>
                )}
              </div>
              <IconButton
                label="删除工作环境"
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
