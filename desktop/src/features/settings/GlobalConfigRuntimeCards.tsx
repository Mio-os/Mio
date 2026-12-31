import { useEffect, useState } from "react";
import { resolveSandboxSwitchState } from "@/api/capabilities";
import type { ModelInfo, SessionConfig } from "@/api/types";
import { Badge, CardGroup, NumberField, SettingRow, SwitchRow } from "@/designsystem";
import { ModelSelect } from "@/shared";

interface GlobalConfigRuntimeCardsProps {
  cfg: SessionConfig;
  chatModels: ModelInfo[];
  serverInfo: Parameters<typeof resolveSandboxSwitchState>[0];
  section?: "all" | "compress" | "security";
  updateField: <K extends keyof SessionConfig>(
    key: K,
    value: SessionConfig[K],
    delayMs?: number,
  ) => void;
}

function parseDraftInt(raw: string): number | null {
  const trimmed = raw.trim();
  if (!trimmed) return null;
  const n = Number(trimmed);
  return Number.isFinite(n) ? Math.round(n) : null;
}

function clampPct(v: number): number {
  return Math.max(0, Math.min(100, v));
}

/** 上下文窗口预算可视化条（直观呈现保留区、预压缩线、触顶硬压线）。 */
function ContextBudgetBar({
  keep,
  precompact,
  trigger,
  ratio,
}: {
  keep: number;
  precompact: number;
  trigger: number;
  ratio: number;
}) {
  const keepPct = clampPct(keep);
  const prePct = precompact > 0 ? clampPct(precompact) : 0;
  const trigPct = trigger > 0 ? clampPct(trigger) : 0;

  return (
    <div
      data-context-budget-bar="true"
      className="my-2.5 rounded-[var(--mio-radius-sm)] border-mio-hairline border-[var(--mio-hairline)] bg-[var(--mio-surface-container)]/45 px-3.5 py-2.5"
    >
      <div className="relative h-2 w-full overflow-hidden rounded-mio-pill bg-[var(--mio-text)]/10">
        <div
          className="absolute inset-y-0 left-0 bg-[var(--mio-accent)]/85 transition-all duration-mio-normal"
          style={{ width: `${keepPct}%` }}
        />
        {prePct > keepPct && (
          <div
            className="absolute inset-y-0 bg-[var(--mio-flow-wait)]/75 transition-all duration-mio-normal"
            style={{ left: `${keepPct}%`, width: `${Math.max(0, prePct - keepPct)}%` }}
          />
        )}
        {trigPct > Math.max(keepPct, prePct) && (
          <div
            className="absolute inset-y-0 bg-[var(--mio-danger)]/75 transition-all duration-mio-normal"
            style={{
              left: `${Math.max(keepPct, prePct)}%`,
              width: `${Math.max(0, trigPct - Math.max(keepPct, prePct))}%`,
            }}
          />
        )}
      </div>

      <div className="mt-2 flex flex-wrap items-center gap-x-4 gap-y-1 font-mono text-mio-xs text-[var(--mio-text-muted)]">
        <span className="inline-flex items-center gap-1.5">
          <span className="h-2 w-2 rounded-mio-pill bg-[var(--mio-accent)]" />
          <span>保留 {keep}%</span>
        </span>
        <span className="inline-flex items-center gap-1.5">
          <span className="h-2 w-2 rounded-mio-pill bg-[var(--mio-flow-wait)]" />
          <span>预压缩 {precompact > 0 ? `${precompact}%` : "关闭"}</span>
        </span>
        <span className="inline-flex items-center gap-1.5">
          <span className="h-2 w-2 rounded-mio-pill bg-[var(--mio-danger)]" />
          <span>触顶硬压 {trigger > 0 ? `${trigger}%` : "关闭"}</span>
        </span>
        <span className="ml-auto text-[var(--mio-text-muted)]/85">目标压缩比 {ratio}:1</span>
      </div>
    </div>
  );
}

