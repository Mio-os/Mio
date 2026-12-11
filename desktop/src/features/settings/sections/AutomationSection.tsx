import { useEffect, useRef, useState } from "react";
import type { AutomationTask, AutomationTrigger } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "./SocketGuard";

function formatTrigger(t?: AutomationTrigger): string {
  if (!t) return "手动触发";
  switch (t.type) {
    case "daily":
      return `每日 ${t.time}`;
    case "every":
      return `每 ${t.intervalSeconds}s`;
    case "cron":
      return `Cron: ${t.expression}`;
    case "rounds":
      return `每 ${t.everyNTurns} 轮`;
    default:
      return t.type;
  }
}

interface AutomationSectionProps {
  createSignal: number;
}

/**
 * 设置分区：自动化任务（清爽列表 + 右上角 `+` 弹窗新建）。
 */
export function AutomationSection({ createSignal }: AutomationSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [tasks, setTasks] = useState<AutomationTask[]>([]);
  const [createOpen, setCreateOpen] = useState(false);
  const [title, setTitle] = useState("");
  const [dailyTime, setDailyTime] = useState("09:00");
  const [prompt, setPrompt] = useState("");
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function reload() {
    if (!client) return;
    setTasks(await client.listAutomations());
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setTitle("");
      setDailyTime("09:00");
      setPrompt("");
      setCreateOpen(true);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return <DisconnectedCard />;

  async function handleCreate() {
    if (!client || !title.trim()) return;
    const now = Date.now();
    const task: AutomationTask = {
      id: `auto-${now}`,
      title: title.trim(),
      kind: "USER",
      enabled: true,
      triggers: [{ type: "daily", time: dailyTime || "09:00", zone: "Asia/Shanghai" }],
      anchorType: "GLOBAL",
      anchorId: "",
      execution: "CHILD",
      modelId: "",
      presetId: "",
      toolGroups: [],
      recurring: true,
      createdAt: now,
      updatedAt: now,
      runCount: 0,
      prompt: prompt.trim(),
    };
    await client.upsertAutomation(task);
    setCreateOpen(false);
    await reload();
    setNotice("自动化任务已创建");
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <EntityCard className="flex flex-col gap-2.5">
        <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
          定时任务（{tasks.length}）
        </div>
        {tasks.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          <div className="flex flex-col gap-2">
            {tasks.map((t) => (
              <div
                key={t.id}
                className="flex items-center justify-between gap-3 rounded-[13px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3.5 py-3"
              >
                <div className="min-w-0">
                  <div className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                    {t.title}
                  </div>
                  <div className="text-[11.5px] text-[var(--mio-text-muted)]">
                    {formatTrigger(t.triggers[0])} · 已运行 {t.runCount} 次
                  </div>
                </div>
                <div className="flex shrink-0 items-center gap-2">
                  <button
                    type="button"
                    onClick={() =>
                      void client
                        .runAutomation(t.id)
                        .then(() => {
                          setNotice(`已触发：${t.title}`);
                          return reload();
                        })
                        .catch((e) => setError(String(e)))
                    }
                    className={GHOST_BTN_CLS}
                  >
                    运行
                  </button>
                  <TactileSwitch
                    checked={t.enabled}
                    onChange={(enabled) =>
                      void client.upsertAutomation({ ...t, enabled }).then(() => reload())
                    }
                    label={t.title}
                  />
                  <IconButton
                    label="删除任务"
                    size="sm"
                    danger
                    onClick={() => void client.deleteAutomation(t.id).then(() => reload())}
                  >
                    <AppIcons.Delete className="h-3.5 w-3.5" />
                  </IconButton>
                </div>
              </div>
            ))}
          </div>
        )}
      </EntityCard>

      <ModalDialog open={createOpen} onClose={() => setCreateOpen(false)} maxWidthClass="max-w-[460px]">
        <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
          <span className="text-[15px] font-semibold text-[var(--mio-text)]">新建自动化任务</span>
          <IconButton label="关闭" size="sm" onClick={() => setCreateOpen(false)}>
            <AppIcons.Close className="h-4 w-4" />
          </IconButton>
        </div>
        <div className="flex flex-col gap-3.5 p-5">
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1fr_130px]">
            <FieldLabel label="任务标题">
              <input autoFocus value={title} onChange={(e) => setTitle(e.target.value)} className={FIELD_CLS} />
            </FieldLabel>
            <FieldLabel label="每日时刻">
              <input
                value={dailyTime}
                onChange={(e) => setDailyTime(e.target.value)}
                placeholder="09:00"
                className={`${FIELD_CLS} font-mono`}
              />
            </FieldLabel>
          </div>
          <FieldLabel label="触发指令">
            <textarea
              rows={3}
              value={prompt}
              onChange={(e) => setPrompt(e.target.value)}
              className={`${FIELD_CLS} resize-y`}
            />
          </FieldLabel>
          <div className="flex justify-end gap-2 pt-1">
            <button type="button" onClick={() => setCreateOpen(false)} className={GHOST_BTN_CLS}>
              取消
            </button>
            <button
              type="button"
              disabled={!title.trim()}
              onClick={() => void handleCreate()}
              className={PRIMARY_BTN_CLS}
            >
              创建任务
            </button>
          </div>
        </div>
      </ModalDialog>
    </div>
  );
}
