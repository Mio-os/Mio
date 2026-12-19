import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import type { ChatMessagePart, Provider } from "@/api/types";
import { groupParts, extractCopyableText, extractEditableText } from "@/features/chat/timeline/messageBubbleHelpers";
import {
  DialectProfileEditor,
  parseDialectPatchJson,
  serializeDialectPatch,
} from "@/features/provider/DialectProfileEditor";
import { PROVIDER_TYPE_LABELS, ProviderConfigForm } from "@/features/provider/ProviderConfigForm";

function sampleProvider(overrides: Partial<Provider> = {}): Provider {
  return {
    id: "p-test",
    name: "Test Provider",
    type: "Claude",
    baseUrl: "https://api.anthropic.com/v1",
    apiKey: "sk-test",
    path: "",
    enabled: true,
    thinkingPassback: true,
    protocolConfig: "",
    ...overrides,
  };
}

describe("DialectProfileEditor & Provider UI parity", () => {
  it("renders collapsed by default and emits valid ProtocolDialectPatch JSON on preset & override change", () => {
    let current = "";
    const onChange = vi.fn((next: string) => {
      current = next;
    });

    const { rerender } = render(
      <DialectProfileEditor protocol="Claude" value={current} onChange={onChange} />,
    );

    const toggleBtn = screen.getByRole("button", { name: /高级协议方言/ });
    expect(toggleBtn.getAttribute("aria-expanded")).toBe("false");
    expect(screen.queryByLabelText("方言预设")).toBeNull();

    // 展开内联面板
    fireEvent.click(toggleBtn);
    expect(toggleBtn.getAttribute("aria-expanded")).toBe("true");

    const presetSelect = screen.getByLabelText("方言预设") as HTMLSelectElement;
    fireEvent.change(presetSelect, { target: { value: "claude_2026_10" } });
    expect(current).toBe(JSON.stringify({ presetId: "claude_2026_10" }));

    rerender(<DialectProfileEditor protocol="Claude" value={current} onChange={onChange} />);

    // 切换单个覆写字段
    const ttlSelect = screen.getByLabelText("提示词缓存 TTL") as HTMLSelectElement;
    fireEvent.change(ttlSelect, { target: { value: "ephemeral1h" } });
    expect(JSON.parse(current)).toEqual({
      presetId: "claude_2026_10",
      promptCacheTtl: "ephemeral1h",
    });

    rerender(<DialectProfileEditor protocol="Claude" value={current} onChange={onChange} />);

    // 恢复协议默认 -> 清空为空字符串
    fireEvent.click(screen.getByRole("button", { name: "恢复协议默认" }));
    expect(current).toBe("");
  });

  it("handles GeminiInteractions and OpenAIResponses protocol-specific dialect fields cleanly", () => {
    let current = "";
    const onChange = (next: string) => {
      current = next;
    };

    const { rerender } = render(
      <DialectProfileEditor protocol="GeminiInteractions" value={current} onChange={onChange} />,
    );
    fireEvent.click(screen.getByRole("button", { name: /高级协议方言/ }));
    fireEvent.change(screen.getByLabelText("服务端会话状态"), {
      target: { value: "chained_if_eligible" },
    });
    expect(JSON.parse(current)).toEqual({ serverStateMode: "chained_if_eligible" });

    current = "";
    rerender(
      <DialectProfileEditor protocol="OpenAIResponses" value={current} onChange={onChange} />,
    );
    fireEvent.change(screen.getByLabelText("缓存保留策略"), {
      target: { value: "in_memory" },
    });
    expect(JSON.parse(current)).toEqual({ promptCacheRetention: "in_memory" });
  });

  it("surfaces invalid JSON safely and resets cleanly to empty string", () => {
    let current = "{bad-json";
    render(
      <DialectProfileEditor
        protocol="OpenAI"
        value={current}
        onChange={(next) => {
          current = next;
        }}
      />,
    );
    expect(parseDialectPatchJson("{bad-json").invalidJson).toBe(true);
    expect(serializeDialectPatch({ presetId: "", sendStreamOptions: undefined })).toBe("");

    fireEvent.click(screen.getByRole("button", { name: /高级协议方言/ }));
    expect(screen.getByText(/已存方言配置 JSON 无效/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "清空重置" }));
    expect(current).toBe("");
  });

  it("embeds DialectProfileEditor inside ProviderConfigForm and shows friendly 5-protocol labels", () => {
    expect(PROVIDER_TYPE_LABELS.OpenAI).toBe("OpenAI Chat Completions");
    expect(PROVIDER_TYPE_LABELS.OpenAIResponses).toBe("OpenAI Responses");
    expect(PROVIDER_TYPE_LABELS.Google).toBe("Google Gemini");
    expect(PROVIDER_TYPE_LABELS.GeminiInteractions).toBe("Google Gemini (Interactions)");
    expect(PROVIDER_TYPE_LABELS.Claude).toBe("Anthropic Claude");

    const onChangeDraft = vi.fn();
    render(
      <ProviderConfigForm
        draft={sampleProvider()}
        isSavedProvider={false}
        busy={false}
        onChangeDraft={onChangeDraft}
        onToggleEnabled={vi.fn()}
        onRequestDelete={vi.fn()}
        onTest={vi.fn()}
        onSave={vi.fn()}
      />,
    );
    expect(screen.getByRole("button", { name: /高级协议方言/ })).toBeTruthy();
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
