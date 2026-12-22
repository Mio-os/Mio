import { STAGE_NODES, type StageNodePreset } from "../data/showcase";
import { icons } from "./icons";

function escapeHtml(text: string): string {
  return text
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function renderWaveSvg(): string {
  return `
    <svg class="stage-wave" viewBox="0 0 220 40" fill="none" aria-hidden="true">
      <path
        d="M2 30 C24 30, 34 18, 52 21 C72 24, 82 11, 104 14 C126 17, 138 25, 160 17 C180 10, 196 14, 218 8"
        stroke="currentColor"
        stroke-width="1.5"
        stroke-linecap="round"
      />
      <path
        d="M2 30 C24 30, 34 18, 52 21 C72 24, 82 11, 104 14 C126 17, 138 25, 160 17 C180 10, 196 14, 218 8 L218 38 L2 38 Z"
        fill="url(#mioWaveFade)"
      />
      <defs>
        <linearGradient id="mioWaveFade" x1="0" y1="6" x2="0" y2="38" gradientUnits="userSpaceOnUse">
          <stop stop-color="currentColor" stop-opacity="0.18" />
          <stop offset="1" stop-color="currentColor" stop-opacity="0" />
        </linearGradient>
      </defs>
    </svg>
  `;
}

function renderDesktopCanvas(preset: StageNodePreset): string {
  const capsHtml = preset.capabilities
    .map((cap) => `<span class="stage-cap">${escapeHtml(cap)}</span>`)
    .join("");

  return `
    <div class="stage-hero-card">
      <span class="stage-check">${icons.checkCircle}</span>
      <p class="stage-status-title">${escapeHtml(preset.statusTitle)}</p>
      <p class="stage-status-sub">${escapeHtml(preset.statusSub)}</p>
    </div>

    <div class="desktop-metrics">
      <div class="stage-subcard">
        <div class="subcard-head">
          <span>${escapeHtml(preset.taskLabel)}</span>
          <code>${escapeHtml(preset.taskCode)}</code>
        </div>
        <p class="subcard-title">${escapeHtml(preset.taskTitle)}</p>
        <p class="subcard-desc">${escapeHtml(preset.taskDesc)}</p>
      </div>

      <div class="stage-subcard">
        <div class="subcard-head">
          <span>${escapeHtml(preset.engineLabel)}</span>
          <code>${escapeHtml(preset.engineMetric)}</code>
        </div>
        <p class="subcard-desc">${escapeHtml(preset.engineDesc)}</p>
        ${renderWaveSvg()}
      </div>
    </div>

    <div class="stage-caps-bar">${capsHtml}</div>
  `;
}

function renderPhoneContent(preset: StageNodePreset): string {
  const lines = preset.phoneTitle
    .split("\n")
    .map((line) => escapeHtml(line))
    .join("<br />");

  return `
    <span class="stage-check">${icons.checkCircle}</span>
    <p class="phone-title">${lines}</p>
    <p class="phone-meta">${escapeHtml(preset.phoneMeta)}</p>
    <span class="phone-sync-pill">
      <span class="dot" aria-hidden="true"></span>
      <span>${escapeHtml(preset.phoneSyncLabel)}</span>
    </span>
  `;
}

export function mountGalleryStage(container: HTMLElement): void {
  let activeId: StageNodePreset["id"] = "windows";
  let swapTimer: number | null = null;

  const initial = STAGE_NODES[0];
  const tabsHtml = STAGE_NODES.map(
    (node) => `
      <button
        type="button"
        role="tab"
        id="stage-tab-${node.id}"
        class="node-tab"
        aria-selected="${node.id === activeId ? "true" : "false"}"
        aria-controls="stage-panel"
        data-stage-node="${node.id}"
      >
        <span class="node-tab-main">
          ${icons[node.icon]}
          <span class="node-label-full">${escapeHtml(node.label)}</span>
          <span class="node-label-short">${escapeHtml(node.shortLabel)}</span>
        </span>
        <span class="node-dot" aria-hidden="true"></span>
      </button>
    `,
  ).join("");

  container.innerHTML = `
    <div class="gallery-frame">
      <div class="gallery-composition">
        <div class="stage-desktop">
          <div class="desktop-titlebar">
            <div class="titlebar-left">
              <span class="window-dots" aria-hidden="true"><span></span><span></span><span></span></span>
              <span class="titlebar-brand">
                <img class="brand-mark brand-mark-xs" src="/mio-mark.svg" alt="" width="18" height="18" />
                <span>Mio</span>
              </span>
            </div>
            <span id="stage-endpoint" class="titlebar-meta">${escapeHtml(initial.endpoint)}</span>
          </div>

          <div class="desktop-body">
            <div class="desktop-sidebar" role="tablist" aria-label="切换演示节点">
              <span class="sidebar-label">运行节点</span>
              ${tabsHtml}
              <div class="sidebar-footer">
                <span>Rust Core v1</span>
                <span>AES-256-GCM</span>
              </div>
            </div>

            <div id="stage-panel" class="desktop-canvas" role="tabpanel" aria-labelledby="stage-tab-${activeId}">
              ${renderDesktopCanvas(initial)}
            </div>
          </div>
        </div>

        <aside class="stage-phone" aria-label="Android 客户端同步视图">
          <div class="phone-statusbar" aria-hidden="true">
            <span>9:09</span>
            <span class="phone-indicators">${icons.wifi}${icons.battery}</span>
          </div>
          <div id="stage-phone-body" class="phone-screen-body">
            ${renderPhoneContent(initial)}
          </div>
        </aside>
      </div>
    </div>
  `;

  const panelEl = container.querySelector<HTMLElement>("#stage-panel");
  const endpointEl = container.querySelector<HTMLElement>("#stage-endpoint");
  const phoneBodyEl = container.querySelector<HTMLElement>("#stage-phone-body");
  const tabButtons = Array.from(container.querySelectorAll<HTMLButtonElement>("[data-stage-node]"));

  const selectNode = (nextId: StageNodePreset["id"]) => {
    if (nextId === activeId) return;
    const preset = STAGE_NODES.find((n) => n.id === nextId);
    if (!preset || !panelEl || !endpointEl || !phoneBodyEl) return;

    activeId = nextId;
    tabButtons.forEach((btn) => {
      btn.setAttribute("aria-selected", btn.dataset.stageNode === nextId ? "true" : "false");
    });

    if (swapTimer !== null) window.clearTimeout(swapTimer);
    panelEl.classList.add("is-swapping");
    phoneBodyEl.classList.add("is-swapping");

    swapTimer = window.setTimeout(() => {
      endpointEl.textContent = preset.endpoint;
      panelEl.setAttribute("aria-labelledby", `stage-tab-${preset.id}`);
      panelEl.innerHTML = renderDesktopCanvas(preset);
      phoneBodyEl.innerHTML = renderPhoneContent(preset);
      panelEl.classList.remove("is-swapping");
      phoneBodyEl.classList.remove("is-swapping");
      swapTimer = null;
    }, 110);
  };

  tabButtons.forEach((btn, idx) => {
    btn.addEventListener("click", () => {
      const target = btn.dataset.stageNode as StageNodePreset["id"] | undefined;
      if (target) selectNode(target);
    });

    btn.addEventListener("keydown", (event) => {
      if (event.key !== "ArrowDown" && event.key !== "ArrowRight" && event.key !== "ArrowUp" && event.key !== "ArrowLeft") {
        return;
      }
      event.preventDefault();
      const delta = event.key === "ArrowDown" || event.key === "ArrowRight" ? 1 : -1;
      const nextBtn = tabButtons[(idx + delta + tabButtons.length) % tabButtons.length];
      nextBtn.focus();
      const target = nextBtn.dataset.stageNode as StageNodePreset["id"] | undefined;
      if (target) selectNode(target);
    });
  });
}
