import { ARCHITECTURE_PILLARS, NODE_PRESETS, type NodeShowcasePreset } from "../data/showcase";
import { icons } from "./icons";

function escapeHtml(text: string): string {
  return text
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function renderBody(preset: NodeShowcasePreset): string {
  const stepsHtml = preset.steps
    .map(
      (step) => `
      <div class="wb-step">
        <div class="wb-step-main">
          <span class="wb-tool-name">${escapeHtml(step.tool)}</span>
          <span class="wb-tool-detail">${escapeHtml(step.detail)}</span>
        </div>
        <span class="wb-step-state${step.guarded ? " is-guard" : ""}">${escapeHtml(step.status)}</span>
      </div>`,
    )
    .join("");

  const capsHtml = preset.capabilities
    .map(
      (cap) =>
        `<span class="wb-cap${cap.enabled ? "" : " is-off"}">${escapeHtml(cap.label)}</span>`,
    )
    .join("");

  return `
    <div class="wb-body" role="tabpanel" id="panel-${preset.id}" aria-labelledby="tab-${preset.id}">
      <div class="wb-meta-row">
        <span class="wb-node-runtime">${escapeHtml(preset.runtime)}</span>
        <span class="wb-node-endpoint">${escapeHtml(preset.endpoint)}</span>
      </div>
      <div class="wb-prompt">${escapeHtml(preset.prompt)}</div>
      <div class="wb-trace">${stepsHtml}</div>
      <div class="wb-reply">${escapeHtml(preset.reply)}</div>
      <div class="wb-caps">
        <span class="wb-caps-label">nodeCapabilities</span>
        ${capsHtml}
      </div>
    </div>
  `;
}

export function mountNodeShowcase(container: HTMLElement): void {
  let activeId: NodeShowcasePreset["id"] = "windows";

  const render = () => {
    const active = NODE_PRESETS.find((p) => p.id === activeId) || NODE_PRESETS[0];
    const tabsHtml = NODE_PRESETS.map(
      (preset) => `
      <button
        type="button"
        role="tab"
        id="tab-${preset.id}"
        class="wb-tab"
        aria-selected="${preset.id === active.id ? "true" : "false"}"
        aria-controls="panel-${preset.id}"
        data-node-tab="${preset.id}"
      >
        ${icons[preset.icon]}
        <span>${escapeHtml(preset.tabLabel)}</span>
      </button>`,
    ).join("");

    container.innerHTML = `
      <div class="wb-topbar">
        <div class="wb-tabs" role="tablist" aria-label="切换运行节点">${tabsHtml}</div>
        <div class="wb-status" aria-label="节点在线">
          <span class="status-dot"></span>
          <span>SSE Delta</span>
        </div>
      </div>
      ${renderBody(active)}
    `;

    container.querySelectorAll<HTMLButtonElement>("[data-node-tab]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const nextId = btn.dataset.nodeTab as NodeShowcasePreset["id"] | undefined;
        if (nextId && nextId !== activeId) {
          activeId = nextId;
          render();
          const focused = container.querySelector<HTMLButtonElement>(`#tab-${nextId}`);
          focused?.focus();
        }
      });
    });
  };

  render();
}

export function mountArchitecturePillars(container: HTMLElement): void {
  container.innerHTML = ARCHITECTURE_PILLARS.map(
    (item) => `
    <article class="arch-row">
      <div class="arch-icon">${icons[item.icon]}</div>
      <div>
        <h3>${escapeHtml(item.title)}</h3>
        <p>${escapeHtml(item.description)}</p>
      </div>
    </article>`,
  ).join("");
}
