/**
 * 上传前客户端轻量化图片压缩原语（零业务依赖，归属 `@/shared`）：
 * - 解决 3~5 Mbps 云服务器直传手机相册 5~10 MB 原图耗时数十秒的问题；
 * - 头像按 512px 长边压至 ~30–60 KB，横屏壁纸 2560px / 竖屏壁纸 1920px 高质量 WebP（旧 Safari 自动回退 JPEG）；
 * - 完整保留 GIF 动图不被拍扁，且严格保证绝不输出比原文件更大的产物。
 */

export type UploadImagePreset = "avatar" | "wallpaper_landscape" | "wallpaper_portrait";

interface PresetSpec {
  maxEdge: number;
  skipBelowBytes: number;
  webpQuality: number;
  jpegQuality: number;
}

const PRESET_SPECS: Record<UploadImagePreset, PresetSpec> = {
  avatar: {
    maxEdge: 512,
    skipBelowBytes: 80 * 1024,
    webpQuality: 0.85,
    jpegQuality: 0.86,
  },
  wallpaper_landscape: {
    maxEdge: 2560,
    skipBelowBytes: 240 * 1024,
    webpQuality: 0.84,
    jpegQuality: 0.86,
  },
  wallpaper_portrait: {
    maxEdge: 1920,
    skipBelowBytes: 200 * 1024,
    webpQuality: 0.84,
    jpegQuality: 0.86,
  },
};

export interface OptimizedUploadImage {
  blob: Blob;
  ext: string;
  optimized: boolean;
}

function inferImageExt(file: File | Blob): string {
  const mime = (file.type || "").toLowerCase();
  if (mime === "image/webp") return "webp";
  if (mime === "image/png") return "png";
  if (mime === "image/gif") return "gif";
  if (mime === "image/jpeg" || mime === "image/jpg") return "jpg";
  if ("name" in file && typeof file.name === "string") {
    const raw = file.name.split(".").pop()?.toLowerCase() ?? "";
    if (raw === "webp" || raw === "png" || raw === "gif" || raw === "jpg" || raw === "jpeg") {
      return raw === "jpeg" ? "jpg" : raw;
    }
  }
  return "jpg";
}

function isGifFile(file: File | Blob): boolean {
  if ((file.type || "").toLowerCase() === "image/gif") return true;
  return "name" in file && typeof file.name === "string" && /\.gif$/i.test(file.name);
}

function decodeImageElement(blob: Blob): Promise<HTMLImageElement | null> {
  if (
    typeof window === "undefined" ||
    typeof Image === "undefined" ||
    typeof URL === "undefined" ||
    typeof URL.createObjectURL !== "function"
  ) {
    return Promise.resolve(null);
  }
  return new Promise((resolve) => {
    const objUrl = URL.createObjectURL(blob);
    const img = new Image();
    const done = (result: HTMLImageElement | null) => {
      URL.revokeObjectURL(objUrl);
      resolve(result);
    };
    img.onload = () => done(img.naturalWidth > 0 && img.naturalHeight > 0 ? img : null);
    img.onerror = () => done(null);
    img.src = objUrl;
  });
}

function encodeCanvasBlob(
  canvas: HTMLCanvasElement,
  mime: "image/webp" | "image/jpeg" | "image/png",
  quality: number,
): Promise<Blob | null> {
  if (typeof canvas.toBlob !== "function") return Promise.resolve(null);
  return new Promise((resolve) => {
    try {
      canvas.toBlob(
        (blob) => {
          if (!blob || blob.size === 0) {
            resolve(null);
            return;
          }
          // 旧浏览器不支持 WebP 时可能静默回退生成 image/png，拒绝体积暴涨的假回退
          if (mime === "image/webp" && blob.type !== "image/webp") {
            resolve(null);
            return;
          }
          resolve(blob);
        },
        mime,
        quality,
      );
    } catch {
      resolve(null);
    }
  });
}

export async function optimizeImageForUpload(
  file: File | Blob,
  preset: UploadImagePreset,
): Promise<OptimizedUploadImage> {
  const originalExt = inferImageExt(file);
  const spec = PRESET_SPECS[preset];
  if (file.size <= 0 || isGifFile(file) || file.size <= spec.skipBelowBytes) {
    return { blob: file, ext: originalExt, optimized: false };
  }
  if (typeof document === "undefined") {
    return { blob: file, ext: originalExt, optimized: false };
  }

  const img = await decodeImageElement(file);
  if (!img) {
    return { blob: file, ext: originalExt, optimized: false };
  }

  const longest = Math.max(img.naturalWidth, img.naturalHeight);
  const scale = Math.min(1, spec.maxEdge / longest);
  const targetW = Math.max(1, Math.round(img.naturalWidth * scale));
  const targetH = Math.max(1, Math.round(img.naturalHeight * scale));

  const canvas = document.createElement("canvas");
  try {
    canvas.width = targetW;
    canvas.height = targetH;
    const ctx = canvas.getContext("2d");
    if (!ctx) {
      return { blob: file, ext: originalExt, optimized: false };
    }
    ctx.imageSmoothingEnabled = true;
    ctx.imageSmoothingQuality = "high";
    ctx.drawImage(img, 0, 0, targetW, targetH);

    let encoded = await encodeCanvasBlob(canvas, "image/webp", spec.webpQuality);
    let outExt = "webp";
    if (!encoded) {
      // 含透明通道的 PNG/WebP 绝不可降级为无 Alpha 的 JPEG（会把透明区烤成纯黑），仅尝试缩图 PNG 或保留原文件
      if (originalExt === "png" || originalExt === "webp") {
        encoded = await encodeCanvasBlob(canvas, "image/png", 1);
        outExt = "png";
      } else {
        encoded = await encodeCanvasBlob(canvas, "image/jpeg", spec.jpegQuality);
        outExt = "jpg";
      }
    }
    if (!encoded || encoded.size >= file.size) {
      return { blob: file, ext: originalExt, optimized: false };
    }
    return { blob: encoded, ext: outExt, optimized: true };
  } catch {
    return { blob: file, ext: originalExt, optimized: false };
  } finally {
    canvas.width = 0;
    canvas.height = 0;
  }
}
