import { useEffect, useMemo, useState, type FormEvent } from "react";
import {
  beginTotpSetup,
  disableTotp,
  enableTotp,
  regenerateRecoveryCodes,
  type TotpSetupResponse,
} from "@/api/webAuth";
import { Badge, Button, CardGroup, showToast, TextInput } from "@/designsystem";

interface SecurityTotpCardProps {
  totpEnabled: boolean;
  remainingRecoveryCodes: number;
  baseUrl: string;
  adminSessionToken: string | null;
  onRefresh: () => Promise<void>;
  onAuthError?: (err: unknown, strict401: boolean) => Promise<boolean>;
}

/** 纯离线矢量二维码渲染器（零外部图片/CDN 请求，直接绘制服务端下发的 ISO 18004 矩阵）。 */
function OfflineQrCodeSvg({ size, modules }: { size: number; modules: number[] }) {
  const valid = size > 0 && modules.length >= size * size;
  const quiet = 4;
  const viewSize = Math.max(1, size) + quiet * 2;
  const pathData = useMemo(() => {
    if (!valid) return "";
    const segs: string[] = [];
    for (let r = 0; r < size; r += 1) {
      for (let c = 0; c < size; c += 1) {
        if (modules[r * size + c]) {
          segs.push(`M${c + quiet},${r + quiet}h1v1h-1z`);
        }
      }
    }
    return segs.join("");
  }, [valid, size, modules]);

  if (!valid) return null;

  return (
    <svg
      viewBox={`0 0 ${viewSize} ${viewSize}`}
      shapeRendering="crispEdges"
      role="img"
      aria-label="身份验证器绑定二维码"
      data-testid="totp-qr-svg"
      className="h-44 w-44 rounded-[12px] border border-[var(--mio-hairline)] bg-[var(--mio-surface-container)] p-2 shadow-sm"
    >
      <rect x="0" y="0" width={viewSize} height={viewSize} fill="white" />
      <path d={pathData} fill="black" />
    </svg>
  );
}

