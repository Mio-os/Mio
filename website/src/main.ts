import "./styles/tokens.css";
import "./styles/layout.css";
import "./styles/stage.css";
import "./styles/bento.css";
import "./styles/downloads.css";

import { mountBentoGrid, mountSyncColumns } from "./components/bentoSection";
import { renderDownloadSection, renderHeroDownloadControls } from "./components/downloadSection";
import { mountGalleryStage } from "./components/galleryStage";
import { icons } from "./components/icons";
import { FALLBACK_MANIFEST, type ReleaseManifest } from "./data/fallbackReleases";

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
  const headerMark = document.getElementById("brand-mark-header");
  if (headerMark) headerMark.innerHTML = icons.butterfly;

  const footerMark = document.getElementById("brand-mark-footer");
  if (footerMark) footerMark.innerHTML = icons.butterfly;

  const stageEl = document.getElementById("node-showcase");
  if (stageEl) mountGalleryStage(stageEl);

  const bentoEl = document.getElementById("bento-grid");
  if (bentoEl) mountBentoGrid(bentoEl);

  const syncEl = document.getElementById("sync-columns");
  if (syncEl) mountSyncColumns(syncEl);

  const heroActionsEl = document.getElementById("hero-download-actions");
  const downloadListEl = document.getElementById("download-list");
  const metaStripEl = document.getElementById("download-meta-strip");

  const renderAllReleases = (manifest: ReleaseManifest) => {
    if (heroActionsEl) {
      renderHeroDownloadControls(heroActionsEl, manifest);
    }
    if (downloadListEl && metaStripEl) {
      renderDownloadSection(downloadListEl, metaStripEl, manifest);
    }
  };

  renderAllReleases(FALLBACK_MANIFEST);
  void fetchLiveManifest().then((live) => {
    if (live) renderAllReleases(live);
  });
}

bootstrap();
