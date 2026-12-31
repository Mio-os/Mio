import { useEffect, useRef, useState } from "react";
import { useShallow } from "zustand/react/shallow";
import { hasNodeCapability, resolveSandboxSwitchState } from "@/api/capabilities";
import type {
  AdvancedImageProfile,
  Container,
  KnowledgeBase,
  RegexGroupWithCount,
  RegexScript,
  TavernPreset,
  VideoProfile,
} from "@/api/configTypes";
import type { WorkspaceHooksStatus } from "@/api/runtimeTypes";
import type { SessionConfig } from "@/api/types";
import {
  AppIcons,
  Badge,
  Button,
  CardGroup,
  ChoiceChip,
  FieldLabel,
  Select,
  TactileSwitch,
} from "@/designsystem";
import {
  buildPresetSelectOptions,
  ModelSelect,
  resolveEffectivePresetId,
  UNGROUPED_REGEX_GROUP_ID,
  useClientScope,
} from "@/shared";
import { findActiveSession, resolveEffectiveSessionConfig, useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

interface SessionBindingTabProps {
  onStatus: (notice: string | null, error?: string | null) => void;
}

/**
 * 会话配置盒 → 本会话绑定页（对齐安卓 `InjectDetailPage` + 会话级资源绑定）：
 * 专注为当前会话选择已有的角色卡、预设、显示正则、知识库与独立 Linux 容器，绝不跳去全局新建页。
 */
export function SessionBindingTab({ onStatus }: SessionBindingTabProps) {
  const client = useNodeStore((s) => s.client);
  const scope = useClientScope(client);
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const hasLinuxContainer = hasNodeCapability(serverInfo, "linux_container");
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
      assistants: s.assistants,
      updateSessionConfig: s.updateSessionConfig,
      setSessionAssistant: s.setSessionAssistant,
    })),
  );
  const [presets, setPresets] = useState<TavernPreset[]>([]);
  const [regexGroups, setRegexGroups] = useState<RegexGroupWithCount[]>([]);
  const [ungroupedRegexCount, setUngroupedRegexCount] = useState(0);
  const [kbs, setKbs] = useState<KnowledgeBase[]>([]);
  const [containers, setContainers] = useState<Container[]>([]);
  const [imageProfiles, setImageProfiles] = useState<AdvancedImageProfile[]>([]);
  const [videoProfiles, setVideoProfiles] = useState<VideoProfile[]>([]);
  const [hooksStatus, setHooksStatus] = useState<WorkspaceHooksStatus | null>(null);
  const [revokingHooks, setRevokingHooks] = useState(false);
  const [loading, setLoading] = useState(true);
  const activeClientRef = useRef(client);
  const mountedRef = useRef(true);

  useEffect(() => {
    activeClientRef.current = client;
  }, [client]);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  const activeSession = findActiveSession(chat);
  const effectiveCfg = resolveEffectiveSessionConfig(chat);
  const activeWorkspaceId = effectiveCfg.workspaceId || chat.activeWorkspaceId || null;
  const strictSandboxOn = effectiveCfg.sandboxMode === "strict";
  const sandbox = resolveSandboxSwitchState(serverInfo, strictSandboxOn);
  const selectedAssistantId = activeSession?.assistantId ?? effectiveCfg.defaultAssistantId ?? "";
  const selectedRegexIds = effectiveCfg.regexGroupIds ?? [];
  const chatModels = chat.models.filter((m) => m.type === "CHAT");
  const imageModels = chat.models.filter((m) => m.type === "IMAGE");

  useEffect(() => {
    if (!client) {
      setPresets([]);
      setRegexGroups([]);
      setUngroupedRegexCount(0);
      setKbs([]);
      setContainers([]);
      setImageProfiles([]);
      setVideoProfiles([]);
      setHooksStatus(null);
      setRevokingHooks(false);
      setLoading(false);
      return;
    }
    if (!hasLinuxContainer) {
      setContainers([]);
    }
    let cancelled = false;
    setLoading(true);
    Promise.allSettled([
      client.listAssistants(),
      client.listPresets(),
      client.listRegexGroups(),
      typeof client.listRegexScripts === "function"
        ? client.listRegexScripts()
        : Promise.resolve([] as RegexScript[]),
      client.listKnowledgeBases(),
      hasLinuxContainer ? client.listContainers() : Promise.resolve([] as Container[]),
      client.listImageProfiles(),
      client.listVideoProfiles(),
    ])
      .then(([aRes, pRes, rgRes, rxRes, kRes, cRes, imgRes, vidRes]) => {
        if (cancelled) return;
        const failedLabels: string[] = [];
        const take = <T,>(res: PromiseSettledResult<T>, label: string, fallback: T): T => {
          if (res.status === "fulfilled") return res.value;
          failedLabels.push(label);
          return fallback;
        };
        const a = take(aRes, "助手", useChatStore.getState().assistants);
        const p = take(pRes, "预设", useChatStore.getState().presets);
        const rg = take(rgRes, "正则分组", []);
        const rxScripts = take(rxRes, "正则脚本", [] as RegexScript[]);
        const k = take(kRes, "知识库", []);
        const c = hasLinuxContainer ? take(cRes, "Linux 容器", [] as Container[]) : [];
        const imgs = take(imgRes, "生图配置", [] as AdvancedImageProfile[]);
        const vids = take(vidRes, "生视频配置", [] as VideoProfile[]);

        useChatStore.setState({ assistants: a, presets: p });
        setPresets(p);
        setRegexGroups(rg);
        setUngroupedRegexCount(
          rxScripts.filter((s) => !s.groupId && !s.ownerAssistantId).length,
        );
        setKbs(k);
        setContainers(hasLinuxContainer ? c : []);
        setImageProfiles(imgs);
        setVideoProfiles(vids);
        if (failedLabels.length > 0) {
          onStatus(null, `部分配置列表加载失败（${failedLabels.join("、")}），请稍后重试`);
        }
      })
      .finally(() => !cancelled && setLoading(false));
    return () => {
      cancelled = true;
    };
  }, [client, hasLinuxContainer]);

  useEffect(() => {
    scope.invalidateChannel("revokeHooks");
    setRevokingHooks(false);
    if (!client || !activeWorkspaceId) {
      setHooksStatus(null);
      return () => {
        scope.invalidateChannel("revokeHooks");
      };
    }
    let cancelled = false;
    client
      .getWorkspaceHooks(activeWorkspaceId)
      .then((st) => {
        if (!cancelled) setHooksStatus(st);
      })
      .catch(() => {
        if (!cancelled) setHooksStatus(null);
      });
    return () => {
      cancelled = true;
      scope.invalidateChannel("revokeHooks");
    };
  }, [client, activeWorkspaceId, scope]);

  async function handleRevokeHooks() {
    if (!activeWorkspaceId || revokingHooks) return;
    const run = scope.beginChannel("revokeHooks");
    if (!run) {
      onStatus(null, "当前未连接到服务器节点，无法撤销工作区钩子信任");
      return;
    }
    const targetWorkspaceId = activeWorkspaceId;
    setRevokingHooks(true);
    onStatus(null, null);
    try {
      const ok = await run.client.revokeWorkspaceHooks(targetWorkspaceId);
      const next = await run.client.getWorkspaceHooks(targetWorkspaceId);
      if (!run.isCurrent()) return;
      setHooksStatus(next);
      if (!ok && next.trusted) {
        onStatus(null, "撤销工作区钩子信任失败");
        return;
      }
      window.dispatchEvent(
        new CustomEvent("mio:workspace-hooks-changed", {
          detail: { nodeId: useNodeStore.getState().activeNodeId, workspaceId: targetWorkspaceId },
        }),
      );
      onStatus("已撤销当前工作区 .mio/hooks.json 信任，下次将拦截审核");
    } catch (e) {
      if (!run.isCurrent()) return;
      onStatus(null, e instanceof Error ? e.message : String(e));
    } finally {
      if (run.isCurrent()) setRevokingHooks(false);
    }
  }

  async function applyConfig(patch: Partial<SessionConfig>, fallbackError = "保存会话绑定配置失败") {
    const startClient = client;
    const startSessionId = useChatStore.getState().activeSessionId;
    if (startSessionId && !startClient) {
      onStatus(null, "当前未连接到服务器节点，无法保存会话绑定配置");
      return;
    }
    onStatus(null, null);
    const saved = await chat.updateSessionConfig(startClient, patch);
    if (
      !mountedRef.current ||
      activeClientRef.current !== startClient ||
      useNodeStore.getState().client !== startClient ||
      useChatStore.getState().activeSessionId !== startSessionId
    ) {
      return;
    }
    if (!saved) {
      onStatus(null, useChatStore.getState().bannerError || fallbackError);
    }
  }

  async function applyAssistant(assistantId: string) {
    const startClient = client;
    const startSessionId = useChatStore.getState().activeSessionId;
    if (startSessionId && !startClient) {
      onStatus(null, "当前未连接到服务器节点，无法切换会话助手");
      return;
    }
    onStatus(null, null);
    const ok = await chat.setSessionAssistant(startClient, assistantId);
    if (
      !mountedRef.current ||
      activeClientRef.current !== startClient ||
      useNodeStore.getState().client !== startClient ||
      useChatStore.getState().activeSessionId !== startSessionId
    ) {
      return;
    }
    if (!ok) {
      onStatus(null, useChatStore.getState().bannerError || "切换会话助手失败");
    }
  }

  async function toggleRegexGroup(groupId: string) {
    const next = selectedRegexIds.includes(groupId)
      ? selectedRegexIds.filter((id) => id !== groupId)
      : [...selectedRegexIds, groupId];
    await applyConfig({ regexGroupIds: next });
  }

  if (loading) {
    return (
      <div className="flex items-center justify-center py-10 text-mio-sm text-[var(--mio-text-muted)]">
        <AppIcons.Loading className="mr-2 h-4 w-4 animate-spin" />
        正在加载可绑定资产…
      </div>
    );
  }

  return (
    <div className="flex flex-col gap-4">
      <CardGroup title="提示词注入绑定" variant="inset" bodyClassName="flex flex-col gap-3">

        <FieldLabel label="角色卡（助手）">
          <Select
            value={selectedAssistantId}
            onChange={(e) => void applyAssistant(e.target.value)}
          >
            <option value="">无（纯 Agent）</option>
            {chat.assistants.map((a) => (
              <option key={a.id} value={a.id}>
                {a.name || a.id}
              </option>
            ))}
          </Select>
        </FieldLabel>

        <FieldLabel label="提示预设">
          <Select
            aria-label="提示预设"
            value={resolveEffectivePresetId(effectiveCfg.presetId)}
            onValueChange={(v) => void applyConfig({ presetId: resolveEffectivePresetId(v) })}
            options={buildPresetSelectOptions(presets, effectiveCfg.presetId)}
          />
        </FieldLabel>

        <div className="flex items-center justify-between pt-0.5">
          <span className="text-mio-sm text-[var(--mio-text)]">启用显示正则</span>
          <TactileSwitch
            checked={effectiveCfg.regexEnabled ?? true}
            onChange={(v) => void applyConfig({ regexEnabled: v })}
            label="启用显示正则"
          />
        </div>

        <div className="flex flex-col gap-1.5">
          <div className="flex items-center justify-between text-mio-sm text-[var(--mio-text-muted)]">
            <span>挂载正则分组</span>
            {selectedRegexIds.length > 0 && (
              <Button
                variant="ghost"
                size="xs"
                onClick={() => void applyConfig({ regexGroupIds: [] })}
                className="h-auto px-1 py-0 text-mio-xs text-[var(--mio-accent)]"
              >
                清空已选
              </Button>
            )}
          </div>
          <div className="flex flex-wrap gap-1.5">
            {(() => {
              const ungroupedActive = selectedRegexIds.includes(UNGROUPED_REGEX_GROUP_ID);
              return (
                <ChoiceChip
                  selected={ungroupedActive}
                  onClick={() => void toggleRegexGroup(UNGROUPED_REGEX_GROUP_ID)}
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
                  onClick={() => void toggleRegexGroup(g.id)}
                >
                  {g.name} ({g.scriptCount})
                </ChoiceChip>
              );
            })}
          </div>
        </div>
      </CardGroup>

      <CardGroup title="调用绑定" variant="inset" bodyClassName="flex flex-col gap-3">
        <FieldLabel label="简单生图模型">
          <ModelSelect
            models={imageModels}
            value={effectiveCfg.imageModelId ?? ""}
            emptyOption={{ value: "", label: "未绑定生图模型" }}
            onValueChange={(v) => void applyConfig({ imageModelId: v })}
          />
        </FieldLabel>

        <FieldLabel label="高级图片配置">
          <Select
            value={effectiveCfg.advancedImageProfileId ?? ""}
            onChange={(e) => void applyConfig({ advancedImageProfileId: e.target.value })}
          >
            <option value="">未绑定高级图片配置</option>
            {imageProfiles.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name || p.wireId}
              </option>
            ))}
          </Select>
        </FieldLabel>

        <FieldLabel label="视频生成配置">
          <Select
            value={effectiveCfg.videoProfileId ?? ""}
            onChange={(e) => void applyConfig({ videoProfileId: e.target.value })}
          >
            <option value="">未绑定视频生成配置</option>
            {videoProfiles.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name || p.wireId}
              </option>
            ))}
          </Select>
        </FieldLabel>

        <FieldLabel label="压缩模型">
          <ModelSelect
            models={chatModels}
            value={effectiveCfg.compressModelId ?? ""}
            emptyOption={{ value: "", label: "跟随当前聊天模型" }}
            onValueChange={(v) => void applyConfig({ compressModelId: v })}
          />
        </FieldLabel>
      </CardGroup>

      <CardGroup title="工作区与外部能力绑定" variant="inset" bodyClassName="flex flex-col gap-3">

        <FieldLabel label="知识库">
          <Select
            value={effectiveCfg.knowledgeBaseId ?? ""}
            onChange={(e) => void applyConfig({ knowledgeBaseId: e.target.value })}
          >
            <option value="">未绑定知识库</option>
            {kbs.map((kb) => (
              <option key={kb.id} value={kb.id}>
                {kb.name}
              </option>
            ))}
          </Select>
        </FieldLabel>

        {hasLinuxContainer && (
          <FieldLabel label="Linux 容器">
            <Select
              aria-label="Linux 容器"
              value={effectiveCfg.containerId ?? ""}
              onChange={(e) => void applyConfig({ containerId: e.target.value })}
            >
              <option value="">宿主机原生（不使用容器）</option>
              {containers.map((c) => (
                <option key={c.id} value={c.id}>
                  {c.name}
                </option>
              ))}
            </Select>
          </FieldLabel>
        )}

        <div className="flex items-center justify-between pt-0.5">
          <div className="min-w-0 pr-2">
            <div className="text-mio-sm text-[var(--mio-text)]">注入工作区上下文</div>
            <div className="text-mio-xs text-[var(--mio-text-muted)]">
              把当前工作区目录结构与项目规约文件注入系统提示
            </div>
          </div>
          <TactileSwitch
            checked={effectiveCfg.workspaceContext ?? false}
            onChange={(v) => void applyConfig({ workspaceContext: v })}
            label="注入工作区上下文"
          />
        </div>
      </CardGroup>

      <CardGroup title="安全沙箱与代码快照" variant="inset" bodyClassName="flex flex-col gap-3">
        {sandbox.visible && (
          <>
            <FieldLabel
              label={`执行沙箱模式（${sandbox.backendLabel}）`}
              hint={
                !sandbox.supported
                  ? "当前节点未声明 OS 沙箱能力，仅支持切回关闭"
                  : undefined
              }
            >
              <Select
                value={effectiveCfg.sandboxMode === "strict" ? "strict" : "off"}
                onValueChange={(v) => {
                  const wantStrict = v === "strict";
                  if (!sandbox.canChangeTo(wantStrict)) return;
                  void applyConfig({
                    sandboxMode: wantStrict ? "strict" : "off",
                  });
                }}
                options={[
                  {
                    value: "off",
                    label: "关闭（宿主机直通）",
                    description: "按会话权限分级审批执行",
                  },
                  {
                    value: "strict",
                    label: "严格 OS 沙箱",
                    description: "文件锁根 + 隔离 Shell，绝不降级裸跑",
                    disabled: !sandbox.canEnable,
                  },
                ]}
              />
            </FieldLabel>

            {strictSandboxOn && (
              <div className="flex items-center justify-between pt-0.5">
                <div className="min-w-0 pr-2">
                  <div className="text-mio-sm text-[var(--mio-text)]">沙箱内允许联网</div>
                  <div className="text-mio-xs text-[var(--mio-text-muted)]">
                    关闭后将在支持的 OS 沙箱中断开子进程网络
                  </div>
                </div>
                <TactileSwitch
                  checked={effectiveCfg.sandboxNetwork !== "deny"}
                  onChange={(v) =>
                    void applyConfig({
                      sandboxNetwork: v ? "inherit" : "deny",
                    })
                  }
                  label="沙箱内允许联网"
                />
              </div>
            )}

            {strictSandboxOn && !sandbox.ready && (
              <div className="rounded-mio-sm border-mio-hairline border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-mio-xs text-[var(--mio-danger)]">
                当前节点沙箱（{sandbox.backendLabel}）尚未就绪；严格模式下将按 Fail-Closed 拒绝执行 Shell 命令。
              </div>
            )}
          </>
        )}

        <div className="flex items-center justify-between pt-0.5">
          <div className="min-w-0 pr-2">
            <div className="text-mio-sm text-[var(--mio-text)]">回合自动代码快照</div>
            <div className="text-mio-xs text-[var(--mio-text-muted)]">
              改文件前自动拍 Shadow-Git 快照，可在右上角后台中心一键回滚
            </div>
          </div>
          <TactileSwitch
            checked={effectiveCfg.autoCheckpoints ?? false}
            onChange={(v) => void applyConfig({ autoCheckpoints: v })}
            label="回合自动代码快照"
          />
        </div>

        {hooksStatus?.exists && (
          <div className="flex items-center justify-between gap-2 border-t-mio-hairline border-[var(--mio-hairline)] pt-2.5">
            <div className="min-w-0">
              <div className="flex items-center gap-1.5 text-mio-sm text-[var(--mio-text)]">
                <span>工作区钩子 (.mio/hooks.json)</span>
                <Badge tone={hooksStatus.trusted ? "success" : "warning"}>
                  {hooksStatus.trusted ? "已信任" : "未信任·已拦截"}
                </Badge>
              </div>
              <div className="text-mio-xs text-[var(--mio-text-muted)]">
                {hooksStatus.hooks.length} 条命令规则
                {hooksStatus.sha256 ? ` · SHA ${hooksStatus.sha256.slice(0, 10)}` : ""}
              </div>
            </div>
            {hooksStatus.trusted && (
              <Button
                size="sm"
                variant="danger"
                disabled={revokingHooks}
                onClick={() => void handleRevokeHooks()}
              >
                {revokingHooks ? "撤销中…" : "撤销信任"}
              </Button>
            )}
          </div>
        )}
      </CardGroup>
    </div>
  );
}
