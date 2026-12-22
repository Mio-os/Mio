import "./styles/tokens.css";
import "./styles/layout.css";
import "./styles/workbench.css";
import "./styles/downloads.css";

import { renderDownloadSection, renderHeroDownloadControls } from "./components/downloadSection";
import { icons } from "./components/icons";
import { mountArchitecturePillars, mountNodeShowcase } from "./components/nodeShowcase";
import { FALLBACK_MANIFEST, type ReleaseManifest } from "./data/fallbackReleases";

const THEME_STORAGE_KEY = "mio-site-theme";

function currentTheme(): "light" | "dark" {
  return document.documentElement.getAttribute("data-theme") === "dark" ? "dark" : "light";
}

function applyTheme(mode: "light" | "dark", toggleBtn: HTMLButtonElement | null): void {
  document.documentElement.setAttribute("data-theme", mode);
  try {
    localStorage.setItem(THEME_STORAGE_KEY, mode);
  } catch (error) {
    console.warn("无法保存主题偏好:", error);
  }
  if (toggleBtn) {
    toggleBtn.innerHTML = mode === "dark" ? icons.sun : icons.moon;
    toggleBtn.setAttribute("aria-label", mode === "dark" ? "切换到浅色主题" : "切换到深色主题");
  }
}

async function fetchLiveManifest(): Promise<ReleaseManifest | null> {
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

function bootstrap(): void {
  const themeBtn = document.getElementById("theme-toggle") as HTMLButtonElement | null;
  applyTheme(currentTheme(), themeBtn);
  themeBtn?.addEventListener("click", () => {
    const next = currentTheme() === "dark" ? "light" : "dark";
    applyTheme(next, themeBtn);
  });

  const showcaseEl = document.getElementById("node-showcase");
  if (showcaseEl) mountNodeShowcase(showcaseEl);

  const pillarsEl = document.getElementById("arch-pillars");
  if (pillarsEl) mountArchitecturePillars(pillarsEl);

  const heroActionsEl = document.getElementById("hero-download-actions");
  const heroMetaEl = document.getElementById("hero-release-meta");
  const downloadListEl = document.getElementById("download-list");
  const highlightsEl = document.getElementById("release-highlights");

  const renderAllReleases = (manifest: ReleaseManifest) => {
    if (heroActionsEl && heroMetaEl) {
      renderHeroDownloadControls(heroActionsEl, heroMetaEl, manifest);
    }
    if (downloadListEl && highlightsEl) {
      renderDownloadSection(downloadListEl, highlightsEl, manifest);
    }
  };

  // 先用内嵌兜底秒级渲染，避免网络抖动空白；随即用 /api/releases.json 实时刷新
  renderAllReleases(FALLBACK_MANIFEST);
  void fetchLiveManifest().then((live) => {
    if (live) renderAllReleases(live);
  });
}

bootstrap();
