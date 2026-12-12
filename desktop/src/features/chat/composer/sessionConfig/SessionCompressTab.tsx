import { useEffect, useState } from "react";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { FIELD_CLS, FieldLabel, PRIMARY_BTN_CLS } from "@/designsystem";
import { resolveEffectiveSessionConfig, useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

interface SessionCompressTabProps {
  onStatus: (notice: string | null, error?: string | null) => void;
}

/**
 * 会话配置盒 → 本会话上下文压缩页（1:1 对齐安卓 `CompressDetailPage.kt`）：
 * 调整当前会话的压缩模型、预压缩/触顶/保留比例与压缩比，并提供「立即压缩」按钮。
 */
export function SessionCompressTab({ onStatus }: SessionCompressTabProps) {
  const client = useNodeStore((s) => s.client);
  const chat = useChatStore();
  const effectiveCfg = resolveEffectiveSessionConfig(chat);

  const [compressModelId, setCompressModelId] = useState(effectiveCfg.compressModelId ?? "");
  const [precompact, setPrecompact] = useState(effectiveCfg.compressPrecompactPercent ?? 50);
  const [trigger, setTrigger] = useState(effectiveCfg.compressTriggerPercent ?? 75);
  const [keep, setKeep] = useState(effectiveCfg.compressKeepPercent ?? 30);
  const [ratio, setRatio] = useState(effectiveCfg.compressRatio ?? 4);
  const [saving, setSaving] = useState(false);
  const [compressing, setCompressing] = useState(false);

  // 点击顶部「跟随全局」或切换会话后同步表单数值
  useEffect(() => {
    setCompressModelId(effectiveCfg.compressModelId ?? "");
    setPrecompact(effectiveCfg.compressPrecompactPercent ?? 50);
    setTrigger(effectiveCfg.compressTriggerPercent ?? 75);
    setKeep(effectiveCfg.compressKeepPercent ?? 30);
    setRatio(effectiveCfg.compressRatio ?? 4);
  }, [
    effectiveCfg.compressModelId,
    effectiveCfg.compressPrecompactPercent,
    effectiveCfg.compressTriggerPercent,
    effectiveCfg.compressKeepPercent,
    effectiveCfg.compressRatio,
  ]);

  const chatModels = chat.models.filter((m) => m.type === "CHAT");

  async function handleSave() {
    setSaving(true);
    onStatus(null, null);
    try {
      const saved = await chat.updateSessionConfig(client, {
        compressModelId,
        compressPrecompactPercent: Math.max(0, Math.min(90, Math.round(precompact))),
        compressTriggerPercent: Math.max(0, Math.min(95, Math.round(trigger))),
        compressKeepPercent: Math.max(5, Math.min(90, Math.round(keep))),
        compressRatio: Math.max(2, Math.min(100, Math.round(ratio))),
      });
      if (saved) onStatus("本会话压缩参数已保存");
    } finally {
      setSaving(false);
    }
  }

  async function handleCompressNow() {
    if (!chat.activeSessionId) {
      onStatus(null, "当前尚无已开始的历史对话，无需压缩");
      return;
    }
    setCompressing(true);
    onStatus(null, null);
    try {
      const res = await chat.compressSession(client);
      if (!res) return;
      if (res.foldedCount > 0) {
        onStatus(`压缩完成：已折叠 ${res.foldedCount} 条消息`);
      } else {
        onStatus(res.reason || "当前上下文未达到压缩条件");
      }
    } finally {
      setCompressing(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <CardGroup
        title="本会话压缩参数"
        variant="inset"
        titleAction={
          <button
            type="button"
            disabled={compressing || !chat.activeSessionId}
            onClick={() => void handleCompressNow()}
            className={PRIMARY_BTN_CLS}
          >
            <AppIcons.ContextCompress className="h-3.5 w-3.5" />
            <span>{compressing ? "压缩中…" : "立即压缩"}</span>
          </button>
        }
        bodyClassName="flex flex-col gap-3.5"
      >

        <FieldLabel label="压缩模型（留空默认复用当前聊天模型）">
          <select
            value={compressModelId}
            onChange={(e) => setCompressModelId(e.target.value)}
            className={FIELD_CLS}
          >
            <option value="">跟随当前聊天模型</option>
            {chatModels.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name || m.wireId}
              </option>
            ))}
          </select>
        </FieldLabel>

        <div className="grid grid-cols-2 gap-3">
          <FieldLabel label="预压缩比例（%，0 = 关闭）">
            <input
              type="number"
              min={0}
              max={90}
              step={5}
              value={precompact}
              onChange={(e) => setPrecompact(Number(e.target.value) || 0)}
              className={FIELD_CLS}
            />
          </FieldLabel>
          <FieldLabel label="触顶压缩（%，0 = 关闭）">
            <input
              type="number"
              min={0}
              max={95}
              step={5}
              value={trigger}
              onChange={(e) => setTrigger(Number(e.target.value) || 0)}
              className={FIELD_CLS}
            />
          </FieldLabel>
          <FieldLabel label="保留比例（%）">
            <input
              type="number"
              min={5}
              max={90}
              step={5}
              value={keep}
              onChange={(e) => setKeep(Number(e.target.value) || 30)}
              className={FIELD_CLS}
            />
          </FieldLabel>
          <FieldLabel label="压缩比（N:1）">
            <input
              type="number"
              min={2}
              max={100}
              value={ratio}
              onChange={(e) => setRatio(Number(e.target.value) || 4)}
              className={FIELD_CLS}
            />
          </FieldLabel>
        </div>

        <div className="flex justify-end pt-1">
          <button
            type="button"
            disabled={saving}
            onClick={() => void handleSave()}
            className={PRIMARY_BTN_CLS}
          >
            <AppIcons.Save className="h-3.5 w-3.5" />
            <span>{saving ? "保存中…" : "保存本会话参数"}</span>
          </button>
        </div>
      </CardGroup>
    </div>
  );
}
