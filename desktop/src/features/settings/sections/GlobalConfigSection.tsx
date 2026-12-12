import { useEffect, useState } from "react";
import type {
  AdvancedImageProfile,
  KnowledgeBase,
  RegexGroupWithCount,
  TavernPreset,
  VideoProfile,
  WorkEnv,
} from "@/api/configTypes";
import type { Assistant, ModelInfo, SessionConfig } from "@/api/types";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { useNodeStore } from "@/store/nodeStore";
import { usePreferencesStore, type StartupPage } from "@/store/preferencesStore";
import { FIELD_CLS, FieldLabel, PRIMARY_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";

const STARTUP_PAGE_OPTIONS: readonly SegmentedOption<StartupPage>[] = [
  { value: "chat", label: "主聊天" },
  { value: "home", label: "主页" },
];

/**
 * 设置分区：全局配置（直连总插座 `/api/v1/config`，对齐安卓二层配置 GLOBAL 基线）。
 */
export function GlobalConfigSection() {
  const client = useNodeStore((s) => s.client);
  const prefs = usePreferencesStore();
  const [cfg, setCfg] = useState<SessionConfig>({});
  const [models, setModels] = useState<ModelInfo[]>([]);
  const [assistants, setAssistants] = useState<Assistant[]>([]);
  const [presets, setPresets] = useState<TavernPreset[]>([]);
  const [kbs, setKbs] = useState<KnowledgeBase[]>([]);
  const [workEnvs, setWorkEnvs] = useState<WorkEnv[]>([]);
  const [imageProfiles, setImageProfiles] = useState<AdvancedImageProfile[]>([]);
  const [videoProfiles, setVideoProfiles] = useState<VideoProfile[]>([]);
  const [regexGroups, setRegexGroups] = useState<RegexGroupWithCount[]>([]);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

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

  const startupCard = (
    <CardGroup title="桌面启动逻辑" bodyClassName="flex flex-col gap-3.5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <span className="text-[13px] text-[var(--mio-text)]">启动默认打开页面</span>
        <SegmentedPill
          value={prefs.startupPage}
          options={STARTUP_PAGE_OPTIONS}
          onChange={(v) => prefs.update("startupPage", v)}
          size="sm"
        />
      </div>
      <div className="flex items-center justify-between gap-3">
        <span className="text-[13px] text-[var(--mio-text)]">启动时自动连接上次节点</span>
        <TactileSwitch
          checked={prefs.autoReconnectLastNode}
          onChange={(v) => prefs.update("autoReconnectLastNode", v)}
          label="启动时自动连接上次节点"
        />
      </div>
    </CardGroup>
  );

  if (!client) {
    return (
      <div className="flex flex-col gap-4">
        {startupCard}
        <DisconnectedCard />
      </div>
    );
  }

  const chatModels = models.filter((m) => m.type === "CHAT");
  const imageModels = models.filter((m) => m.type === "IMAGE");

  const selectedRegexIds = cfg.regexGroupIds ?? [];

  function toggleRegexGroup(id: string) {
    const next = selectedRegexIds.includes(id)
      ? selectedRegexIds.filter((x) => x !== id)
      : [...selectedRegexIds, id];
    setCfg((c) => ({ ...c, regexGroupIds: next }));
  }

  async function handleSave() {
    if (!client) return;
    setSaving(true);
    setError(null);
    setNotice(null);
    try {
      const pre = Math.round(cfg.compressPrecompactPercent ?? 50);
      const trig = Math.round(cfg.compressTriggerPercent ?? 75);
      const normalized: SessionConfig = {
        ...cfg,
        compressPrecompactPercent: pre === 0 ? 0 : Math.max(30, Math.min(90, pre)),
        compressTriggerPercent: trig === 0 ? 0 : Math.max(50, Math.min(95, trig)),
        compressKeepPercent: Math.max(5, Math.min(90, Math.round(cfg.compressKeepPercent ?? 30))),
        compressRatio: Math.max(2, Math.min(100, Math.round(cfg.compressRatio ?? 4))),
      };
      const updated = await client.updateGlobalConfig(normalized);
      setCfg(updated);
      setNotice("全局配置已同步到当前节点");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      {startupCard}
      <StatusBanner error={error} notice={notice} />

      <CardGroup title="默认模型与挂载基线" bodyClassName="flex flex-col gap-3.5">
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <FieldLabel label="默认聊天模型">
            <select
              value={cfg.chatModelId ?? ""}
              onChange={(e) => setCfg((c) => ({ ...c, chatModelId: e.target.value }))}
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
              onChange={(e) => setCfg((c) => ({ ...c, compressModelId: e.target.value }))}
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

          <FieldLabel label="默认生图模型">
            <select
              value={cfg.imageModelId ?? ""}
              onChange={(e) => setCfg((c) => ({ ...c, imageModelId: e.target.value }))}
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

          <FieldLabel label="默认挂载角色卡">
            <select
              value={cfg.defaultAssistantId ?? ""}
              onChange={(e) => setCfg((c) => ({ ...c, defaultAssistantId: e.target.value }))}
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

          <FieldLabel label="默认提示预设">
            <select
              value={cfg.presetId ?? ""}
              onChange={(e) => setCfg((c) => ({ ...c, presetId: e.target.value }))}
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

          <FieldLabel label="默认知识库">
            <select
              value={cfg.knowledgeBaseId ?? ""}
              onChange={(e) => setCfg((c) => ({ ...c, knowledgeBaseId: e.target.value }))}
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
              onChange={(e) => setCfg((c) => ({ ...c, workenvId: e.target.value }))}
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

          <FieldLabel label="默认高级图片配置">
            <select
              value={cfg.advancedImageProfileId ?? ""}
              onChange={(e) => setCfg((c) => ({ ...c, advancedImageProfileId: e.target.value }))}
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
              onChange={(e) => setCfg((c) => ({ ...c, videoProfileId: e.target.value }))}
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
        </div>

        {regexGroups.length > 0 && (
          <div className="flex flex-col gap-1.5 pt-1">
            <span className="text-[12px] text-[var(--mio-text-muted)]">
              默认挂载显示正则分组（已选 {selectedRegexIds.length}）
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

      <CardGroup title="上下文压缩与记忆开关" bodyClassName="flex flex-col gap-3.5">
        <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
          <FieldLabel label="预压缩比例 (%, 0=关, 30-90)">
            <input
              type="number"
              min={0}
              max={90}
              step={5}
              value={cfg.compressPrecompactPercent ?? 50}
              onChange={(e) =>
                setCfg((c) => ({ ...c, compressPrecompactPercent: Number(e.target.value) || 0 }))
              }
              className={FIELD_CLS}
            />
          </FieldLabel>
          <FieldLabel label="触顶压缩 (%, 0=关, 50-95)">
            <input
              type="number"
              min={0}
              max={95}
              step={5}
              value={cfg.compressTriggerPercent ?? 75}
              onChange={(e) =>
                setCfg((c) => ({ ...c, compressTriggerPercent: Number(e.target.value) || 0 }))
              }
              className={FIELD_CLS}
            />
          </FieldLabel>
          <FieldLabel label="保留比例 (%)">
            <input
              type="number"
              min={5}
              max={90}
              step={5}
              value={cfg.compressKeepPercent ?? 30}
              onChange={(e) =>
                setCfg((c) => ({ ...c, compressKeepPercent: Number(e.target.value) || 30 }))
              }
              className={FIELD_CLS}
            />
          </FieldLabel>
          <FieldLabel label="压缩比 (N:1)">
            <input
              type="number"
              min={2}
              max={100}
              value={cfg.compressRatio ?? 4}
              onChange={(e) =>
                setCfg((c) => ({ ...c, compressRatio: Number(e.target.value) || 4 }))
              }
              className={FIELD_CLS}
            />
          </FieldLabel>
        </div>

        <div className="flex flex-col gap-2.5 pt-1">
          <div className="flex items-center justify-between">
            <span className="text-[13px] text-[var(--mio-text)]">启用显示正则</span>
            <TactileSwitch
              checked={cfg.regexEnabled ?? true}
              onChange={(v) => setCfg((c) => ({ ...c, regexEnabled: v }))}
              label="启用显示正则"
            />
          </div>
          <div className="flex items-center justify-between">
            <span className="text-[13px] text-[var(--mio-text)]">每轮自动提取记忆</span>
            <TactileSwitch
              checked={cfg.memoryAutoExtract ?? false}
              onChange={(v) => setCfg((c) => ({ ...c, memoryAutoExtract: v }))}
              label="每轮自动提取记忆"
            />
          </div>
        </div>

        <div className="flex justify-end pt-1">
          <button type="button" disabled={saving} onClick={() => void handleSave()} className={PRIMARY_BTN_CLS}>
            <span>{saving ? "保存中…" : "保存全局配置"}</span>
          </button>
        </div>
      </CardGroup>
    </div>
  );
}
