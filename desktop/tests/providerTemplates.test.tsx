import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import type { Provider, ProviderType } from "@/api/types";
import { PROVIDER_TYPE_LABELS, ProviderConfigForm } from "@/features/provider/ProviderConfigForm";
import {
  DEFAULT_BASE_URL_BY_TYPE,
  initialProtocolConfigForTemplate,
  PROVIDER_TEMPLATES,
} from "@/features/provider/providerTemplates";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(__dirname, "..", "..");
const RUST_PROVIDER_RS_PATH = path.join(
  REPO_ROOT,
  "core-rs",
  "crates",
  "mio-model",
  "src",
  "provider.rs",
);
const CATALOG_JSON_PATH = path.join(REPO_ROOT, "docs", "specs", "provider_catalog.json");
const PROVIDER_TEMPLATES_TS_PATH = path.join(
  REPO_ROOT,
  "desktop",
  "src",
  "features",
  "provider",
  "providerTemplates.ts",
);
const PROVIDER_CONFIG_FORM_TSX_PATH = path.join(
  REPO_ROOT,
  "desktop",
  "src",
  "features",
  "provider",
  "ProviderConfigForm.tsx",
);

interface RawCatalogProtocolMeta {
  label: string;
  defaultBaseUrl: string;
  defaultPath: string;
  defaultPresetId: string;
}

interface RawCatalogTemplate {
  id: string;
  label: string;
  name: string;
  type: ProviderType;
  baseUrl: string;
  path: string;
  iconName: string;
  presetId: string;
}

interface RawProviderCatalog {
  protocolMeta: Record<ProviderType, RawCatalogProtocolMeta>;
  providerTemplates: RawCatalogTemplate[];
}

const ALL_PROVIDER_TYPES: readonly ProviderType[] = [
  "OpenAI",
  "OpenAIResponses",
  "Google",
  "GeminiInteractions",
  "Claude",
];

const EXPECTED_TEMPLATE_IDS: readonly string[] = [
  "dashscope",
  "volcengine",
  "deepseek",
  "openai_chat",
  "openai_responses",
  "google",
  "gemini_interactions",
  "claude",
  "claude_2026_10",
];

const OFFICIAL_TEMPLATE_TYPE_MAP: ReadonlyArray<{ id: string; type: ProviderType }> = [
  { id: "openai_chat", type: "OpenAI" },
  { id: "openai_responses", type: "OpenAIResponses" },
  { id: "google", type: "Google" },
  { id: "gemini_interactions", type: "GeminiInteractions" },
  { id: "claude", type: "Claude" },
  { id: "claude_2026_10", type: "Claude" },
];

/** 从 Rust `mio-model/src/provider.rs` 精确提取 `ProviderType::default_base_url()` 的各协议默认基址。 */
function parseRustDefaultBaseUrls(rustSource: string): Record<string, string> {
  const sigIndex = rustSource.indexOf("pub fn default_base_url");
  expect(sigIndex).toBeGreaterThan(-1);

  const openBrace = rustSource.indexOf("{", sigIndex);
  expect(openBrace).toBeGreaterThan(sigIndex);

  let depth = 0;
  let closeBrace = -1;
  for (let i = openBrace; i < rustSource.length; i++) {
    const ch = rustSource[i];
    if (ch === "{") depth++;
    else if (ch === "}") {
      depth--;
      if (depth === 0) {
        closeBrace = i;
        break;
      }
    }
  }
  expect(closeBrace).toBeGreaterThan(openBrace);

  const body = rustSource.slice(openBrace + 1, closeBrace);
  const armRe = /((?:Self::[A-Za-z0-9_]+(?:\s*\|\s*Self::[A-Za-z0-9_]+)*))\s*=>\s*"([^"]+)"/g;
  const out: Record<string, string> = {};
  for (const match of body.matchAll(armRe)) {
    const variants = match[1].split("|").map((item) => item.trim().replace(/^Self::/, ""));
    const url = match[2];
    for (const variant of variants) {
      out[variant] = url;
    }
  }
  return out;
}

