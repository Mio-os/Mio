import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import type { ChatMessagePart, Provider } from "@/api/types";
import {
  extractCopyableText,
  extractEditableText,
  groupParts,
} from "@/features/chat/timeline/messageBubbleHelpers";
import { PROVIDER_TYPE_LABELS, ProviderConfigForm } from "@/features/provider/ProviderConfigForm";

function sampleProvider(overrides: Partial<Provider> = {}): Provider {
  return {
    id: "p-test",
    name: "Test Provider",
    type: "OpenAI",
    baseUrl: "https://api.openai.com/v1",
    apiKey: "sk-test",
    path: "",
    enabled: true,
    thinkingPassback: true,
    protocolConfig: "",
    ...overrides,
  };
}

describe("ProviderConfigForm cleanliness & native_state bubble isolation", () => {
  it("shows friendly 5-protocol labels without redundant dialect strategy controls", () => {
    expect(PROVIDER_TYPE_LABELS.OpenAI).toBe("OpenAI Chat Completions");
    expect(PROVIDER_TYPE_LABELS.OpenAIResponses).toBe("OpenAI Responses");
    expect(PROVIDER_TYPE_LABELS.Google).toBe("Google Gemini");
    expect(PROVIDER_TYPE_LABELS.GeminiInteractions).toBe("Google Gemini (Interactions)");
    expect(PROVIDER_TYPE_LABELS.Claude).toBe("Anthropic Claude");

    render(
      <ProviderConfigForm
        draft={sampleProvider()}
        isSavedProvider={false}
        busy={false}
        onChangeDraft={vi.fn()}
        onToggleEnabled={vi.fn()}
        onRequestDelete={vi.fn()}
        onTest={vi.fn()}
        onSave={vi.fn()}
      />,
    );

    // 反例守门：提供商配置页不得回流冗余的「高级协议方言 / 当前策略 / max_tokens / system-developer」面板
    expect(screen.queryByText(/高级协议方言/)).toBeNull();
    expect(screen.queryByText(/方言预设/)).toBeNull();
    expect(screen.queryByText(/输出上限字段/)).toBeNull();
    expect(screen.queryByText(/系统提示角色/)).toBeNull();
  });

  it("never renders or leaks native_state parts into chat bubbles or copy/edit text", () => {
    const parts: ChatMessagePart[] = [
      {
        type: "native_state",
        protocol: "Claude",
        originProviderId: "2:p1@https://api.anthropic.com/v1",
        originModelId: "claude-opus-4-7",
        payload: { type: "redacted_thinking", data: "SECRET_OPAQUE_PAYLOAD" },
      },
      { type: "text", content: "可见回复" },
    ];
    const segments = groupParts(parts);
    expect(segments).toHaveLength(1);
    expect(segments[0]).toEqual({ kind: "body", part: { type: "text", content: "可见回复" } });
    expect(extractCopyableText(parts)).toBe("可见回复");
    expect(extractEditableText(parts)).toBe("可见回复");

    // 仅含 native_state 时绝不产生空气泡段
    expect(groupParts([parts[0]])).toEqual([]);
  });
});
