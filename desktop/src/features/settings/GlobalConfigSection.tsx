import { useCallback, useEffect, useRef, useState } from "react";
import type {
  AdvancedImageProfile,
  KnowledgeBase,
  RegexGroupWithCount,
  TavernPreset,
  VideoProfile,
  WorkEnv,
} from "@/api/configTypes";
import type { Assistant, ModelInfo, SessionConfig } from "@/api/types";
import { CardGroup, FIELD_CLS, FieldLabel, StatusBanner, SwitchRow } from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";
import { useNodeStore } from "@/store/nodeStore";

function normalizeGlobalConfig(cfg: SessionConfig): SessionConfig {
  const pre = Math.round(cfg.compressPrecompactPercent ?? 50);
  const trig = Math.round(cfg.compressTriggerPercent ?? 75);
  return {
    ...cfg,
    compressPrecompactPercent: pre === 0 ? 0 : Math.max(30, Math.min(90, pre)),
    compressTriggerPercent: trig === 0 ? 0 : Math.max(50, Math.min(95, trig)),
    compressKeepPercent: Math.max(5, Math.min(90, Math.round(cfg.compressKeepPercent ?? 30))),
    compressRatio: Math.max(2, Math.min(100, Math.round(cfg.compressRatio ?? 4))),
  };
}

/**
 * 通用设置 · 全局配置（直连总插座 `/api/v1/config`，对齐安卓 GLOBAL 基线）：
 * - 按语义拆为 4 组满格分区卡片（对话与模型 2×2、默认挂载资源 2 列、多媒体创作 3 列、上下文压缩与记忆）；
 * - 修改后防抖自动同步当前节点，告别滚到底部手动点保存。
 */
