import { useRef, useState } from "react";
import type { WorkEnvCapability } from "@/api/configTypes";
import type { LinuxEnvSnapshot, LinuxEnvStatus } from "@/api/runtimeTypes";
import {
  Button,
  ConfirmDialog,
  FieldLabel,
  showToast,
  TextInput,
} from "@/designsystem";
import { useNodeStore } from "@/store/nodeStore";

interface WorkEnvContainerPanelProps {
  workEnvId: string;
  workEnvName: string;
  capability: WorkEnvCapability | null;
  linuxEnvSnapshot: LinuxEnvSnapshot | null;
  containerPath: string;
  onChanged: () => Promise<void>;
  onNotice: (msg: string | null) => void;
  onError: (msg: string | null) => void;
}

export function formatLinuxEnvStatus(status: LinuxEnvStatus): string {
  switch (status.type) {
    case "installed":
      return status.image.displayName || `${status.image.imageId} (${status.image.abi})`;
    case "downloading":
      return status.percent >= 0 ? `下载中 ${status.percent}%` : "下载中…";
    case "extracting":
      return status.entries > 0 ? `解压中（${status.entries} 项）` : "解压中…";
    case "broken":
      return status.reason ? `已损坏：${status.reason}` : "已损坏";
    case "not_installed":
    default:
      return "未安装";
  }
}

