import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import type { Provider, ProviderType } from "@/api/types";
import { PROVIDER_TYPE_LABELS, ProviderConfigForm } from "@/features/provider/ProviderConfigForm";
import { DEFAULT_BASE_URL_BY_TYPE, PROVIDER_TEMPLATES } from "@/features/provider/providerTemplates";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const RUST_PROVIDER_RS_PATH = path.resolve(
  __dirname,
  "..",
  "..",
  "core-rs",
  "crates",
  "mio-model",
  "src",
  "provider.rs",
);

const ALL_PROVIDER_TYPES: readonly ProviderType[] = [
  "OpenAI",
  "OpenAIResponses",
  "Google",
  "GeminiInteractions",
  "Claude",
];

const EXPECTED_FRIENDLY_LABELS: Record<ProviderType, string> = {
  OpenAI: "OpenAI Chat Completions",
  OpenAIResponses: "OpenAI Responses",
  Google: "Google Gemini",
  GeminiInteractions: "Google Gemini (Interactions)",
  Claude: "Anthropic Claude",
};

const OFFICIAL_TEMPLATE_TYPE_MAP: ReadonlyArray<{ id: string; type: ProviderType }> = [
  { id: "openai_chat", type: "OpenAI" },
  { id: "openai_responses", type: "OpenAIResponses" },
  { id: "google", type: "Google" },
  { id: "claude", type: "Claude" },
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

function makeDraftProvider(overrides: Partial<Provider> = {}): Provider {
  return {
    id: "",
    name: "Test Provider",
    type: "OpenAI",
    baseUrl: "https://api.openai.com/v1",
    apiKey: "",
    path: "",
    enabled: true,
    kind: "MODEL",
    thinkingPassback: true,
    protocolConfig: "",
    ...overrides,
  };
}

describe("Wave 1 / M02: providerTemplates 与 Rust ProviderType::default_base_url() 逐字对齐", () => {
  it("DEFAULT_BASE_URL_BY_TYPE 与官方 PROVIDER_TEMPLATES 必须与 Rust default_base_url() 逐字节一致", () => {
    const rustSource = fs.readFileSync(RUST_PROVIDER_RS_PATH, "utf8");
    const rustDefaults = parseRustDefaultBaseUrls(rustSource);

    expect(rustDefaults.OpenAI).toBe("https://api.openai.com/v1");
    expect(rustDefaults.OpenAIResponses).toBe("https://api.openai.com/v1");
    expect(rustDefaults.Google).toBe("https://generativelanguage.googleapis.com/v1beta");
    expect(rustDefaults.GeminiInteractions).toBe("https://generativelanguage.googleapis.com/v1");
    expect(rustDefaults.Claude).toBe("https://api.anthropic.com/v1");
    expect(Object.keys(rustDefaults).sort()).toEqual([...ALL_PROVIDER_TYPES].sort());

    for (const type of ALL_PROVIDER_TYPES) {
      expect(DEFAULT_BASE_URL_BY_TYPE[type]).toBe(rustDefaults[type]);
      expect(DEFAULT_BASE_URL_BY_TYPE[type].endsWith("/")).toBe(false);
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

  it("反例护栏：Google 与 Claude 默认基址与模板严禁省略版本前缀 /v1beta 或 /v1（防 404 回归）", () => {
    const googleTpl = PROVIDER_TEMPLATES.find((item) => item.id === "google");
    const claudeTpl = PROVIDER_TEMPLATES.find((item) => item.id === "claude");

    expect(googleTpl).toBeDefined();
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

    expect(DEFAULT_BASE_URL_BY_TYPE.Claude).not.toBe("https://api.anthropic.com");
    expect(claudeTpl?.baseUrl).not.toBe("https://api.anthropic.com");
    expect(new URL(DEFAULT_BASE_URL_BY_TYPE.Claude).pathname).toBe("/v1");
    expect(new URL(claudeTpl!.baseUrl).pathname).toBe("/v1");
  });
});

describe("Wave 1 / M02: ProviderConfigForm 友好协议名与精确线协议枚举输出", () => {
  it("渲染 5 种友好协议标签、隐藏裸枚举名，且切换选项与快捷模板均输出精确 wire ProviderType 与带版本 Base URL", () => {
    const onChangeDraft = vi.fn();
    render(
      <ProviderConfigForm
        draft={makeDraftProvider()}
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

    const select = screen.getByLabelText("API 协议格式") as HTMLSelectElement;
    const options = Array.from(select.options);

    expect(PROVIDER_TYPE_LABELS).toEqual(EXPECTED_FRIENDLY_LABELS);
    expect(options).toHaveLength(ALL_PROVIDER_TYPES.length);
    for (let i = 0; i < ALL_PROVIDER_TYPES.length; i++) {
      const wireType = ALL_PROVIDER_TYPES[i];
      expect(options[i].value).toBe(wireType);
      expect(options[i].textContent).toBe(EXPECTED_FRIENDLY_LABELS[wireType]);
      // 反例：可见选项文本不得回退为原始 wire 枚举名
      expect(options[i].textContent).not.toBe(wireType);
    }

    // 正例：依次选择 5 种协议，均发出精确 wire ProviderType 与带版本默认 Base URL
    for (const nextType of [
      "Google",
      "GeminiInteractions",
      "Claude",
      "OpenAIResponses",
      "OpenAI",
    ] as const) {
      onChangeDraft.mockClear();
      fireEvent.change(select, { target: { value: nextType } });
      expect(onChangeDraft).toHaveBeenCalledTimes(1);
      expect(onChangeDraft).toHaveBeenCalledWith(
        expect.objectContaining({
          type: nextType,
          baseUrl: DEFAULT_BASE_URL_BY_TYPE[nextType],
        }),
      );
    }

    // 正例：点击 Gemini / Anthropic 快捷模板按钮，同样产出带 /v1beta 与 /v1 的 URL
    onChangeDraft.mockClear();
    fireEvent.click(screen.getByRole("button", { name: "Gemini" }));
    expect(onChangeDraft).toHaveBeenCalledWith(
      expect.objectContaining({
        name: "Google Gemini",
        type: "Google",
        baseUrl: "https://generativelanguage.googleapis.com/v1beta",
        path: "",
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
      }),
    );
  });

  it("反例护栏：已保存提供商锁定 API 协议格式下拉框且隐藏新建快捷模板", () => {
    render(
      <ProviderConfigForm
        draft={makeDraftProvider({ id: "prov-saved", type: "Claude", baseUrl: "https://api.anthropic.com/v1" })}
        isSavedProvider={true}
        busy={false}
        onChangeDraft={vi.fn()}
        onToggleEnabled={vi.fn()}
        onRequestDelete={vi.fn()}
        onTest={vi.fn()}
        onSave={vi.fn()}
      />,
    );

    const select = screen.getByLabelText("API 协议格式") as HTMLSelectElement;
    expect(select).toBeDisabled();
    expect(select.value).toBe("Claude");
    expect(screen.queryByRole("button", { name: "Gemini" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Anthropic" })).not.toBeInTheDocument();
  });
});
