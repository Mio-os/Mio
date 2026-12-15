import { useEffect, useState } from "react";
import type { NetworkLogEntry } from "@/api/configTypes";
import {
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  StatusBanner,
  type SegmentedOption,
  Button,
} from "@/designsystem";
import { DisconnectedCard, formatBytes } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";

type BodyTab = "response" | "request" | "headers";

const BODY_TABS: readonly SegmentedOption<BodyTab>[] = [
  { value: "response", label: "响应体" },
  { value: "request", label: "请求体" },
  { value: "headers", label: "请求/响应头" },
];

function prettyBody(raw: string): string {
  const trimmed = raw.trim();
  if (!trimmed) return "";
  if (
    (trimmed.startsWith("{") && trimmed.endsWith("}")) ||
    (trimmed.startsWith("[") && trimmed.endsWith("]"))
  ) {
    try {
      return JSON.stringify(JSON.parse(trimmed), null, 2);
    } catch {
      return raw;
    }
  }
  return raw;
}

/**
 * 功能调试 · 网络抓包（独立模块 `features/debug`，主从双栏直出，零弹窗）。
 */
export function NetcaptureSection() {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("net_log");
  const [logs, setLogs] = useState<NetworkLogEntry[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [bodyTab, setBodyTab] = useState<BodyTab>("response");
  const [reqBodies, setReqBodies] = useState<Record<string, string>>({});
  const [loadingReq, setLoadingReq] = useState(false);
  const [confirmClear, setConfirmClear] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function reload() {
    if (!client) return;
    const list = await client.listNetworkLogs();
    setLogs(list);
    setReqBodies({});
    setSelectedId((prev) => (list.some((x) => x.id === prev) ? prev : (list[0]?.id ?? null)));
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client, scopeRev]);

  useEffect(() => {
    if (!client || bodyTab !== "request" || !selectedId || selectedId in reqBodies) return;
    let cancelled = false;
    setLoadingReq(true);
    client
      .fetchNetworkRequestBody(selectedId)
      .then((text) => {
        if (!cancelled) {
          setReqBodies((prev) => ({ ...prev, [selectedId]: text }));
        }
      })
      .catch((e) => {
        if (!cancelled) {
          setReqBodies((prev) => ({
            ...prev,
            [selectedId]: `读取请求体失败：${e instanceof Error ? e.message : String(e)}`,
          }));
        }
      })
      .finally(() => {
        if (!cancelled) setLoadingReq(false);
      });
    return () => {
      cancelled = true;
    };
  }, [client, bodyTab, selectedId, reqBodies]);

  if (!client) return <DisconnectedCard />;
  const selected = logs.find((l) => l.id === selectedId) ?? null;

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} />

      <MasterDetailLayout
        leftWidth={270}
        listTitle={`网络抓包（${logs.length}）`}
        emptyIcon="Heartbeat"
        emptyAction={
          <Button onClick={() => void reload()} variant="secondary">
            刷新
          </Button>
        }
        listTitleAction={
          <div className="flex items-center gap-1.5">
            <Button onClick={() => void reload()} variant="secondary">
              刷新
            </Button>
            <Button
              disabled={logs.length === 0}
              onClick={() => setConfirmClear(true)}
              variant="secondary"
            >
              清空
            </Button>
          </div>
        }
        listEmpty={logs.length === 0}
        listContent={logs.map((item) => (
          <ListRow
            key={item.id}
            appearance="grouped"
            active={item.id === selectedId}
            onClick={() => setSelectedId(item.id)}
            title={
              <div className="flex items-center justify-between gap-2">
                <span className="font-mono text-[12px] font-semibold">{item.method}</span>
                <span className="font-mono text-[11px] text-[var(--mio-text-muted)]">
                  {item.responseCode ?? "ERR"} · {item.durationMs ?? "-"}ms
                </span>
              </div>
            }
            subtitle={<span className="font-mono">{item.url}</span>}
          />
        ))}
        detailContent={
          selected ? (
            <CardGroup bodyClassName="flex flex-col gap-3.5">
              <DetailPanelHeader
                title={<span className="select-text font-mono text-[13px]">{selected.method} {selected.url}</span>}
                subtitle={`状态：${selected.responseCode ?? "失败"} · 耗时：${selected.durationMs ?? "-"}ms · 请求：${formatBytes(selected.requestBodyBytes ?? 0)} · 响应：${formatBytes(selected.responseBodyBytes)}`}
                actions={
                  <div className="flex flex-wrap items-center gap-2">
                    <SegmentedPill
                      value={bodyTab}
                      options={BODY_TABS}
                      onChange={setBodyTab}
                      size="sm"
                    />
                    <Button
                      onClick={async () => {
                        let reqBody: string | null = reqBodies[selected.id] ?? null;
                        if (!(selected.id in reqBodies)) {
                          reqBody = await client
                            .fetchNetworkRequestBody(selected.id)
                            .catch(() => null);
                          if (reqBody !== null) {
                            setReqBodies((prev) => ({ ...prev, [selected.id]: reqBody! }));
                          }
                        }
                        const payload = JSON.stringify(
                          { ...selected, requestBody: reqBody },
                          null,
                          2,
                        );
                        const blob = new Blob([payload], { type: "application/json" });
                        const url = URL.createObjectURL(blob);
                        const a = document.createElement("a");
                        a.href = url;
                        a.download = `mio-netlog-${selected.id}.json`;
                        a.click();
                        URL.revokeObjectURL(url);
                      }}
                      variant="secondary"
                    >
                      导出
                    </Button>
                  </div>
                }
              />

              {bodyTab === "headers" ? (
                <div className="flex max-h-[420px] flex-col gap-3 overflow-auto rounded-[10px] bg-[var(--mio-surface-container)]/70 p-3 font-mono text-[11.5px] text-[var(--mio-text)]">
                  <div>
                    <div className="mb-1 font-sans text-[11px] font-semibold text-[var(--mio-text-muted)]">
                      Request Headers
                    </div>
                    {Object.keys(selected.requestHeaders ?? {}).length === 0 ? (
                      <div className="text-[var(--mio-text-muted)]">(空)</div>
                    ) : (
                      Object.entries(selected.requestHeaders).map(([k, v]) => (
                        <div key={k} className="break-all">
                          <span className="text-[var(--mio-accent)]">{k}</span>: {v}
                        </div>
                      ))
                    )}
                  </div>
                  <div>
                    <div className="mb-1 font-sans text-[11px] font-semibold text-[var(--mio-text-muted)]">
                      Response Headers
                    </div>
                    {Object.keys(selected.responseHeaders ?? {}).length === 0 ? (
                      <div className="text-[var(--mio-text-muted)]">(空)</div>
                    ) : (
                      Object.entries(selected.responseHeaders).map(([k, v]) => (
                        <div key={k} className="break-all">
                          <span className="text-[var(--mio-accent)]">{k}</span>: {v}
                        </div>
                      ))
                    )}
                  </div>
                </div>
              ) : (
                <pre className="max-h-[420px] select-text overflow-auto rounded-[10px] bg-[var(--mio-surface-container)]/70 p-3 font-mono text-[11.5px] text-[var(--mio-text)]">
                  {bodyTab === "request"
                    ? loadingReq && !(selected.id in reqBodies)
                      ? "正在加载完整请求体…"
                      : prettyBody(reqBodies[selected.id] ?? "") || "(无请求体)"
                    : prettyBody(selected.responseBody || "") || selected.error || "(无正文)"}
                </pre>
              )}
            </CardGroup>
          ) : null
        }
      />

      <ConfirmDialog
        open={confirmClear}
        title="清空网络抓包记录？"
        description="确定清空当前节点缓存的全部网络请求日志？"
        confirmLabel="清空"
        danger
        onClose={() => setConfirmClear(false)}
        onConfirm={() => {
          setConfirmClear(false);
          void client.clearNetworkLogs().then(() => reload());
        }}
      />
    </div>
  );
}
