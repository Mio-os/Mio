import { useCallback, useEffect, useRef, useState } from "react";
import { Badge, Button, EmptyState, Surface, TextArea } from "@/designsystem";
import { useClientScope } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";

export interface ToolDescriptionItem {
  name: string;
  defaultDescription: string;
}

interface ToolDescriptionCardProps {
  name: string;
  value: string;
  isCustomized: boolean;
  syncState: "idle" | "saving" | "saved";
  disabled?: boolean;
  onChange: (next: string) => void;
  onBlur: () => void;
  onReset: () => void;
}

/**
 * 全站统一工具描述编辑卡（1:1 对齐安卓 `ToolDescriptionCard.kt`）：
 * 本地工具详情、MCP 工具清单与插件工具区三处共用同一张卡片与防抖自动落盘体验。
 */
export function ToolDescriptionCard({
  name,
  value,
  isCustomized,
  syncState,
  disabled = false,
  onChange,
  onBlur,
  onReset,
}: ToolDescriptionCardProps) {
  return (
    <Surface
      slot="controlInset"
      radius="md"
      data-tool-description-card={name}
      className="flex flex-col gap-2 px-3.5 py-3"
    >
      <div className="flex min-h-[22px] items-center justify-between gap-2">
        <div className="flex min-w-0 items-center gap-2">
          <span className="truncate font-mono text-[length:var(--mio-text-base)] font-semibold text-[var(--mio-text)]">
            {name}
          </span>
          {isCustomized && (
            <Badge tone="accent" size="xs">
              已自定义
            </Badge>
          )}
        </div>
        <div className="flex shrink-0 items-center gap-2">
          {syncState !== "idle" && (
            <span className="text-[length:var(--mio-text-xs)] text-[var(--mio-text-muted)]">
              {syncState === "saving" ? "正在同步…" : "已保存"}
            </span>
          )}
          {isCustomized && (
            <Button size="xs" variant="ghost" disabled={disabled} onClick={onReset}>
              恢复默认
            </Button>
          )}
        </div>
      </div>

      <TextArea
        rows={2}
        disabled={disabled}
        aria-label={`${name} 描述`}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        onBlur={onBlur}
        placeholder="输入给模型看的工具描述（留空自动恢复默认）"
        className="min-h-[54px] text-[length:var(--mio-text-sm)] leading-relaxed"
      />
    </Surface>
  );
}

interface ToolDescriptionListProps {
  items: readonly ToolDescriptionItem[];
  /** 外部已加载好的覆盖映射；未传时组件内部自动按当前节点加载。 */
  overrides?: Record<string, string>;
  onOverridesChange?: (next: Record<string, string>) => void;
  onError?: (err: string | null) => void;
  emptyClassName?: string;
}

/**
 * 统一工具描述卡片组：一工具一卡，直接原位编辑 + 350ms 防抖自动保存 + 失焦/卸载自动落盘。
 */
