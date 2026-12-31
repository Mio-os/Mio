import { useEffect, useRef, useState } from "react";
import { revokeAllAuthSessions, revokeAuthSession, type AuthSessionItem } from "@/api/webAuth";
import {
  Badge,
  Button,
  CardGroup,
  ConfirmDialog,
  EmptyState,
  showToast,
} from "@/designsystem";

interface SecuritySessionsCardProps {
  sessions: AuthSessionItem[];
  baseUrl: string;
  adminSessionToken: string | null;
  onRefresh: () => Promise<void>;
  onAllRevoked: () => void;
  onAuthError?: (err: unknown, strict401: boolean) => Promise<boolean>;
}

function formatTs(ms: number): string {
  return new Date(ms).toLocaleString();
}

/** 安全中心 · 持久化网页与管理员设备会话列表（支持单台踢下线与全端登出）。 */
export function SecuritySessionsCard({
  sessions,
  baseUrl,
  adminSessionToken,
  onRefresh,
  onAllRevoked,
  onAuthError,
}: SecuritySessionsCardProps) {
  const [confirmKickAll, setConfirmKickAll] = useState(false);
  const mountedRef = useRef(true);
  const opEpochRef = useRef(0);

  useEffect(() => {
    mountedRef.current = true;
    opEpochRef.current += 1;
    setConfirmKickAll(false);
    return () => {
      mountedRef.current = false;
      opEpochRef.current += 1;
    };
  }, [baseUrl, adminSessionToken]);

  async function handleRevokeOne(item: AuthSessionItem) {
    const epoch = opEpochRef.current;
    const isLive = () => mountedRef.current && opEpochRef.current === epoch;
    try {
      await revokeAuthSession(item.id, baseUrl, adminSessionToken);
      if (!isLive()) return;
      showToast(`已将「${item.label}」踢下线`, "success");
      if (item.current) {
        onAllRevoked();
      } else {
        await onRefresh();
      }
    } catch (err) {
      if (!isLive()) return;
      if (await onAuthError?.(err, true)) return;
      if (!isLive()) return;
      showToast(err instanceof Error ? err.message : "踢下线失败", "error");
    }
  }

  async function handleKickAll() {
    const epoch = opEpochRef.current;
    const isLive = () => mountedRef.current && opEpochRef.current === epoch;
    setConfirmKickAll(false);
    try {
      await revokeAllAuthSessions(baseUrl, adminSessionToken);
      if (!isLive()) return;
      showToast("已退出并吊销全部已登录设备会话", "success");
      onAllRevoked();
    } catch (err) {
      if (!isLive()) return;
      if (await onAuthError?.(err, true)) return;
      if (!isLive()) return;
      showToast(err instanceof Error ? err.message : "全设备登出失败", "error");
    }
  }

  return (
    <>
      <CardGroup
        title="已登录设备"
        titleAction={
          sessions.length > 0 ? (
            <Button size="sm" variant="danger" onClick={() => setConfirmKickAll(true)}>
              退出全部设备
            </Button>
          ) : null
        }
        bodyClassName="flex flex-col gap-3"
      >
        {sessions.length === 0 ? (
          <EmptyState />
        ) : (
          <div className="flex flex-col divide-y-mio-hairline divide-[var(--mio-hairline)]">
            {sessions.map((s) => (
              <div key={s.id} className="flex flex-wrap items-center justify-between gap-2 py-2.5">
                <div className="min-w-0">
                  <div className="flex items-center gap-2">
                    <span className="truncate text-mio-base font-medium text-[var(--mio-text)]">
                      {s.label}
                    </span>
                    {s.current && <Badge tone="accent">当前会话</Badge>}
                  </div>
                  <div className="mt-0.5 text-mio-xs text-[var(--mio-text-muted)]">
                    IP: {s.ipAddr} · 最近活跃：{formatTs(s.lastSeenAt)} · 过期：{formatTs(s.expiresAt)}
                  </div>
                </div>
                <Button size="sm" variant="secondary" onClick={() => void handleRevokeOne(s)}>
                  {s.current ? "退出当前" : "踢下线"}
                </Button>
              </div>
            ))}
          </div>
        )}
      </CardGroup>

      <ConfirmDialog
        open={confirmKickAll}
        title="退出全部已登录设备？"
        description="这会立即吊销本节点上的全部网页与管理员会话（不影响 API 设备令牌），当前页面也需要重新登录。"
        confirmLabel="全部退出"
        danger
        onClose={() => setConfirmKickAll(false)}
        onConfirm={() => void handleKickAll()}
      />
    </>
  );
}
