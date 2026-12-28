import { useId } from "react";
import type { McpServer, McpTransport } from "@/api/configTypes";
import {
  Button,
  FieldLabel,
  SegmentedPill,
  TactileSwitch,
  TextArea,
  TextInput,
  type SegmentedOption,
} from "@/designsystem";

const MCP_TRANSPORT_OPTIONS: readonly SegmentedOption<McpTransport>[] = [
  { value: "HTTP", label: "HTTP" },
  { value: "SSE", label: "SSE" },
  { value: "STDIO", label: "STDIO" },
];

/**
 * 解析 STDIO 命令行参数字符串，支持单双引号与含空格路径（如 `-y "C:/Program Files/mcp.js"`）。
 */
export function parseStdioArgs(raw: string): string[] {
  const args: string[] = [];
  let cur = "";
  let quote: '"' | "'" | null = null;
  let hasToken = false;
  for (let i = 0; i < raw.length; i++) {
    const ch = raw[i];
    if (quote) {
      if (ch === "\\" && quote === '"' && i + 1 < raw.length && (raw[i + 1] === '"' || raw[i + 1] === "\\")) {
        cur += raw[++i];
      } else if (ch === quote) {
        quote = null;
      } else {
        cur += ch;
      }
      hasToken = true;
    } else if (ch === '"' || ch === "'") {
      quote = ch;
      hasToken = true;
    } else if (/\s/.test(ch)) {
      if (hasToken) {
        args.push(cur);
        cur = "";
        hasToken = false;
      }
    } else {
      cur += ch;
      hasToken = true;
    }
  }
  if (hasToken) args.push(cur);
  return args;
}

/** 格式化 STDIO 参数数组为可编辑字符串，含空格的参数自动加双引号。 */
export function formatStdioArgs(args: string[]): string {
  return args
    .map((a) => (/\s/.test(a) ? `"${a.replace(/\\/g, "\\\\").replace(/"/g, '\\"')}"` : a))
    .join(" ");
}

interface McpServerConfigFormProps {
  draft: McpServer;
  argsDraft: string;
  isSaved: boolean;
  saving: boolean;
  checking: boolean;
  longTask: boolean;
  statusError?: string | null;
  onChangeDraft: (next: McpServer) => void;
  onChangeArgs: (next: string) => void;
  onToggleLongTask: (enabled: boolean) => void;
  onDelete: () => void;
  onCancelDraft: () => void;
  onCheckAndDiscover: () => void;
  onSave: () => void;
}

/** MCP 服务「服务配置」原位表单子组件。 */
export function McpServerConfigForm({
  draft,
  argsDraft,
  isSaved,
  saving,
  checking,
  longTask,
  statusError,
  onChangeDraft,
  onChangeArgs,
  onToggleLongTask,
  onDelete,
  onCancelDraft,
  onCheckAndDiscover,
  onSave,
}: McpServerConfigFormProps) {
  const transportLabelId = useId();
  return (
    <>
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        <FieldLabel label="名称">
          <TextInput
            value={draft.name}
            onChange={(e) => onChangeDraft({ ...draft, name: e.target.value })}
          />
        </FieldLabel>
        <FieldLabel label="传输协议" labelId={transportLabelId}>
          <SegmentedPill
            value={draft.transport}
            options={MCP_TRANSPORT_OPTIONS}
            onChange={(transport) => onChangeDraft({ ...draft, transport })}
            size="md"
            fullWidth
            ariaLabelledBy={transportLabelId}
          />
        </FieldLabel>
      </div>

      {draft.transport === "STDIO" ? (
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <FieldLabel label="启动命令">
            <TextInput
              value={draft.command}
              onChange={(e) => onChangeDraft({ ...draft, command: e.target.value })}
              placeholder="npx"
              mono
            />
          </FieldLabel>
          <FieldLabel label="命令参数（空格分隔，含空格路径请加引号）">
            <TextInput
              value={argsDraft}
              onChange={(e) => onChangeArgs(e.target.value)}
              placeholder='-y @modelcontextprotocol/server-filesystem "D:/my work"'
              mono
            />
          </FieldLabel>
        </div>
      ) : (
        <>
          <FieldLabel label="服务 URL">
            <TextInput
              value={draft.url}
              onChange={(e) => onChangeDraft({ ...draft, url: e.target.value })}
              placeholder="http://127.0.0.1:3100/mcp"
              mono
            />
          </FieldLabel>
          <FieldLabel label="自定义请求头 JSON（可选）">
            <TextArea
              rows={2}
              value={draft.headersJson}
              onChange={(e) => onChangeDraft({ ...draft, headersJson: e.target.value })}
              placeholder='{"Authorization": "Bearer ..."}'
              mono
              className="text-mio-sm"
            />
          </FieldLabel>
        </>
      )}

      <div className="flex flex-col gap-2.5 rounded-mio-md border-mio-hairline border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/30 px-3.5 py-2.5">
        <div className="flex items-center justify-between gap-2 text-mio-sm">
          <span className="text-[var(--mio-text)]">启用此 MCP 服务</span>
          <TactileSwitch
            checked={draft.enabled}
            onChange={(enabled) => onChangeDraft({ ...draft, enabled })}
            label="启用此 MCP 服务"
          />
        </div>
        {isSaved && (
          <div className="flex items-center justify-between gap-2 text-mio-sm text-[var(--mio-text-muted)]">
            <span>长任务异步模式（超时自动转后台跟踪）</span>
            <TactileSwitch
              checked={longTask}
              onChange={onToggleLongTask}
              label="长任务异步模式"
            />
          </div>
        )}
      </div>

      {isSaved && statusError && (
        <div className="rounded-mio-sm border-mio-hairline border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-mio-sm text-[var(--mio-danger)]">
          {statusError}
        </div>
      )}

      <div className="flex flex-wrap items-center justify-between gap-2 border-t-mio-hairline border-[var(--mio-border)]/60 pt-3">
        <div>
          {isSaved && (
            <Button onClick={onDelete} variant="danger">
              删除服务
            </Button>
          )}
        </div>
        <div className="flex items-center gap-2">
          {!isSaved && (
            <Button disabled={saving} onClick={onCancelDraft} variant="secondary">
              取消
            </Button>
          )}
          {isSaved && (
            <Button disabled={checking || saving} onClick={onCheckAndDiscover} variant="secondary">
              {checking ? "探测中…" : "探测连通"}
            </Button>
          )}
          <Button
            disabled={
              saving ||
              !draft.name.trim() ||
              (draft.transport === "STDIO" ? !draft.command.trim() : !draft.url.trim())
            }
            onClick={onSave}
            variant="primary"
          >
            {saving ? "保存中…" : "保存配置"}
          </Button>
        </div>
      </div>
    </>
  );
}