export function ToolDescriptionList({
  items,
  overrides: controlledOverrides,
  onOverridesChange,
  onError,
  emptyClassName = "py-8",
}: ToolDescriptionListProps) {
  const client = useNodeStore((s) => s.client);
  const scope = useClientScope(client);
  const scopeRev = useScopeRevision("tools", "tool_catalog");
  const isControlled = controlledOverrides !== undefined;

  const [internalOverrides, setInternalOverrides] = useState<Record<string, string>>({});
  const overrides = isControlled ? controlledOverrides : internalOverrides;
  const [drafts, setDrafts] = useState<Record<string, string>>({});
  const [syncStates, setSyncStates] = useState<Record<string, "idle" | "saving" | "saved">>({});

  const timersRef = useRef<Map<string, number>>(new Map());
  const fadeTimersRef = useRef<Map<string, number>>(new Map());
  const pendingValuesRef = useRef<Map<string, string>>(new Map());
  const overridesRef = useRef(overrides);
  overridesRef.current = overrides;

  const clearAllTimers = useCallback(() => {
    for (const id of timersRef.current.values()) window.clearTimeout(id);
    timersRef.current.clear();
    for (const id of fadeTimersRef.current.values()) window.clearTimeout(id);
    fadeTimersRef.current.clear();
    pendingValuesRef.current.clear();
  }, []);

  // 切节点时彻底清空草稿与定时器，防止跨节点错写
  useEffect(() => {
    clearAllTimers();
    setDrafts({});
    setSyncStates({});
    if (!isControlled) setInternalOverrides({});
  }, [client, isControlled, clearAllTimers]);

  // 非受控模式下自动拉取当前节点的工具描述覆盖表
  const mountedRef = useRef(true);
  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  useEffect(() => {
    if (isControlled || items.length === 0) return;
    const run = scope.beginChannel("desc-load");
    if (!run || typeof run.client.getToolDescriptions !== "function") return;
    void run.client
      .getToolDescriptions()
      .then((map) => {
        run.apply(() => {
          if (mountedRef.current) setInternalOverrides(map);
        });
      })
      .catch((e) => {
        run.apply(() => {
          if (mountedRef.current) onError?.(e instanceof Error ? e.message : String(e));
        });
      });
    return () => {
      scope.invalidateChannel("desc-load");
    };
  }, [isControlled, items.length, client, scope, scopeRev, onError]);

  const applyOverrides = useCallback(
    (updater: (prev: Record<string, string>) => Record<string, string>) => {
      const next = updater(overridesRef.current);
      overridesRef.current = next;
      if (isControlled) onOverridesChange?.(next);
      else setInternalOverrides(next);
    },
    [isControlled, onOverridesChange],
  );

  const commitSave = useCallback(
    (toolName: string, wireValue: string) => {
      const pendingTimer = timersRef.current.get(toolName);
      if (pendingTimer !== undefined) {
        window.clearTimeout(pendingTimer);
        timersRef.current.delete(toolName);
      }
      pendingValuesRef.current.delete(toolName);
      const run = scope.beginChannel(`desc-save:${toolName}`);
      if (!run || typeof run.client.setToolDescription !== "function") return;
      setSyncStates((prev) => ({ ...prev, [toolName]: "saving" }));
      onError?.(null);
      void run.client
        .setToolDescription(toolName, wireValue)
        .then(() => {
          run.apply(() => {
            if (!mountedRef.current) return;
            applyOverrides((prev) => {
              const next = { ...prev };
              if (wireValue) next[toolName] = wireValue;
              else delete next[toolName];
              return next;
            });
            setSyncStates((prev) => ({ ...prev, [toolName]: "saved" }));
            const oldFade = fadeTimersRef.current.get(toolName);
            if (oldFade !== undefined) window.clearTimeout(oldFade);
            fadeTimersRef.current.set(
              toolName,
              window.setTimeout(() => {
                fadeTimersRef.current.delete(toolName);
                run.apply(() => {
                  if (mountedRef.current) {
                    setSyncStates((prev) => ({ ...prev, [toolName]: "idle" }));
                  }
                });
              }, 1600),
            );
          });
        })
        .catch((e) => {
          run.apply(() => {
            if (!mountedRef.current) return;
            setSyncStates((prev) => ({ ...prev, [toolName]: "idle" }));
            onError?.(e instanceof Error ? e.message : String(e));
          });
        });
    },
    [scope, applyOverrides, onError],
  );

  // 卸载时立即冲刷仍在防抖队列里的修改（仅限当前仍绑定同一 client 时，杜绝跨节点卸载错写）
  useEffect(() => {
    const boundClient = client;
    return () => {
      const pendingEntries = Array.from(pendingValuesRef.current.entries());
      clearAllTimers();
      if (pendingEntries.length === 0) return;
      if (
        !boundClient ||
        useNodeStore.getState().client !== boundClient ||
        typeof boundClient.setToolDescription !== "function"
      ) {
        return;
      }
      for (const [toolName, wireValue] of pendingEntries) {
        void boundClient.setToolDescription(toolName, wireValue).catch((err) => {
          console.warn("[ToolDescriptionList] flush on unmount failed:", toolName, err);
        });
      }
    };
  }, [client, clearAllTimers]);

  if (items.length === 0) {
    return <EmptyState className={emptyClassName} />;
  }

  function resolveWireValue(raw: string, defaultDescription: string): string {
    const trimmed = raw.trim();
    if (!trimmed || trimmed === defaultDescription.trim()) return "";
    return trimmed;
  }

  function handleChange(item: ToolDescriptionItem, nextText: string) {
    setDrafts((prev) => ({ ...prev, [item.name]: nextText }));
    const wireValue = resolveWireValue(nextText, item.defaultDescription);
    pendingValuesRef.current.set(item.name, wireValue);
    const oldTimer = timersRef.current.get(item.name);
    if (oldTimer !== undefined) window.clearTimeout(oldTimer);
    setSyncStates((prev) => ({ ...prev, [item.name]: "saving" }));
    timersRef.current.set(
      item.name,
      window.setTimeout(() => {
        timersRef.current.delete(item.name);
        commitSave(item.name, wireValue);
      }, 350),
    );
  }

  function handleBlur(item: ToolDescriptionItem) {
    if (!pendingValuesRef.current.has(item.name)) return;
    const wireValue = pendingValuesRef.current.get(item.name) ?? "";
    commitSave(item.name, wireValue);
  }

  function handleReset(item: ToolDescriptionItem) {
    setDrafts((prev) => {
      const next = { ...prev };
      delete next[item.name];
      return next;
    });
    commitSave(item.name, "");
  }

  return (
    <div className="flex flex-col gap-2.5">
      {items.map((item) => {
        const storedOverride = overrides[item.name];
        const hasDraft = Object.prototype.hasOwnProperty.call(drafts, item.name);
        const value = hasDraft
          ? drafts[item.name]
          : storedOverride !== undefined && storedOverride.length > 0
            ? storedOverride
            : item.defaultDescription;
        const isCustomized = hasDraft
          ? resolveWireValue(drafts[item.name], item.defaultDescription).length > 0
          : Boolean(storedOverride && storedOverride.trim() && storedOverride.trim() !== item.defaultDescription.trim());

        return (
          <ToolDescriptionCard
            key={item.name}
            name={item.name}
            value={value}
            isCustomized={isCustomized}
            syncState={syncStates[item.name] ?? "idle"}
            disabled={!client}
            onChange={(next) => handleChange(item, next)}
            onBlur={() => handleBlur(item)}
            onReset={() => handleReset(item)}
          />
        );
      })}
    </div>
  );
}
