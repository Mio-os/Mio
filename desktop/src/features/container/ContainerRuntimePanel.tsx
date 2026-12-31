import { useEffect, useRef, useState } from "react";
import type { ContainerCapability } from "@/api/configTypes";
import type { ContainerRuntimeSnapshot, ContainerRuntimeStatus } from "@/api/runtimeTypes";
import {
  Button,
  ConfirmDialog,
  FieldLabel,
  showToast,
  TextInput,
} from "@/designsystem";
import { useClientScope } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";

interface ContainerRuntimePanelProps {
  containerId: string;
  containerName: string;
  capability: ContainerCapability | null;
  runtimeSnapshot: ContainerRuntimeSnapshot | null;
  containerPath: string;
  onChanged: () => Promise<void>;
  onNotice: (msg: string | null) => void;
  onError: (msg: string | null) => void;
}

export function formatContainerRuntimeStatus(status: ContainerRuntimeStatus): string {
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

export function ContainerRuntimePanel({
  containerId,
  containerName,
  capability,
  runtimeSnapshot,
  containerPath,
  onChanged,
  onNotice,
  onError,
}: ContainerRuntimePanelProps) {
  const client = useNodeStore((s) => s.client);
  const [formMode, setFormMode] = useState<null | "install" | "reinstall">(null);
  const [imageUrl, setImageUrl] = useState("");
  const [busy, setBusy] = useState(false);
  const [confirmUninstall, setConfirmUninstall] = useState(false);
  const scope = useClientScope(client);
  const containerIdRef = useRef(containerId);
  containerIdRef.current = containerId;

  // 渲染期同步重置表单，避免首次挂载被动 effect 晚于同步点击而清空刚打开的安装表单；
  // 同时仅在依赖变更或卸载清理时作废 containerOp 通道，杜绝切换回旧容器或切页签后陈旧回包串联。
  const [prevScope, setPrevScope] = useState({ client, containerId });
  if (prevScope.client !== client || prevScope.containerId !== containerId) {
    setPrevScope({ client, containerId });
    setFormMode(null);
    setConfirmUninstall(false);
    setBusy(false);
  }

  useEffect(() => {
    return () => {
      scope.invalidateChannel("containerOp");
    };
  }, [client, containerId, scope]);

  if (!capability) return null;

  if (!capability.supportsContainer) {
    return (
      <div className="divide-y-mio-hairline divide-[var(--mio-hairline)] rounded-mio-md border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3.5 text-mio-sm">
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

  const status: ContainerRuntimeStatus = runtimeSnapshot?.statuses[containerId] ?? {
    type: "not_installed",
  };
  const installFailure = runtimeSnapshot?.installFailures[containerId] ?? null;
  const isInstalled = status.type === "installed";
  const isInstalling = status.type === "downloading" || status.type === "extracting";
  const defaultUrl = runtimeSnapshot?.defaultContainerUrl ?? "";

  function openForm(mode: "install" | "reinstall") {
    setImageUrl(defaultUrl);
    setFormMode(mode);
    onError(null);
    onNotice(null);
  }

  function beginForContainer() {
    const run = scope.beginChannel("containerOp");
    if (!run) return null;
    const targetId = containerId;
    const isCurrent = () => run.isCurrent() && containerIdRef.current === targetId;
    return {
      client: run.client,
      targetId,
      isCurrent,
      apply(fn: () => void) {
        if (!isCurrent()) return false;
        fn();
        return true;
      },
    };
  }

  async function handleSubmitContainer() {
    if (!formMode || busy) return;
    const run = beginForContainer();
    if (!run) return;
    const mode = formMode;
    const name = containerName;
    setBusy(true);
    onError(null);
    onNotice(null);
    try {
      const trimmedUrl = imageUrl.trim();
      const res =
        mode === "install"
          ? await run.client.startInstallContainer(run.targetId, trimmedUrl)
          : await run.client.reinstallContainer(run.targetId, trimmedUrl);
      if (!run.isCurrent()) return;
      if (res.error) throw new Error(res.error);
      setFormMode(null);
      if (mode === "install") {
        showToast(`已启动容器安装：${name}`, "info");
        onNotice("已受理容器后台安装，进度将自动同步");
      } else {
        showToast(`容器重装完成：${name}`, "success");
        onNotice("容器重装完成");
      }
      await onChanged();
    } catch (e) {
      run.apply(() => onError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setBusy(false));
    }
  }

  async function handleClearFailure() {
    if (busy) return;
    const run = beginForContainer();
    if (!run) return;
    setBusy(true);
    onError(null);
    onNotice(null);
    try {
      const ok = await run.client.clearContainerFailure(run.targetId);
      if (!run.isCurrent()) return;
      if (!ok) {
        run.apply(() => onError("清除失败记录失败"));
        return;
      }
      await onChanged();
    } catch (e) {
      run.apply(() => onError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setBusy(false));
    }
  }

  return (
    <div className="flex flex-col gap-3">
      <div className="divide-y-mio-hairline divide-[var(--mio-hairline)] rounded-mio-md border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3.5">
        <div className="flex flex-col gap-2 py-2.5">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="min-w-0">
              <div className="text-mio-sm text-[var(--mio-text-muted)]">容器镜像</div>
              <div
                className={`truncate text-mio-base font-medium ${
                  status.type === "broken"
                    ? "text-[var(--mio-danger)]"
                    : "text-[var(--mio-text)]"
                }`}
              >
                {formatContainerRuntimeStatus(status)}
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
            <div className="h-1.5 w-full overflow-hidden rounded-mio-pill bg-[var(--mio-surface-container)]">
              <div
                className={`h-full rounded-mio-pill bg-[var(--mio-accent)] transition-all ${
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

        <div className="flex items-center justify-between gap-3 py-2.5 text-mio-sm">
          <span className="shrink-0 text-[var(--mio-text-muted)]">容器路径</span>
          <span className="min-w-0 truncate font-mono text-[var(--mio-text)]">
            {containerPath && containerPath !== "-" ? containerPath : "未创建"}
          </span>
        </div>

        {installFailure && (
          <div className="flex items-center justify-between gap-2 py-2.5 text-mio-sm text-[var(--mio-danger)]">
            <span className="min-w-0 break-all">{installFailure}</span>
            <Button disabled={busy} onClick={() => void handleClearFailure()} variant="ghost">
              清除
            </Button>
          </div>
        )}
      </div>

      {formMode && (
        <div className="flex flex-col gap-3 rounded-mio-md border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] p-3">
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
        description={`确定卸载「${containerName}」内的 Linux 容器 rootfs？容器条目将保留。`}
        confirmLabel="卸载"
        danger
        busy={busy}
        onClose={() => setConfirmUninstall(false)}
        onConfirm={async () => {
          const run = beginForContainer();
          if (!run) return;
          const name = containerName;
          setBusy(true);
          try {
            const res = await run.client.uninstallContainerRootfs(run.targetId);
            if (res.error) throw new Error(res.error);
          } catch (e) {
            if (run.apply(() => setBusy(false))) {
              throw e;
            }
            return;
          }
          if (!run.isCurrent()) return;
          setConfirmUninstall(false);
          onError(null);
          showToast(`已卸载容器：${name}`, "info");
          onNotice("已卸载容器镜像");
          try {
            await onChanged();
          } catch (e) {
            run.apply(() => onError(e instanceof Error ? e.message : String(e)));
          } finally {
            run.apply(() => setBusy(false));
          }
        }}
      />
    </div>
  );
}