/** 通用设置 · 全局配置分区卡片：上下文压缩策略 & OS 沙箱 / Shadow-Git 快照。 */
export function GlobalConfigRuntimeCards({
  cfg,
  chatModels,
  serverInfo,
  section = "all",
  updateField,
}: GlobalConfigRuntimeCardsProps) {
  const strictSandboxOn = cfg.sandboxMode === "strict";
  const sandbox = resolveSandboxSwitchState(serverInfo, strictSandboxOn);

  const propPrecompact = cfg.compressPrecompactPercent ?? 50;
  const propTrigger = cfg.compressTriggerPercent ?? 75;
  const propKeep = cfg.compressKeepPercent ?? 30;
  const propRatio = cfg.compressRatio ?? 4;

  const [precompactText, setPrecompactText] = useState(String(propPrecompact));
  const [triggerText, setTriggerText] = useState(String(propTrigger));
  const [keepText, setKeepText] = useState(String(propKeep));
  const [ratioText, setRatioText] = useState(String(propRatio));

  useEffect(() => {
    setPrecompactText(String(propPrecompact));
  }, [propPrecompact]);

  useEffect(() => {
    setTriggerText(String(propTrigger));
  }, [propTrigger]);

  useEffect(() => {
    setKeepText(String(propKeep));
  }, [propKeep]);

  useEffect(() => {
    setRatioText(String(propRatio));
  }, [propRatio]);

  const livePrecompact = parseDraftInt(precompactText) ?? propPrecompact;
  const liveTrigger = parseDraftInt(triggerText) ?? propTrigger;
  const liveKeep = parseDraftInt(keepText) ?? propKeep;
  const liveRatio = parseDraftInt(ratioText) ?? propRatio;

  return (
    <>
      {(section === "all" || section === "compress") && (
        <CardGroup title="上下文压缩" divided bodyClassName="flex flex-col">
          <SettingRow
            label="压缩摘要模型"
            description="生成历史摘要时调用的模型，留空则复用当前聊天模型"
          >
            <ModelSelect
              aria-label="压缩摘要模型"
              variant="inline"
              models={chatModels}
              value={cfg.compressModelId ?? ""}
              emptyOption={{ value: "", label: "跟随聊天模型" }}
              onValueChange={(v) => updateField("compressModelId", v)}
            />
          </SettingRow>

          <div className="py-1">
            <ContextBudgetBar
              keep={liveKeep}
              precompact={livePrecompact}
              trigger={liveTrigger}
              ratio={liveRatio}
            />
          </div>

          <SettingRow
            label="预压缩阈值"
            description="优先遮蔽旧工具结果释放空间；0 关闭，范围 30–90（默认基准 162K）"
          >
            <NumberField
              aria-label="预压缩阈值 (%)"
              suffix="%"
              min={0}
              max={90}
              step={5}
              value={precompactText}
              onChange={(e) => {
                const raw = e.target.value;
                setPrecompactText(raw);
                const parsed = parseDraftInt(raw);
                if (parsed !== null && (parsed === 0 || (parsed >= 30 && parsed <= 90))) {
                  updateField("compressPrecompactPercent", parsed, 500);
                }
              }}
              onBlur={() => {
                const parsed = parseDraftInt(precompactText);
                if (parsed === null || (parsed !== 0 && (parsed < 30 || parsed > 90))) {
                  setPrecompactText(String(propPrecompact));
                }
              }}
            />
          </SettingRow>

          <SettingRow
            label="触顶压缩阈值"
            description="达到上限后折叠历史消息生成摘要；0 关闭，范围 50–95"
          >
            <NumberField
              aria-label="触顶压缩 (%)"
              suffix="%"
              min={0}
              max={95}
              step={5}
              value={triggerText}
              onChange={(e) => {
                const raw = e.target.value;
                setTriggerText(raw);
                const parsed = parseDraftInt(raw);
                if (parsed !== null && (parsed === 0 || (parsed >= 50 && parsed <= 95))) {
                  updateField("compressTriggerPercent", parsed, 500);
                }
              }}
              onBlur={() => {
                const parsed = parseDraftInt(triggerText);
                if (parsed === null || (parsed !== 0 && (parsed < 50 || parsed > 95))) {
                  setTriggerText(String(propTrigger));
                }
              }}
            />
          </SettingRow>

          <SettingRow
            label="近期保留比例"
            description="触发压缩时原样保留最近对话的占比，范围 5–90"
          >
            <NumberField
              aria-label="保留比例 (%)"
              suffix="%"
              min={5}
              max={90}
              step={5}
              value={keepText}
              onChange={(e) => {
                const raw = e.target.value;
                setKeepText(raw);
                const parsed = parseDraftInt(raw);
                if (parsed !== null && parsed >= 5 && parsed <= 90) {
                  updateField("compressKeepPercent", parsed, 500);
                }
              }}
              onBlur={() => {
                const parsed = parseDraftInt(keepText);
                if (parsed === null || parsed < 5 || parsed > 90) {
                  setKeepText(String(propKeep));
                }
              }}
            />
          </SettingRow>

          <SettingRow
            label="摘要压缩比"
            description="目标信息压缩倍数，范围 2–100"
          >
            <NumberField
              aria-label="压缩比"
              suffix=":1"
              min={2}
              max={100}
              value={ratioText}
              onChange={(e) => {
                const raw = e.target.value;
                setRatioText(raw);
                const parsed = parseDraftInt(raw);
                if (parsed !== null && parsed >= 2 && parsed <= 100) {
                  updateField("compressRatio", parsed, 500);
                }
              }}
              onBlur={() => {
                const parsed = parseDraftInt(ratioText);
                if (parsed === null || parsed < 2 || parsed > 100) {
                  setRatioText(String(propRatio));
                }
              }}
            />
          </SettingRow>
        </CardGroup>
      )}

      {(section === "all" || section === "security") && (
        <CardGroup
          title="安全沙箱与代码快照"
          titleAction={
            sandbox.visible ? (
              <Badge tone={sandbox.ready ? "success" : "warning"} size="sm">
                {sandbox.backendLabel} · {sandbox.ready ? "就绪" : "未就绪"}
              </Badge>
            ) : undefined
          }
          bodyClassName="flex flex-col gap-3"
        >
          <div className="divide-y-mio-hairline divide-[var(--mio-hairline)]">
            {sandbox.visible && (
              <>
                <SwitchRow
                  label="严格 OS 沙箱（Strict）"
                  description={
                    sandbox.supported
                      ? `文件工具锁死工作区根目录，Shell 强制经由 ${sandbox.backendLabel} 隔离执行且绝不降级裸跑`
                      : "当前节点未声明 OS 沙箱能力，仅支持关闭以回退宿主机模式"
                  }
                  checked={strictSandboxOn}
                  disabled={sandbox.switchDisabled}
                  onChange={(v) => {
                    if (!sandbox.canChangeTo(v)) return;
                    updateField("sandboxMode", v ? "strict" : "off", 150);
                  }}
                  className="py-3 first:pt-0.5 last:pb-0.5"
                />
                {strictSandboxOn && (
                  <SwitchRow
                    label="沙箱内允许联网"
                    description="关闭后将在支持的系统沙箱（如 AppContainer / Bubblewrap）中断开子进程网络访问"
                    checked={cfg.sandboxNetwork !== "deny"}
                    onChange={(v) => updateField("sandboxNetwork", v ? "inherit" : "deny", 150)}
                    className="py-3 first:pt-0.5 last:pb-0.5"
                  />
                )}
              </>
            )}
            <SwitchRow
              label="回合自动代码快照（Shadow-Git）"
              description="AI 修改工作区文件前自动拍摄轻量快照以便一键回滚（自动跳过 >5 MiB 大文件，单工作区保留 30 条）"
              checked={cfg.autoCheckpoints ?? false}
              onChange={(v) => updateField("autoCheckpoints", v, 150)}
              className="py-3 first:pt-0.5 last:pb-0.5"
            />
          </div>
          {sandbox.visible && strictSandboxOn && !sandbox.ready && (
            <div className="rounded-mio-sm border-mio-hairline border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-mio-sm text-[var(--mio-danger)]">
              当前节点的 OS 沙箱底座（{sandbox.backendLabel}）尚未就绪；严格模式下将按 Fail-Closed
              原则直接拒绝执行 Shell 命令。
            </div>
          )}
        </CardGroup>
      )}
    </>
  );
}
