import { icons } from "../components/icons";
import type { ReleaseManifest } from "../data/fallbackReleases";

export function escapeHtml(text: string): string {
  return text
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

export async function fetchLiveManifest(): Promise<ReleaseManifest | null> {
  try {
    const res = await fetch("/api/releases.json", {
      headers: { Accept: "application/json" },
    });
    if (!res.ok) return null;
    const data = (await res.json()) as ReleaseManifest;
    if (
      data &&
      data.schemaVersion === 1 &&
      data.artifacts &&
      Object.keys(data.artifacts).length > 0
    ) {
      return data;
    }
    return null;
  } catch (error) {
    console.warn("拉取实时版本清单失败，使用内嵌版本信息:", error);
    return null;
  }
}

export function bindCopyShaButtons(root: ParentNode): void {
  root.querySelectorAll<HTMLButtonElement>("[data-copy-sha]").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const sha = btn.dataset.copySha || "";
      if (!sha) return;
      const defaultLabel = btn.dataset.copyLabel || "复制校验值";
      try {
        await navigator.clipboard.writeText(sha);
        btn.classList.add("is-copied");
        btn.innerHTML = `${icons.check}<span>已复制</span>`;
        window.setTimeout(() => {
          btn.classList.remove("is-copied");
          btn.innerHTML = `${icons.copy}<span>${escapeHtml(defaultLabel)}</span>`;
        }, 1800);
      } catch (error) {
        console.warn("无法访问剪贴板:", error);
        window.prompt("请手动复制 SHA-256 校验值：", sha);
      }
    });
  });
}
