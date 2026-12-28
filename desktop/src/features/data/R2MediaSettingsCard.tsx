import { useEffect, useRef, useState } from "react";
import type { MediaSettingsDto } from "@/api/creationTypes";
import type { MioBackendClient } from "@/api/mioClient";
import {
  CardGroup,
  FieldLabel,
  TactileSwitch,
  TextInput,
  Button,
} from "@/designsystem";

interface R2Draft {
  endpoint: string;
  bucket: string;
  accessKey: string;
  secret: string;
}

const EMPTY_DRAFT: R2Draft = { endpoint: "", bucket: "", accessKey: "", secret: "" };
const EMPTY_SETTINGS: MediaSettingsDto = {
  cloudOutput: false,
  r2Endpoint: "",
  r2Bucket: "",
  connected: false,
};
const R2_HOST_RE = /^[0-9a-f]{32}(?:\.(?:eu|fedramp|us))?\.r2\.cloudflarestorage\.com$/;
const R2_BUCKET_RE = /^[a-z0-9][a-z0-9-]{1,61}[a-z0-9]$/;

/**
 * 与 Rust `r2_media.rs` 1:1 对齐的客户端提交前格式校验：
 * 拦截明显非法的 Endpoint/桶名并立即展示可读中文提示，避免发出注定 400 的无效网络请求。
 */
export function validateR2ConnectInput(draft: R2Draft): string | null {
  const trimmedEndpoint = draft.endpoint.trim();
  if (!trimmedEndpoint) return "请输入 R2 S3 API Endpoint";

  const withScheme = trimmedEndpoint.includes("://")
    ? trimmedEndpoint
    : `https://${trimmedEndpoint}`;
  let parsed: URL;
  try {
    parsed = new URL(withScheme);
  } catch {
    return "R2 Endpoint 格式无效";
  }

  if (parsed.protocol.toLowerCase() !== "https:") {
    return "R2 Endpoint 必须使用 https://";
  }
  if (
    parsed.username ||
    parsed.password ||
    parsed.port ||
    parsed.search ||
    parsed.hash ||
    withScheme.includes("?") ||
    withScheme.includes("#")
  ) {
    return "R2 Endpoint 不能包含端口或查询参数";
  }

  const host = parsed.hostname.toLowerCase();
  if (!host) return "请输入 R2 S3 API Endpoint";

  const bucket = draft.bucket.trim();
  const path = parsed.pathname.replace(/^\/+|\/+$/g, "");
  if (path && path !== bucket) {
    return `Endpoint 路径 /${path} 与桶名 ${bucket} 不一致`;
  }
  if (!R2_HOST_RE.test(host)) {
    return "R2 Endpoint 格式不合法，请填写包含 32 位 Account ID 的 *.r2.cloudflarestorage.com 地址";
  }
  if (!R2_BUCKET_RE.test(bucket)) {
    return "R2 桶名称无效";
  }
  if (!draft.accessKey.trim() || !draft.secret.trim()) {
    return "请填写 R2 S3 密钥";
  }
  return null;
}

/** 进程内按 nodeId 隔离草稿（对齐安卓 R2MediaDraft：切页不丢未保存输入，连成功后自动清明文密钥）。 */
const draftByNode = new Map<string, R2Draft>();

export function resetR2MediaDraftsForTest() {
  draftByNode.clear();
}

interface R2MediaSettingsCardProps {
  client: MioBackendClient;
  nodeId: string;
  onNotice: (msg: string | null) => void;
  onError: (msg: string | null) => void;
}

/**
 * Cloudflare R2 媒体中转配置卡（1:1 对齐安卓 `R2MediaSettings.kt`，永不回显明文密钥）。
 */
