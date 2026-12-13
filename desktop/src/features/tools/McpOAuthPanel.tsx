import { useEffect, useState } from "react";
import type { McpServer } from "@/api/configTypes";
import {
  DANGER_BTN_CLS,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
  showToast,
} from "@/designsystem";
import { useNodeStore } from "@/store/nodeStore";

interface McpOAuthPanelProps {
  server: McpServer;
  isSaved: boolean;
  authorized: boolean;
  authChallenge: string | null;
  onError: (msg: string | null) => void;
  onChanged: () => Promise<void>;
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
}: McpOAuthPanelProps) {
  const client = useNodeStore((s) => s.client);
  const [oauthUrl, setOauthUrl] = useState("");
  const [oauthCallback, setOauthCallback] = useState("");
  const [oauthManualToken, setOauthManualToken] = useState("");

  useEffect(() => {
    setOauthUrl("");
    setOauthCallback("");
    setOauthManualToken("");
  }, [server.id]);

  if (!client) return null;

  async function handleStartOAuth() {
    if (!client) return;
    onError(null);
    try {
      const url = await client.startMcpOAuth(server, authChallenge);
      setOauthUrl(url);
    } catch (e) {
      onError(e instanceof Error ? e.message : String(e));
    }
  }

  return (
    <div className="flex flex-col gap-3.5">
      <div className="flex items-center justify-between gap-2 text-[12px]">
        <span className="text-[var(--mio-text-muted)]">
          状态：{authorized ? "已授权" : "未授权"}
        </span>
        <div className="flex items-center gap-2">
          {isSaved && (
            <button type="button" onClick={() => void handleStartOAuth()} className={GHOST_BTN_CLS}>
              生成授权链接
            </button>
          )}
          {authorized && (
            <button
              type="button"
              onClick={() =>
                void client.clearMcpOAuth(server.id).then(() => {
                  showToast("已清除 OAuth 凭据", "info");
                  return onChanged();
                })
              }
              className={DANGER_BTN_CLS}
            >
              清除凭据
            </button>
          )}
        </div>
      </div>

      {oauthUrl && (
        <div className="rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 p-3">
          <div className="mb-1.5 text-[11.5px] text-[var(--mio-text-muted)]">
            请在浏览器打开以下链接完成授权：
          </div>
          <a
            href={oauthUrl}
            target="_blank"
            rel="noreferrer"
            className="block break-all font-mono text-[11.5px] text-[var(--mio-accent)] underline"
          >
            {oauthUrl}
          </a>
        </div>
      )}

      <FieldLabel label="粘贴回调 URI（mio:// 或 http://localhost...）">
        <div className="flex gap-2">
          <input
            value={oauthCallback}
            onChange={(e) => setOauthCallback(e.target.value)}
            placeholder="粘贴浏览器跳转后的完整回调地址"
            className={`${FIELD_CLS} flex-1 font-mono`}
          />
          <button
            type="button"
            disabled={!oauthCallback.trim()}
            onClick={() =>
              void client
                .submitMcpOAuthCallback(oauthCallback.trim())
                .then((res) => {
                  if (res.success) {
                    showToast("OAuth 授权已完成", "success");
                    setOauthCallback("");
                    return onChanged();
                  }
                  onError(res.errorMessage || "回调处理失败");
                })
                .catch((e) => onError(e instanceof Error ? e.message : String(e)))
            }
            className={PRIMARY_BTN_CLS}
          >
            提交回调
          </button>
        </div>
      </FieldLabel>

      <FieldLabel label="或直接写入 Bearer Token">
        <div className="flex gap-2">
          <input
            type="password"
            value={oauthManualToken}
            onChange={(e) => setOauthManualToken(e.target.value)}
            placeholder="输入手动 Access Token（留空提交即清除）"
            className={`${FIELD_CLS} flex-1 font-mono`}
          />
          <button
            type="button"
            onClick={() =>
              void client
                .setMcpOAuthToken(server.id, oauthManualToken.trim() || null)
                .then(() => {
                  showToast(
                    oauthManualToken.trim() ? "已写入 OAuth Token" : "已清除 OAuth Token",
                    "success",
                  );
                  setOauthManualToken("");
                  return onChanged();
                })
                .catch((e) => onError(e instanceof Error ? e.message : String(e)))
            }
            className={GHOST_BTN_CLS}
          >
            写入 Token
          </button>
        </div>
      </FieldLabel>
    </div>
  );
}
