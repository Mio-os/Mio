import { useState } from "react";
import type { ComfyWorkflow } from "@/api/creationTypes";
import type { MioBackendClient } from "@/api/mioClient";
import { Button, Surface, TextArea } from "@/designsystem";

/**
 * 解析 ComfyUI 工作流 JSON 文本：空串或 `{}` 返回 `fallback`，非法 JSON 或非对象则抛中文错误。
 */
export function parseComfyWorkflowOrFallback(
  rawJson: string,
  fallback: ComfyWorkflow | null | undefined,
): ComfyWorkflow | null | undefined {
  const trimmed = rawJson.trim();
  if (!trimmed || trimmed === "{}") return fallback;
  const parsed = JSON.parse(trimmed);
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
    throw new Error("工作流必须是 JSON 对象");
  }
  return parsed as ComfyWorkflow;
}

interface ComfyWorkflowFieldsetProps {
  client: MioBackendClient;
  baseUrl: string;
  apiKey: string;
  title: string;
  placeholder: string;
  showFetchDefinitions?: boolean;
  video?: boolean;
  value: string;
  onChange: (next: string) => void;
  onError: (err: string | null) => void;
}

/** 图像 / 视频渠道共用的 ComfyUI 节点探测与工作流 JSON 校验卡片。 */
export function ComfyWorkflowFieldset({
  client,
  baseUrl,
  apiKey,
  title,
  placeholder,
  showFetchDefinitions = false,
  video = false,
  value,
  onChange,
  onError,
}: ComfyWorkflowFieldsetProps) {
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState<string | null>(null);

  async function handleFetchDefs() {
    setBusy(true);
    setMsg(null);
    onError(null);
    try {
      const defs = await client.fetchComfyDefinitions(baseUrl, apiKey);
      const count = defs && typeof defs === "object" ? Object.keys(defs).length : 0;
      setMsg(`连通成功：读取到 ${count} 个 ComfyUI 节点定义`);
    } catch (e) {
      onError(`拉取 ComfyUI 节点定义失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setBusy(false);
    }
  }

  async function handleVerify() {
    let graph: Record<string, unknown>;
    try {
      const parsed = JSON.parse(value || "{}");
      if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
        throw new Error("工作流必须是 JSON 对象");
      }
      graph = parsed as Record<string, unknown>;
    } catch (e) {
      onError(`ComfyUI 工作流 JSON 解析失败：${e instanceof Error ? e.message : String(e)}`);
      return;
    }
    setBusy(true);
    setMsg(null);
    onError(null);
    try {
      const res = await client.verifyComfyProfile(baseUrl, apiKey, graph, {}, video);
      const summary =
        typeof res === "string"
          ? res
          : res && typeof res === "object"
            ? JSON.stringify(res).slice(0, 160)
            : "通过";
      setMsg(`工作流校验完成：${summary}`);
    } catch (e) {
      onError(`ComfyUI 工作流校验失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setBusy(false);
    }
  }

  const disabled = busy || !baseUrl.trim();

  return (
    <Surface slot="inset" radius="md" className="flex flex-col gap-2 p-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="text-[12px] font-medium text-[var(--mio-text)]">{title}</span>
        <div className="flex items-center gap-1.5">
          {showFetchDefinitions && (
            <Button variant="secondary" disabled={disabled} onClick={() => void handleFetchDefs()}>
              {busy ? "探测中…" : "拉取节点定义"}
            </Button>
          )}
          <Button variant="secondary" disabled={disabled} onClick={() => void handleVerify()}>
            {busy ? "校验中…" : "校验工作流"}
          </Button>
        </div>
      </div>
      <TextArea
        rows={4}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        placeholder={placeholder}
        mono
        className="text-[11.5px]"
      />
      {msg && <div className="text-[11.5px] text-[var(--mio-accent)]">{msg}</div>}
    </Surface>
  );
}