export function R2MediaSettingsCard({
  client,
  nodeId,
  onNotice,
  onError,
}: R2MediaSettingsCardProps) {
  const [settings, setSettings] = useState<MediaSettingsDto>(EMPTY_SETTINGS);
  const [draft, setDraft] = useState<R2Draft>(() => draftByNode.get(nodeId) ?? EMPTY_DRAFT);
  const [busyAction, setBusyAction] = useState<"connect" | "test" | "cloud" | null>(null);
  const clientRef = useRef(client);
  clientRef.current = client;
  const nodeIdRef = useRef(nodeId);
  nodeIdRef.current = nodeId;
  const opSeqRef = useRef(0);

  function updateDraft(patch: Partial<R2Draft>) {
    setDraft((prev) => {
      const next = { ...prev, ...patch };
      draftByNode.set(nodeId, next);
      return next;
    });
  }

  useEffect(() => {
    let cancelled = false;
    opSeqRef.current += 1;
    setBusyAction(null);
    const savedDraft = draftByNode.get(nodeId) ?? EMPTY_DRAFT;
    setDraft(savedDraft);
    setSettings(EMPTY_SETTINGS);

    void client
      .getMediaSettings()
      .then((res) => {
        if (cancelled) return;
        setSettings(res);
        setDraft((prev) => {
          const seeded: R2Draft = {
            endpoint: prev.endpoint || res.r2Endpoint || "",
            bucket: prev.bucket || res.r2Bucket || "",
            accessKey: prev.accessKey,
            secret: prev.secret,
          };
          draftByNode.set(nodeId, seeded);
          return seeded;
        });
      })
      .catch((e) => {
        if (!cancelled) onError(e instanceof Error ? e.message : String(e));
      });

    return () => {
      cancelled = true;
    };
  }, [client, nodeId]);

  const working = busyAction !== null;
  const canConnect =
    !working &&
    draft.endpoint.trim().length > 0 &&
    draft.bucket.trim().length > 0 &&
    draft.accessKey.trim().length > 0 &&
    draft.secret.trim().length > 0;
  const replaceHint = settings.connected ? "已保存，如需更换请重新输入" : undefined;

  function isCurrent(reqClient: MioBackendClient, reqNodeId: string, seq: number): boolean {
    return (
      seq === opSeqRef.current &&
      clientRef.current === reqClient &&
      nodeIdRef.current === reqNodeId
    );
  }

  async function handleConnect() {
    if (!canConnect) return;
    onError(null);
    onNotice(null);
    const validationError = validateR2ConnectInput(draft);
    if (validationError) {
      onError(validationError);
      return;
    }
    const reqClient = client;
    const reqNodeId = nodeId;
    const seq = ++opSeqRef.current;
    const snapEndpoint = draft.endpoint.trim();
    const snapBucket = draft.bucket.trim();
    setBusyAction("connect");
    try {
      const next = await reqClient.connectMediaR2({
        endpoint: snapEndpoint,
        bucket: snapBucket,
        accessKey: draft.accessKey.trim(),
        secret: draft.secret.trim(),
      });
      if (!isCurrent(reqClient, reqNodeId, seq)) return;
      setSettings(next);
      const cleared: R2Draft = {
        endpoint: next.r2Endpoint || snapEndpoint,
        bucket: next.r2Bucket || snapBucket,
        accessKey: "",
        secret: "",
      };
      draftByNode.set(reqNodeId, cleared);
      setDraft(cleared);
      onNotice(`已连接 R2 存储桶「${next.r2Bucket}」`);
    } catch (e) {
      if (isCurrent(reqClient, reqNodeId, seq)) {
        onError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (isCurrent(reqClient, reqNodeId, seq)) setBusyAction(null);
    }
  }

  async function handleTest() {
    if (working || !settings.connected) return;
    const reqClient = client;
    const reqNodeId = nodeId;
    const seq = ++opSeqRef.current;
    const bucketName = settings.r2Bucket;
    setBusyAction("test");
    onError(null);
    onNotice(null);
    try {
      const ok = await reqClient.testMediaR2();
      if (!isCurrent(reqClient, reqNodeId, seq)) return;
      if (ok) onNotice(`R2 存储桶「${bucketName}」连通正常`);
      else onError("R2 连通性校验未通过");
    } catch (e) {
      if (isCurrent(reqClient, reqNodeId, seq)) {
        onError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (isCurrent(reqClient, reqNodeId, seq)) setBusyAction(null);
    }
  }

  async function handleToggleCloudOutput(enabled: boolean) {
    if (working || !settings.connected) return;
    const reqClient = client;
    const reqNodeId = nodeId;
    const seq = ++opSeqRef.current;
    setBusyAction("cloud");
    onError(null);
    onNotice(null);
    try {
      const next = await reqClient.setMediaCloudOutput(enabled);
      if (!isCurrent(reqClient, reqNodeId, seq)) return;
      setSettings(next);
      onNotice(next.cloudOutput ? "已开启云端中转输出" : "已关闭云端中转输出");
    } catch (e) {
      if (isCurrent(reqClient, reqNodeId, seq)) {
        onError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (isCurrent(reqClient, reqNodeId, seq)) setBusyAction(null);
    }
  }

  return (
    <CardGroup
      title="Cloudflare R2 媒体中转"
      titleAction={
        <span
          className={`rounded-mio-pill px-2.5 py-0.5 text-mio-xs font-medium ${
            settings.connected
              ? "bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]"
              : "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]"
          }`}
        >
          {settings.connected ? `已连接 · ${settings.r2Bucket}` : "未连接"}
        </span>
      }
      bodyClassName="flex flex-col gap-3.5"
    >
      <div className="flex flex-col gap-3">
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
          <div className="sm:col-span-2">
            <FieldLabel label="Endpoint">
              <TextInput
                type="text"
                value={draft.endpoint}
                disabled={working}
                onChange={(e) => updateDraft({ endpoint: e.target.value })}
                placeholder="https://<account-id>.r2.cloudflarestorage.com"
              />
            </FieldLabel>
          </div>
          <FieldLabel label="Bucket">
            <TextInput
              type="text"
              value={draft.bucket}
              disabled={working}
              onChange={(e) => updateDraft({ bucket: e.target.value })}
              placeholder="存储桶名称"
            />
          </FieldLabel>
        </div>
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <FieldLabel label={settings.connected ? "Access Key ID（已保存）" : "Access Key ID"}>
            <TextInput
              type="text"
              value={draft.accessKey}
              disabled={working}
              onChange={(e) => updateDraft({ accessKey: e.target.value })}
              placeholder={replaceHint ?? "R2 Access Key ID"}
              autoComplete="off"
            />
          </FieldLabel>
          <FieldLabel label={settings.connected ? "Secret Access Key（已保存）" : "Secret Access Key"}>
            <TextInput
              type="password"
              value={draft.secret}
              disabled={working}
              onChange={(e) => updateDraft({ secret: e.target.value })}
              placeholder={replaceHint ?? "R2 Secret Access Key"}
              autoComplete="new-password"
            />
          </FieldLabel>
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-2">
        <Button
          disabled={!canConnect}
          onClick={() => void handleConnect()}
          variant="primary"
        >
          {busyAction === "connect" ? "连接验证中…" : "连接并保存"}
        </Button>
        {settings.connected && (
          <Button
            disabled={working}
            onClick={() => void handleTest()}
            variant="secondary"
          >
            {busyAction === "test" ? "测试中…" : "测试连通性"}
          </Button>
        )}
      </div>

      <div className="flex items-center justify-between gap-3 border-t-mio-hairline border-[var(--mio-border)]/65 pt-3">
        <div>
          <div className="text-mio-base text-[var(--mio-text)]">云端中转输出</div>
          <div className="text-mio-xs text-[var(--mio-text-muted)]">
            {settings.connected
              ? "开启后生图作品将自动同步一份至 R2 存储桶"
              : "请先连接并验证 R2 存储桶后再开启"}
          </div>
        </div>
        <TactileSwitch
          checked={settings.cloudOutput}
          disabled={working || !settings.connected}
          onChange={(next) => void handleToggleCloudOutput(next)}
          label="云端中转输出"
        />
      </div>
    </CardGroup>
  );
}
