import { memo, useCallback, useEffect, useState } from "react";
import type { WorkspaceHooksStatus } from "@/api/runtimeTypes";
import {
  AppIcons,
  Badge,
  Button,
  EmptyState,
  IconButton,
  ModalDialog,
  showToast,
  Surface,
  Z_CLASS,
} from "@/designsystem";
import { useClientScope } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";

interface WorkspaceHooksBannerProps {
  workspaceId: string | null;
  inline?: boolean;
  topOffsetClass?: string;
}

/**
 * 工作区 `.mio/hooks.json` 零信任门审核条与规则审核窗：
 * - 无钩子文件或当前 SHA-256 已信任时完全隐身，零视觉干扰；
 * - 首次发现或文件指纹被篡改时给出温和/红色安全提醒，引导用户逐条审阅完整 Shell 命令后再放行。
 */
export const WorkspaceHooksBanner = memo(function WorkspaceHooksBanner({
  workspaceId,
  inline = false,
  topOffsetClass = "top-[calc(var(--mio-top-bar-inset)+var(--mio-space-compact))]",
}: WorkspaceHooksBannerProps) {
  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const scope = useClientScope(client);
  const workspaceRev = useScopeRevision("workspace");
  const [status, setStatus] = useState<WorkspaceHooksStatus | null>(null);
  const [reviewOpen, setReviewOpen] = useState(false);
  const [busy, setBusy] = useState(false);
  const [dismissedKey, setDismissedKey] = useState<string | null>(null);

  useEffect(() => {
    setStatus(null);
    setReviewOpen(false);
    setDismissedKey(null);
    setBusy(false);
    scope.invalidateChannel("hooks");
    scope.invalidateChannel("trust");
  }, [client, workspaceId, scope]);

  const loadHooks = useCallback(async () => {
    if (!workspaceId) {
      scope.invalidateChannel("hooks");
      setStatus(null);
      return;
    }
    const run = scope.beginChannel("hooks");
    if (!run) {
      setStatus(null);
      return;
    }
    try {
      const next = await run.client.getWorkspaceHooks(workspaceId);
      run.apply(() => setStatus(next));
    } catch {
      run.apply(() => setStatus(null));
    }
  }, [scope, workspaceId]);

  useEffect(() => {
    void loadHooks();
  }, [client, loadHooks, workspaceRev]);

  useEffect(() => {
    const onChanged = (ev: Event) => {
      const detail = (
        ev as CustomEvent<{ nodeId?: string; workspaceId?: string; status?: WorkspaceHooksStatus }>
      ).detail;
      if (detail?.nodeId && detail.nodeId !== activeNodeId) return;
      if (detail?.workspaceId && detail.workspaceId !== workspaceId) return;
      setDismissedKey(null);
      if (detail?.status) {
        setStatus(detail.status);
      } else {
        void loadHooks();
      }
    };
    window.addEventListener("mio:workspace-hooks-changed", onChanged);
    return () => window.removeEventListener("mio:workspace-hooks-changed", onChanged);
  }, [activeNodeId, loadHooks, workspaceId]);

  if (!status || !status.exists || status.trusted) return null;

  const fingerprintKey = `${status.workspaceId}:${status.sha256 ?? status.parseError ?? "raw"}`;
  if (dismissedKey === fingerprintKey && !reviewOpen) return null;

  const tampered = Boolean(
    status.trustedSha256 && status.sha256 && status.trustedSha256 !== status.sha256,
  );
  const hasParseError = Boolean(status.parseError);

  async function handleTrust() {
    if (!status || busy) return;
    const run = scope.beginChannel("trust");
    if (!run) return;
    setBusy(true);
    try {
      const updated = await run.client.trustWorkspaceHooks(status.workspaceId, status.sha256);
      if (!run.isCurrent()) return;
      setStatus(updated);
      setReviewOpen(false);
      window.dispatchEvent(
        new CustomEvent("mio:workspace-hooks-changed", {
          detail: { nodeId: activeNodeId, workspaceId: status.workspaceId, status: updated },
        }),
      );
      showToast("已信任当前工作区钩子指纹，后续回合将受控放行", "success");
    } catch (e) {
      if (!run.isCurrent()) return;
      showToast(e instanceof Error ? e.message : String(e), "error");
    } finally {
      if (run.isCurrent()) setBusy(false);
    }
  }

  return (
    <>
      <Surface
        slot="dialogSurface"
        opaque
        className={`${
          inline
            ? "pointer-events-auto flex w-full"
            : `pointer-events-auto absolute left-1/2 ${Z_CLASS.floating} flex w-[calc(100%-32px)] max-w-[var(--mio-chat-column)] -translate-x-1/2 ${topOffsetClass}`
        } items-center justify-between gap-2.5 rounded-mio-lg px-3.5 py-2 text-mio-sm ${
          tampered || hasParseError
            ? "border-[var(--mio-danger)]/45 text-[var(--mio-danger)]"
            : "border-[var(--mio-flow-wait)]/45 text-[var(--mio-text)]"
        }`}
      >
        <div className="flex min-w-0 items-center gap-2">
          <AppIcons.Permission
            className={`h-4 w-4 shrink-0 ${
              tampered || hasParseError
                ? "text-[var(--mio-danger)]"
                : "text-[var(--mio-flow-wait)]"
            }`}
          />
          <span className="truncate font-medium">
            {hasParseError
              ? `工作区 .mio/hooks.json 解析失败：${status.parseError}`
              : tampered
                ? "工作区 .mio/hooks.json 内容已变更，已自动重新拦截"
                : `检测到未信任的工作区钩子（.mio/hooks.json · ${status.hooks.length} 条），默认已拦截`}
          </span>
        </div>

        <div className="flex shrink-0 items-center gap-1.5">
          {!hasParseError && (
            <Button
              size="sm"
              variant={tampered ? "danger" : "primary"}
              onClick={() => setReviewOpen(true)}
            >
              查看并审核
            </Button>
          )}
          <IconButton
            label="暂不提示"
            size="sm"
            onClick={() => setDismissedKey(fingerprintKey)}
          >
            <AppIcons.Close className="h-3.5 w-3.5" />
          </IconButton>
        </div>
      </Surface>

      <ModalDialog
        open={reviewOpen}
        onClose={() => !busy && setReviewOpen(false)}
        maxWidthClass="max-w-[var(--mio-dialog-w-lg)]"
      >
        <div className="flex h-[52px] shrink-0 items-center justify-between border-b-mio-hairline border-[var(--mio-border)]/70 px-5">
          <div className="flex items-center gap-2">
            <AppIcons.Permission className="h-4 w-4 text-[var(--mio-accent)]" />
            <span className="text-mio-md font-semibold">审核工作区钩子 (.mio/hooks.json)</span>
          </div>
          <IconButton label="关闭" size="sm" onClick={() => !busy && setReviewOpen(false)}>
            <AppIcons.Close className="h-4 w-4" />
          </IconButton>
        </div>

        <div className="mio-scroll-hidden flex min-h-0 flex-1 flex-col gap-3.5 overflow-y-auto p-5 text-mio-sm">
          <div
            className={`rounded-mio-md border-mio-hairline px-3.5 py-2.5 leading-relaxed ${
              tampered
                ? "border-[var(--mio-danger)]/40 bg-[var(--mio-danger-soft)]/80 text-[var(--mio-danger)]"
                : "border-[var(--mio-flow-wait)]/40 bg-[var(--mio-flow-wait)]/10 text-[var(--mio-text)]"
            }`}
          >
            {tampered
              ? "警告：此工作区的 .mio/hooks.json 与上次信任时的 SHA-256 指纹不一致。请务必核对每条命令，确认非恶意篡改后再放行。"
              : "零信任默认拦截：此仓库携带了 .mio/hooks.json 自动钩子。启用后，Agent 回合将在匹配事件触发时运行以下本地命令。"}
          </div>

          <div className="flex flex-col gap-1 rounded-mio-sm border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-3 py-2 font-mono text-mio-xs text-[var(--mio-text-muted)]">
            <div className="truncate">当前 SHA-256：{status.sha256 || "—"}</div>
            {tampered && (
              <div className="truncate text-[var(--mio-danger)]">
                上次信任指纹：{status.trustedSha256}
              </div>
            )}
          </div>

          <div className="flex flex-col gap-2">
            <div className="text-mio-sm font-medium text-[var(--mio-text-muted)]">
              声明的命令规则（{status.hooks.length}）
            </div>
            {status.hooks.length === 0 ? (
              <EmptyState className="py-4" />
            ) : (
              status.hooks.map((rule, idx) => (
                <div
                  key={`${rule.event}-${idx}`}
                  className="flex flex-col gap-1.5 rounded-mio-md border-mio-hairline border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 p-3"
                >
                  <div className="flex flex-wrap items-center gap-1.5">
                    <Badge tone="accent" mono>
                      {rule.event}
                    </Badge>
                    {rule.matcher && (
                      <Badge tone="neutral" mono>
                        matcher: {rule.matcher}
                      </Badge>
                    )}
                    <Badge tone="outline">超时 {rule.timeoutSeconds}s</Badge>
                  </div>
                  <pre className="mio-scroll-hidden overflow-x-auto whitespace-pre-wrap break-all rounded-mio-sm border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] px-2.5 py-2 font-mono text-mio-xs text-[var(--mio-text)]">
                    {rule.command}
                  </pre>
                </div>
              ))
            )}
          </div>
        </div>

        <div className="flex shrink-0 items-center justify-end gap-2 border-t-mio-hairline border-[var(--mio-border)]/70 px-5 py-3.5">
          <Button disabled={busy} variant="secondary" onClick={() => setReviewOpen(false)}>
            保持拦截
          </Button>
          <Button disabled={busy} variant="primary" onClick={() => void handleTrust()}>
            {busy ? "保存指纹…" : "信任此指纹并启用"}
          </Button>
        </div>
      </ModalDialog>
    </>
  );
});
