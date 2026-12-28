import { useEffect, useRef, useState, type FormEvent } from "react";
import { changeAdminPassword } from "@/api/webAuth";
import { Button, CardGroup, Checkbox, showToast, TextInput } from "@/designsystem";

interface SecurityPasswordCardProps {
  baseUrl: string;
  adminSessionToken: string | null;
  onRefresh: () => Promise<void>;
  onAuthError?: (err: unknown, strict401: boolean) => Promise<boolean>;
}

/** 安全中心 · 管理员登录密码修改卡。 */
export function SecurityPasswordCard({
  baseUrl,
  adminSessionToken,
  onRefresh,
  onAuthError,
}: SecurityPasswordCardProps) {
  const [curPwd, setCurPwd] = useState("");
  const [newPwd, setNewPwd] = useState("");
  const [newPwd2, setNewPwd2] = useState("");
  const [revokeOthers, setRevokeOthers] = useState(true);
  const [savingPwd, setSavingPwd] = useState(false);
  const [pwdErr, setPwdErr] = useState<string | null>(null);
  const mountedRef = useRef(true);
  const opEpochRef = useRef(0);

  useEffect(() => {
    mountedRef.current = true;
    opEpochRef.current += 1;
    setCurPwd("");
    setNewPwd("");
    setNewPwd2("");
    setSavingPwd(false);
    setPwdErr(null);
    return () => {
      mountedRef.current = false;
      opEpochRef.current += 1;
    };
  }, [baseUrl, adminSessionToken]);

  async function handleChangePassword(e: FormEvent) {
    e.preventDefault();
    setPwdErr(null);
    if (newPwd.length < 8) {
      setPwdErr("新密码至少需要 8 位");
      return;
    }
    if (newPwd !== newPwd2) {
      setPwdErr("两次输入的新密码不一致");
      return;
    }
    const epoch = opEpochRef.current;
    const isLive = () => mountedRef.current && opEpochRef.current === epoch;
    setSavingPwd(true);
    try {
      await changeAdminPassword(
        { currentPassword: curPwd, newPassword: newPwd, revokeOtherSessions: revokeOthers },
        baseUrl,
        adminSessionToken,
      );
      if (!isLive()) return;
      setCurPwd("");
      setNewPwd("");
      setNewPwd2("");
      showToast("管理员密码已更新", "success");
      await onRefresh();
    } catch (err) {
      if (!isLive()) return;
      if (await onAuthError?.(err, false)) return;
      if (!isLive()) return;
      setPwdErr(err instanceof Error ? err.message : String(err));
    } finally {
      if (isLive()) setSavingPwd(false);
    }
  }

  return (
    <CardGroup title="修改管理员登录密码" bodyClassName="flex flex-col gap-3">
      <form
        onSubmit={(e) => void handleChangePassword(e)}
        className="flex flex-col gap-2.5 sm:max-w-md"
      >
        <TextInput
          type="password"
          value={curPwd}
          onChange={(e) => setCurPwd(e.target.value)}
          placeholder="当前密码"
        />
        <TextInput
          type="password"
          value={newPwd}
          onChange={(e) => setNewPwd(e.target.value)}
          placeholder="新密码（至少 8 位）"
        />
        <TextInput
          type="password"
          value={newPwd2}
          onChange={(e) => setNewPwd2(e.target.value)}
          placeholder="再次输入新密码"
        />
        <label className="flex cursor-pointer items-center gap-2 text-mio-sm text-[var(--mio-text-muted)]">
          <Checkbox checked={revokeOthers} onChange={setRevokeOthers} />
          <span>改密后同步踢出其余已登录网页设备</span>
        </label>
        {pwdErr && (
          <div className="rounded-[var(--mio-radius-sm)] border-mio-hairline border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)] px-3 py-1.5 text-mio-sm text-[var(--mio-danger)]">
            {pwdErr}
          </div>
        )}
        <div className="flex justify-start">
          <Button
            type="submit"
            variant="primary"
            disabled={savingPwd || !curPwd || !newPwd || !newPwd2}
          >
            {savingPwd ? "保存中…" : "更新密码"}
          </Button>
        </div>
      </form>
    </CardGroup>
  );
}
