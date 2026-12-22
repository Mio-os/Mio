import "../styles/tokens.css";
import "../styles/layout.css";
import "../styles/downloads.css";
import "../styles/subpages.css";

import { icons } from "../components/icons";
import {
  FALLBACK_MANIFEST,
  type ReleaseArtifact,
  type ReleaseHistoryEntry,
  type ReleaseManifest,
  type ReleasePlatform,
  formatBytes,
  formatDate,
} from "../data/fallbackReleases";
import { bindCopyShaButtons, escapeHtml, fetchLiveManifest } from "../lib/manifest";

function renderArtifactRow(
  platform: ReleasePlatform,
  artifact: ReleaseArtifact,
  isLatest: boolean,
): string {
  const href = isLatest ? `/download/latest/${platform}` : `/download/files/${artifact.objectKey}`;
  const shortHash = `${artifact.sha256.slice(0, 12)}…${artifact.sha256.slice(-8)}`;
  return `
    <div class="artifact-row-card">
      <div class="artifact-row-top">
        <span class="artifact-row-title">
          ${icons[platform]}
          <span>${escapeHtml(artifact.label)}</span>
        </span>
        <span class="dl-spec-chip">v${escapeHtml(artifact.version)}</span>
      </div>
      <div class="artifact-row-meta">
        <span>${escapeHtml(artifact.arch)}</span>
        <span>·</span>
        <span>${formatBytes(artifact.sizeBytes)}</span>
        <span>·</span>
        <span>${escapeHtml(artifact.minSystem)}</span>
      </div>
      <div class="artifact-row-actions">
        <a class="artifact-dl-link" href="${escapeHtml(href)}">
          ${icons.download}
          <span>${isLatest ? "下载最新版" : "下载此历史包"}</span>
        </a>
        <button
          type="button"
          class="copy-sha-btn"
          data-copy-sha="${escapeHtml(artifact.sha256)}"
          data-copy-label="SHA-256"
          title="${escapeHtml(artifact.sha256)}"
          aria-label="复制 ${escapeHtml(artifact.fileName)} 的 SHA-256 校验值"
        >
          ${icons.copy}
          <span>SHA-256 · ${escapeHtml(shortHash)}</span>
        </button>
      </div>
    </div>
  `;
}

function renderReleaseEntry(
  entry: {
    publishedAt: string;
    channel: "beta" | "stable";
    highlights: string[];
    artifacts: Partial<Record<ReleasePlatform, ReleaseArtifact>>;
  },
  isLatest: boolean,
): string {
  const platformOrder: ReleasePlatform[] = ["windows", "android"];
  const artifactCards = platformOrder
    .map((p) => {
      const artifact = entry.artifacts[p];
      return artifact ? renderArtifactRow(p, artifact, isLatest) : "";
    })
    .filter(Boolean)
    .join("");

  const highlightsHtml =
    entry.highlights.length > 0
      ? `<ul class="release-highlights">${entry.highlights.map((h) => `<li>${escapeHtml(h)}</li>`).join("")}</ul>`
      : `<p class="release-highlights">暂无更新摘要</p>`;

  const statusPill = isLatest
    ? `<span class="release-status-pill"><span class="release-status-dot" aria-hidden="true"></span>当前最新版本</span>`
    : `<span class="release-channel-pill">历史归档</span>`;

  return `
    <article class="release-entry${isLatest ? " is-latest" : ""}">
      <div class="release-entry-head">
        <div class="release-badges">
          ${statusPill}
          <span class="release-channel-pill">${escapeHtml(entry.channel)}</span>
        </div>
        <time class="release-date" datetime="${escapeHtml(entry.publishedAt)}">发布日期 · ${formatDate(entry.publishedAt)}</time>
      </div>
      ${highlightsHtml}
      <div class="release-artifacts">${artifactCards}</div>
    </article>
  `;
}

function renderChangelog(rootEl: HTMLElement, manifest: ReleaseManifest): void {
  const latestHtml = renderReleaseEntry(
    {
      publishedAt: manifest.updatedAt,
      channel: manifest.channel,
      highlights: manifest.highlights,
      artifacts: manifest.artifacts,
    },
    true,
  );

  const historyList: ReleaseHistoryEntry[] = Array.isArray(manifest.history) ? manifest.history : [];
  const historyHtml =
    historyList.length > 0
      ? `
        <p class="history-section-label">历史归档版本（共 ${historyList.length} 组）</p>
        ${historyList.map((entry) => renderReleaseEntry(entry, false)).join("")}
      `
      : `
        <p class="history-section-label">历史归档版本</p>
        <div class="history-empty-card">
          暂无更早的历史归档。后续通过发版脚本推送新版本时，上一版安装包与 SHA-256 摘要会自动保留在此处供随时回退。
        </div>
      `;

  rootEl.innerHTML = latestHtml + historyHtml;
  bindCopyShaButtons(rootEl);
}

function bootstrap(): void {
  const rootEl = document.getElementById("changelog-root");
  if (!rootEl) return;
  renderChangelog(rootEl, FALLBACK_MANIFEST);
  void fetchLiveManifest().then((live) => {
    if (live) renderChangelog(rootEl, live);
  });
}

bootstrap();
