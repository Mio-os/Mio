import { useEffect, useState } from "react";
import type {
  AdvancedImageProfile,
  KnowledgeBase,
  RegexGroupWithCount,
  TavernPreset,
  VideoProfile,
  WorkEnv,
} from "@/api/configTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { FIELD_CLS, FieldLabel } from "@/designsystem";
import { resolveEffectiveSessionConfig, useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

interface SessionBindingTabProps {
  onStatus: (notice: string | null, error?: string | null) => void;
}

/**
 * 会话配置盒 → 本会话绑定页（对齐安卓 `InjectDetailPage` + 会话级资源绑定）：
 * 专注为当前会话选择已有的角色卡、预设、显示正则、知识库与脚本工作环境，绝不跳去全局新建页。
 */
export function SessionBindingTab({ onStatus }: SessionBindingTabProps) {
  const client = useNodeStore((s) => s.client);
  const chat = useChatStore();
  const [presets, setPresets] = useState<TavernPreset[]>([]);
  const [regexGroups, setRegexGroups] = useState<RegexGroupWithCount[]>([]);
  const [kbs, setKbs] = useState<KnowledgeBase[]>([]);
  const [workEnvs, setWorkEnvs] = useState<WorkEnv[]>([]);
  const [imageProfiles, setImageProfiles] = useState<AdvancedImageProfile[]>([]);
  const [videoProfiles, setVideoProfiles] = useState<VideoProfile[]>([]);
  const [loading, setLoading] = useState(true);

  const activeSession = chat.activeSessionId
    ? chat.sessions.find((s) => s.id === chat.activeSessionId) ?? null
    : null;
  const effectiveCfg = resolveEffectiveSessionConfig(chat);
  const selectedAssistantId = activeSession?.assistantId ?? effectiveCfg.defaultAssistantId ?? "";
  const selectedRegexIds = effectiveCfg.regexGroupIds ?? [];
  const chatModels = chat.models.filter((m) => m.type === "CHAT");
  const imageModels = chat.models.filter((m) => m.type === "IMAGE");

  useEffect(() => {
    if (!client) return;
    let cancelled = false;
    setLoading(true);
    Promise.all([
      client.listAssistants(),
      client.listPresets(),
      client.listRegexGroups(),
      client.listKnowledgeBases(),
      client.listWorkEnvs(),
      client.listImageProfiles().catch(() => [] as AdvancedImageProfile[]),
      client.listVideoProfiles().catch(() => [] as VideoProfile[]),
    ])
      .then(([a, p, rg, k, w, imgs, vids]) => {
        if (cancelled) return;
        useChatStore.setState({ assistants: a });
        setPresets(p);
        setRegexGroups(rg);
        setKbs(k);
        setWorkEnvs(w.filter((env) => env.kind !== "HOST_DIRECT"));
        setImageProfiles(imgs);
        setVideoProfiles(vids);
      })
      .catch((e) => !cancelled && onStatus(null, e instanceof Error ? e.message : String(e)))
      .finally(() => !cancelled && setLoading(false));
    return () => {
      cancelled = true;
    };
  }, [client]);

  async function toggleRegexGroup(groupId: string) {
    const next = selectedRegexIds.includes(groupId)
      ? selectedRegexIds.filter((id) => id !== groupId)
      : [...selectedRegexIds, groupId];
    onStatus(null, null);
    await chat.updateSessionConfig(client, { regexGroupIds: next });
  }

  if (loading) {
    return (
      <div className="flex items-center justify-center py-10 text-[12.5px] text-[var(--mio-text-muted)]">
        <AppIcons.Loading className="mr-2 h-4 w-4 animate-spin" />
        正在加载可绑定资产…
      </div>
    );
  }

  return (
    <div className="flex flex-col gap-4">
      <CardGroup title="提示词注入绑定" variant="inset" bodyClassName="flex flex-col gap-3">

        <FieldLabel label="角色卡（助手）">
          <select
            value={selectedAssistantId}
            onChange={(e) => {
              onStatus(null, null);
              void chat.setSessionAssistant(client, e.target.value);
            }}
            className={FIELD_CLS}
          >
            <option value="">无（纯 Agent）</option>
            {chat.assistants.map((a) => (
              <option key={a.id} value={a.id}>
                {a.name || a.id}
              </option>
            ))}
          </select>
        </FieldLabel>

        <FieldLabel label="提示预设">
          <select
            value={effectiveCfg.presetId ?? ""}
            onChange={(e) => {
              onStatus(null, null);
              void chat.updateSessionConfig(client, { presetId: e.target.value });
            }}
            className={FIELD_CLS}
          >
            <option value="">跟随系统默认预设</option>
            {presets.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name || p.id}
              </option>
            ))}
          </select>
        </FieldLabel>

        <div className="flex items-center justify-between pt-0.5">
          <span className="text-[12.5px] text-[var(--mio-text)]">启用显示正则</span>
          <TactileSwitch
            checked={effectiveCfg.regexEnabled ?? true}
            onChange={(v) => void chat.updateSessionConfig(client, { regexEnabled: v })}
            label="启用显示正则"
          />
        </div>

        {regexGroups.length > 0 && (
          <div className="flex flex-col gap-1.5">
            <div className="flex items-center justify-between text-[12px] text-[var(--mio-text-muted)]">
              <span>挂载正则分组</span>
              {selectedRegexIds.length > 0 && (
                <button
                  type="button"
                  onClick={() => void chat.updateSessionConfig(client, { regexGroupIds: [] })}
                  className="cursor-pointer text-[11.5px] text-[var(--mio-accent)]"
                >
                  清空已选
                </button>
              )}
            </div>
            <div className="flex flex-wrap gap-1.5">
              {regexGroups.map((g) => {
                const active = selectedRegexIds.includes(g.id);
                return (
                  <button
                    key={g.id}
                    type="button"
                    onClick={() => void toggleRegexGroup(g.id)}
                    className={`mio-tactile cursor-pointer rounded-full border px-2.5 py-1 text-[12px] ${
                      active
                        ? "border-[var(--mio-accent)]/60 bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                        : "border-[var(--mio-border)] bg-[var(--mio-surface-container)]/40 text-[var(--mio-text-muted)]"
                    }`}
                  >
                    {g.name} ({g.scriptCount})
                  </button>
                );
              })}
            </div>
          </div>
        )}
      </CardGroup>

      <CardGroup title="调用绑定" variant="inset" bodyClassName="flex flex-col gap-3">
        <FieldLabel label="简单生图模型">
          <select
            value={effectiveCfg.imageModelId ?? ""}
            onChange={(e) => {
              onStatus(null, null);
              void chat.updateSessionConfig(client, { imageModelId: e.target.value });
            }}
            className={FIELD_CLS}
          >
            <option value="">未绑定生图模型</option>
            {imageModels.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name || m.wireId}
              </option>
            ))}
          </select>
        </FieldLabel>

        <FieldLabel label="高级图片配置">
          <select
            value={effectiveCfg.advancedImageProfileId ?? ""}
            onChange={(e) => {
              onStatus(null, null);
              void chat.updateSessionConfig(client, { advancedImageProfileId: e.target.value });
            }}
            className={FIELD_CLS}
          >
            <option value="">未绑定高级图片配置</option>
            {imageProfiles.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name || p.wireId}
              </option>
            ))}
          </select>
        </FieldLabel>

        <FieldLabel label="视频生成配置">
          <select
            value={effectiveCfg.videoProfileId ?? ""}
            onChange={(e) => {
              onStatus(null, null);
              void chat.updateSessionConfig(client, { videoProfileId: e.target.value });
            }}
            className={FIELD_CLS}
          >
            <option value="">未绑定视频生成配置</option>
            {videoProfiles.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name || p.wireId}
              </option>
            ))}
          </select>
        </FieldLabel>

        <FieldLabel label="压缩模型">
          <select
            value={effectiveCfg.compressModelId ?? ""}
            onChange={(e) => {
              onStatus(null, null);
              void chat.updateSessionConfig(client, { compressModelId: e.target.value });
            }}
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
      </CardGroup>

      <CardGroup title="工作区与外部能力绑定" variant="inset" bodyClassName="flex flex-col gap-3">

        <FieldLabel label="知识库">
          <select
            value={effectiveCfg.knowledgeBaseId ?? ""}
            onChange={(e) => {
              onStatus(null, null);
              void chat.updateSessionConfig(client, { knowledgeBaseId: e.target.value });
            }}
            className={FIELD_CLS}
          >
            <option value="">未绑定知识库</option>
            {kbs.map((kb) => (
              <option key={kb.id} value={kb.id}>
                {kb.name}
              </option>
            ))}
          </select>
        </FieldLabel>

        <FieldLabel label="脚本工作环境">
          <select
            value={effectiveCfg.workenvId ?? ""}
            onChange={(e) => {
              onStatus(null, null);
              void chat.updateSessionConfig(client, { workenvId: e.target.value });
            }}
            className={FIELD_CLS}
          >
            <option value="">宿主机原生环境</option>
            {workEnvs.map((w) => (
              <option key={w.id} value={w.id}>
                {w.name}
              </option>
            ))}
          </select>
        </FieldLabel>

        <div className="flex items-center justify-between pt-0.5">
          <div className="min-w-0 pr-2">
            <div className="text-[12.5px] text-[var(--mio-text)]">注入工作区上下文</div>
            <div className="text-[11px] text-[var(--mio-text-muted)]">
              把当前工作区目录结构与项目规约文件注入系统提示
            </div>
          </div>
          <TactileSwitch
            checked={effectiveCfg.workspaceContext ?? false}
            onChange={(v) => void chat.updateSessionConfig(client, { workspaceContext: v })}
            label="注入工作区上下文"
          />
        </div>
      </CardGroup>
    </div>
  );
}
