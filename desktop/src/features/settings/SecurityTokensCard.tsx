import { useEffect, useState, type FormEvent } from "react";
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

  useEffect(() => {
    setName("");
    setCurrentPassword("");
    setError(null);
    setRevealedToken(null);
    setConfirmRevoke(null);
  }, [baseUrl, adminSessionToken]);

  async function handleCopyToken(token: string) {
    if (!navigator.clipboard?.writeText) {
      showToast("当前环境不支持自动复制，请手动选中令牌复制", "error");
      return;
    }
    try {
      await navigator.clipboard.writeText(token);
      showToast("已复制到剪贴板", "success");
    } catch {
      showToast("复制到剪贴板失败，请手动选中令牌复制", "error");
    }
  }

  async function handleCreate(e: FormEvent) {
    e.preventDefault();
    if (!name.trim() || !currentPassword) return;
    setError(null);
    setCreating(true);
    try {
      const created = await createApiToken(
        { name: name.trim(), currentPassword },
        baseUrl,
        adminSessionToken,
      );
      setRevealedToken(created.token);
      setName("");
      setCurrentPassword("");
      showToast("已签发新设备令牌，请立即复制妥善保存", "success");
      await onRefresh();
    } catch (err) {
      if (await onAuthError?.(err, false)) return;
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setCreating(false);
    }
  }

  async function handleRevoke(item: ApiTokenItem) {
    setConfirmRevoke(null);
    try {
      await revokeApiToken(item.id, baseUrl, adminSessionToken);
      showToast(`已吊销令牌「${item.name}」`, "success");
      await onRefresh();
    } catch (err) {
      if (await onAuthError?.(err, true)) return;
      showToast(err instanceof Error ? err.message : "吊销失败", "error");
    }
  }

  return (
    <>
      <CardGroup
        title="API 连接令牌（PAT）"
        bodyClassName="flex flex-col gap-4"
      >
        <div className="text-[12px] text-[var(--mio-text-muted)]">
          专供 Android App、桌面客户端与脚本在请求头连接使用；数据库仅存不可逆哈希，严禁用于网页登录或修改密码。
        </div>

        <form onSubmit={(e) => void handleCreate(e)} className="grid grid-cols-1 gap-2.5 sm:grid-cols-3">
          <TextInput
            value={name}
            onChange={(e) => setName(e.target.value)}
            placeholder="设备名称（如：主力 Android 手机）"
          />
          <TextInput
            type="password"
            value={currentPassword}
            onChange={(e) => setCurrentPassword(e.target.value)}
            placeholder="输入当前管理员密码确认"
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
          <div className="rounded-[var(--mio-radius-sm)] border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)] px-3 py-1.5 text-[12px] text-[var(--mio-danger)]">
            {error}
          </div>
        )}

        {revealedToken && (
          <div
            data-testid="pat-reveal-banner"
            className="flex flex-col gap-2 rounded-[var(--mio-radius-md)] border border-[var(--mio-accent)]/35 bg-[var(--mio-accent-soft)]/35 p-3"
          >
            <div className="flex items-center justify-between gap-2">
              <span className="text-[12.5px] font-semibold text-[var(--mio-text)]">
                请立即复制新令牌（关闭后将永久无法再次查看）
              </span>
              <Button size="sm" variant="ghost" onClick={() => setRevealedToken(null)}>
                我已保存
              </Button>
            </div>
            <div className="flex items-center gap-2">
              <code className="min-w-0 flex-1 overflow-x-auto rounded-[var(--mio-radius-sm)] border border-[var(--mio-border)] bg-[var(--mio-bg)] px-2.5 py-1.5 font-mono text-[12px] text-[var(--mio-text)]">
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
          <EmptyState label="暂无活跃设备令牌" />
        ) : (
          <div className="flex flex-col divide-y divide-[var(--mio-hairline)]">
            {tokens.map((tok) => (
              <div key={tok.id} className="flex flex-wrap items-center justify-between gap-2 py-2.5">
                <div className="min-w-0">
                  <div className="flex items-center gap-2">
                    <span className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                      {tok.name}
                    </span>
                    <Badge tone="neutral">{tok.prefix}</Badge>
                  </div>
                  <div className="mt-0.5 text-[11.5px] text-[var(--mio-text-muted)]">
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