/** 安全中心 · 身份验证器（TOTP 2FA）与 8 组一次性应急恢复码管理卡。 */
export function SecurityTotpCard({
  totpEnabled,
  remainingRecoveryCodes,
  baseUrl,
  adminSessionToken,
  onRefresh,
  onAuthError,
}: SecurityTotpCardProps) {
  const [setupPwd, setSetupPwd] = useState("");
  const [pendingSetup, setPendingSetup] = useState<TotpSetupResponse | null>(null);
  const [confirmCode, setConfirmCode] = useState("");
  const [recoveryCodes, setRecoveryCodes] = useState<string[] | null>(null);

  const [manageMode, setManageMode] = useState<"none" | "regen" | "disable">("none");
  const [managePwd, setManagePwd] = useState("");
  const [manageCode, setManageCode] = useState("");
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<string | null>(null);

  useEffect(() => {
    setSetupPwd("");
    setPendingSetup(null);
    setConfirmCode("");
    setRecoveryCodes(null);
    setManageMode("none");
    setManagePwd("");
    setManageCode("");
    setErr(null);
  }, [baseUrl, adminSessionToken]);

  async function handleBeginSetup(e: FormEvent) {
    e.preventDefault();
    if (!setupPwd) return;
    setBusy(true);
    setErr(null);
    try {
      const res = await beginTotpSetup(setupPwd, baseUrl, adminSessionToken);
      setPendingSetup(res);
      setSetupPwd("");
      setConfirmCode("");
      showToast("二维码已生成，请使用验证器 App 扫描", "info");
    } catch (e2) {
      if (await onAuthError?.(e2, false)) return;
      setErr(e2 instanceof Error ? e2.message : String(e2));
    } finally {
      setBusy(false);
    }
  }

  async function handleEnable(e: FormEvent) {
    e.preventDefault();
    if (!confirmCode.trim()) return;
    setBusy(true);
    setErr(null);
    try {
      const res = await enableTotp(confirmCode.trim(), baseUrl, adminSessionToken);
      setPendingSetup(null);
      setConfirmCode("");
      setRecoveryCodes(res.recoveryCodes);
      showToast("二步验证已开启，请立即保存 8 个应急恢复码", "success");
      await onRefresh();
    } catch (e2) {
      if (await onAuthError?.(e2, false)) return;
      setErr(e2 instanceof Error ? e2.message : String(e2));
    } finally {
      setBusy(false);
    }
  }

  async function handleManageSubmit(e: FormEvent) {
    e.preventDefault();
    if (!managePwd || !manageCode.trim()) return;
    setBusy(true);
    setErr(null);
    try {
      if (manageMode === "disable") {
        await disableTotp(managePwd, manageCode.trim(), baseUrl, adminSessionToken);
        setRecoveryCodes(null);
        showToast("已停用二步验证", "info");
      } else if (manageMode === "regen") {
        const res = await regenerateRecoveryCodes(managePwd, manageCode.trim(), baseUrl, adminSessionToken);
        setRecoveryCodes(res.recoveryCodes ?? []);
        showToast("已作废旧恢复码并生成 8 个新恢复码", "success");
      }
      setManageMode("none");
      setManagePwd("");
      setManageCode("");
      await onRefresh();
    } catch (e2) {
      if (await onAuthError?.(e2, false)) return;
      setErr(e2 instanceof Error ? e2.message : String(e2));
    } finally {
      setBusy(false);
    }
  }

  async function copyText(text: string, hint: string) {
    if (!navigator.clipboard?.writeText) {
      showToast("当前环境不支持自动复制，请手动选中复制", "error");
      return;
    }
    try {
      await navigator.clipboard.writeText(text);
      showToast(hint, "success");
    } catch {
      showToast("复制失败，请手动选中复制", "error");
    }
  }

  function downloadRecoveryFile(codes: string[]) {
    const content = [
      "Mio Server 应急恢复码（每枚仅限一次性使用，请离线妥善保管）",
      "------------------------------------------------------------",
      ...codes.map((c, idx) => `${idx + 1}. ${c}`),
      "",
      "如手机丢失且恢复码耗尽，可在宿主机本机执行：mio-server-rs --reset-2fa",
    ].join("\n");
    const blob = new Blob([content], { type: "text/plain;charset=utf-8" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = "mio-recovery-codes.txt";
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    window.setTimeout(() => URL.revokeObjectURL(url), 15_000);
  }

  return (
    <CardGroup
      title="身份验证器（TOTP 二步验证）"
      titleAction={
        <Badge tone={totpEnabled ? "success" : "neutral"}>
          {totpEnabled ? `已开启 · 剩余恢复码 ${remainingRecoveryCodes}/8` : "未开启"}
        </Badge>
      }
      bodyClassName="flex flex-col gap-3"
    >
      <div className="text-[12px] text-[var(--mio-text-muted)]">
        兼容 Apple 密码、Google / Microsoft Authenticator、1Password、Bitwarden，完全离线计算 6 位动态码。如更换手机丢失验证器，可在宿主机终端运行{" "}
        <code>mio-server-rs --reset-2fa</code> 解救。
      </div>

      {recoveryCodes && recoveryCodes.length > 0 && (
        <div
          data-testid="totp-recovery-box"
          className="flex flex-col gap-2.5 rounded-[var(--mio-radius-md)] border border-[var(--mio-accent)]/35 bg-[var(--mio-accent-soft)]/50 p-3"
        >
          <div className="text-[12.5px] font-semibold text-[var(--mio-text)]">
            请立即离线保存以下 8 个一次性应急恢复码（关闭后不可再次查看）
          </div>
          <div className="grid grid-cols-2 gap-1.5 font-mono text-[12.5px] text-[var(--mio-text)] sm:grid-cols-4">
            {recoveryCodes.map((c) => (
              <div
                key={c}
                className="rounded-[var(--mio-radius-sm)] border border-[var(--mio-hairline)] bg-[var(--mio-surface-container)] px-2.5 py-1.5 text-center"
              >
                {c}
              </div>
            ))}
          </div>
          <div className="flex flex-wrap gap-2">
            <Button
              size="sm"
              variant="primary"
              onClick={() => void copyText(recoveryCodes.join("\n"), "已复制全部 8 个恢复码")}
            >
              复制全部
            </Button>
            <Button size="sm" variant="secondary" onClick={() => downloadRecoveryFile(recoveryCodes)}>
              下载 .txt
            </Button>
            <Button size="sm" variant="ghost" onClick={() => setRecoveryCodes(null)}>
              我已保存
            </Button>
          </div>
        </div>
      )}

      {!totpEnabled && !pendingSetup && (
        <form onSubmit={(e) => void handleBeginSetup(e)} className="flex flex-wrap items-center gap-2 sm:max-w-lg">
          <TextInput
            type="password"
            value={setupPwd}
            onChange={(e) => setSetupPwd(e.target.value)}
            placeholder="输入当前管理员密码以生成绑定二维码"
            className="min-w-[220px] flex-1"
          />
          <Button type="submit" variant="primary" disabled={busy || !setupPwd}>
            {busy ? "生成中…" : "开启二步验证"}
          </Button>
        </form>
      )}

      {pendingSetup && (
        <div className="flex flex-col gap-3 rounded-[var(--mio-radius-md)] border border-[var(--mio-hairline)] bg-[var(--mio-surface-container)] p-3.5 sm:flex-row sm:items-start">
          <OfflineQrCodeSvg size={pendingSetup.qrSize} modules={pendingSetup.qrModules} />
          <div className="flex min-w-0 flex-1 flex-col gap-2.5">
            <div className="text-[12.5px] font-medium text-[var(--mio-text)]">
              第一步：用验证器 App 扫描左侧二维码，或手动录入密钥
            </div>
            <div className="flex flex-wrap items-center gap-2">
              <code className="break-all rounded-[var(--mio-radius-sm)] border border-[var(--mio-hairline)] bg-[var(--mio-surface-container)] px-2.5 py-1 font-mono text-[12px] text-[var(--mio-text)]">
                {pendingSetup.secretBase32}
              </code>
              <Button
                size="sm"
                variant="ghost"
                onClick={() => void copyText(pendingSetup.secretBase32, "已复制 Base32 密钥")}
              >
                复制密钥
              </Button>
            </div>
            <form onSubmit={(e) => void handleEnable(e)} className="flex flex-wrap items-center gap-2">
              <TextInput
                mono
                value={confirmCode}
                onChange={(e) => setConfirmCode(e.target.value)}
                placeholder="输入验证器显示的 6 位动态码"
                className="w-48"
              />
              <Button type="submit" variant="primary" disabled={busy || !confirmCode.trim()}>
                {busy ? "验证中…" : "确认并启用"}
              </Button>
              <Button
                type="button"
                variant="ghost"
                disabled={busy}
                onClick={() => {
                  setPendingSetup(null);
                  setConfirmCode("");
                  setErr(null);
                }}
              >
                取消
              </Button>
            </form>
          </div>
        </div>
      )}

      {totpEnabled && (
        <div className="flex flex-col gap-2.5">
          <div className="flex flex-wrap gap-2">
            <Button
              size="sm"
              variant="secondary"
              disabled={busy}
              onClick={() => {
                setManageMode(manageMode === "regen" ? "none" : "regen");
                setManagePwd("");
                setManageCode("");
                setErr(null);
              }}
            >
              重新生成应急恢复码
            </Button>
            <Button
              size="sm"
              variant="ghost"
              disabled={busy}
              className="text-[var(--mio-danger)]"
              onClick={() => {
                setManageMode(manageMode === "disable" ? "none" : "disable");
                setManagePwd("");
                setManageCode("");
                setErr(null);
              }}
            >
              停用二步验证
            </Button>
          </div>

          {manageMode !== "none" && (
            <form
              onSubmit={(e) => void handleManageSubmit(e)}
              className="flex flex-col gap-2 rounded-[var(--mio-radius-md)] border border-[var(--mio-hairline)] bg-[var(--mio-surface-container)] p-3 sm:max-w-md"
            >
              <div className="text-[12px] font-medium text-[var(--mio-text)]">
                {manageMode === "disable"
                  ? "停用二步验证（需确认密码与动态码或恢复码）"
                  : "重置 8 个应急恢复码（需确认密码与当前 6 位动态码）"}
              </div>
              <TextInput
                type="password"
                value={managePwd}
                onChange={(e) => setManagePwd(e.target.value)}
                placeholder="当前管理员密码"
              />
              <TextInput
                mono
                value={manageCode}
                onChange={(e) => setManageCode(e.target.value)}
                placeholder={manageMode === "disable" ? "6 位动态码或应急恢复码" : "验证器 6 位动态码"}
              />
              <div className="flex gap-2">
                <Button
                  type="submit"
                  variant="primary"
                  disabled={busy || !managePwd || !manageCode.trim()}
                >
                  {busy ? "提交中…" : manageMode === "disable" ? "确认停用" : "确认重置"}
                </Button>
                <Button
                  type="button"
                  variant="ghost"
                  onClick={() => {
                    setManageMode("none");
                    setManagePwd("");
                    setManageCode("");
                  }}
                >
                  取消
                </Button>
              </div>
            </form>
          )}
        </div>
      )}

      {err && (
        <div className="rounded-[var(--mio-radius-sm)] border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)] px-3 py-1.5 text-[12px] text-[var(--mio-danger)]">
          {err}
        </div>
      )}
    </CardGroup>
  );
}
