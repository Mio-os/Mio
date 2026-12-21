import type { TavernPreset } from "@/api/configTypes";
import type { ModelInfo, SessionConfig } from "@/api/types";
import { CardGroup, Select, SettingRow, SwitchRow } from "@/designsystem";
import { ModelSelect } from "@/shared";

interface MemoryExtractPolicyCardProps {
  globalCfg: SessionConfig;
  chatModels: ModelInfo[];
  presets: TavernPreset[];
  disabled: boolean;
  onPatch: (patch: Partial<SessionConfig>) => void;
}

/** 全局记忆自动提取策略配置卡片（全站唯一全局记忆提取配置入口）。 */
export function MemoryExtractPolicyCard({
  globalCfg,
  chatModels,
  presets,
  disabled,
  onPatch,
}: MemoryExtractPolicyCardProps) {
  return (
    <CardGroup title="全局记忆提取策略" bodyClassName="flex flex-col">
      <div className="border-b border-[var(--mio-hairline)] pb-2">
        <SwitchRow
          label="每轮对话后自动提取记忆"
          description="作为新建会话的默认开关，可在会话配置盒中按会话单独覆盖"
          checked={globalCfg.memoryAutoExtract ?? false}
          disabled={disabled}
          onChange={(v) => onPatch({ memoryAutoExtract: v })}
        />
      </div>

      <SettingRow
        label="记忆提取模型"
        description="负责提炼事实与画像的模型，留空则复用当前聊天模型"
      >
        <ModelSelect
          aria-label="记忆提取模型"
          variant="inline"
          models={chatModels}
          value={globalCfg.memoryExtractModelId ?? ""}
          disabled={disabled}
          emptyOption={{ value: "", label: "跟随当前聊天模型" }}
          onValueChange={(v) => onPatch({ memoryExtractModelId: v })}
        />
      </SettingRow>

      <SettingRow
        label="记忆提取预设"
        description="控制记忆提炼的提示词模板与格式规范"
      >
        <Select
          aria-label="记忆提取预设"
          variant="inline"
          value={globalCfg.memoryExtractPresetId ?? ""}
          disabled={disabled}
          onValueChange={(v) => onPatch({ memoryExtractPresetId: v })}
          options={[
            { value: "", label: "跟随默认提取预设" },
            ...presets.map((p) => ({ value: p.id, label: p.name || p.id })),
          ]}
        />
      </SettingRow>
    </CardGroup>
  );
}
