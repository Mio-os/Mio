import { useState } from "react";
import type { ComfyWorkflow } from "@/api/creationTypes";
import type { MioBackendClient } from "@/api/mioClient";
import { FIELD_CLS, GHOST_BTN_CLS, showToast } from "@/designsystem";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { visibleComfyParams } from "./comfyFormUtils";

interface ComfyArgsFormProps {
  workflow: ComfyWorkflow | null | undefined;
  fields: Record<string, string>;
  client: MioBackendClient | null;
  onChange: (next: Record<string, string>) => void;
}

function fileToBase64(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onloadend = () => {
      const str = String(reader.result || "");
      const idx = str.indexOf(",");
      resolve(idx >= 0 ? str.slice(idx + 1) : str);
    };
    reader.onerror = () => reject(new Error("读取图片失败"));
    reader.readAsDataURL(file);
  });
}

/**
 * 创作库统一 ComfyUI 动态参数表单（图像 + 视频共用）：
 * - 自动过滤 `prompt(string)` 防双框；
 * - `boolean` 渲染 TactileSwitch、`image` 支持选图上传写入 `reference`、`choices` 渲染下拉、`integer/number` 渲染数值框。
 */
export function ComfyArgsForm({ workflow, fields, client, onChange }: ComfyArgsFormProps) {
  const [uploadingKey, setUploadingKey] = useState<string | null>(null);
  const params = visibleComfyParams(workflow);
  if (params.length === 0) return null;

  function setField(key: string, value: string) {
    onChange({ ...fields, [key]: value });
  }

  async function handleUploadImage(key: string, file: File) {
    if (!client) return;
    setUploadingKey(key);
    try {
      const b64 = await fileToBase64(file);
      const uploaded = await client.uploadMediaImage(b64, file.name);
      setField(key, uploaded.reference);
      showToast(`已上传参考图：${file.name}`, "success");
    } catch (e) {
      showToast(`上传参考图失败：${e instanceof Error ? e.message : String(e)}`, "error");
    } finally {
      setUploadingKey((cur) => (cur === key ? null : cur));
    }
  }

  return (
    <div className="grid grid-cols-1 gap-2.5 rounded-[12px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/35 p-3 sm:grid-cols-2">
      {params.map((field) => {
        const label = field.label || field.description || field.key;
        const kind = (field.type || "string").toLowerCase();
        const current =
          fields[field.key] ??
          (field.default !== undefined && field.default !== null ? String(field.default) : "");

        if (kind === "boolean" || kind === "bool") {
          const checked = current.toLowerCase() === "true";
          return (
            <div
              key={field.key}
              className="flex items-center justify-between gap-2 rounded-[10px] border border-[var(--mio-border)]/65 bg-[var(--mio-surface)]/55 px-3 py-2"
            >
              <span className="truncate text-[12px] text-[var(--mio-text)]">{label}</span>
              <TactileSwitch
                checked={checked}
                onChange={(v) => setField(field.key, String(v))}
                label={label}
              />
            </div>
          );
        }

        if (kind === "image") {
          const uploading = uploadingKey === field.key;
          return (
            <div key={field.key} className="flex flex-col gap-1">
              <span className="text-[11.5px] text-[var(--mio-text-muted)]">
                {label}
                {field.required ? " *" : ""}
              </span>
              <div className="flex items-center gap-1.5">
                <label className={`${GHOST_BTN_CLS} shrink-0`}>
                  <span>{uploading ? "上传中…" : "选图垫图"}</span>
                  <input
                    type="file"
                    accept="image/*"
                    disabled={uploading || !client}
                    className="hidden"
                    onChange={(e) => {
                      const f = e.target.files?.[0];
                      if (f) void handleUploadImage(field.key, f);
                      e.target.value = "";
                    }}
                  />
                </label>
                <input
                  value={current}
                  onChange={(e) => setField(field.key, e.target.value)}
                  placeholder="mio-image:// 或上传"
                  className={`${FIELD_CLS} min-w-0 flex-1 font-mono text-[11.5px]`}
                />
              </div>
            </div>
          );
        }

        return (
          <label key={field.key} className="flex flex-col gap-1">
            <span className="text-[11.5px] text-[var(--mio-text-muted)]">
              {label}
              {field.required ? " *" : ""}
            </span>
            {field.choices && field.choices.length > 0 ? (
              <select
                value={current}
                onChange={(e) => setField(field.key, e.target.value)}
                className={FIELD_CLS}
              >
                <option value="">默认</option>
                {field.choices.map((c) => (
                  <option key={c} value={c}>
                    {c}
                  </option>
                ))}
              </select>
            ) : (
              <input
                type={kind === "integer" || kind === "int" || kind === "number" || kind === "float" ? "number" : "text"}
                step={kind === "number" || kind === "float" ? "any" : undefined}
                value={current}
                onChange={(e) => setField(field.key, e.target.value)}
                placeholder={field.key}
                className={`${FIELD_CLS} font-mono`}
              />
            )}
          </label>
        );
      })}
    </div>
  );
}
