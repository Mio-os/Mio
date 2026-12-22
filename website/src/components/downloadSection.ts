import {
  type ReleaseArtifact,
  type ReleaseManifest,
  type ReleasePlatform,
  detectVisitorPlatform,
  formatBytes,
  formatDate,
} from "../data/fallbackReleases";
import { icons } from "./icons";

function escapeHtml(text: string): string {
  return text
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

const PLATFORM_COPY: Record<
  ReleasePlatform,
  {
    summary: string;
    buttonLabel: string;
    altLinkLabel: string;
    guideTitle: string;
    steps: string[];
  }
> = {
  windows: {
    summary: "免安装绿色便携包，解压双击 Mio.exe 即可使用，全部数据留存在当前目录 data\\ 中。",
    buttonLabel: "下载 Windows 便携版",
    altLinkLabel: "下载 Windows 版",
    guideTitle: "查看解压与覆盖升级说明",
    steps: [
      "解压 ZIP 到任意可写目录（如 D:\\Apps\\Mio），直接双击 Mio.exe 启动。",
      "首次启动会自动在后台拉起内置 Rust 引擎，无需配置端口或依赖环境。",
      "升级新版时，将新包中的 Mio.exe 与 mio-server-rs.exe 覆盖旧目录即可完整保留 data\\ 数据。",
    ],
  },
  android: {
    summary: "内置 Rust 本地真核动态库，直接安装即可离线运行，支持局域网与电脑端无缝直连。",
    buttonLabel: "下载 Android 客户端",
    altLinkLabel: "下载 Android 版",
    guideTitle: "查看安装与覆盖升级说明",
    steps: [
      "下载后直接点击 APK 安装（首次安装需允许浏览器「安装未知应用」）。",
      "已有旧版时直接覆盖安装即可，本地对话记录、知识库与加密密钥会完整保留。",
      "如需电脑端访问手机节点，在 App 内「设置 → 本机节点」一键开启局域网连接。",
    ],
  },
};

export function renderHeroDownloadControls(
  actionsEl: HTMLElement,
  manifest: ReleaseManifest,
): void {
  const visitor = detectVisitorPlatform();
  const primaryPlatform: ReleasePlatform = visitor === "android" ? "android" : "windows";
  const secondaryPlatform: ReleasePlatform = primaryPlatform === "android" ? "windows" : "android";

  const primaryArtifact = manifest.artifacts[primaryPlatform];
  const secondaryArtifact = manifest.artifacts[secondaryPlatform];

  const primaryHref = primaryArtifact ? `/download/latest/${primaryPlatform}` : "#download";
  const secondaryHref = secondaryArtifact ? `/download/latest/${secondaryPlatform}` : "#download";

  actionsEl.innerHTML = `
    <a class="btn-pill btn-pill-primary" href="${primaryHref}">
      ${icons.download}
      <span>${PLATFORM_COPY[primaryPlatform].buttonLabel}</span>
    </a>
    <a class="hero-alt-link" href="${secondaryHref}">
      <span>${PLATFORM_COPY[secondaryPlatform].altLinkLabel}</span>
      ${icons.arrowRight}
    </a>
  `;
}

function renderDownloadCard(
  platform: ReleasePlatform,
  artifact: ReleaseArtifact,
  recommended: boolean,
): string {
  const copy = PLATFORM_COPY[platform];
  const shortHash = `${artifact.sha256.slice(0, 14)}…${artifact.sha256.slice(-8)}`;
  const stepsHtml = copy.steps.map((s) => `<li>${escapeHtml(s)}</li>`).join("");

  return `
    <article class="dl-card${recommended ? " is-recommended" : ""}">
      <div class="dl-card-top">
        <div class="dl-identity">
          <span class="dl-icon-box">${icons[platform]}</span>
          <h3 class="dl-name">${escapeHtml(artifact.label)}</h3>
        </div>
        ${recommended ? '<span class="dl-badge">匹配当前设备</span>' : ""}
      </div>

      <p class="dl-summary">${escapeHtml(copy.summary)}</p>

      <div class="dl-specs">
        <span class="dl-spec-chip">v${escapeHtml(artifact.version)}</span>
        <span class="dl-spec-chip">${escapeHtml(artifact.arch)}</span>
        <span class="dl-spec-chip">${formatBytes(artifact.sizeBytes)}</span>
        <span class="dl-spec-chip">${escapeHtml(artifact.minSystem)}</span>
      </div>

      <div class="dl-action-wrap">
        <a
          class="btn-pill ${recommended ? "btn-pill-primary" : "btn-pill-outline"}"
          href="/download/latest/${platform}"
        >
          ${icons.download}
          <span>${escapeHtml(copy.buttonLabel)}</span>
        </a>
        <span class="dl-filename">${escapeHtml(artifact.fileName)}</span>
      </div>

      <div class="dl-drawer">
        <div class="dl-sha-row">
          <code class="dl-sha-code" title="${escapeHtml(artifact.sha256)}">SHA-256 · ${escapeHtml(shortHash)}</code>
          <button
            type="button"
            class="copy-sha-btn"
            data-copy-sha="${escapeHtml(artifact.sha256)}"
            aria-label="复制 ${escapeHtml(artifact.label)} 的 SHA-256 校验值"
          >
            ${icons.copy}
            <span>复制校验值</span>
          </button>
        </div>

        <details class="dl-guide">
          <summary>${escapeHtml(copy.guideTitle)}</summary>
          <ul>${stepsHtml}</ul>
        </details>
      </div>
    </article>
  `;
}

export function renderDownloadSection(
  listEl: HTMLElement,
  metaStripEl: HTMLElement,
  manifest: ReleaseManifest,
): void {
  const visitor = detectVisitorPlatform();
  const order: ReleasePlatform[] = visitor === "android" ? ["android", "windows"] : ["windows", "android"];
  const primaryPlatform: ReleasePlatform = visitor === "android" ? "android" : "windows";
  const cards: string[] = [];

  for (const platform of order) {
    const artifact = manifest.artifacts[platform];
    if (artifact) {
      cards.push(renderDownloadCard(platform, artifact, platform === primaryPlatform));
    }
  }

  if (cards.length === 0) {
    listEl.innerHTML = `<p class="empty-downloads">暂无可下载的安装包，请稍后刷新查看。</p>`;
  } else {
    listEl.innerHTML = cards.join("");
  }

  listEl.querySelectorAll<HTMLButtonElement>("[data-copy-sha]").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const sha = btn.dataset.copySha || "";
      if (!sha) return;
      try {
        await navigator.clipboard.writeText(sha);
        btn.classList.add("is-copied");
        btn.innerHTML = `${icons.check}<span>已复制</span>`;
        window.setTimeout(() => {
          btn.classList.remove("is-copied");
          btn.innerHTML = `${icons.copy}<span>复制校验值</span>`;
        }, 1800);
      } catch (error) {
        console.warn("无法访问剪贴板:", error);
        window.prompt("请手动复制 SHA-256 校验值：", sha);
      }
    });
  });

  const updated = formatDate(manifest.updatedAt);
  metaStripEl.innerHTML = `
    <span>最近发布于 ${updated}</span>
    <span aria-hidden="true">·</span>
    <span>支持 Range 断点续传</span>
    <span aria-hidden="true">·</span>
    <a href="/api/releases.json" target="_blank" rel="noopener">查看完整 releases.json</a>
  `;
}
