import { SYNC_PLATFORMS } from "../data/showcase";
import { icons } from "./icons";

function escapeHtml(text: string): string {
  return text
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function attachCardSpotlights(container: HTMLElement): void {
  if (!window.matchMedia("(hover: hover) and (pointer: fine)").matches) return;

  container.querySelectorAll<HTMLElement>(".bento-card").forEach((card) => {
    card.addEventListener("pointermove", (event) => {
      const rect = card.getBoundingClientRect();
      card.style.setProperty("--spot-x", `${Math.round(event.clientX - rect.left)}px`);
      card.style.setProperty("--spot-y", `${Math.round(event.clientY - rect.top)}px`);
    });
  });
}

export function mountBentoGrid(container: HTMLElement): void {
  container.innerHTML = `
    <article class="bento-card bento-span-7">
      <div class="bento-copy">
        <h3>97 项原生本地工具，沙箱内可控执行</h3>
        <p>
          覆盖代码读写、Shadow-Git 自动回滚、本地终端、浏览器自动化与手机设备控制。按操作系统自动启用原生沙箱隔离，破坏性命令必须经你两步确认。
        </p>
      </div>
      <div class="bento-visual">
        <div class="sandbox-layers">
          <div class="sandbox-item">
            <span class="sandbox-item-name">代码与工作区</span>
            <span class="sandbox-item-meta">Shadow-Git</span>
          </div>
          <div class="sandbox-item">
            <span class="sandbox-item-name">系统隔离沙箱</span>
            <span class="sandbox-item-meta">AppContainer / PRoot</span>
          </div>
          <div class="sandbox-item">
            <span class="sandbox-item-name">浏览器自动化</span>
            <span class="sandbox-item-meta">CDP 原生直连</span>
          </div>
          <div class="sandbox-item">
            <span class="sandbox-item-name">高危操作防护</span>
            <span class="sandbox-item-meta">两步审批门禁</span>
          </div>
        </div>
      </div>
    </article>

    <article class="bento-card bento-span-5">
      <div class="bento-copy">
        <h3>零云端托管 · 三库本机加密</h3>
        <p>
          对话记录、本地混合检索知识库与长期记忆分别落盘在你自己的设备上，API 密钥全程 AES-256-GCM 加密，不经过任何第三方云端中转。
        </p>
      </div>
      <div class="bento-visual vault-diagram">
        <div class="vault-flow" aria-hidden="true">
          <span class="vault-node">${icons.database}</span>
          <span class="vault-arrow">${icons.arrowRight}</span>
          <span class="vault-node">${icons.lock}</span>
        </div>
        <div class="vault-dbs">
          <span class="vault-db-chip">mio.db</span>
          <span class="vault-db-chip">knowledge.db</span>
          <span class="vault-db-chip">memory.db</span>
        </div>
      </div>
    </article>

    <article class="bento-card bento-span-5">
      <div class="bento-copy">
        <h3>单一 Rust 无头真核，毫秒级就绪</h3>
        <p>
          告别臃肿运行环境。同一份 Rust 核心原生编译为桌面 Sidecar、Android 嵌入式动态库与 Linux 独立服务，体积极小、资源占用极低。
        </p>
      </div>
      <div class="bento-visual">
        <div class="engine-specs">
          <div class="engine-stat">
            <strong>~70ms</strong>
            <span>桌面冷启就绪</span>
          </div>
          <div class="engine-stat">
            <strong>10.7 MB</strong>
            <span>Win 绿色便携</span>
          </div>
          <div class="engine-stat">
            <strong>162K</strong>
            <span>三层上下文漏斗</span>
          </div>
        </div>
      </div>
    </article>

    <article class="bento-card bento-span-7">
      <div class="bento-copy">
        <h3>多模型自由接入与开放扩展体系</h3>
        <p>
          自带 API Key 即可原生直连主流大模型协议；并完整支持沙盒化 Agent 插件 1.0、工作区生命周期钩子、统一技能规范与 MCP 运行时。
        </p>
      </div>
      <div class="bento-visual">
        <div class="ext-matrix">
          <span class="ext-pill">Claude <small>原生协议</small></span>
          <span class="ext-pill">OpenAI <small>Chat / Responses</small></span>
          <span class="ext-pill">Gemini <small>多模态</small></span>
          <span class="ext-pill">MCP Runtime <small>OAuth 2.1</small></span>
          <span class="ext-pill">Agent Plugins <small>1.0 沙盒</small></span>
          <span class="ext-pill">SKILL.md <small>与 Hooks</small></span>
        </div>
      </div>
    </article>
  `;

  attachCardSpotlights(container);
}

export function mountSyncColumns(container: HTMLElement): void {
  container.innerHTML = SYNC_PLATFORMS.map(
    (item) => `
      <article class="sync-col">
        <span class="sync-icon">${icons[item.icon]}</span>
        <h3>${escapeHtml(item.title)}</h3>
        <p>${escapeHtml(item.description)}</p>
        <span class="sync-tag">${escapeHtml(item.tag)}</span>
      </article>
    `,
  ).join("");
}
