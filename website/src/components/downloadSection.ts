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
    guideTitle: string;
    steps: string[];
  }
> = {
  android: {
    summary:
      "内置 Rust 真核动态库（libmio_ffi.so），支持本地直连、PRoot Linux 容器、无障碍自动化与局域网共享节点。",
    buttonLabel: "下载 Android APK",
    guideTitle: "安装与覆盖升级说明",
    steps: [
      "下载后直接点击 APK 安装（首次安装需允许浏览器「安装未知应用」）。",
      "已有旧版时直接覆盖安装即可，本地 mio.db 对话记录、知识库与密钥会完整保留。",
      "如需电脑端访问手机节点，在 App 内「设置 → 本机节点」一键开启局域网连接。",
    ],
  },
  windows: {
    summary:
      "免安装绿色便携包，内置 Mio.exe 与 mio-server-rs.exe。所有配置与三库数据保存在当前目录 data\\ 文件夹，方便随身携带。",
    buttonLabel: "下载 Windows 便携版",
    guideTitle: "解压与启动说明",
    steps: [
      "解压 ZIP 到任意可写目录（如 D:\\Apps\\Mio），直接双击 Mio.exe 即可使用。",
      "首次启动自动在后台拉起本地 Rust Sidecar 内核并连接，无需手动配置端口或环境。",
      "升级新版时，将新包里的 Mio.exe 与 mio-server-rs.exe 覆盖到旧目录即可保留全部 data\\ 数据。",
    ],
  },
};

export function renderHeroDownloadControls(
  actionsEl: HTMLElement,
  metaEl: HTMLElement,
  manifest: ReleaseManifest,
): void {
  const visitor = detectVisitorPlatform();
  const android = manifest.artifacts.android;
  const windows = manifest.artifacts.windows;

  const primaryPlatform: ReleasePlatform = visitor === "android" ? "android" : "windows";
  const secondaryPlatform: ReleasePlatform = primaryPlatform === "android" ? "windows" : "android";

  const primaryArtifact = manifest.artifacts[primaryPlatform];
  const secondaryArtifact = manifest.artifacts[secondaryPlatform];

  const primaryHref = primaryArtifact ? `/download/latest/${primaryPlatform}` : "#download";
  const secondaryHref = secondaryArtifact ? `/download/latest/${secondaryPlatform}` : "#download";

  actionsEl.innerHTML = `
    <a class="btn btn-primary" href="${primaryHref}">
      ${icons[primaryPlatform]}
      <span>${PLATFORM_COPY[primaryPlatform].buttonLabel}</span>
    </a>
    <a class="btn btn-secondary" href="${secondaryHref}">
      ${icons[secondaryPlatform]}
      <span>${PLATFORM_COPY[secondaryPlatform].buttonLabel}</span>
    </a>
  `;

  const metaParts: string[] = [];
  if (windows) {
    metaParts.push(`<span class="meta-chip">Windows v${escapeHtml(windows.version)} · ${formatBytes(windows.sizeBytes)}</span>`);
  }
  if (android) {
    metaParts.push(`<span class="meta-chip">Android v${escapeHtml(android.version)} · ${formatBytes(android.sizeBytes)}</span>`);
  }
  const updated = formatDate(manifest.updatedAt);
  if (updated !== "暂无") {
    metaParts.push(`<span class="meta-chip">更新于 ${updated}</span>`);
  }

  metaEl.innerHTML = `
    ${metaParts.join('<span class="meta-sep" aria-hidden="true">·</span>') || "<span>正在获取最新版本信息</span>"}
    <a class="meta-chip" href="#download">查看校验值与安装说明</a>
  `;
}

function renderArtifactRow(
  platform: ReleasePlatform,
  artifact: ReleaseArtifact,
  recommended: boolean,
): string {
  const copy = PLATFORM_COPY[platform];
  const shortHash = `${artifact.sha256.slice(0, 16)}…${artifact.sha256.slice(-8)}`;
  const stepsHtml = copy.steps.map((s) => `<li>${escapeHtml(s)}</li>`).join("");

  return `
    <article class="download-row">
      <div>
        <div class="dl-heading">
          <span class="dl-platform-icon">${icons[platform]}</span>
          <h3 class="dl-title">${escapeHtml(artifact.label)}</h3>
          ${recommended ? '<span class="dl-recommend">匹配当前设备</span>' : ""}
        </div>
        <p class="dl-summary">${escapeHtml(copy.summary)}</p>
        <div class="dl-specs">
          <span>版本 <code>v${escapeHtml(artifact.version)}</code></span>
          <span>架构 <code>${escapeHtml(artifact.arch)}</code></span>
          <span>大小 <code>${formatBytes(artifact.sizeBytes)}</code></span>
          <span>系统 <code>${escapeHtml(artifact.minSystem)}</code></span>
          <span>构建 <code>${formatDate(artifact.publishedAt)}</code></span>
        </div>
        <div class="dl-checksum-row">
          <span>SHA-256</span>
          <code class="dl-hash" title="${escapeHtml(artifact.sha256)}">${escapeHtml(shortHash)}</code>
          <button
            type="button"
            class="copy-btn"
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

      <div class="dl-cta">
        <a class="btn ${recommended ? "btn-primary" : "btn-secondary"}" href="/download/latest/${platform}">
          ${icons.download}
          <span>${escapeHtml(copy.buttonLabel)}</span>
        </a>
        <span class="dl-filename">${escapeHtml(artifact.fileName)}</span>
      </div>
    </article>
  `;
}

export function renderDownloadSection(
  listEl: HTMLElement,
  highlightsEl: HTMLElement,
  manifest: ReleaseManifest,
): void {
  const visitor = detectVisitorPlatform();
  const order: ReleasePlatform[] = visitor === "android" ? ["android", "windows"] : ["windows", "android"];
  const rows: string[] = [];

  for (const platform of order) {
    const artifact = manifest.artifacts[platform];
    if (artifact) {
      rows.push(renderArtifactRow(platform, artifact, visitor === platform));
    }
  }

  if (rows.length === 0) {
    listEl.innerHTML = `<p class="empty-downloads">暂无可下载的安装包，请稍后刷新查看。</p>`;
  } else {
    listEl.innerHTML = rows.join("");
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

  if (manifest.highlights && manifest.highlights.length > 0) {
    highlightsEl.innerHTML = `
      <h3 class="highlights-title">当前版本要点</h3>
      <ul class="highlights-list">
        ${manifest.highlights.map((h) => `<li>${escapeHtml(h)}</li>`).join("")}
      </ul>
    `;
  } else {
    highlightsEl.innerHTML = "";
  }
}
