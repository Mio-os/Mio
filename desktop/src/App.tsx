import { useEffect, useMemo, useState } from "react";
import { MioApiClient } from "./api/mioClient";
import type { Assistant, ChatSession, ServerInfoResponse } from "./api/types";

const DEFAULT_URL = "http://127.0.0.1:8765";

export function App() {
  const [baseUrl, setBaseUrl] = useState(
    () => localStorage.getItem("mio.desktop.url") || DEFAULT_URL,
  );
  const [token, setToken] = useState(() => localStorage.getItem("mio.desktop.token") || "");
  const [connecting, setConnecting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [info, setInfo] = useState<ServerInfoResponse | null>(null);
  const [assistants, setAssistants] = useState<Assistant[]>([]);
  const [selectedAssistantId, setSelectedAssistantId] = useState<string | null>(null);
  const [sessions, setSessions] = useState<ChatSession[]>([]);
  const [providerCount, setProviderCount] = useState(0);
  const [modelCount, setModelCount] = useState(0);
  const [lastHeartbeatMs, setLastHeartbeatMs] = useState<number | null>(null);

  const client = useMemo(() => new MioApiClient(baseUrl, token), [baseUrl, token]);

  useEffect(() => {
    if (!info) return;
    const stop = client.subscribeEvents(
      (env) => {
        if (env.event.type === "heartbeat") {
          setLastHeartbeatMs(env.event.serverTimeMs ?? env.timestampMs);
        }
      },
      (err) => setError(`事件流断开：${err.message}`),
    );
    return stop;
  }, [client, info]);

  async function handleConnect() {
    setConnecting(true);
    setError(null);
    setLastHeartbeatMs(null);
    try {
      localStorage.setItem("mio.desktop.url", baseUrl);
      localStorage.setItem("mio.desktop.token", token);
      await client.health();
      const [nodeInfo, assistantList, sessionList, providers, models] = await Promise.all([
        client.info(),
        client.listAssistants(),
        client.listSessions(),
        client.listProviders(),
        client.listModels(),
      ]);
      setInfo(nodeInfo);
      setAssistants(assistantList);
      setSessions(sessionList);
      setProviderCount(providers.length);
      setModelCount(models.length);
      setSelectedAssistantId(assistantList[0]?.id ?? null);
    } catch (err) {
      setInfo(null);
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setConnecting(false);
    }
  }

  async function handleSelectAssistant(assistantId: string | null) {
    setSelectedAssistantId(assistantId);
    if (!info) return;
    try {
      const list = await client.listSessions(assistantId ?? undefined);
      setSessions(list);
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    }
  }

  return (
    <div className="shell">
      <aside className="sidebar">
        <header className="brand">
          <h1>Mio Desktop</h1>
          <span className="badge">M0</span>
        </header>

        <section className="panel">
          <label className="field">
            <span>节点地址</span>
            <input
              value={baseUrl}
              onChange={(e) => setBaseUrl(e.target.value)}
              placeholder="http://127.0.0.1:8765"
            />
          </label>
          <label className="field">
            <span>Bearer Token</span>
            <input
              type="password"
              value={token}
              onChange={(e) => setToken(e.target.value)}
              placeholder="server.json 中的 token"
            />
          </label>
          <button className="primary" onClick={handleConnect} disabled={connecting}>
            {connecting ? "连接中..." : "连接节点"}
          </button>
          {error && <p className="error">{error}</p>}
        </section>

        {info && (
          <section className="panel meta">
            <div className="row">
              <span>节点</span>
              <strong>{info.name}</strong>
            </div>
            <div className="row">
              <span>内核</span>
              <span>
                {info.runtimeMode} · v{info.protocolVersion}
              </span>
            </div>
            <div className="row">
              <span>系统</span>
              <span>
                {info.osName} / {info.arch}
              </span>
            </div>
            <div className="row">
              <span>服务商 / 模型</span>
              <span>
                {providerCount} / {modelCount}
              </span>
            </div>
            <div className="row">
              <span>SSE 心跳</span>
              <span>
                {lastHeartbeatMs ? new Date(lastHeartbeatMs).toLocaleTimeString() : "等待中"}
              </span>
            </div>
          </section>
        )}

        <section className="list-section">
          <div className="section-title">助手（{assistants.length}）</div>
          {assistants.length === 0 ? (
            <div className="empty">暂无</div>
          ) : (
            <ul className="list">
              <li>
                <button
                  className={selectedAssistantId === null ? "item active" : "item"}
                  onClick={() => handleSelectAssistant(null)}
                >
                  全部主会话
                </button>
              </li>
              {assistants.map((a) => (
                <li key={a.id}>
                  <button
                    className={selectedAssistantId === a.id ? "item active" : "item"}
                    onClick={() => handleSelectAssistant(a.id)}
                  >
                    {a.name || a.id}
                  </button>
                </li>
              ))}
            </ul>
          )}
        </section>
      </aside>

      <main className="main">
        <div className="main-header">
          <h2>会话列表（{sessions.length}）</h2>
          <span className="status">{info ? "已连接" : "未连接"}</span>
        </div>

        {sessions.length === 0 ? (
          <div className="empty-main">暂无</div>
        ) : (
          <div className="cards">
            {sessions.map((s) => (
              <article key={s.id} className="card">
                <div className="card-title">
                  {s.pinned ? "📌 " : ""}
                  {s.title || "未命名会话"}
                </div>
                <div className="card-meta">
                  <span>{s.id}</span>
                  <span>
                    {s.updatedAt > 0 ? new Date(s.updatedAt).toLocaleString() : "—"}
                  </span>
                </div>
              </article>
            ))}
          </div>
        )}
      </main>
    </div>
  );
}