function loadProviderCatalog(): RawProviderCatalog {
  return JSON.parse(fs.readFileSync(CATALOG_JSON_PATH, "utf8")) as RawProviderCatalog;
}

function makeDraftProvider(overrides: Partial<Provider> = {}): Provider {
  return {
    id: "",
    name: "Test Provider",
    type: "OpenAI",
    baseUrl: DEFAULT_BASE_URL_BY_TYPE.OpenAI,
    apiKey: "",
    path: "",
    enabled: true,
    kind: "MODEL",
    thinkingPassback: true,
    protocolConfig: "",
    ...overrides,
  };
}

describe("Wave 3 / M11: providerTemplates 与单源 provider_catalog.json 及 Rust provider.rs 逐字节对齐", () => {
  it("全部 9 套目录模板与 5 项 DEFAULT_BASE_URL_BY_TYPE 与 provider_catalog.json 及 Rust default_base_url() 逐字节一致", () => {
    const catalog = loadProviderCatalog();
    const rustSource = fs.readFileSync(RUST_PROVIDER_RS_PATH, "utf8");
    const rustDefaults = parseRustDefaultBaseUrls(rustSource);

    expect(Object.keys(rustDefaults).sort()).toEqual([...ALL_PROVIDER_TYPES].sort());
    expect(PROVIDER_TEMPLATES.map((t) => t.id)).toEqual(EXPECTED_TEMPLATE_IDS);
    expect(PROVIDER_TEMPLATES).toHaveLength(catalog.providerTemplates.length);

    for (const type of ALL_PROVIDER_TYPES) {
      const catalogMeta = catalog.protocolMeta[type];
      expect(DEFAULT_BASE_URL_BY_TYPE[type]).toBe(catalogMeta.defaultBaseUrl);
      expect(DEFAULT_BASE_URL_BY_TYPE[type]).toBe(rustDefaults[type]);
      expect(DEFAULT_BASE_URL_BY_TYPE[type].endsWith("/")).toBe(false);
      expect(PROVIDER_TYPE_LABELS[type]).toBe(catalogMeta.label);
    }

    for (let i = 0; i < catalog.providerTemplates.length; i++) {
      const expected = catalog.providerTemplates[i];
      const actual = PROVIDER_TEMPLATES[i];
      expect(actual).toEqual({
        id: expected.id,
        label: expected.label,
        name: expected.name,
        type: expected.type,
        baseUrl: expected.baseUrl,
        path: expected.path,
        iconName: expected.iconName,
        presetId: expected.presetId,
      });
    }

    for (const { id, type } of OFFICIAL_TEMPLATE_TYPE_MAP) {
      const tpl = PROVIDER_TEMPLATES.find((item) => item.id === id);
      expect(tpl).toBeDefined();
      expect(tpl?.type).toBe(type);
      expect(tpl?.baseUrl).toBe(rustDefaults[type]);
      expect(tpl?.baseUrl).toBe(DEFAULT_BASE_URL_BY_TYPE[type]);
      expect(tpl?.path).toBe("");
    }
  });

  it("反例护栏：providerTemplates.ts 与 ProviderConfigForm.tsx 零硬编码 URL 字面量，且 Google/Claude 严禁省略版本前缀", () => {
    const templatesSource = fs.readFileSync(PROVIDER_TEMPLATES_TS_PATH, "utf8");
    const formSource = fs.readFileSync(PROVIDER_CONFIG_FORM_TSX_PATH, "utf8");
    expect(templatesSource).not.toMatch(/https?:\/\//i);
    expect(formSource).not.toMatch(/https?:\/\//i);

    const googleTpl = PROVIDER_TEMPLATES.find((item) => item.id === "google");
    const interactionsTpl = PROVIDER_TEMPLATES.find((item) => item.id === "gemini_interactions");
    const claudeTpl = PROVIDER_TEMPLATES.find((item) => item.id === "claude");

    expect(googleTpl).toBeDefined();
    expect(interactionsTpl).toBeDefined();
    expect(claudeTpl).toBeDefined();

    // 显式反例：绝不可退化为缺失版本路径的根域名
    expect(DEFAULT_BASE_URL_BY_TYPE.Google).not.toBe("https://generativelanguage.googleapis.com");
    expect(googleTpl?.baseUrl).not.toBe("https://generativelanguage.googleapis.com");
    expect(new URL(DEFAULT_BASE_URL_BY_TYPE.Google).pathname).toBe("/v1beta");
    expect(new URL(googleTpl!.baseUrl).pathname).toBe("/v1beta");

    expect(DEFAULT_BASE_URL_BY_TYPE.GeminiInteractions).not.toBe(
      "https://generativelanguage.googleapis.com",
    );
    expect(new URL(DEFAULT_BASE_URL_BY_TYPE.GeminiInteractions).pathname).toBe("/v1");
    expect(new URL(interactionsTpl!.baseUrl).pathname).toBe("/v1");

    expect(DEFAULT_BASE_URL_BY_TYPE.Claude).not.toBe("https://api.anthropic.com");
    expect(claudeTpl?.baseUrl).not.toBe("https://api.anthropic.com");
    expect(new URL(DEFAULT_BASE_URL_BY_TYPE.Claude).pathname).toBe("/v1");
    expect(new URL(claudeTpl!.baseUrl).pathname).toBe("/v1");
  });
});

describe("Wave 3 / M11: ProviderConfigForm 友好协议名、9 套单源快捷模板与方言 Preset 注入", () => {
  it("渲染 5 种友好协议标签、隐藏裸枚举名，且切换选项与快捷模板均输出精确 wire ProviderType、版本 URL 与 protocolConfig", () => {
    const catalog = loadProviderCatalog();
    let currentDraft = makeDraftProvider({ protocolConfig: '{"presetId":"claude_2026_10"}' });
    const onChangeDraft = vi.fn((next: Provider) => {
      currentDraft = next;
    });
    const { rerender } = render(
      <ProviderConfigForm
        draft={currentDraft}
        isSavedProvider={false}
        busy={false}
        onChangeDraft={onChangeDraft}
        onToggleEnabled={vi.fn()}
        onRequestDelete={vi.fn()}
        onCancel={vi.fn()}
        onTest={vi.fn()}
        onSave={vi.fn()}
      />,
    );

    const select = screen.getByLabelText("API 协议格式");
    fireEvent.click(select);
    const options = screen.getAllByRole("option");

    expect(options).toHaveLength(ALL_PROVIDER_TYPES.length);
    for (let i = 0; i < ALL_PROVIDER_TYPES.length; i++) {
      const wireType = ALL_PROVIDER_TYPES[i];
      const expectedLabel = catalog.protocolMeta[wireType].label;
      expect(options[i]).toHaveAttribute("data-value", wireType);
      expect(options[i].textContent).toBe(expectedLabel);
      // 反例：可见选项文本不得回退为原始 wire 枚举名
      expect(options[i].textContent).not.toBe(wireType);
    }
    fireEvent.keyDown(select, { key: "Escape" });

    // 全部 9 套模板按钮均渲染
    for (const tpl of PROVIDER_TEMPLATES) {
      expect(screen.getByRole("button", { name: tpl.label })).toBeInTheDocument();
    }

    // 正例：切换协议枚举更新默认基址并清除陈旧跨协议 protocolConfig
    for (const nextType of [
      "Google",
      "GeminiInteractions",
      "Claude",
      "OpenAIResponses",
      "OpenAI",
    ] as const) {
      onChangeDraft.mockClear();
      fireEvent.click(select);
      const opt = screen
        .getAllByRole("option")
        .find((el) => el.getAttribute("data-value") === nextType);
      expect(opt).toBeDefined();
      fireEvent.click(opt!);
      expect(onChangeDraft).toHaveBeenCalledTimes(1);
      expect(onChangeDraft).toHaveBeenCalledWith(
        expect.objectContaining({
          type: nextType,
          baseUrl: DEFAULT_BASE_URL_BY_TYPE[nextType],
          protocolConfig: "",
        }),
      );
      rerender(
        <ProviderConfigForm
          draft={currentDraft}
          isSavedProvider={false}
          busy={false}
          onChangeDraft={onChangeDraft}
          onToggleEnabled={vi.fn()}
          onRequestDelete={vi.fn()}
          onCancel={vi.fn()}
          onTest={vi.fn()}
          onSave={vi.fn()}
        />,
      );
    }

    // 正例：默认 Preset 模板（Gemini / Anthropic / Gemini Interactions）写入空 protocolConfig
    onChangeDraft.mockClear();
    fireEvent.click(screen.getByRole("button", { name: "Gemini" }));
    expect(onChangeDraft).toHaveBeenCalledWith(
      expect.objectContaining({
        name: "Google Gemini",
        type: "Google",
        baseUrl: "https://generativelanguage.googleapis.com/v1beta",
        path: "",
        protocolConfig: "",
      }),
    );

    onChangeDraft.mockClear();
    fireEvent.click(screen.getByRole("button", { name: "Anthropic" }));
    expect(onChangeDraft).toHaveBeenCalledWith(
      expect.objectContaining({
        name: "Anthropic Claude",
        type: "Claude",
        baseUrl: "https://api.anthropic.com/v1",
        path: "",
        protocolConfig: "",
      }),
    );

    // 正例：非默认 Preset 模板（DeepSeek / Claude 2026-10）写入精确最小 presetId 补丁 JSON
    onChangeDraft.mockClear();
    fireEvent.click(screen.getByRole("button", { name: "DeepSeek" }));
    expect(onChangeDraft).toHaveBeenCalledWith(
      expect.objectContaining({
        name: "DeepSeek",
        type: "OpenAI",
        baseUrl: "https://api.deepseek.com",
        path: "",
        protocolConfig: '{"presetId":"deepseek_chat"}',
      }),
    );

    onChangeDraft.mockClear();
    fireEvent.click(screen.getByRole("button", { name: "Claude 2026-10" }));
    expect(onChangeDraft).toHaveBeenCalledWith(
      expect.objectContaining({
        name: "Anthropic Claude (2026-10)",
        type: "Claude",
        baseUrl: "https://api.anthropic.com/v1",
        path: "",
        protocolConfig: '{"presetId":"claude_2026_10"}',
      }),
    );

    expect(initialProtocolConfigForTemplate(PROVIDER_TEMPLATES[0])).toBe("");
  });

  it("反例护栏：已保存提供商锁定 API 协议格式下拉框且隐藏全部快捷模板", () => {
    render(
      <ProviderConfigForm
        draft={makeDraftProvider({
          id: "prov-saved",
          type: "Claude",
          baseUrl: DEFAULT_BASE_URL_BY_TYPE.Claude,
        })}
        isSavedProvider={true}
        busy={false}
        onChangeDraft={vi.fn()}
        onToggleEnabled={vi.fn()}
        onRequestDelete={vi.fn()}
        onTest={vi.fn()}
        onSave={vi.fn()}
      />,
    );

    const select = screen.getByLabelText("API 协议格式");
    expect(select).toBeDisabled();
    expect(select).toHaveAttribute("data-value", "Claude");
    for (const tpl of PROVIDER_TEMPLATES) {
      expect(screen.queryByRole("button", { name: tpl.label })).not.toBeInTheDocument();
    }
  });
});
