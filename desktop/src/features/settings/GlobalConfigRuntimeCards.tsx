import { useEffect, useState } from "react";
import { resolveSandboxSwitchState } from "@/api/capabilities";
import type { SessionConfig } from "@/api/types";
import { Badge, CardGroup, FieldLabel, SwitchRow, TextInput } from "@/designsystem";

interface GlobalConfigRuntimeCardsProps {
  cfg: SessionConfig;
  serverInfo: Parameters<typeof resolveSandboxSwitchState>[0];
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

/** 通用设置 · 全局配置下区：上下文压缩、自动记忆提取与 OS 沙箱 / Shadow-Git 快照。 */
export function GlobalConfigRuntimeCards({
  cfg,
  serverInfo,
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

  return (
    <>
      <CardGroup title="上下文压缩与记忆" bodyClassName="flex flex-col gap-3.5">
        <div className="grid grid-cols-2 gap-3.5 sm:grid-cols-4">
          <FieldLabel
            label="预压缩阈值 (%)"
            hint="0 关闭，30–90，基于模型上下文窗口（未填默认 162K）"
          >
            <TextInput
              type="number"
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
          </FieldLabel>
          <FieldLabel
            label="触顶压缩 (%)"
            hint="0 关闭，50–95，基于模型上下文窗口（未填默认 162K）"
          >
            <TextInput
              type="number"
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
          </FieldLabel>
          <FieldLabel label="保留比例 (%)" hint="范围 5–90">
            <TextInput
              type="number"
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
          </FieldLabel>
          <FieldLabel label="压缩比" hint="N:1，范围 2–100">
            <TextInput
              type="number"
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
          sandbox.visible ? (
            <Badge tone={sandbox.ready ? "success" : "warning"} size="sm">
              {sandbox.backendLabel} · {sandbox.ready ? "就绪" : "未就绪"}
            </Badge>
          ) : undefined
        }
        bodyClassName="flex flex-col gap-3"
      >
        <div className="divide-y divide-[var(--mio-hairline)]">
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
        {sandbox.visible && strictSandboxOn && !sandbox.ready && (
          <div className="rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-[12px] text-[var(--mio-danger)]">
            当前节点的 OS 沙箱底座（{sandbox.backendLabel}）尚未就绪；严格模式下将按 Fail-Closed
            原则直接拒绝执行 Shell 命令。
          </div>
        )}
      </CardGroup>
    </>
  );
}
