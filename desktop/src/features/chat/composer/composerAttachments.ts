import type { ChatMessagePart } from "@/api/types";

export interface StagedAttachment {
  id: string;
  kind: "image" | "document";
  name: string;
  previewUrl?: string;
  part: ChatMessagePart;
}

export function makeAttachmentId(prefix = "att"): string {
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`;
}

export function readBlobAsDataUrl(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result || ""));
    reader.onerror = () => reject(new Error("读取图片失败"));
    reader.readAsDataURL(blob);
  });
}

export const MAX_ATTACHMENT_UPLOAD_BYTES = 40 * 1024 * 1024;

export async function prepareImageDataUrl(file: File): Promise<string> {
  if (file.size > MAX_ATTACHMENT_UPLOAD_BYTES) {
    throw new Error("图片大小不能超过 40 MB");
  }
  const raw = await readBlobAsDataUrl(file);
  if (file.size <= 1_500_000 || file.type === "image/gif") return raw;
  return new Promise((resolve) => {
    const img = new Image();
    img.onload = () => {
      if (img.width <= 0 || img.height <= 0) {
        resolve(raw);
        return;
      }
      const maxEdge = 1920;
      const scale = Math.min(1, maxEdge / Math.max(img.width, img.height));
      const w = Math.max(1, Math.round(img.width * scale));
      const h = Math.max(1, Math.round(img.height * scale));
      const canvas = document.createElement("canvas");
      canvas.width = w;
      canvas.height = h;
      const ctx = canvas.getContext("2d");
      if (!ctx) {
        resolve(raw);
        return;
      }
      ctx.drawImage(img, 0, 0, w, h);
      resolve(canvas.toDataURL("image/jpeg", 0.88));
    };
    img.onerror = () => resolve(raw);
    img.src = raw;
  });
}