export function GlobalConfigSection() {
  const client = useNodeStore((s) => s.client);
  const [cfg, setCfg] = useState<SessionConfig>({});
  const [models, setModels] = useState<ModelInfo[]>([]);
  const [assistants, setAssistants] = useState<Assistant[]>([]);
  const [presets, setPresets] = useState<TavernPreset[]>([]);
  const [kbs, setKbs] = useState<KnowledgeBase[]>([]);
  const [workEnvs, setWorkEnvs] = useState<WorkEnv[]>([]);
  const [imageProfiles, setImageProfiles] = useState<AdvancedImageProfile[]>([]);
  const [videoProfiles, setVideoProfiles] = useState<VideoProfile[]>([]);
  const [regexGroups, setRegexGroups] = useState<RegexGroupWithCount[]>([]);
  const [syncState, setSyncState] = useState<"idle" | "saving" | "saved">("idle");
  const [error, setError] = useState<string | null>(null);

  const saveTimerRef = useRef<number | null>(null);
  const savedFadeRef = useRef<number | null>(null);

  useEffect(() => {
    return () => {
      if (saveTimerRef.current) window.clearTimeout(saveTimerRef.current);
      if (savedFadeRef.current) window.clearTimeout(savedFadeRef.current);
    };
  }, []);

  useEffect(() => {
    if (!client) return;
    let cancelled = false;
    Promise.all([
      client.getGlobalConfig(),
      client.listModels(),
      client.listAssistants(),
      client.listPresets(),
      client.listKnowledgeBases(),
      client.listWorkEnvs(),
      client.listImageProfiles().catch(() => [] as AdvancedImageProfile[]),
      client.listVideoProfiles().catch(() => [] as VideoProfile[]),
      client.listRegexGroups().catch(() => [] as RegexGroupWithCount[]),
    ])
      .then(([c, m, a, p, k, w, imgs, vids, rgs]) => {
        if (cancelled) return;
        setCfg(c);
        setModels(m);
        setAssistants(a);
        setPresets(p);
        setKbs(k);
        setWorkEnvs(w.filter((env) => env.kind !== "HOST_DIRECT"));
        setImageProfiles(imgs);
        setVideoProfiles(vids);
        setRegexGroups(rgs);
      })
      .catch((e) => !cancelled && setError(String(e)));
    return () => {
      cancelled = true;
    };
  }, [client]);

  const scheduleAutoSave = useCallback(
    (nextCfg: SessionConfig, delayMs = 350) => {
      if (!client) return;
      if (saveTimerRef.current) window.clearTimeout(saveTimerRef.current);
      if (savedFadeRef.current) window.clearTimeout(savedFadeRef.current);
      setSyncState("saving");
      setError(null);
      saveTimerRef.current = window.setTimeout(() => {
        saveTimerRef.current = null;
        void client
          .updateGlobalConfig(normalizeGlobalConfig(nextCfg))
          .then((updated) => {
            setCfg(updated);
            setSyncState("saved");
            savedFadeRef.current = window.setTimeout(() => setSyncState("idle"), 1800);
          })
          .catch((e) => {
            setSyncState("idle");
            setError(e instanceof Error ? e.message : String(e));
          });
      }, delayMs);
    },
    [client],
  );

  function updateField<K extends keyof SessionConfig>(
    key: K,
    value: SessionConfig[K],
    delayMs = 260,
  ) {
    setCfg((prev) => {
      const next = { ...prev, [key]: value };
      scheduleAutoSave(next, delayMs);
      return next;
    });
  }

  if (!client) return <DisconnectedCard />;

  const chatModels = models.filter((m) => m.type === "CHAT");
  const imageModels = models.filter((m) => m.type === "IMAGE");
  const selectedRegexIds = cfg.regexGroupIds ?? [];

  function toggleRegexGroup(id: string) {
    const nextIds = selectedRegexIds.includes(id)
      ? selectedRegexIds.filter((x) => x !== id)
      : [...selectedRegexIds, id];
    updateField("regexGroupIds", nextIds, 220);
  }

  return (
    <div className="flex flex-col gap-5">
      <StatusBanner error={error} />

      <CardGroup
        title="对话与模型"
        titleAction={
          syncState !== "idle" ? (
            <span className="text-[11.5px] text-[var(--mio-text-muted)]">
              {syncState === "saving" ? "正在同步…" : "已自动保存"}
            </span>
          ) : undefined
        }
        bodyClassName="grid grid-cols-1 gap-3.5 sm:grid-cols-2"
      >
        <FieldLabel label="默认聊天模型">
          <select
            value={cfg.chatModelId ?? ""}
            onChange={(e) => updateField("chatModelId", e.target.value)}
            className={FIELD_CLS}
          >
            <option value="">不指定</option>
            {chatModels.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name || m.wireId}
              </option>
            ))}
          </select>
        </FieldLabel>

        <FieldLabel label="压缩模型">
          <select
            value={cfg.compressModelId ?? ""}
            onChange={(e) => updateField("compressModelId", e.target.value)}
            className={FIELD_CLS}
          >
            <option value="">跟随聊天模型</option>
            {chatModels.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name || m.wireId}
              </option>
            ))}
          </select>
        </FieldLabel>

        <FieldLabel label="默认提示预设">
          <select
            value={cfg.presetId ?? ""}
            onChange={(e) => updateField("presetId", e.target.value)}
            className={FIELD_CLS}
          >
            <option value="">默认</option>
            {presets.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name}
              </option>
            ))}
          </select>
        </FieldLabel>

        <FieldLabel label="默认挂载助手">
          <select
            value={cfg.defaultAssistantId ?? ""}
            onChange={(e) => updateField("defaultAssistantId", e.target.value)}
            className={FIELD_CLS}
          >
            <option value="">无（纯 Agent）</option>
            {assistants.map((a) => (
              <option key={a.id} value={a.id}>
                {a.name}
              </option>
            ))}
          </select>
        </FieldLabel>
      </CardGroup>

      <CardGroup title="默认挂载资源" bodyClassName="flex flex-col gap-3.5">
        <div className="grid grid-cols-1 gap-3.5 sm:grid-cols-2">
          <FieldLabel label="默认知识库">
            <select
              value={cfg.knowledgeBaseId ?? ""}
              onChange={(e) => updateField("knowledgeBaseId", e.target.value)}
              className={FIELD_CLS}
            >
              <option value="">未绑定</option>
              {kbs.map((k) => (
                <option key={k.id} value={k.id}>
                  {k.name}
                </option>
              ))}
            </select>
          </FieldLabel>

          <FieldLabel label="默认脚本容器">
            <select
              value={cfg.workenvId ?? ""}
              onChange={(e) => updateField("workenvId", e.target.value)}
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
        </div>

        {regexGroups.length > 0 && (
          <div className="flex flex-col gap-1.5 border-t border-[var(--mio-hairline)] pt-3">
            <span className="text-[12px] font-medium text-[var(--mio-text)]/80">
              默认显示正则分组（已选 {selectedRegexIds.length}）
            </span>
            <div className="flex flex-wrap gap-1.5">
              {regexGroups.map((g) => {
                const active = selectedRegexIds.includes(g.id);
                return (
                  <button
                    key={g.id}
                    type="button"
                    onClick={() => toggleRegexGroup(g.id)}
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

      <CardGroup
        title="多媒体创作"
        bodyClassName="grid grid-cols-1 gap-3.5 sm:grid-cols-3"
      >
        <FieldLabel label="默认生图模型">
          <select
            value={cfg.imageModelId ?? ""}
            onChange={(e) => updateField("imageModelId", e.target.value)}
            className={FIELD_CLS}
          >
            <option value="">未绑定</option>
            {imageModels.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name || m.wireId}
              </option>
            ))}
          </select>
        </FieldLabel>

        <FieldLabel label="默认高级图片配置">
          <select
            value={cfg.advancedImageProfileId ?? ""}
            onChange={(e) => updateField("advancedImageProfileId", e.target.value)}
            className={FIELD_CLS}
          >
            <option value="">未绑定</option>
            {imageProfiles.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name || p.wireId}
              </option>
            ))}
          </select>
        </FieldLabel>

        <FieldLabel label="默认视频生成配置">
          <select
            value={cfg.videoProfileId ?? ""}
            onChange={(e) => updateField("videoProfileId", e.target.value)}
            className={FIELD_CLS}
          >
            <option value="">未绑定</option>
            {videoProfiles.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name || p.wireId}
              </option>
            ))}
          </select>
        </FieldLabel>
      </CardGroup>

      <CardGroup title="上下文压缩与记忆" bodyClassName="flex flex-col gap-3.5">
        <div className="grid grid-cols-2 gap-3.5 sm:grid-cols-4">
          <FieldLabel label="预压缩阈值 (%)" hint="0 关闭，范围 30–90">
            <input
              type="number"
              min={0}
              max={90}
              step={5}
              value={cfg.compressPrecompactPercent ?? 50}
              onChange={(e) =>
                updateField("compressPrecompactPercent", Number(e.target.value) || 0, 500)
              }
              className={FIELD_CLS}
            />
          </FieldLabel>
          <FieldLabel label="触顶压缩 (%)" hint="0 关闭，范围 50–95">
            <input
              type="number"
              min={0}
              max={95}
              step={5}
              value={cfg.compressTriggerPercent ?? 75}
              onChange={(e) =>
                updateField("compressTriggerPercent", Number(e.target.value) || 0, 500)
              }
              className={FIELD_CLS}
            />
          </FieldLabel>
          <FieldLabel label="保留比例 (%)" hint="范围 5–90">
            <input
              type="number"
              min={5}
              max={90}
              step={5}
              value={cfg.compressKeepPercent ?? 30}
              onChange={(e) =>
                updateField("compressKeepPercent", Number(e.target.value) || 30, 500)
              }
              className={FIELD_CLS}
            />
          </FieldLabel>
          <FieldLabel label="压缩比" hint="N:1，范围 2–100">
            <input
              type="number"
              min={2}
              max={100}
              value={cfg.compressRatio ?? 4}
              onChange={(e) => updateField("compressRatio", Number(e.target.value) || 4, 500)}
              className={FIELD_CLS}
            />
          </FieldLabel>
        </div>

        <div className="divide-y divide-[var(--mio-hairline)] border-t border-[var(--mio-hairline)] pt-1">
          <SwitchRow
            label="启用显示正则"
            checked={cfg.regexEnabled ?? true}
            onChange={(v) => updateField("regexEnabled", v, 150)}
          />
          <SwitchRow
            label="每轮自动提取记忆"
            checked={cfg.memoryAutoExtract ?? false}
            onChange={(v) => updateField("memoryAutoExtract", v, 150)}
          />
        </div>
      </CardGroup>
    </div>
  );
}
