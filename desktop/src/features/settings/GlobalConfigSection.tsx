import { useCallback, useEffect, useRef, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import type {
  AdvancedImageProfile,
  Container,
  KnowledgeBase,
  RegexGroupWithCount,
  RegexScript,
  TavernPreset,
  VideoProfile,
} from "@/api/configTypes";
import type { Assistant, ModelInfo, SessionConfig } from "@/api/types";
import { CardGroup, ChoiceChip, Select, SettingRow, StatusBanner, SwitchRow } from "@/designsystem";
import {
  buildPresetSelectOptions,
  DisconnectedCard,
  ModelSelect,
  resolveEffectivePresetId,
  UNGROUPED_REGEX_GROUP_ID,
  useClientScope,
  type ClientRunScope,
} from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { GlobalConfigRuntimeCards } from "./GlobalConfigRuntimeCards";

function normalizeGlobalConfig(cfg: SessionConfig): SessionConfig {
  const pre = Math.round(cfg.compressPrecompactPercent ?? 50);
  const trig = Math.round(cfg.compressTriggerPercent ?? 75);
  return {
    ...cfg,
    presetId: resolveEffectivePresetId(cfg.presetId),
    compressPrecompactPercent: pre === 0 ? 0 : Math.max(30, Math.min(90, pre)),
    compressTriggerPercent: trig === 0 ? 0 : Math.max(50, Math.min(95, trig)),
    compressKeepPercent: Math.max(5, Math.min(90, Math.round(cfg.compressKeepPercent ?? 30))),
    compressRatio: Math.max(2, Math.min(100, Math.round(cfg.compressRatio ?? 4))),
  };
}

function readGlobalConfigScopeRev(revs: Record<string, number>): number {
  return (
    (revs.config ?? 0) +
    (revs.models ?? 0) +
    (revs.assistants ?? 0) +
    (revs.presets ?? 0) +
    (revs.knowledge ?? 0) +
    (revs.containers ?? 0) +
    (revs.regex ?? 0) +
    (revs.image_gen ?? 0) +
    (revs.video_gen ?? 0) +
    (revs.all ?? 0)
  );
}

/**
 * 通用设置 · 全局配置（直连总插座 `/api/v1/config`，对齐安卓 GLOBAL 基线）：
 * - 按语义拆为 4 组横向设置卡片：默认对话基线、上下文压缩、默认挂载资源与多媒体、安全沙箱与代码快照；
 * - 记忆提取策略统一收归「记忆」页（`MemoryExtractPolicyCard`），避免重复配置打架；
 * - 修改后防抖自动同步当前节点。
 */
export function GlobalConfigSection() {
  const client = useNodeStore((s) => s.client);
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const hasLinuxContainer = hasNodeCapability(serverInfo, "linux_container");
  const [cfg, setCfg] = useState<SessionConfig>({});
  const [models, setModels] = useState<ModelInfo[]>([]);
  const [assistants, setAssistants] = useState<Assistant[]>([]);
  const [presets, setPresets] = useState<TavernPreset[]>([]);
  const [kbs, setKbs] = useState<KnowledgeBase[]>([]);
  const [containers, setContainers] = useState<Container[]>([]);
  const [imageProfiles, setImageProfiles] = useState<AdvancedImageProfile[]>([]);
  const [videoProfiles, setVideoProfiles] = useState<VideoProfile[]>([]);
  const [regexGroups, setRegexGroups] = useState<RegexGroupWithCount[]>([]);
  const [ungroupedRegexCount, setUngroupedRegexCount] = useState(0);
  const [syncState, setSyncState] = useState<"idle" | "saving" | "saved">("idle");
  const [error, setError] = useState<string | null>(null);

  const [cfgLoaded, setCfgLoaded] = useState(false);
  const scopeRev = usePageCacheStore((s) => readGlobalConfigScopeRev(s.scopeRevisions));
  const scope = useClientScope(client);
  const saveTimerRef = useRef<number | null>(null);
  const savedFadeRef = useRef<number | null>(null);
  const syncStateRef = useRef(syncState);
  syncStateRef.current = syncState;
  const cfgRef = useRef(cfg);
  cfgRef.current = cfg;
  const loadedClientRef = useRef(client);
  const loadedHasLinuxContainerRef = useRef(hasLinuxContainer);
  const ignoredScopeRevRef = useRef<number | null>(null);
  const pendingSaveRef = useRef<{
    run: ClientRunScope<NonNullable<typeof client>>;
    cfg: SessionConfig;
  } | null>(null);

  useEffect(() => {
    return () => {
      if (saveTimerRef.current) {
        window.clearTimeout(saveTimerRef.current);
        saveTimerRef.current = null;
        const pending = pendingSaveRef.current;
        pendingSaveRef.current = null;
        if (pending) {
          pending.run.apply(() => {
            void pending.run.client
              .updateGlobalConfig(normalizeGlobalConfig(pending.cfg))
              .then((updated) => {
                if (useNodeStore.getState().client === pending.run.client) {
                  useChatStore.setState({ globalConfig: updated });
                  usePageCacheStore.getState().bumpScope("config");
                }
              })
              .catch((err) => {
                console.warn("[GlobalConfigSection] flush pending config on unmount failed:", err);
              });
          });
        }
      }
      if (savedFadeRef.current) {
        window.clearTimeout(savedFadeRef.current);
        savedFadeRef.current = null;
      }
    };
  }, []);

  useEffect(() => {
    if (saveTimerRef.current) {
      window.clearTimeout(saveTimerRef.current);
      saveTimerRef.current = null;
    }
    if (savedFadeRef.current) {
      window.clearTimeout(savedFadeRef.current);
      savedFadeRef.current = null;
    }
    pendingSaveRef.current = null;
    ignoredScopeRevRef.current = null;
    scope.invalidateChannel("load");
    scope.invalidateChannel("save");
    setCfgLoaded(false);
    setCfg({});
    cfgRef.current = {};
    setModels([]);
    setAssistants([]);
    setPresets([]);
    setKbs([]);
    setContainers([]);
    setImageProfiles([]);
    setVideoProfiles([]);
    setRegexGroups([]);
    setUngroupedRegexCount(0);
    setSyncState("idle");
    setError(null);
  }, [client, scope]);

  useEffect(() => {
    if (!client) {
      setCfgLoaded(false);
      return;
    }
    if (!hasLinuxContainer) {
      setContainers([]);
    }
    if (
      loadedClientRef.current === client &&
      loadedHasLinuxContainerRef.current === hasLinuxContainer &&
      ignoredScopeRevRef.current === scopeRev
    ) {
      ignoredScopeRevRef.current = null;
      return;
    }
    const run = scope.beginChannel("load");
    if (!run) return;
    void Promise.allSettled([
      run.client.getGlobalConfig(),
      run.client.listModels(),
      run.client.listAssistants(),
      run.client.listPresets(),
      run.client.listKnowledgeBases(),
      hasLinuxContainer ? run.client.listContainers() : Promise.resolve([] as Container[]),
      run.client.listImageProfiles(),
      run.client.listVideoProfiles(),
      run.client.listRegexGroups(),
      typeof run.client.listRegexScripts === "function"
        ? run.client.listRegexScripts()
        : Promise.resolve([] as RegexScript[]),
    ]).then(([cRes, mRes, aRes, pRes, kRes, wRes, imgsRes, vidsRes, rgsRes, rxRes]) => {
      run.apply(() => {
        if (cRes.status === "rejected") {
          setCfgLoaded(false);
          setError(cRes.reason instanceof Error ? cRes.reason.message : String(cRes.reason));
          return;
        }
        const clientChanged = loadedClientRef.current !== run.client;
        loadedClientRef.current = run.client;
        loadedHasLinuxContainerRef.current = hasLinuxContainer;
        const editingInFlight =
          !clientChanged && (saveTimerRef.current !== null || syncStateRef.current === "saving");
        if (!editingInFlight) {
          cfgRef.current = cRes.value;
          setCfg(cRes.value);
        }
        setCfgLoaded(true);

        const metaErrors: string[] = [];
        const take = <T,>(res: PromiseSettledResult<T>, label: string, fallback: T): T => {
          if (res.status === "fulfilled") return res.value;
          metaErrors.push(
            `${label}：${res.reason instanceof Error ? res.reason.message : String(res.reason)}`,
          );
          return fallback;
        };
        setModels(take(mRes, "模型列表", [] as ModelInfo[]));
        setAssistants(take(aRes, "助手列表", [] as Assistant[]));
        setPresets(take(pRes, "提示预设", [] as TavernPreset[]));
        setKbs(take(kRes, "知识库", [] as KnowledgeBase[]));
        setContainers(
          hasLinuxContainer ? take(wRes, "Linux 容器", [] as Container[]) : [],
        );
        setImageProfiles(take(imgsRes, "图像渠道", [] as AdvancedImageProfile[]));
        setVideoProfiles(take(vidsRes, "视频渠道", [] as VideoProfile[]));
        setRegexGroups(take(rgsRes, "正则分组", [] as RegexGroupWithCount[]));
        const rxScripts = take(rxRes, "显示正则", [] as RegexScript[]);
        setUngroupedRegexCount(
          rxScripts.filter((s) => !s.groupId && !s.ownerAssistantId).length,
        );
        setError(metaErrors.length > 0 ? `部分选项加载失败（${metaErrors.join("；")}）` : null);
      });
    });
    return () => {
      scope.invalidateChannel("load");
    };
  }, [client, hasLinuxContainer, scopeRev, scope]);

  const scheduleAutoSave = useCallback(
    (nextCfg: SessionConfig, delayMs = 350) => {
      if (!cfgLoaded) return;
      const run = scope.beginChannel("save");
      if (!run) return;
      if (saveTimerRef.current) window.clearTimeout(saveTimerRef.current);
      if (savedFadeRef.current) window.clearTimeout(savedFadeRef.current);
      pendingSaveRef.current = { run, cfg: nextCfg };
      setSyncState("saving");
      setError(null);
      saveTimerRef.current = window.setTimeout(() => {
        saveTimerRef.current = null;
        run.apply(() => {
          pendingSaveRef.current = null;
          void run.client
            .updateGlobalConfig(normalizeGlobalConfig(nextCfg))
            .then((updated) => {
              run.apply(() => {
                cfgRef.current = updated;
                setCfg(updated);
                useChatStore.setState({ globalConfig: updated });
                usePageCacheStore.getState().bumpScope("config");
                ignoredScopeRevRef.current = readGlobalConfigScopeRev(
                  usePageCacheStore.getState().scopeRevisions,
                );
                setSyncState("saved");
                savedFadeRef.current = window.setTimeout(() => {
                  run.apply(() => setSyncState("idle"));
                }, 1800);
              });
            })
            .catch((e) => {
              run.apply(() => {
                setSyncState("idle");
                setError(e instanceof Error ? e.message : String(e));
              });
            });
        });
      }, delayMs);
    },
    [cfgLoaded, scope],
  );

  function updateField<K extends keyof SessionConfig>(
    key: K,
    value: SessionConfig[K],
    delayMs = 260,
  ) {
    if (!cfgLoaded) return;
    const next = { ...cfgRef.current, [key]: value };
    cfgRef.current = next;
    setCfg(next);
    scheduleAutoSave(next, delayMs);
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
      <StatusBanner error={error} onDismiss={() => setError(null)} />

      <div className="flex flex-wrap items-center justify-between gap-2 px-1 text-mio-sm text-[var(--mio-text-muted)]">
        <span>
          以下配置作为新建工作区与会话的默认基线，不影响已创建的历史会话；记忆自动提取策略位于「记忆」页。
        </span>
        {syncState !== "idle" && (
          <span className="shrink-0 rounded-mio-pill bg-[var(--mio-accent-soft)]/70 px-2.5 py-0.5 text-mio-xs font-medium text-[var(--mio-accent-soft-fg)]">
            {syncState === "saving" ? "正在同步…" : "已自动保存"}
          </span>
        )}
      </div>

      <CardGroup title="默认对话基线" divided bodyClassName="flex flex-col">
        <SettingRow
          label="默认聊天模型"
          description="新会话未单独指定模型时默认采用"
        >
          <ModelSelect
            aria-label="默认聊天模型"
            variant="inline"
            models={chatModels}
            value={cfg.chatModelId ?? ""}
            emptyOption={{ value: "", label: "不指定" }}
            onValueChange={(v) => updateField("chatModelId", v)}
          />
        </SettingRow>

        <SettingRow
          label="默认提示预设"
          description="系统提示词与对话结构模板"
        >
          <Select
            aria-label="默认提示预设"
            variant="inline"
            value={resolveEffectivePresetId(cfg.presetId)}
            onValueChange={(v) => updateField("presetId", resolveEffectivePresetId(v))}
            options={buildPresetSelectOptions(presets, cfg.presetId)}
          />
        </SettingRow>

        <SettingRow
          label="默认挂载助手"
          description="新建会话时自动绑定的角色卡或助手"
        >
          <Select
            aria-label="默认挂载助手"
            variant="inline"
            value={cfg.defaultAssistantId ?? ""}
            onValueChange={(v) => updateField("defaultAssistantId", v)}
            options={[
              { value: "", label: "无（纯 Agent）" },
              ...assistants.map((a) => ({ value: a.id, label: a.name })),
            ]}
          />
        </SettingRow>
      </CardGroup>

      <GlobalConfigRuntimeCards
        cfg={cfg}
        chatModels={chatModels}
        serverInfo={serverInfo}
        updateField={updateField}
        section="compress"
      />

      <CardGroup title="默认挂载资源与多媒体" divided bodyClassName="flex flex-col">
        <SettingRow
          label="默认知识库"
          description="新会话默认挂载的向量检索知识库"
        >
          <Select
            aria-label="默认知识库"
            variant="inline"
            value={cfg.knowledgeBaseId ?? ""}
            onValueChange={(v) => updateField("knowledgeBaseId", v)}
            options={[
              { value: "", label: "未绑定" },
              ...kbs.map((k) => ({ value: k.id, label: k.name })),
            ]}
          />
        </SettingRow>

        {hasLinuxContainer && (
          <SettingRow
            label="默认 Linux 容器"
            description="执行工具命令时默认绑定的独立 Linux 容器"
          >
            <Select
              aria-label="默认 Linux 容器"
              variant="inline"
              value={cfg.containerId ?? ""}
              onValueChange={(v) => updateField("containerId", v)}
              options={[
                { value: "", label: "宿主机原生（不使用容器）" },
                ...containers.map((c) => ({ value: c.id, label: c.name })),
              ]}
            />
          </SettingRow>
        )}

        <div className="py-3">
          <SwitchRow
            label="启用显示正则"
            description="仅对聊天界面展示文本生效，不改写原始消息与编辑草稿"
            checked={cfg.regexEnabled ?? true}
            onChange={(v) => updateField("regexEnabled", v, 150)}
            className="py-0"
          />
          <div className="mt-2 flex flex-col gap-1.5">
            <span className="text-mio-sm font-medium text-[var(--mio-text-muted)]">
              默认显示正则分组（已选 {selectedRegexIds.length}）
            </span>
            <div className="flex flex-wrap gap-1.5">
              {(() => {
                const ungroupedActive = selectedRegexIds.includes(UNGROUPED_REGEX_GROUP_ID);
                return (
                  <ChoiceChip
                    selected={ungroupedActive}
                    onClick={() => toggleRegexGroup(UNGROUPED_REGEX_GROUP_ID)}
                  >
                    未分组 ({ungroupedRegexCount})
                  </ChoiceChip>
                );
              })()}
              {regexGroups.map((g) => {
                const active = selectedRegexIds.includes(g.id);
                return (
                  <ChoiceChip
                    key={g.id}
                    selected={active}
                    onClick={() => toggleRegexGroup(g.id)}
                  >
                    {g.name} ({g.scriptCount})
                  </ChoiceChip>
                );
              })}
            </div>
          </div>
        </div>

        <SettingRow
          label="默认生图模型"
          description="简单图像生成工具默认调用的模型"
        >
          <ModelSelect
            aria-label="默认生图模型"
            variant="inline"
            models={imageModels}
            value={cfg.imageModelId ?? ""}
            emptyOption={{ value: "", label: "未绑定" }}
            onValueChange={(v) => updateField("imageModelId", v)}
          />
        </SettingRow>

        <SettingRow
          label="默认高级图片配置"
          description="高级图像与工作流（如 ComfyUI）默认方案"
        >
          <Select
            aria-label="默认高级图片配置"
            variant="inline"
            value={cfg.advancedImageProfileId ?? ""}
            onValueChange={(v) => updateField("advancedImageProfileId", v)}
            options={[
              { value: "", label: "未绑定" },
              ...imageProfiles.map((p) => ({
                value: p.id,
                label: p.name || p.wireId,
                description: p.name && p.wireId && p.name !== p.wireId ? p.wireId : undefined,
              })),
            ]}
          />
        </SettingRow>

        <SettingRow
          label="默认视频生成配置"
          description="视频生成工具默认采用的渠道配置"
        >
          <Select
            aria-label="默认视频生成配置"
            variant="inline"
            value={cfg.videoProfileId ?? ""}
            onValueChange={(v) => updateField("videoProfileId", v)}
            options={[
              { value: "", label: "未绑定" },
              ...videoProfiles.map((p) => ({
                value: p.id,
                label: p.name || p.wireId,
                description: p.name && p.wireId && p.name !== p.wireId ? p.wireId : undefined,
              })),
            ]}
          />
        </SettingRow>
      </CardGroup>

      <GlobalConfigRuntimeCards
        cfg={cfg}
        chatModels={chatModels}
        serverInfo={serverInfo}
        updateField={updateField}
        section="security"
      />
    </div>
  );
}
