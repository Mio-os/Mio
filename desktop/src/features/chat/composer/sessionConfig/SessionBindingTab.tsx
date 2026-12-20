import { useEffect, useState } from "react";
import { useShallow } from "zustand/react/shallow";
import { resolveSandboxSwitchState } from "@/api/capabilities";
import type {
  AdvancedImageProfile,
  KnowledgeBase,
  RegexGroupWithCount,
  RegexScript,
  TavernPreset,
  VideoProfile,
  WorkEnv,
} from "@/api/configTypes";
import type { WorkspaceHooksStatus } from "@/api/runtimeTypes";
import {
  AppIcons,
  Badge,
  Button,
  CardGroup,
  FieldLabel,
  Select,
  TactileSwitch,
} from "@/designsystem";
import { UNGROUPED_REGEX_GROUP_ID, useClientScope } from "@/shared";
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
  const scope = useClientScope(client);
  const serverInfo = useNodeStore((s) => s.serverInfo);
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
  const [workEnvs, setWorkEnvs] = useState<WorkEnv[]>([]);
  const [imageProfiles, setImageProfiles] = useState<AdvancedImageProfile[]>([]);
  const [videoProfiles, setVideoProfiles] = useState<VideoProfile[]>([]);
  const [hooksStatus, setHooksStatus] = useState<WorkspaceHooksStatus | null>(null);
  const [revokingHooks, setRevokingHooks] = useState(false);
  const [loading, setLoading] = useState(true);

  const activeSession = chat.activeSessionId
    ? chat.sessions.find((s) => s.id === chat.activeSessionId) ?? null
    : null;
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
      setWorkEnvs([]);
      setImageProfiles([]);
      setVideoProfiles([]);
      setHooksStatus(null);
      setRevokingHooks(false);
      setLoading(false);
      return;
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
      client.listWorkEnvs(),
      client.listImageProfiles(),
      client.listVideoProfiles(),
    ])
      .then(([aRes, pRes, rgRes, rxRes, kRes, wRes, imgRes, vidRes]) => {
        if (cancelled) return;
        const failedLabels: string[] = [];
        const take = <T,>(res: PromiseSettledResult<T>, label: string, fallback: T): T => {
          if (res.status === "fulfilled") return res.value;
          failedLabels.push(label);
          return fallback;
        };
        const a = take(aRes, "助手", useChatStore.getState().assistants);
        const p = take(pRes, "预设", []);
        const rg = take(rgRes, "正则分组", []);
        const rxScripts = take(rxRes, "正则脚本", [] as RegexScript[]);
        const k = take(kRes, "知识库", []);
        const w = take(wRes, "工作环境", []);
        const imgs = take(imgRes, "生图配置", [] as AdvancedImageProfile[]);
        const vids = take(vidRes, "生视频配置", [] as VideoProfile[]);

        useChatStore.setState({ assistants: a });
        setPresets(p);
        setRegexGroups(rg);
        setUngroupedRegexCount(
          rxScripts.filter((s) => !s.groupId && !s.ownerAssistantId).length,
        );
        setKbs(k);
        setWorkEnvs(w.filter((env) => env.kind !== "HOST_DIRECT"));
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
  }, [client]);

  useEffect(() => {
    if (!client || !activeWorkspaceId) {
      setHooksStatus(null);
      return;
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
    };
  }, [client, activeWorkspaceId]);

  async function handleRevokeHooks() {
    if (!activeWorkspaceId || revokingHooks) return;
    const run = scope.begin();
    if (!run) return;
    const targetWorkspaceId = activeWorkspaceId;
    setRevokingHooks(true);
    onStatus(null, null);
    try {
      await run.client.revokeWorkspaceHooks(targetWorkspaceId);
      const next = await run.client.getWorkspaceHooks(targetWorkspaceId);
      if (!run.isCurrent()) return;
      setHooksStatus(next);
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
          <Select
            value={selectedAssistantId}
            onChange={(e) => {
              onStatus(null, null);
              void chat.setSessionAssistant(client, e.target.value);
            }}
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
            value={effectiveCfg.presetId ?? ""}
            onChange={(e) => {
              onStatus(null, null);
              void chat.updateSessionConfig(client, { presetId: e.target.value });
            }}
          >
            <option value="">跟随系统默认预设</option>
            {presets.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name || p.id}
              </option>
            ))}
          </Select>
        </FieldLabel>

        <div className="flex items-center justify-between pt-0.5">
          <span className="text-[12.5px] text-[var(--mio-text)]">启用显示正则</span>
          <TactileSwitch
            checked={effectiveCfg.regexEnabled ?? true}
            onChange={(v) => void chat.updateSessionConfig(client, { regexEnabled: v })}
            label="启用显示正则"
          />
        </div>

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
            {(() => {
              const ungroupedActive = selectedRegexIds.includes(UNGROUPED_REGEX_GROUP_ID);
              return (
                <button
                  type="button"
                  aria-pressed={ungroupedActive}
                  onClick={() => void toggleRegexGroup(UNGROUPED_REGEX_GROUP_ID)}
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
      </CardGroup>

      <CardGroup title="调用绑定" variant="inset" bodyClassName="flex flex-col gap-3">
        <FieldLabel label="简单生图模型">
          <Select
            value={effectiveCfg.imageModelId ?? ""}
            onChange={(e) => {
              onStatus(null, null);
              void chat.updateSessionConfig(client, { imageModelId: e.target.value });
            }}
          >
            <option value="">未绑定生图模型</option>
            {imageModels.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name || m.wireId}
              </option>
            ))}
          </Select>
        </FieldLabel>

        <FieldLabel label="高级图片配置">
          <Select
            value={effectiveCfg.advancedImageProfileId ?? ""}
            onChange={(e) => {
              onStatus(null, null);
              void chat.updateSessionConfig(client, { advancedImageProfileId: e.target.value });
            }}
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
            onChange={(e) => {
              onStatus(null, null);
              void chat.updateSessionConfig(client, { videoProfileId: e.target.value });
            }}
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
          <Select
            value={effectiveCfg.compressModelId ?? ""}
            onChange={(e) => {
              onStatus(null, null);
              void chat.updateSessionConfig(client, { compressModelId: e.target.value });
            }}
          >
            <option value="">跟随当前聊天模型</option>
            {chatModels.map((m) => (
              <option key={m.id} value={m.id}>
                {m.name || m.wireId}
              </option>
            ))}
          </Select>
        </FieldLabel>
      </CardGroup>

      <CardGroup title="工作区与外部能力绑定" variant="inset" bodyClassName="flex flex-col gap-3">

        <FieldLabel label="知识库">
          <Select
            value={effectiveCfg.knowledgeBaseId ?? ""}
            onChange={(e) => {
              onStatus(null, null);
              void chat.updateSessionConfig(client, { knowledgeBaseId: e.target.value });
            }}
          >
            <option value="">未绑定知识库</option>
            {kbs.map((kb) => (
              <option key={kb.id} value={kb.id}>
                {kb.name}
              </option>
            ))}
          </Select>
        </FieldLabel>

        <FieldLabel label="脚本工作环境">
          <Select
            value={effectiveCfg.workenvId ?? ""}
            onChange={(e) => {
              onStatus(null, null);
              void chat.updateSessionConfig(client, { workenvId: e.target.value });
            }}
          >
            <option value="">宿主机原生环境</option>
            {workEnvs.map((w) => (
              <option key={w.id} value={w.id}>
                {w.name}
              </option>
            ))}
          </Select>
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
                onChange={(e) => {
                  const wantStrict = e.target.value === "strict";
                  if (!sandbox.canChangeTo(wantStrict)) return;
                  onStatus(null, null);
                  void chat.updateSessionConfig(client, {
                    sandboxMode: wantStrict ? "strict" : "off",
                  });
                }}
              >
                <option value="off">关闭（宿主机直通，按会话权限审批）</option>
                <option
                  value="strict"
                  disabled={!sandbox.canEnable}
                >
                  严格 OS 沙箱（文件锁根 + 隔离 Shell）
                </option>
              </Select>
            </FieldLabel>

            {strictSandboxOn && (
              <div className="flex items-center justify-between pt-0.5">
                <div className="min-w-0 pr-2">
                  <div className="text-[12.5px] text-[var(--mio-text)]">沙箱内允许联网</div>
                  <div className="text-[11px] text-[var(--mio-text-muted)]">
                    关闭后将在支持的 OS 沙箱中断开子进程网络
                  </div>
                </div>
                <TactileSwitch
                  checked={effectiveCfg.sandboxNetwork !== "deny"}
                  onChange={(v) =>
                    void chat.updateSessionConfig(client, {
                      sandboxNetwork: v ? "inherit" : "deny",
                    })
                  }
                  label="沙箱内允许联网"
                />
              </div>
            )}

            {strictSandboxOn && !sandbox.ready && (
              <div className="rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-[11.5px] text-[var(--mio-danger)]">
                当前节点沙箱（{sandbox.backendLabel}）尚未就绪；严格模式下将按 Fail-Closed 拒绝执行 Shell 命令。
              </div>
            )}
          </>
        )}

        <div className="flex items-center justify-between pt-0.5">
          <div className="min-w-0 pr-2">
            <div className="text-[12.5px] text-[var(--mio-text)]">回合自动代码快照</div>
            <div className="text-[11px] text-[var(--mio-text-muted)]">
              改文件前自动拍 Shadow-Git 快照，可在右上角后台中心一键回滚
            </div>
          </div>
          <TactileSwitch
            checked={effectiveCfg.autoCheckpoints ?? false}
            onChange={(v) => void chat.updateSessionConfig(client, { autoCheckpoints: v })}
            label="回合自动代码快照"
          />
        </div>

        {hooksStatus?.exists && (
          <div className="flex items-center justify-between gap-2 border-t border-[var(--mio-hairline)] pt-2.5">
            <div className="min-w-0">
              <div className="flex items-center gap-1.5 text-[12.5px] text-[var(--mio-text)]">
                <span>工作区钩子 (.mio/hooks.json)</span>
                <Badge tone={hooksStatus.trusted ? "success" : "warning"}>
                  {hooksStatus.trusted ? "已信任" : "未信任·已拦截"}
                </Badge>
              </div>
              <div className="text-[11px] text-[var(--mio-text-muted)]">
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
