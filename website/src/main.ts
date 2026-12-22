import "./styles/tokens.css";
import "./styles/layout.css";
import "./styles/stage.css";
import "./styles/bento.css";
import "./styles/downloads.css";

import { mountBentoGrid, mountSyncColumns } from "./components/bentoSection";
import { renderDownloadSection, renderHeroDownloadControls } from "./components/downloadSection";
import { mountGalleryStage } from "./components/galleryStage";
import { FALLBACK_MANIFEST, type ReleaseManifest } from "./data/fallbackReleases";
import { fetchLiveManifest } from "./lib/manifest";

function bootstrap(): void {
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
