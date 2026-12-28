import { useEffect, useId, useRef, useState } from "react";
import type { McpServer } from "@/api/configTypes";
import { Button, FieldLabel, showToast, TextInput } from "@/designsystem";
import { validateHttpUrl } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";

interface McpOAuthPanelProps {
  server: McpServer;
  isSaved: boolean;
  authorized: boolean;
  authChallenge: string | null;
  onError: (msg: string | null) => void;
  onChanged: () => Promise<void>;
  onGoToConfig?: () => void;
}

/**
 * MCP OAuth 2.1 内联授权面板（工具集合 -> MCP 服务 -> OAuth 授权分段，零弹窗）。
 */
export function McpOAuthPanel({
  server,
  isSaved,
  authorized,
  authChallenge,
  onError,
  onChanged,
  onGoToConfig,
}: McpOAuthPanelProps) {
  const client = useNodeStore((s) => s.client);
  const callbackInputId = useId();
  const tokenInputId = useId();
  const [oauthUrl, setOauthUrl] = useState("");
  const [oauthCallback, setOauthCallback] = useState("");
  const [oauthManualToken, setOauthManualToken] = useState("");
  const [busy, setBusy] = useState(false);

  const clientRef = useRef(client);
  clientRef.current = client;
  const serverIdRef = useRef(server.id);
  serverIdRef.current = server.id;
  const opSeqRef = useRef(0);

  useEffect(() => {
    opSeqRef.current += 1;
    setOauthUrl("");
    setOauthCallback("");
    setOauthManualToken("");
    setBusy(false);
    return () => {
      opSeqRef.current += 1;
    };
  }, [server.id, client]);

  if (!client) return null;

  function isCurrent(reqClient: typeof client, targetId: string, seq: number): boolean {
    return (
      seq === opSeqRef.current &&
      clientRef.current === reqClient &&
      serverIdRef.current === targetId
    );
  }

  async function handleStartOAuth() {
    if (!client || !isSaved || busy) return;
    const urlErr = validateHttpUrl(server.url, "MCP 服务 URL");
    if (urlErr) {
      onError(urlErr);
      return;
    }
    const reqClient = client;
    const targetId = server.id;
    const seq = ++opSeqRef.current;
    setBusy(true);
    onError(null);
    try {
      const url = await reqClient.startMcpOAuth(server, authChallenge);
      if (!isCurrent(reqClient, targetId, seq)) return;
      setOauthUrl(url);
    } catch (e) {
      if (isCurrent(reqClient, targetId, seq)) {
        onError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (isCurrent(reqClient, targetId, seq)) setBusy(false);
    }
  }

  async function handleClearOAuth() {
    if (!client || !isSaved || busy) return;
    const reqClient = client;
    const targetId = server.id;
    const seq = ++opSeqRef.current;
    setBusy(true);
    onError(null);
    try {
      await reqClient.clearMcpOAuth(targetId);
      if (!isCurrent(reqClient, targetId, seq)) return;
      showToast("已清除 OAuth 凭据", "info");
      await onChanged();
    } catch (e) {
      if (isCurrent(reqClient, targetId, seq)) {
        onError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (isCurrent(reqClient, targetId, seq)) setBusy(false);
    }
  }

  async function handleSubmitCallback() {
    if (!client || !isSaved || busy || !oauthCallback.trim()) return;
    const reqClient = client;
    const targetId = server.id;
    const seq = ++opSeqRef.current;
    const callbackVal = oauthCallback.trim();
    setBusy(true);
    onError(null);
    try {
      const res = await reqClient.submitMcpOAuthCallback(callbackVal);
      if (!isCurrent(reqClient, targetId, seq)) return;
      if (res.success) {
        showToast("OAuth 授权已完成", "success");
        setOauthCallback("");
        await onChanged();
      } else {
        onError(res.errorMessage || "回调处理失败");
      }
    } catch (e) {
      if (isCurrent(reqClient, targetId, seq)) {
        onError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (isCurrent(reqClient, targetId, seq)) setBusy(false);
    }
  }

  async function handleWriteToken() {
    if (!client || !isSaved || busy) return;
    const reqClient = client;
    const targetId = server.id;
    const seq = ++opSeqRef.current;
    const tokenVal = oauthManualToken.trim();
    setBusy(true);
    onError(null);
    try {
      await reqClient.setMcpOAuthToken(targetId, tokenVal || null);
      if (!isCurrent(reqClient, targetId, seq)) return;
      showToast(tokenVal ? "已写入 OAuth Token" : "已清除 OAuth Token", "success");
      setOauthManualToken("");
      await onChanged();
    } catch (e) {
      if (isCurrent(reqClient, targetId, seq)) {
        onError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (isCurrent(reqClient, targetId, seq)) setBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-3.5">
      {!isSaved && (
        <div
          role="note"
          className="flex flex-wrap items-center justify-between gap-2 rounded-mio-md border-mio-hairline border-[var(--mio-accent)]/30 bg-[var(--mio-accent-soft)]/50 px-3.5 py-2.5 text-mio-sm text-[var(--mio-accent-soft-fg)]"
        >
          <span>请先保存 MCP 服务配置后再配置 OAuth Token</span>
          {onGoToConfig && (
            <Button size="xs" variant="secondary" onClick={onGoToConfig}>
              返回服务配置
            </Button>
          )}
        </div>
      )}

      <div className="flex items-center justify-between gap-2 text-mio-sm">
        <span className="text-[var(--mio-text-muted)]">
          状态：{authorized ? "已授权" : "未授权"}
        </span>
        <div className="flex items-center gap-2">
          <Button
            disabled={!isSaved || busy}
            onClick={() => void handleStartOAuth()}
            variant="secondary"
          >
            生成授权链接
          </Button>
          {isSaved && authorized && (
            <Button
              disabled={busy}
              onClick={() => void handleClearOAuth()}
              variant="danger"
            >
              清除凭据
            </Button>
          )}
        </div>
      </div>

      {oauthUrl && (
        <div className="rounded-mio-md border-mio-hairline border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 p-3">
          <div className="mb-1.5 text-mio-xs text-[var(--mio-text-muted)]">
            请在浏览器打开以下链接完成授权：
          </div>
          {/^https?:\/\//i.test(oauthUrl.trim()) ? (
            <a
              href={oauthUrl.trim()}
              target="_blank"
              rel="noopener noreferrer"
              className="block break-all font-mono text-mio-xs text-[var(--mio-accent)] underline"
            >
              {oauthUrl}
            </a>
          ) : (
            <div className="break-all font-mono text-mio-xs text-[var(--mio-danger)]">
              已拦截非 http(s) 授权链接：{oauthUrl}
            </div>
          )}
        </div>
      )}

      <FieldLabel label="粘贴回调 URI（mio:// 或 http://localhost...）" htmlFor={callbackInputId}>
        <div className="flex gap-2">
          <TextInput
            id={callbackInputId}
            disabled={!isSaved || busy}
            value={oauthCallback}
            onChange={(e) => setOauthCallback(e.target.value)}
            placeholder="粘贴浏览器跳转后的完整回调地址"
            mono
            className="flex-1"
          />
          <Button
            disabled={!isSaved || busy || !oauthCallback.trim()}
            onClick={() => void handleSubmitCallback()}
            variant="primary"
          >
            提交回调
          </Button>
        </div>
      </FieldLabel>

      <FieldLabel label="或直接写入 Bearer Token" htmlFor={tokenInputId}>
        <div className="flex gap-2">
          <TextInput
            id={tokenInputId}
            type="password"
            disabled={!isSaved || busy}
            value={oauthManualToken}
            onChange={(e) => setOauthManualToken(e.target.value)}
            placeholder="输入手动 Access Token（留空提交即清除）"
            mono
            className="flex-1"
          />
          <Button
            disabled={!isSaved || busy}
            onClick={() => void handleWriteToken()}
            variant="secondary"
          >
            写入 Token
          </Button>
        </div>
      </FieldLabel>
    </div>
  );
}
