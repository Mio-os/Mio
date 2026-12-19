import { useEffect, useState } from "react";
import { useShallow } from "zustand/react/shallow";
import {
  AppIcons,
  Button,
  CardGroup,
  FieldLabel,
  Select,
  TextInput,
} from "@/designsystem";
import { useClientScope } from "@/shared";
import { resolveEffectiveSessionConfig, useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

interface SessionCompressTabProps {
  onStatus: (notice: string | null, error?: string | null) => void;
}

function parseOptionalInt(raw: string): number | null {
  const trimmed = raw.trim();
  if (!trimmed) return null;
  const n = Number(trimmed);
  return Number.isFinite(n) ? Math.round(n) : null;
}

/**
 * 会话配置盒 → 本会话上下文压缩页（1:1 对齐安卓 `CompressDetailPage.kt`）：
 * 调整当前会话的压缩模型、预压缩/触顶/保留比例与压缩比，并提供「立即压缩」按钮。
 */
export function SessionCompressTab({ onStatus }: SessionCompressTabProps) {
  const client = useNodeStore((s) => s.client);
  const scope = useClientScope(client);
  const chat = useChatStore(
    useShallow((s) => ({
      activeSessionId: s.activeSessionId,
      activeWorkspaceId: s.activeWorkspaceId,
      sessions: s.sessions,
      activeSubagents: s.activeSubagents,
      viewedSubagent: s.viewedSubagent,
      globalConfig: s.globalConfig,
      workspaceConfigs: s.workspaceConfigs,
      draftConfigByWorkspace: s.draftConfigByWorkspace,
      models: s.models,
      updateSessionConfig: s.updateSessionConfig,
      compressSession: s.compressSession,
    })),
  );
  const effectiveCfg = resolveEffectiveSessionConfig(chat);

  const [compressModelId, setCompressModelId] = useState(effectiveCfg.compressModelId ?? "");
  const [precompactText, setPrecompactText] = useState(
    String(effectiveCfg.compressPrecompactPercent ?? 50),
  );
  const [triggerText, setTriggerText] = useState(
    String(effectiveCfg.compressTriggerPercent ?? 75),
  );
  const [keepText, setKeepText] = useState(String(effectiveCfg.compressKeepPercent ?? 30));
  const [ratioText, setRatioText] = useState(String(effectiveCfg.compressRatio ?? 4));
  const [saving, setSaving] = useState(false);
  const [compressing, setCompressing] = useState(false);

  // 点击顶部「跟随全局」或切换会话后同步表单数值
  useEffect(() => {
    setCompressModelId(effectiveCfg.compressModelId ?? "");
    setPrecompactText(String(effectiveCfg.compressPrecompactPercent ?? 50));
    setTriggerText(String(effectiveCfg.compressTriggerPercent ?? 75));
    setKeepText(String(effectiveCfg.compressKeepPercent ?? 30));
    setRatioText(String(effectiveCfg.compressRatio ?? 4));
  }, [
    effectiveCfg.compressModelId,
    effectiveCfg.compressPrecompactPercent,
    effectiveCfg.compressTriggerPercent,
    effectiveCfg.compressKeepPercent,
    effectiveCfg.compressRatio,
  ]);

  const chatModels = chat.models.filter((m) => m.type === "CHAT");

  async function handleSave() {
    const run = scope.begin();
    if (!run) return;
    const precompactRaw = parseOptionalInt(precompactText);
    const triggerRaw = parseOptionalInt(triggerText);
    const keepRaw = parseOptionalInt(keepText);
    const ratioRaw = parseOptionalInt(ratioText);
    if (
      precompactRaw === null ||
      (precompactRaw !== 0 && (precompactRaw < 30 || precompactRaw > 90))
    ) {
      onStatus(null, "预压缩比例需为 0（关闭）或 30–90 之间的整数");
      return;
    }
    if (triggerRaw === null || (triggerRaw !== 0 && (triggerRaw < 50 || triggerRaw > 95))) {
      onStatus(null, "触顶压缩比例需为 0（关闭）或 50–95 之间的整数");
      return;
    }
    if (keepRaw === null || keepRaw < 5 || keepRaw > 90) {
      onStatus(null, "保留比例需为 5–90 之间的整数");
      return;
    }
    if (ratioRaw === null || ratioRaw < 2 || ratioRaw > 100) {
      onStatus(null, "压缩比需为 2–100 之间的整数");
      return;
    }
    setSaving(true);
    onStatus(null, null);
    try {
      const saved = await chat.updateSessionConfig(run.client, {
        compressModelId,
        compressPrecompactPercent: precompactRaw,
        compressTriggerPercent: triggerRaw,
        compressKeepPercent: keepRaw,
        compressRatio: ratioRaw,
      });
      run.apply(() => {
        if (saved) onStatus("本会话压缩参数已保存");
      });
    } finally {
      run.apply(() => setSaving(false));
    }
  }

  async function handleCompressNow() {
    if (!chat.activeSessionId) {
      onStatus(null, "当前尚无已开始的历史对话，无需压缩");
      return;
    }
    const run = scope.begin();
    if (!run) return;
    setCompressing(true);
    onStatus(null, null);
    try {
      const res = await chat.compressSession(run.client);
      if (!run.isCurrent() || !res) return;
      if (res.foldedCount > 0) {
        onStatus(`压缩完成：已折叠 ${res.foldedCount} 条消息`);
      } else if ((res.prunedCalls ?? 0) > 0 || (res.freedTokens ?? 0) > 0) {
        onStatus(
          `预压缩完成：已遮蔽 ${res.prunedCalls ?? 0} 条工具结果，释放约 ${(res.freedTokens ?? 0).toLocaleString()} token`,
        );
      } else {
        onStatus(res.reason || "当前上下文未达到压缩条件");
      }
    } finally {
      run.apply(() => setCompressing(false));
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <CardGroup
        title="本会话压缩参数"
        variant="inset"
        titleAction={
          <Button
            disabled={compressing || !chat.activeSessionId}
            onClick={() => void handleCompressNow()}
            variant="primary"
          >
            <AppIcons.ContextCompress className="h-3.5 w-3.5" />
            <span>{compressing ? "压缩中…" : "立即压缩"}</span>
          </Button>
        }
        bodyClassName="flex flex-col gap-3.5"
      >

        <FieldLabel label="压缩模型（留空默认复用当前聊天模型）">
          <Select
            value={compressModelId}
            onChange={(e) => setCompressModelId(e.target.value)}
          >
            <option value="">跟随当前聊天模型</option>
            {chatModels.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name || m.wireId}
              </option>
            ))}
          </Select>
        </FieldLabel>

        <div className="grid grid-cols-2 gap-3">
          <FieldLabel label="预压缩比例（%，0 = 关闭）" hint="30–90，基于模型上下文窗口（未填默认 162K）">
            <TextInput
              type="number"
              min={0}
              max={90}
              step={5}
              value={precompactText}
              onChange={(e) => setPrecompactText(e.target.value)}
            />
          </FieldLabel>
          <FieldLabel label="触顶压缩（%，0 = 关闭）" hint="50–95，基于模型上下文窗口（未填默认 162K）">
            <TextInput
              type="number"
              min={0}
              max={95}
              step={5}
              value={triggerText}
              onChange={(e) => setTriggerText(e.target.value)}
            />
          </FieldLabel>
          <FieldLabel label="保留比例（%）">
            <TextInput
              type="number"
              min={5}
              max={90}
              step={5}
              value={keepText}
              onChange={(e) => setKeepText(e.target.value)}
            />
          </FieldLabel>
          <FieldLabel label="压缩比（N:1）">
            <TextInput
              type="number"
              min={2}
              max={100}
              value={ratioText}
              onChange={(e) => setRatioText(e.target.value)}
            />
          </FieldLabel>
        </div>

        <div className="flex justify-end pt-1">
          <Button
            disabled={saving}
            onClick={() => void handleSave()}
            variant="primary"
          >
            <AppIcons.Save className="h-3.5 w-3.5" />
            <span>{saving ? "保存中…" : "保存本会话参数"}</span>
          </Button>
        </div>
      </CardGroup>
    </div>
  );
}
