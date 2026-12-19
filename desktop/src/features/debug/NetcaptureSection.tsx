import { useEffect, useRef, useState } from "react";
import type { NetworkLogEntry } from "@/api/configTypes";
import {
  Button,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  StatusBanner,
  type SegmentedOption,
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
  const [reqBodyErrors, setReqBodyErrors] = useState<Record<string, string>>({});
  const [loadingReq, setLoadingReq] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const [confirmClear, setConfirmClear] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const clientRef = useRef(client);
  clientRef.current = client;
  const loadSeqRef = useRef(0);

  async function reload() {
    if (!client) return;
    const reqClient = client;
    const seq = ++loadSeqRef.current;
    setRefreshing(true);
    setError(null);
    try {
      const list = await reqClient.listNetworkLogs();
      if (seq !== loadSeqRef.current || clientRef.current !== reqClient) return;
      setLogs(list);
      setReqBodies({});
      setReqBodyErrors({});
      setSelectedId((prev) => (list.some((x) => x.id === prev) ? prev : (list[0]?.id ?? null)));
    } catch (e) {
      if (seq === loadSeqRef.current && clientRef.current === reqClient) {
        setError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (seq === loadSeqRef.current && clientRef.current === reqClient) {
        setRefreshing(false);
      }
    }
  }

  useEffect(() => {
    loadSeqRef.current += 1;
    setLogs([]);
    setSelectedId(null);
    setBodyTab("response");
    setReqBodies({});
    setReqBodyErrors({});
    setLoadingReq(false);
    setRefreshing(false);
    setConfirmClear(false);
    setError(null);
    if (!client) return;
    void reload();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [client]);

  useEffect(() => {
    if (!client || scopeRev === 0) return;
    void reload();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [scopeRev]);

  useEffect(() => {
    if (
      !client ||
      bodyTab !== "request" ||
      !selectedId ||
      selectedId in reqBodies ||
      selectedId in reqBodyErrors
    ) {
      return;
    }
    let cancelled = false;
    const reqClient = client;
    const targetId = selectedId;
    setLoadingReq(true);
    reqClient
      .fetchNetworkRequestBody(targetId)
      .then((text) => {
        if (!cancelled && clientRef.current === reqClient) {
          setReqBodies((prev) => ({ ...prev, [targetId]: text }));
        }
      })
      .catch((e) => {
        if (!cancelled && clientRef.current === reqClient) {
          setReqBodyErrors((prev) => ({
            ...prev,
            [targetId]: `读取请求体失败：${e instanceof Error ? e.message : String(e)}`,
          }));
        }
      })
      .finally(() => {
        if (!cancelled && clientRef.current === reqClient) setLoadingReq(false);
      });
    return () => {
      cancelled = true;
    };
  }, [client, bodyTab, selectedId, reqBodies, reqBodyErrors]);

  if (!client) return <DisconnectedCard />;
  const selected = logs.find((l) => l.id === selectedId) ?? null;

  async function handleExportSelected(entry: NetworkLogEntry) {
    if (!client) return;
    const reqClient = client;
    let reqBody: string | null = entry.id in reqBodies ? reqBodies[entry.id] : null;
    if (!(entry.id in reqBodies) && !(entry.id in reqBodyErrors)) {
      try {
        const fetched = await reqClient.fetchNetworkRequestBody(entry.id);
        if (clientRef.current !== reqClient) return;
        reqBody = fetched;
        setReqBodies((prev) => ({ ...prev, [entry.id]: fetched }));
      } catch (e) {
        if (clientRef.current !== reqClient) return;
        const msg = `读取请求体失败：${e instanceof Error ? e.message : String(e)}`;
        setReqBodyErrors((prev) => ({ ...prev, [entry.id]: msg }));
        setError(msg);
        reqBody = null;
      }
    }
    const payload = JSON.stringify({ ...entry, requestBody: reqBody }, null, 2);
    const blob = new Blob([payload], { type: "application/json" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `mio-netlog-${entry.id}.json`;
    a.click();
    window.setTimeout(() => URL.revokeObjectURL(url), 10_000);
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} onDismiss={() => setError(null)} />

      <MasterDetailLayout
        leftWidth={270}
        listTitle={`网络抓包（${logs.length}）`}
        emptyIcon="Heartbeat"
        emptyAction={
          <Button disabled={refreshing} onClick={() => void reload()} variant="secondary">
            {refreshing ? "刷新中…" : "刷新"}
          </Button>
        }
        listTitleAction={
          <div className="flex items-center gap-1.5">
            <Button disabled={refreshing} onClick={() => void reload()} variant="secondary">
              {refreshing ? "刷新中…" : "刷新"}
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
                title={
                  <span className="select-text font-mono text-[13px]">
                    {selected.method} {selected.url}
                  </span>
                }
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
                      onClick={() => void handleExportSelected(selected)}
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
              ) : bodyTab === "request" && reqBodyErrors[selected.id] ? (
                <div className="rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] p-3 font-mono text-[11.5px] text-[var(--mio-danger)]">
                  {reqBodyErrors[selected.id]}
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
        onConfirm={async () => {
          if (!client) return;
          const reqClient = client;
          setError(null);
          try {
            await reqClient.clearNetworkLogs();
          } catch (e) {
            if (clientRef.current !== reqClient) return;
            setError(e instanceof Error ? e.message : String(e));
            throw e;
          }
          if (clientRef.current !== reqClient) return;
          setConfirmClear(false);
          await reload();
        }}
      />
    </div>
  );
}
