import { useCallback, useEffect, useRef, useState } from "react";
import type { McpServer } from "@/api/configTypes";
import type { McpReadSkillFileResult, McpSkillEntry } from "@/api/runtimeTypes";
import { Badge, Button, EmptyState } from "@/designsystem";
import { useClientScope, validateHttpUrl } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";

function validateMcpServerEndpoint(server: McpServer): string | null {
  if (server.transport === "STDIO") {
    return server.command.trim() ? null : "请填写 STDIO 启动命令";
  }
  return validateHttpUrl(server.url, "MCP 服务 URL");
}

function resolveSkillFileUri(skillUri: string, filePath: string): string {
  if (filePath.includes("://")) return filePath;
  const base = skillUri.replace(/\/+$/, "");
  const clean = filePath.replace(/^\/+/, "");
  return `${base}/${clean}`;
}

interface McpSkillsTabProps {
  server: McpServer;
  onError: (msg: string | null) => void;
}

/**
 * MCP SEP-2640 远端技能页签（`skills/list` + SHA-256 强校验文件拉取）。
 */
export function McpSkillsTab({ server, onError }: McpSkillsTabProps) {
  const client = useNodeStore((s) => s.client);
  const [skills, setSkills] = useState<McpSkillEntry[]>([]);
  const [loading, setLoading] = useState(false);
  const [readingKey, setReadingKey] = useState<string | null>(null);
  const [filePreview, setFilePreview] = useState<{
    key: string;
    result: McpReadSkillFileResult;
  } | null>(null);
  const scope = useClientScope(client);
  const serverIdRef = useRef(server.id);
  serverIdRef.current = server.id;

  const beginServerChannel = useCallback(
    (targetId: string, channel: "load" | "read") => {
      const run = scope.beginChannel(channel);
      if (!run) return null;
      const isCurrent = () => run.isCurrent() && serverIdRef.current === targetId;
      return {
        client: run.client,
        isCurrent,
        apply(fn: () => void) {
          if (!isCurrent()) return false;
          fn();
          return true;
        },
      };
    },
    [scope],
  );

  const load = useCallback(async () => {
    const run = beginServerChannel(server.id, "load");
    if (!run) return;
    const endpointErr = validateMcpServerEndpoint(server);
    if (endpointErr) {
      setSkills([]);
      onError(endpointErr);
      return;
    }
    setLoading(true);
    onError(null);
    try {
      const page = await run.client.listMcpSkills(server);
      run.apply(() => setSkills(page.skills ?? []));
    } catch (e) {
      run.apply(() => {
        setSkills([]);
        onError(e instanceof Error ? e.message : String(e));
      });
    } finally {
      run.apply(() => setLoading(false));
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [client, server, onError, beginServerChannel]);

  useEffect(() => {
    scope.invalidateChannel("load");
    scope.invalidateChannel("read");
    setSkills([]);
    setLoading(false);
    setFilePreview(null);
    setReadingKey(null);
    void load();
    return () => {
      scope.invalidateChannel("load");
      scope.invalidateChannel("read");
    };
  }, [client, load, scope]);

  async function handleReadFile(skill: McpSkillEntry, path: string, expectedSha256?: string | null) {
    if (!client) return;
    const key = `${skill.uri}::${path}`;
    if (filePreview?.key === key) {
      setFilePreview(null);
      return;
    }
    const endpointErr = validateMcpServerEndpoint(server);
    if (endpointErr) {
      onError(endpointErr);
      return;
    }
    const run = beginServerChannel(server.id, "read");
    if (!run) return;
    setReadingKey(key);
    onError(null);
    try {
      const uri = resolveSkillFileUri(skill.uri, path);
      const res = await run.client.readMcpSkillFile(server, uri, expectedSha256);
      run.apply(() => setFilePreview({ key, result: res }));
    } catch (e) {
      run.apply(() => onError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setReadingKey(null));
    }
  }

  return (
    <div className="flex flex-col gap-2.5">
      <div className="flex items-center justify-between">
        <span className="text-mio-sm text-[var(--mio-text-muted)]">
          SEP-2640 远端技能（{skills.length}）
        </span>
        <Button size="sm" variant="secondary" disabled={loading} onClick={() => void load()}>
          {loading ? "探测中…" : "拉取技能"}
        </Button>
      </div>

      {skills.length === 0 ? (
        <EmptyState className="py-8" />
      ) : (
        skills.map((sk) => (
          <div
            key={sk.uri}
            className="flex flex-col gap-2 rounded-mio-md border-mio-hairline border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 p-3"
          >
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="min-w-0">
                <div className="font-mono text-mio-sm font-semibold text-[var(--mio-text)]">
                  {sk.name}
                </div>
                <div className="truncate font-mono text-mio-xs text-[var(--mio-text-muted)]">
                  {sk.uri}
                </div>
              </div>
              <Badge tone="accent">{sk.files.length} 个文件</Badge>
            </div>
            {sk.description && (
              <div className="text-mio-sm leading-relaxed text-[var(--mio-text-muted)]">
                {sk.description}
              </div>
            )}
            {sk.files.length > 0 && (
              <div className="flex flex-col gap-1.5 border-t-mio-hairline border-[var(--mio-hairline)] pt-2">
                {sk.files.map((f) => {
                  const key = `${sk.uri}::${f.path}`;
                  const open = filePreview?.key === key;
                  return (
                    <div key={f.path} className="flex flex-col gap-1.5">
                      <div className="flex items-center justify-between gap-2">
                        <div className="flex min-w-0 items-center gap-1.5">
                          <span className="truncate font-mono text-mio-xs text-[var(--mio-text)]">
                            {f.path}
                          </span>
                          {f.sha256 && (
                            <Badge tone="outline" mono>
                              SHA {f.sha256.slice(0, 8)}
                            </Badge>
                          )}
                        </div>
                        <Button
                          size="sm"
                          variant="secondary"
                          disabled={readingKey === key}
                          onClick={() => void handleReadFile(sk, f.path, f.sha256)}
                        >
                          {readingKey === key ? "校验读取…" : open ? "收起" : "校验并预览"}
                        </Button>
                      </div>
                      {open && filePreview && (
                        <div className="flex flex-col gap-1.5 rounded-mio-sm border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] p-2.5">
                          <div className="flex flex-wrap items-center gap-1.5">
                            <Badge tone={filePreview.result.verified ? "success" : "neutral"}>
                              {filePreview.result.verified ? "SHA-256 校验通过" : "已读取（无预期哈希）"}
                            </Badge>
                            <span className="truncate font-mono text-mio-2xs text-[var(--mio-text-muted)]">
                              {filePreview.result.sha256.slice(0, 16)}
                            </span>
                          </div>
                          <pre className="mio-scroll-hidden max-h-[240px] overflow-auto whitespace-pre-wrap break-words font-mono text-mio-xs text-[var(--mio-text)]">
                            {filePreview.result.text || "暂无"}
                          </pre>
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
            )}
          </div>
        ))
      )}
    </div>
  );
}