export function WorkEnvContainerPanel({
  workEnvId,
  workEnvName,
  capability,
  linuxEnvSnapshot,
  containerPath,
  onChanged,
  onNotice,
  onError,
}: WorkEnvContainerPanelProps) {
  const client = useNodeStore((s) => s.client);
  const [formMode, setFormMode] = useState<null | "install" | "reinstall">(null);
  const [imageUrl, setImageUrl] = useState("");
  const [busy, setBusy] = useState(false);
  const [confirmUninstall, setConfirmUninstall] = useState(false);
  const clientRef = useRef(client);
  clientRef.current = client;
  const workEnvIdRef = useRef(workEnvId);
  workEnvIdRef.current = workEnvId;

  const [prevScope, setPrevScope] = useState({ client, workEnvId });
  if (prevScope.client !== client || prevScope.workEnvId !== workEnvId) {
    setPrevScope({ client, workEnvId });
    setFormMode(null);
    setConfirmUninstall(false);
    setBusy(false);
  }

  if (!capability) return null;

  if (!capability.supportsContainer) {
    return (
      <div className="divide-y divide-[var(--mio-hairline)] rounded-[11px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3.5 text-[12.5px]">
        <div className="flex items-center justify-between gap-3 py-2.5">
          <span className="text-[var(--mio-text-muted)]">宿主机环境</span>
          <span className="font-mono text-[var(--mio-text)]">
            {[capability.osName, capability.abi].filter(Boolean).join(" · ") || "暂无"}
          </span>
        </div>
        <div className="flex items-center justify-between gap-3 py-2.5">
          <span className="text-[var(--mio-text-muted)]">原生终端</span>
          <span className="font-mono text-[var(--mio-text)]">
            {capability.shellName || "暂无"}
          </span>
        </div>
        <div className="flex items-center justify-between gap-3 py-2.5">
          <span className="text-[var(--mio-text-muted)]">搜索加速</span>
          <span className="text-[var(--mio-text)]">
            {capability.ripgrep ? "ripgrep 就绪" : "内置引擎"}
          </span>
        </div>
      </div>
    );
  }

  const status: LinuxEnvStatus = linuxEnvSnapshot?.statuses[workEnvId] ?? {
    type: "not_installed",
  };
  const installFailure = linuxEnvSnapshot?.installFailures[workEnvId] ?? null;
  const isInstalled = status.type === "installed";
  const isInstalling = status.type === "downloading" || status.type === "extracting";
  const defaultUrl = linuxEnvSnapshot?.defaultContainerUrl ?? "";

  function openForm(mode: "install" | "reinstall") {
    setImageUrl(defaultUrl);
    setFormMode(mode);
    onError(null);
    onNotice(null);
  }

  async function handleSubmitContainer() {
    if (!client || !formMode || busy) return;
    const reqClient = client;
    const targetEnvId = workEnvId;
    const mode = formMode;
    const envName = workEnvName;
    setBusy(true);
    onError(null);
    onNotice(null);
    try {
      const trimmedUrl = imageUrl.trim();
      if (mode === "install") {
        const res = await reqClient.startInstallLinuxEnv(targetEnvId, trimmedUrl);
        if (clientRef.current !== reqClient || workEnvIdRef.current !== targetEnvId) return;
        if (res.error) throw new Error(res.error);
        setFormMode(null);
        showToast(`已启动容器安装：${envName}`, "info");
        onNotice("已受理容器后台安装，进度将自动同步");
      } else {
        const res = await reqClient.reinstallLinuxEnv(targetEnvId, trimmedUrl);
        if (clientRef.current !== reqClient || workEnvIdRef.current !== targetEnvId) return;
        if (res.error) throw new Error(res.error);
        setFormMode(null);
        showToast(`容器重装完成：${envName}`, "success");
        onNotice("容器重装完成");
      }
      await onChanged();
    } catch (e) {
      if (clientRef.current === reqClient && workEnvIdRef.current === targetEnvId) {
        onError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (clientRef.current === reqClient && workEnvIdRef.current === targetEnvId) {
        setBusy(false);
      }
    }
  }

  async function handleClearFailure() {
    if (!client || busy) return;
    const reqClient = client;
    const targetEnvId = workEnvId;
    setBusy(true);
    try {
      await reqClient.clearLinuxEnvFailure(targetEnvId);
      if (clientRef.current !== reqClient || workEnvIdRef.current !== targetEnvId) return;
      await onChanged();
    } catch (e) {
      if (clientRef.current === reqClient && workEnvIdRef.current === targetEnvId) {
        onError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (clientRef.current === reqClient && workEnvIdRef.current === targetEnvId) {
        setBusy(false);
      }
    }
  }

  return (
    <div className="flex flex-col gap-3">
      <div className="divide-y divide-[var(--mio-hairline)] rounded-[11px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3.5">
        <div className="flex flex-col gap-2 py-2.5">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="min-w-0">
              <div className="text-[12px] text-[var(--mio-text-muted)]">容器镜像</div>
              <div
                className={`truncate text-[13px] font-medium ${
                  status.type === "broken"
                    ? "text-[var(--mio-danger)]"
                    : "text-[var(--mio-text)]"
                }`}
              >
                {formatLinuxEnvStatus(status)}
              </div>
            </div>
            <div className="flex shrink-0 items-center gap-1.5">
              {!isInstalling && !isInstalled && (
                <Button
                  disabled={busy}
                  onClick={() => openForm("install")}
                  variant="primary"
                >
                  安装容器
                </Button>
              )}
              {!isInstalling && isInstalled && (
                <>
                  <Button
                    disabled={busy}
                    onClick={() => openForm("reinstall")}
                    variant="secondary"
                  >
                    重装
                  </Button>
                  <Button
                    disabled={busy}
                    onClick={() => setConfirmUninstall(true)}
                    variant="danger"
                  >
                    卸载
                  </Button>
                </>
              )}
            </div>
          </div>

          {isInstalling && (
            <div className="h-1.5 w-full overflow-hidden rounded-full bg-[var(--mio-surface-container)]">
              <div
                className={`h-full rounded-full bg-[var(--mio-accent)] transition-all ${
                  status.type === "downloading" && status.percent >= 0
                    ? ""
                    : "w-full animate-pulse"
                }`}
                style={
                  status.type === "downloading" && status.percent >= 0
                    ? { width: `${Math.max(4, Math.min(100, status.percent))}%` }
                    : undefined
                }
              />
            </div>
          )}
        </div>

        <div className="flex items-center justify-between gap-3 py-2.5 text-[12.5px]">
          <span className="shrink-0 text-[var(--mio-text-muted)]">容器路径</span>
          <span className="min-w-0 truncate font-mono text-[var(--mio-text)]">
            {containerPath && containerPath !== "-" ? containerPath : "未创建"}
          </span>
        </div>

        {installFailure && (
          <div className="flex items-center justify-between gap-2 py-2.5 text-[12px] text-[var(--mio-danger)]">
            <span className="min-w-0 break-all">{installFailure}</span>
            <Button disabled={busy} onClick={() => void handleClearFailure()} variant="ghost">
              清除
            </Button>
          </div>
        )}
      </div>

      {formMode && (
        <div className="flex flex-col gap-3 rounded-[11px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] p-3">
          <FieldLabel label="容器镜像链接（留空使用内置默认镜像）">
            <TextInput
              value={imageUrl}
              onChange={(e) => setImageUrl(e.target.value)}
              placeholder={defaultUrl || "https://.../alpine-minirootfs.tar.gz"}
            />
          </FieldLabel>
          <div className="flex justify-end gap-2">
            <Button disabled={busy} onClick={() => setFormMode(null)} variant="secondary">
              取消
            </Button>
            <Button
              disabled={busy}
              onClick={() => void handleSubmitContainer()}
              variant="primary"
            >
              {busy
                ? "处理中…"
                : formMode === "reinstall"
                  ? "确认重装"
                  : "开始安装"}
            </Button>
          </div>
        </div>
      )}

      <ConfirmDialog
        open={confirmUninstall}
        title="卸载容器镜像？"
        description={`确定卸载「${workEnvName}」内的 Linux 容器 rootfs？工作环境条目将保留。`}
        confirmLabel="卸载"
        danger
        busy={busy}
        onClose={() => setConfirmUninstall(false)}
        onConfirm={async () => {
          if (!client) return;
          const reqClient = client;
          const targetEnvId = workEnvId;
          const envName = workEnvName;
          setBusy(true);
          try {
            const res = await reqClient.uninstallLinuxEnv(targetEnvId);
            if (res.error) throw new Error(res.error);
          } catch (e) {
            if (clientRef.current === reqClient && workEnvIdRef.current === targetEnvId) {
              setBusy(false);
              throw e;
            }
            return;
          }
          if (clientRef.current !== reqClient || workEnvIdRef.current !== targetEnvId) return;
          setConfirmUninstall(false);
          onError(null);
          showToast(`已卸载容器：${envName}`, "info");
          onNotice("已卸载容器镜像");
          try {
            await onChanged();
          } catch (e) {
            if (clientRef.current === reqClient && workEnvIdRef.current === targetEnvId) {
              onError(e instanceof Error ? e.message : String(e));
            }
          } finally {
            if (clientRef.current === reqClient && workEnvIdRef.current === targetEnvId) {
              setBusy(false);
            }
          }
        }}
      />
    </div>
  );
}
