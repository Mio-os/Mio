import { useCallback, useEffect, useRef, useState } from "react";
import { formatSandboxBackendLabel, hasNodeCapability } from "@/api/capabilities";
import type {
  AdvancedImageProfile,
  KnowledgeBase,
  RegexGroupWithCount,
  RegexScript,
  TavernPreset,
  VideoProfile,
  WorkEnv,
} from "@/api/configTypes";
import type { Assistant, ModelInfo, SessionConfig } from "@/api/types";
import {
  Badge,
  CardGroup,
  FieldLabel,
  StatusBanner,
  SwitchRow,
  Select,
  TextInput,
} from "@/designsystem";
import { DisconnectedCard, UNGROUPED_REGEX_GROUP_ID } from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";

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
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const [cfg, setCfg] = useState<SessionConfig>({});
  const [models, setModels] = useState<ModelInfo[]>([]);
  const [assistants, setAssistants] = useState<Assistant[]>([]);
  const [presets, setPresets] = useState<TavernPreset[]>([]);
  const [kbs, setKbs] = useState<KnowledgeBase[]>([]);
  const [workEnvs, setWorkEnvs] = useState<WorkEnv[]>([]);
  const [imageProfiles, setImageProfiles] = useState<AdvancedImageProfile[]>([]);
  const [videoProfiles, setVideoProfiles] = useState<VideoProfile[]>([]);
  const [regexGroups, setRegexGroups] = useState<RegexGroupWithCount[]>([]);
  const [ungroupedRegexCount, setUngroupedRegexCount] = useState(0);
  const [syncState, setSyncState] = useState<"idle" | "saving" | "saved">("idle");
  const [error, setError] = useState<string | null>(null);

  const [cfgLoaded, setCfgLoaded] = useState(false);
  const scopeRev = usePageCacheStore(
    (s) =>
      (s.scopeRevisions.config ?? 0) +
      (s.scopeRevisions.models ?? 0) +
      (s.scopeRevisions.assistants ?? 0) +
      (s.scopeRevisions.presets ?? 0) +
      (s.scopeRevisions.knowledge ?? 0) +
      (s.scopeRevisions.workenv ?? 0) +
      (s.scopeRevisions.regex ?? 0) +
      (s.scopeRevisions.image_gen ?? 0) +
      (s.scopeRevisions.video_gen ?? 0) +
      (s.scopeRevisions.all ?? 0),
  );
  const saveTimerRef = useRef<number | null>(null);
  const savedFadeRef = useRef<number | null>(null);
  const syncStateRef = useRef(syncState);
  syncStateRef.current = syncState;
  const loadedClientRef = useRef(client);

  useEffect(() => {
    return () => {
      if (saveTimerRef.current) window.clearTimeout(saveTimerRef.current);
      if (savedFadeRef.current) window.clearTimeout(savedFadeRef.current);
    };
  }, []);

  useEffect(() => {
    if (!client) {
      setCfgLoaded(false);
      return;
    }
    let cancelled = false;
    Promise.all([
      client.getGlobalConfig(),
      client.listModels().catch(() => [] as ModelInfo[]),
      client.listAssistants().catch(() => [] as Assistant[]),
      client.listPresets().catch(() => [] as TavernPreset[]),
      client.listKnowledgeBases().catch(() => [] as KnowledgeBase[]),
      client.listWorkEnvs().catch(() => [] as WorkEnv[]),
      client.listImageProfiles().catch(() => [] as AdvancedImageProfile[]),
      client.listVideoProfiles().catch(() => [] as VideoProfile[]),
      client.listRegexGroups().catch(() => [] as RegexGroupWithCount[]),
      typeof client.listRegexScripts === "function"
        ? client.listRegexScripts().catch(() => [] as RegexScript[])
        : Promise.resolve([] as RegexScript[]),
    ])
      .then(([c, m, a, p, k, w, imgs, vids, rgs, rxScripts]) => {
        if (cancelled) return;
        const clientChanged = loadedClientRef.current !== client;
        loadedClientRef.current = client;
        const editingInFlight =
          !clientChanged && (saveTimerRef.current !== null || syncStateRef.current === "saving");
        if (!editingInFlight) {
          setCfg(c);
        }
        setCfgLoaded(true);
        setError(null);
        setModels(m);
        setAssistants(a);
        setPresets(p);
        setKbs(k);
        setWorkEnvs(w.filter((env) => env.kind !== "HOST_DIRECT"));
        setImageProfiles(imgs);
        setVideoProfiles(vids);
        setRegexGroups(rgs);
        setUngroupedRegexCount(
          rxScripts.filter((s) => !s.groupId && !s.ownerAssistantId).length,
        );
      })
      .catch((e) => {
        if (cancelled) return;
        setCfgLoaded(false);
        setError(String(e));
      });
    return () => {
      cancelled = true;
    };
  }, [client, scopeRev]);

  const scheduleAutoSave = useCallback(
    (nextCfg: SessionConfig, delayMs = 350) => {
      if (!client || !cfgLoaded) return;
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
            useChatStore.setState({ globalConfig: updated });
            usePageCacheStore.getState().bumpScope("config");
            setSyncState("saved");
            savedFadeRef.current = window.setTimeout(() => setSyncState("idle"), 1800);
          })
          .catch((e) => {
            setSyncState("idle");
            setError(e instanceof Error ? e.message : String(e));
          });
      }, delayMs);
    },
    [client, cfgLoaded],
  );

  function updateField<K extends keyof SessionConfig>(
    key: K,
    value: SessionConfig[K],
    delayMs = 260,
  ) {
    if (!cfgLoaded) return;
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
  const hasSandboxCap = hasNodeCapability(serverInfo, "sandbox");
  const sandboxBackendLabel = formatSandboxBackendLabel(serverInfo?.sandboxBackend);
  const sandboxReady = Boolean(serverInfo?.sandboxReady);
  const strictSandboxOn = cfg.sandboxMode === "strict";
  const showSandboxControls =
    hasSandboxCap || Boolean(serverInfo?.sandboxBackend) || strictSandboxOn;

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
          <Select
            value={cfg.chatModelId ?? ""}
            onChange={(e) => updateField("chatModelId", e.target.value)}
          >
            <option value="">不指定</option>
            {chatModels.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name || m.wireId}
              </option>
            ))}
          </Select>
        </FieldLabel>

        <FieldLabel label="压缩模型">
          <Select
            value={cfg.compressModelId ?? ""}
            onChange={(e) => updateField("compressModelId", e.target.value)}
          >
            <option value="">跟随聊天模型</option>
            {chatModels.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name || m.wireId}
              </option>
            ))}
          </Select>
        </FieldLabel>

        <FieldLabel label="默认提示预设">
          <Select
            value={cfg.presetId ?? ""}
            onChange={(e) => updateField("presetId", e.target.value)}
          >
            <option value="">默认</option>
            {presets.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name}
              </option>
            ))}
          </Select>
        </FieldLabel>

        <FieldLabel label="默认挂载助手">
          <Select
            value={cfg.defaultAssistantId ?? ""}
            onChange={(e) => updateField("defaultAssistantId", e.target.value)}
          >
            <option value="">无（纯 Agent）</option>
            {assistants.map((a) => (
              <option key={a.id} value={a.id}>
                {a.name}
              </option>
            ))}
          </Select>
        </FieldLabel>
      </CardGroup>

      <CardGroup title="默认挂载资源" bodyClassName="flex flex-col gap-3.5">
        <div className="grid grid-cols-1 gap-3.5 sm:grid-cols-2">
          <FieldLabel label="默认知识库">
            <Select
              value={cfg.knowledgeBaseId ?? ""}
              onChange={(e) => updateField("knowledgeBaseId", e.target.value)}
            >
              <option value="">未绑定</option>
              {kbs.map((k) => (
                <option key={k.id} value={k.id}>
                  {k.name}
                </option>
              ))}
            </Select>
          </FieldLabel>

          <FieldLabel label="默认脚本容器">
            <Select
              value={cfg.workenvId ?? ""}
              onChange={(e) => updateField("workenvId", e.target.value)}
            >
              <option value="">宿主机原生环境</option>
              {workEnvs.map((w) => (
                <option key={w.id} value={w.id}>
                  {w.name}
                </option>
              ))}
            </Select>
          </FieldLabel>
        </div>

        <div className="flex flex-col gap-1.5 border-t border-[var(--mio-hairline)] pt-3">
          <span className="text-[12px] font-medium text-[var(--mio-text)]/80">
            默认显示正则分组（已选 {selectedRegexIds.length}）
          </span>
          <div className="flex flex-wrap gap-1.5">
            {(() => {
              const ungroupedActive = selectedRegexIds.includes(UNGROUPED_REGEX_GROUP_ID);
              return (
                <button
                  type="button"
                  aria-pressed={ungroupedActive}
                  onClick={() => toggleRegexGroup(UNGROUPED_REGEX_GROUP_ID)}
                  className={`mio-tactile cursor-pointer rounded-full border px-2.5 py-1 text-[12px] ${
                    ungroupedActive
                      ? "border-[var(--mio-accent)]/60 bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                      : "border-[var(--mio-border)] bg-[var(--mio-surface-container)]/40 text-[var(--mio-text-muted)]"
                  }`}
                >
                  未分组 ({ungroupedRegexCount})
                </button>
              );
            })()}
            {regexGroups.map((g) => {
              const active = selectedRegexIds.includes(g.id);
              return (
                <button
                  key={g.id}
                  type="button"
                  aria-pressed={active}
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
      </CardGroup>

      <CardGroup
        title="多媒体创作"
        bodyClassName="grid grid-cols-1 gap-3.5 sm:grid-cols-3"
      >
        <FieldLabel label="默认生图模型">
          <Select
            value={cfg.imageModelId ?? ""}
            onChange={(e) => updateField("imageModelId", e.target.value)}
          >
            <option value="">未绑定</option>
            {imageModels.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name || m.wireId}
              </option>
            ))}
          </Select>
        </FieldLabel>

        <FieldLabel label="默认高级图片配置">
          <Select
            value={cfg.advancedImageProfileId ?? ""}
            onChange={(e) => updateField("advancedImageProfileId", e.target.value)}
          >
            <option value="">未绑定</option>
            {imageProfiles.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name || p.wireId}
              </option>
            ))}
          </Select>
        </FieldLabel>

        <FieldLabel label="默认视频生成配置">
          <Select
            value={cfg.videoProfileId ?? ""}
            onChange={(e) => updateField("videoProfileId", e.target.value)}
          >
            <option value="">未绑定</option>
            {videoProfiles.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name || p.wireId}
              </option>
            ))}
          </Select>
        </FieldLabel>
      </CardGroup>

      <CardGroup title="上下文压缩与记忆" bodyClassName="flex flex-col gap-3.5">
        <div className="grid grid-cols-2 gap-3.5 sm:grid-cols-4">
          <FieldLabel label="预压缩阈值 (%)" hint="0 关闭，30–90，基于模型上下文窗口（未填默认 162K）">
            <TextInput
              type="number"
              min={0}
              max={90}
              step={5}
              value={cfg.compressPrecompactPercent ?? 50}
              onChange={(e) =>
                updateField("compressPrecompactPercent", Number(e.target.value) || 0, 500)
              }
            />
          </FieldLabel>
          <FieldLabel label="触顶压缩 (%)" hint="0 关闭，50–95，基于模型上下文窗口（未填默认 162K）">
            <TextInput
              type="number"
              min={0}
              max={95}
              step={5}
              value={cfg.compressTriggerPercent ?? 75}
              onChange={(e) =>
                updateField("compressTriggerPercent", Number(e.target.value) || 0, 500)
              }
            />
          </FieldLabel>
          <FieldLabel label="保留比例 (%)" hint="范围 5–90">
            <TextInput
              type="number"
              min={5}
              max={90}
              step={5}
              value={cfg.compressKeepPercent ?? 30}
              onChange={(e) =>
                updateField("compressKeepPercent", Number(e.target.value) || 30, 500)
              }
            />
          </FieldLabel>
          <FieldLabel label="压缩比" hint="N:1，范围 2–100">
            <TextInput
              type="number"
              min={2}
              max={100}
              value={cfg.compressRatio ?? 4}
              onChange={(e) => updateField("compressRatio", Number(e.target.value) || 4, 500)}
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

      <CardGroup
        title="安全沙箱与代码快照"
        titleAction={
          showSandboxControls ? (
            <Badge tone={sandboxReady ? "success" : "warning"} size="sm">
              {sandboxBackendLabel} · {sandboxReady ? "就绪" : "未就绪"}
            </Badge>
          ) : undefined
        }
        bodyClassName="flex flex-col gap-3"
      >
        <div className="divide-y divide-[var(--mio-hairline)]">
          {showSandboxControls && (
            <>
              <SwitchRow
                label="严格 OS 沙箱（Strict）"
                description={
                  hasSandboxCap || Boolean(serverInfo?.sandboxBackend)
                    ? `文件工具锁死工作区根目录，Shell 强制经由 ${sandboxBackendLabel} 隔离执行且绝不降级裸跑`
                    : "当前节点未声明 OS 沙箱能力，仅支持关闭以回退宿主机模式"
                }
                checked={strictSandboxOn}
                disabled={!hasSandboxCap && !serverInfo?.sandboxBackend && !strictSandboxOn}
                onChange={(v) => {
                  if (v && !hasSandboxCap && !serverInfo?.sandboxBackend) return;
                  updateField("sandboxMode", v ? "strict" : "off", 150);
                }}
              />
              {strictSandboxOn && (
                <SwitchRow
                  label="沙箱内允许联网"
                  description="关闭后将在支持的系统沙箱（如 AppContainer / Bubblewrap）中断开子进程网络访问"
                  checked={cfg.sandboxNetwork !== "deny"}
                  onChange={(v) => updateField("sandboxNetwork", v ? "inherit" : "deny", 150)}
                />
              )}
            </>
          )}
          <SwitchRow
            label="回合自动代码快照（Shadow-Git）"
            description="AI 修改工作区文件前自动拍摄轻量快照以便一键回滚（自动跳过 >5 MiB 大文件，单工作区保留 30 条）"
            checked={cfg.autoCheckpoints ?? false}
            onChange={(v) => updateField("autoCheckpoints", v, 150)}
          />
        </div>
        {showSandboxControls && strictSandboxOn && !sandboxReady && (
          <div className="rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-[12px] text-[var(--mio-danger)]">
            当前节点的 OS 沙箱底座（{sandboxBackendLabel}）尚未就绪；严格模式下将按 Fail-Closed 原则直接拒绝执行 Shell 命令。
          </div>
        )}
      </CardGroup>
    </div>
  );
}
