import type { TavernPreset } from "@/api/configTypes";
import type { ModelInfo, SessionConfig } from "@/api/types";
import { CardGroup, FieldLabel, Select, TactileSwitch } from "@/designsystem";

interface MemoryExtractPolicyCardProps {
  globalCfg: SessionConfig;
  chatModels: ModelInfo[];
  presets: TavernPreset[];
  disabled: boolean;
  onPatch: (patch: Partial<SessionConfig>) => void;
}

/** 全局记忆自动提取策略配置卡片。 */
export function MemoryExtractPolicyCard({
  globalCfg,
  chatModels,
  presets,
  disabled,
  onPatch,
}: MemoryExtractPolicyCardProps) {
  return (
    <CardGroup title="全局记忆提取策略" bodyClassName="flex flex-col gap-3">
      <div className="flex items-center justify-between gap-3">
        <span className="text-[13px] text-[var(--mio-text)]">每轮对话后自动提取记忆</span>
        <TactileSwitch
          checked={globalCfg.memoryAutoExtract ?? false}
          disabled={disabled}
          onChange={(v) => onPatch({ memoryAutoExtract: v })}
          label="每轮对话后自动提取记忆"
        />
      </div>
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        <FieldLabel label="记忆提取模型">
          <Select
            value={globalCfg.memoryExtractModelId ?? ""}
            disabled={disabled}
            onChange={(e) => onPatch({ memoryExtractModelId: e.target.value })}
          >
            <option value="">跟随当前聊天模型</option>
            {chatModels.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name || m.wireId}
              </option>
            ))}
          </Select>
        </FieldLabel>
        <FieldLabel label="记忆提取预设">
          <Select
            value={globalCfg.memoryExtractPresetId ?? ""}
            disabled={disabled}
            onChange={(e) => onPatch({ memoryExtractPresetId: e.target.value })}
          >
            <option value="">跟随默认提取预设</option>
            {presets.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name || p.id}
              </option>
            ))}
          </Select>
        </FieldLabel>
      </div>
    </CardGroup>
  );
}
