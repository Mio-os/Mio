import type { McpServer, ToolCatalogItem } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS } from "@/designsystem";

export interface McpOAuthDraft {
  server: McpServer;
  authorizeUrl: string;
  callbackUri: string;
  manualToken: string;
}

interface McpToolsDialogProps {
  data: { server: McpServer; tools: ToolCatalogItem[] } | null;
  onClose: () => void;
}

/** MCP 服务已发现工具列表弹窗。 */
export function McpToolsDialog({ data, onClose }: McpToolsDialogProps) {
  return (
    <ModalDialog open={data !== null} onClose={onClose} maxWidthClass="max-w-[520px]">
      {data && (
        <>
          <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
            <span className="truncate text-[14.5px] font-semibold text-[var(--mio-text)]">
              {data.server.name} · 已发现工具（{data.tools.length}）
            </span>
            <IconButton label="关闭" size="sm" onClick={onClose}>
              <AppIcons.Close className="h-4 w-4" />
            </IconButton>
          </div>
          <div className="mio-scroll-hidden max-h-[380px] overflow-y-auto p-4">
            {data.tools.length === 0 ? (
              <EmptyState label="该服务未暴露任何工具" className="py-6" />
            ) : (
              <div className="flex flex-col gap-2">
                {data.tools.map((t) => (
                  <div
                    key={t.name}
                    className="rounded-[12px] border border-[var(--mio-border)]/70 px-3 py-2"
                  >
                    <div className="font-mono text-[12.5px] font-semibold text-[var(--mio-text)]">
                      {t.name}
                    </div>
                    {t.description && (
                      <div className="mt-0.5 text-[12px] text-[var(--mio-text-muted)]">
                        {t.description}
                      </div>
                    )}
                  </div>
                ))}
              </div>
            )}
          </div>
        </>
      )}
    </ModalDialog>
  );
}

interface McpOAuthDialogProps {
  draft: McpOAuthDraft | null;
  onChange: (next: McpOAuthDraft) => void;
  onClose: () => void;
  onSubmitCallback: () => void;
  onSaveManualToken: () => void;
  onClearOAuth: () => void;
}

/** MCP OAuth 2.1 授权与 Token 管理弹窗。 */
export function McpOAuthDialog({
  draft,
  onChange,
  onClose,
  onSubmitCallback,
  onSaveManualToken,
  onClearOAuth,
}: McpOAuthDialogProps) {
  return (
    <ModalDialog open={draft !== null} onClose={onClose} maxWidthClass="max-w-[500px]">
      {draft && (
        <>
          <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
            <span className="truncate text-[14.5px] font-semibold text-[var(--mio-text)]">
              OAuth 授权 · {draft.server.name}
            </span>
            <IconButton label="关闭" size="sm" onClick={onClose}>
              <AppIcons.Close className="h-4 w-4" />
            </IconButton>
          </div>
          <div className="flex flex-col gap-3.5 p-5 text-[12.5px]">
            {draft.authorizeUrl && (
              <div className="flex flex-col gap-1.5">
                <span className="text-[11.5px] text-[var(--mio-text-muted)]">
                  1. 打开授权链接完成登录
                </span>
                <div className="flex items-center gap-2">
                  <input
                    readOnly
                    value={draft.authorizeUrl}
                    className={`${FIELD_CLS} font-mono text-[11.5px]`}
                  />
                  <a
                    href={draft.authorizeUrl}
                    target="_blank"
                    rel="noreferrer"
                    className={PRIMARY_BTN_CLS}
                  >
                    打开
                  </a>
                </div>
              </div>
            )}
            <FieldLabel label="2. 粘贴浏览器回调完整 URI">
              <input
                value={draft.callbackUri}
                onChange={(e) => onChange({ ...draft, callbackUri: e.target.value })}
                placeholder="mio://oauth/callback?code=...&state=..."
                className={`${FIELD_CLS} font-mono text-[12px]`}
              />
            </FieldLabel>
            <FieldLabel label="或直接写入 OAuth Token JSON（高级）">
              <textarea
                rows={2}
                value={draft.manualToken}
                onChange={(e) => onChange({ ...draft, manualToken: e.target.value })}
                placeholder='{"access_token": "..."}'
                className={`${FIELD_CLS} resize-y font-mono text-[11.5px]`}
              />
            </FieldLabel>
            <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
              <button
                type="button"
                onClick={onClearOAuth}
                className="mio-tactile cursor-pointer rounded-[10px] bg-[var(--mio-danger-soft)] px-3 py-1.5 text-[12px] font-medium text-[var(--mio-danger)]"
              >
                撤销授权
              </button>
              <div className="flex items-center gap-2">
                {draft.manualToken.trim() && (
                  <button type="button" onClick={onSaveManualToken} className={GHOST_BTN_CLS}>
                    写入 Token
                  </button>
                )}
                <button
                  type="button"
                  disabled={!draft.callbackUri.trim()}
                  onClick={onSubmitCallback}
                  className={PRIMARY_BTN_CLS}
                >
                  提交回调
                </button>
              </div>
            </div>
          </div>
        </>
      )}
    </ModalDialog>
  );
}
