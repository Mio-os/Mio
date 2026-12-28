import { useEffect, useRef, useState, type FormEvent } from "react";
import { createApiToken, revokeApiToken, type ApiTokenItem } from "@/api/webAuth";
import {
  AppIcons,
  Badge,
  Button,
  CardGroup,
  ConfirmDialog,
  EmptyState,
  showToast,
  TextInput,
} from "@/designsystem";
import { copyTextToClipboard } from "@/shared";

interface SecurityTokensCardProps {
  tokens: ApiTokenItem[];
  baseUrl: string;
  adminSessionToken: string | null;
  onRefresh: () => Promise<void>;
  onAuthError?: (err: unknown, strict401: boolean) => Promise<boolean>;
}

function formatTs(ms?: number | null): string {
  if (!ms) return "尚未使用";
  return new Date(ms).toLocaleString();
}

/** 安全中心 · 多设备 API 连接令牌（PAT）管理卡（库内只存哈希，原始令牌仅签发瞬间展示一次）。 */
export function SecurityTokensCard({
  tokens,
  baseUrl,
  adminSessionToken,
  onRefresh,
  onAuthError,
}: SecurityTokensCardProps) {
  const [name, setName] = useState("");
  const [currentPassword, setCurrentPassword] = useState("");
  const [creating, setCreating] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [revealedToken, setRevealedToken] = useState<string | null>(null);
  const [confirmRevoke, setConfirmRevoke] = useState<ApiTokenItem | null>(null);
  const mountedRef = useRef(true);
  const opEpochRef = useRef(0);

  useEffect(() => {
    mountedRef.current = true;
    opEpochRef.current += 1;
    setName("");
    setCurrentPassword("");
    setCreating(false);
    setError(null);
    setRevealedToken(null);
    setConfirmRevoke(null);
    return () => {
      mountedRef.current = false;
      opEpochRef.current += 1;
    };
  }, [baseUrl, adminSessionToken]);

  async function handleCopyToken(token: string) {
    const ok = await copyTextToClipboard(token);
    if (ok) {
      showToast("已复制到剪贴板", "success");
    } else {
      showToast("当前环境不支持自动复制，请手动选中令牌复制", "error");
    }
  }

  async function handleCreate(e: FormEvent) {
    e.preventDefault();
    if (!name.trim() || !currentPassword) return;
    const epoch = opEpochRef.current;
    const isLive = () => mountedRef.current && opEpochRef.current === epoch;
    setError(null);
    setCreating(true);
    try {
      const created = await createApiToken(
        { name: name.trim(), currentPassword },
        baseUrl,
        adminSessionToken,
      );
      if (!isLive()) return;
      setRevealedToken(created.token);
      setName("");
      setCurrentPassword("");
      showToast("已签发新设备令牌，请立即复制妥善保存", "success");
      await onRefresh();
    } catch (err) {
      if (!isLive()) return;
      if (await onAuthError?.(err, false)) return;
      if (!isLive()) return;
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      if (isLive()) setCreating(false);
    }
  }

  async function handleRevoke(item: ApiTokenItem) {
    const epoch = opEpochRef.current;
    const isLive = () => mountedRef.current && opEpochRef.current === epoch;
    setConfirmRevoke(null);
    try {
      await revokeApiToken(item.id, baseUrl, adminSessionToken);
      if (!isLive()) return;
      showToast(`已吊销令牌「${item.name}」`, "success");
      await onRefresh();
    } catch (err) {
      if (!isLive()) return;
      if (await onAuthError?.(err, true)) return;
      if (!isLive()) return;
      showToast(err instanceof Error ? err.message : "吊销失败", "error");
    }
  }

  return (
    <>
      <CardGroup
        title="API 令牌 (PAT)"
        bodyClassName="flex flex-col gap-4"
      >
        <form onSubmit={(e) => void handleCreate(e)} className="grid grid-cols-1 gap-2.5 sm:grid-cols-3">
          <TextInput
            value={name}
            onChange={(e) => setName(e.target.value)}
            placeholder="设备名称"
          />
          <TextInput
            type="password"
            value={currentPassword}
            onChange={(e) => setCurrentPassword(e.target.value)}
            placeholder="当前管理员密码"
          />
          <Button
            type="submit"
            variant="primary"
            disabled={creating || !name.trim() || !currentPassword}
            className="justify-center"
          >
            {creating ? "签发中…" : "签发新设备令牌"}
          </Button>
        </form>

        {error && (
          <div className="rounded-[var(--mio-radius-sm)] border-mio-hairline border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)] px-3 py-1.5 text-mio-sm text-[var(--mio-danger)]">
            {error}
          </div>
        )}

        {revealedToken && (
          <div
            data-testid="pat-reveal-banner"
            className="flex flex-col gap-2 rounded-[var(--mio-radius-md)] border-mio-hairline border-[var(--mio-accent)]/35 bg-[var(--mio-accent-soft)]/35 p-3"
          >
            <div className="flex items-center justify-between gap-2">
              <span className="text-mio-sm font-semibold text-[var(--mio-text)]">
                新令牌（仅展示一次，请及时复制）
              </span>
              <Button size="sm" variant="ghost" onClick={() => setRevealedToken(null)}>
                我已保存
              </Button>
            </div>
            <div className="flex items-center gap-2">
              <code className="min-w-0 flex-1 overflow-x-auto rounded-[var(--mio-radius-sm)] border-mio-hairline border-[var(--mio-border)] bg-[var(--mio-bg)] px-2.5 py-1.5 font-mono text-mio-sm text-[var(--mio-text)]">
                {revealedToken}
              </code>
              <Button
                size="sm"
                variant="secondary"
                onClick={() => void handleCopyToken(revealedToken)}
              >
                <AppIcons.Copy className="h-3.5 w-3.5" />
                <span>复制</span>
              </Button>
            </div>
          </div>
        )}

        {tokens.length === 0 ? (
          <EmptyState />
        ) : (
          <div className="flex flex-col divide-y-mio-hairline divide-[var(--mio-hairline)]">
            {tokens.map((tok) => (
              <div key={tok.id} className="flex flex-wrap items-center justify-between gap-2 py-2.5">
                <div className="min-w-0">
                  <div className="flex items-center gap-2">
                    <span className="truncate text-mio-base font-medium text-[var(--mio-text)]">
                      {tok.name}
                    </span>
                    <Badge tone="neutral">{tok.prefix}</Badge>
                  </div>
                  <div className="mt-0.5 text-mio-xs text-[var(--mio-text-muted)]">
                    创建于 {formatTs(tok.createdAt)} · 最近使用：{formatTs(tok.lastUsedAt)}
                  </div>
                </div>
                <Button size="sm" variant="danger" onClick={() => setConfirmRevoke(tok)}>
                  吊销
                </Button>
              </div>
            ))}
          </div>
        )}
      </CardGroup>

      <ConfirmDialog
        open={Boolean(confirmRevoke)}
        title="吊销设备令牌？"
        description={
          confirmRevoke
            ? `吊销「${confirmRevoke.name}」（${confirmRevoke.prefix}）后，使用该令牌的设备将立即断开连接，其他设备不受影响。`
            : ""
        }
        confirmLabel="确认吊销"
        danger
        onClose={() => setConfirmRevoke(null)}
        onConfirm={() => {
          if (confirmRevoke) void handleRevoke(confirmRevoke);
        }}
      />
    </>
  );
}
