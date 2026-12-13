import { useEffect, useRef, useState } from "react";
import { getShellCapabilities } from "@/api/capabilities";
import {
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  FIELD_CLS,
  FieldLabel,
  IconButton,
  ListRow,
  MasterDetailLayout,
  PRIMARY_BTN_CLS,
  SegmentedPill,
  StatusBanner,
  SwitchRow,
  type SegmentedOption,
} from "@/designsystem";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { PageColumnResizeHandles } from "@/shared/layout/PageColumnResizeHandles";
import { useChatStore } from "@/store/chatStore";
import { usePetStore, type PetBindKind } from "@/store/petStore";
import { PET_FORMAT_LABELS, type PetPackEntry } from "./core/petPackSpec";
import { PetCanvasStage } from "./PetCanvasStage";

type PetsTab = "stage" | "packs" | "config";

interface PetsPageProps {
  visible?: boolean;
}

/**
 * 全屏覆盖页：伙伴（交互预览舞台 + 主从内联动画包选择器 + 双宿主互斥与 Agent 状态联动配置）。
 * - 动画包页采用全站标准 `MasterDetailLayout` + `ListRow`（零缩放变形、零弹窗，单击即选用并右侧实时试演全部动作）。
 */
export function PetsPage({ visible = true }: PetsPageProps) {
  const [tab, setTab] = useState<PetsTab>("stage");
  const [deletePackTarget, setDeletePackTarget] = useState<PetPackEntry | null>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);
  const stageRef = useRef<HTMLDivElement>(null);
  const scrollRef = useRef<HTMLDivElement>(null);

  const pet = usePetStore();
  const shellCaps = getShellCapabilities();
  const sessions = useChatStore((s) => s.sessions);
  const assistants = useChatStore((s) => s.assistants);

  useEffect(() => {
    if (pet.packs.length === 0 || !pet.loadedPack) {
      void pet.initPacks();
    }
  }, []);

  useEffect(() => {
    if (!pet.notice) return;
    const timer = window.setTimeout(() => {
      usePetStore.getState().clearBanner();
    }, 4200);
    return () => window.clearTimeout(timer);
  }, [pet.notice]);

  const tabs: readonly SegmentedOption<PetsTab>[] = [
    { value: "stage", label: "舞台与运行", icon: <AppIcons.Pets className="h-3.5 w-3.5" /> },
    { value: "packs", label: `动画包 (${pet.packs.length})`, icon: <AppIcons.Layers className="h-3.5 w-3.5" /> },
    { value: "config", label: "绑定与尺寸", icon: <AppIcons.ConfigBox className="h-3.5 w-3.5" /> },
  ];

  const selectedPackEntry =
    pet.packs.find((p) => p.id === pet.selectedPackId) ?? pet.packs[0] ?? null;

  const bindSummary =
    pet.bindKind === "session"
      ? pet.bindId
        ? sessions.find((s) => s.id === pet.bindId)?.title || "指定会话"
        : "未选择会话"
      : pet.bindKind === "assistant"
        ? pet.bindId
          ? assistants.find((a) => a.id === pet.bindId)?.name || "指定角色卡"
          : "未选择角色卡"
        : "跟随当前对话";

  const hostSummary =
    pet.inAppEnabled && pet.desktopOverlayEnabled && shellCaps.desktopPetOverlay
      ? "前后台自动交接"
      : pet.desktopOverlayEnabled && shellCaps.desktopPetOverlay
        ? "仅桌面悬浮"
        : pet.inAppEnabled
          ? "应用内悬浮"
          : "已关闭";

  return (
    <div ref={stageRef} className="relative flex min-h-0 min-w-0 flex-1 overflow-hidden">
      <div
        ref={scrollRef}
        className="mio-scroll-reserved mio-scroll-top-fade mt-[var(--mio-top-bar-inset,54px)] min-h-0 flex-1 pl-7 pr-[22px] pb-8 pt-4"
      >
        <input
          ref={fileInputRef}
          type="file"
          accept=".zip"
          className="hidden"
          onChange={(e) => {
            const f = e.target.files?.[0];
            e.target.value = "";
            if (f) void pet.importZip(f);
          }}
        />

        <div className="mx-auto flex w-full max-w-[var(--mio-page-column)] flex-col gap-5">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <SegmentedPill
              value={tab}
              options={tabs}
              onChange={(next) => {
                pet.clearBanner();
                setTab(next);
              }}
              size="sm"
            />
            {tab === "packs" && (
              <button
                type="button"
                onClick={() => fileInputRef.current?.click()}
                className={PRIMARY_BTN_CLS}
              >
                <AppIcons.Add className="h-3.5 w-3.5" />
                <span>导入 ZIP</span>
              </button>
            )}
          </div>
          <StatusBanner error={pet.error} notice={pet.notice} />

          {tab === "stage" && (
            <div className="grid grid-cols-1 gap-6 lg:grid-cols-[1.15fr_1fr]">
              <div className="mio-slot-card flex flex-col gap-4 rounded-[15px] p-5">
                <div className="flex items-center justify-between gap-3">
                  <div className="min-w-0">
                    <div className="text-[11.5px] text-[var(--mio-text-muted)]">当前动画包</div>
                    <div className="mio-ink-heading truncate text-[16px] font-semibold">
                      {pet.loadedPack?.entry.name ?? "Mio 小团子"}
                    </div>
                  </div>
                  <button
                    type="button"
                    onClick={() => pet.toggleRunning()}
                    className={
                      pet.running
                        ? "mio-tactile inline-flex h-9 shrink-0 cursor-pointer items-center gap-2 rounded-full bg-[var(--mio-danger-soft)] px-4 text-[12.5px] font-medium text-[var(--mio-danger)]"
                        : `${PRIMARY_BTN_CLS} h-9 rounded-full px-4`
                    }
                  >
                    {pet.running ? (
                      <>
                        <AppIcons.Stop className="h-4 w-4" />
                        <span>停止伙伴</span>
                      </>
                    ) : (
                      <>
                        <AppIcons.Pets className="h-4 w-4" />
                        <span>启动伙伴</span>
                      </>
                    )}
                  </button>
                </div>

                <PetCanvasStage pack={pet.loadedPack} visible={visible && tab === "stage"} />
              </div>

              <div className="flex flex-col gap-5">
                <div className="grid grid-cols-2 gap-x-6 gap-y-4 px-2 pt-1">
                  <div>
                    <div className="text-[11.5px] text-[var(--mio-text-muted)]">运行状态</div>
                    <div className="mio-ink-metric mt-0.5 text-[22px] font-semibold">
                      {pet.running ? "运行中" : "已休眠"}
                    </div>
                  </div>
                  <div>
                    <div className="text-[11.5px] text-[var(--mio-text-muted)]">可用动作</div>
                    <div className="mio-ink-metric mt-0.5 font-mono text-[22px] font-semibold">
                      {pet.loadedPack?.entry.clipCount ?? 12}
                    </div>
                  </div>
                  <div>
                    <div className="text-[11.5px] text-[var(--mio-text-muted)]">绑定目标</div>
                    <div className="mt-0.5 truncate text-[15px] font-medium text-[var(--mio-text)]">
                      {bindSummary}
                    </div>
                  </div>
                  <div>
                    <div className="text-[11.5px] text-[var(--mio-text-muted)]">显示宿主</div>
                    <div className="mt-0.5 truncate text-[15px] font-medium text-[var(--mio-text)]">
                      {hostSummary}
                    </div>
                  </div>
                </div>

                <CardGroup title="快捷控制" divided bodyClassName="flex flex-col">
                  <SwitchRow
                    label="应用内悬浮显示"
                    checked={pet.inAppEnabled}
                    onChange={(v) => pet.updateSettings({ inAppEnabled: v })}
                    className="pb-2.5"
                  />
                  <SwitchRow
                    label="系统桌面悬浮窗"
                    description={
                      shellCaps.desktopPetOverlay
                        ? pet.inAppEnabled
                          ? "双开时主窗显示应用内，切后台自动交接至桌面悬浮"
                          : "无边框透明置顶小窗，支持拖出应用外"
                        : "仅在 Tauri 桌面客户端中启用"
                    }
                    checked={shellCaps.desktopPetOverlay && pet.desktopOverlayEnabled}
                    disabled={!shellCaps.desktopPetOverlay}
                    onChange={(v) => pet.updateSettings({ desktopOverlayEnabled: v })}
                    className="py-2.5"
                  />
                  <SwitchRow
                    label="自主漫游与爬墙"
                    checked={pet.autoRoam}
                    onChange={(v) => pet.updateSettings({ autoRoam: v })}
                    className="py-2.5"
                  />
                  <SwitchRow
                    label="状态与台词气泡"
                    checked={pet.speechBubble}
                    onChange={(v) => pet.updateSettings({ speechBubble: v })}
                    className="py-2.5"
                  />
                  <SwitchRow
                    label="任务完成语音播报"
                    description="使用已启用的 TTS 渠道朗读任务完成摘要"
                    checked={pet.ttsAutoRead}
                    onChange={(v) => pet.updateSettings({ ttsAutoRead: v })}
                    className="pt-2.5"
                  />
                </CardGroup>
              </div>
            </div>
          )}

          {tab === "packs" && (
            <MasterDetailLayout
              leftWidth={268}
              listTitle={`动画包（${pet.packs.length}）`}
              emptyIcon="Pets"
              listEmpty={pet.packs.length === 0}
              listContent={pet.packs.map((entry) => {
                const selected = entry.id === pet.selectedPackId;
                return (
                  <ListRow
                    key={entry.id}
                    appearance="grouped"
                    active={selected}
                    stopTrailingPropagation
                    onClick={() => void pet.selectPack(entry.id)}
                    leading={
                      <span
                        className={`flex h-7 w-7 items-center justify-center rounded-full ${
                          selected
                            ? "bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]"
                            : "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]"
                        }`}
                      >
                        {selected ? (
                          <AppIcons.Copied className="h-3.5 w-3.5" />
                        ) : (
                          <AppIcons.Pets className="h-3.5 w-3.5" />
                        )}
                      </span>
                    }
                    title={entry.name}
                    badge={
                      <span className="rounded-full bg-[var(--mio-surface-container)] px-1.5 py-0.5 text-[10px] text-[var(--mio-text-muted)]">
                        {PET_FORMAT_LABELS[entry.format]}
                      </span>
                    }
                    subtitle={`${entry.clipCount} 个动作${selected ? " · 使用中" : ""}`}
                    trailing={
                      !entry.builtIn ? (
                        <IconButton
                          label="删除动画包"
                          size="sm"
                          danger
                          onClick={() => setDeletePackTarget(entry)}
                        >
                          <AppIcons.Delete className="h-3.5 w-3.5" />
                        </IconButton>
                      ) : undefined
                    }
                  />
                );
              })}
              detailContent={
                !selectedPackEntry ? null : (
                  <CardGroup bodyClassName="flex flex-col gap-4">
                    <DetailPanelHeader
                      leading={
                        <span className="flex h-9 w-9 items-center justify-center rounded-full bg-[var(--mio-accent-soft)]/65 text-[var(--mio-accent)]">
                          <AppIcons.Pets className="h-5 w-5" />
                        </span>
                      }
                      title={selectedPackEntry.name}
                      subtitle={`${PET_FORMAT_LABELS[selectedPackEntry.format]} · ${selectedPackEntry.clipCount} 个动作 · 兼容 mio-pet-v1 与精灵图 ZIP`}
                      actions={
                        <span className="rounded-full bg-[var(--mio-accent-soft)]/75 px-2.5 py-0.5 text-[11.5px] font-medium text-[var(--mio-accent-soft-fg)]">
                          {pet.loadingPack ? "切换中…" : "当前使用"}
                        </span>
                      }
                    />
                    <PetCanvasStage
                      pack={pet.loadedPack}
                      visible={visible && tab === "packs"}
                      size={196}
                      showActionChips
                    />
                  </CardGroup>
                )
              }
            />
          )}

          {tab === "config" && (
            <CardGroup title="绑定会话与外观尺寸" bodyClassName="flex flex-col gap-4">
              <div className="grid grid-cols-1 gap-3.5 sm:grid-cols-2">
                <FieldLabel label="Agent 联动目标">
                  <select
                    value={pet.bindKind}
                    onChange={(e) =>
                      pet.updateSettings({ bindKind: e.target.value as PetBindKind, bindId: "" })
                    }
                    className={FIELD_CLS}
                  >
                    <option value="active">跟随当前打开的对话</option>
                    <option value="session">固定绑定某个会话</option>
                    <option value="assistant">固定绑定某个角色卡</option>
                  </select>
                </FieldLabel>

                {pet.bindKind === "session" && (
                  <FieldLabel label="选择会话">
                    <select
                      value={pet.bindId}
                      onChange={(e) => pet.updateSettings({ bindId: e.target.value })}
                      className={FIELD_CLS}
                    >
                      <option value="">请选择会话…</option>
                      {sessions.map((s) => (
                        <option key={s.id} value={s.id}>
                          {s.title || s.id.slice(0, 8)}
                        </option>
                      ))}
                    </select>
                  </FieldLabel>
                )}

                {pet.bindKind === "assistant" && (
                  <FieldLabel label="选择角色卡">
                    <select
                      value={pet.bindId}
                      onChange={(e) => pet.updateSettings({ bindId: e.target.value })}
                      className={FIELD_CLS}
                    >
                      <option value="">请选择角色卡…</option>
                      {assistants.map((a) => (
                        <option key={a.id} value={a.id}>
                          {a.name}
                        </option>
                      ))}
                    </select>
                  </FieldLabel>
                )}
              </div>

              <FieldLabel label={`伙伴显示尺寸（${pet.sizePx} px）`}>
                <input
                  type="range"
                  min={96}
                  max={220}
                  step={4}
                  value={pet.sizePx}
                  onChange={(e) => pet.updateSettings({ sizePx: Number(e.target.value) })}
                  className="w-full accent-[var(--mio-accent)]"
                />
              </FieldLabel>
            </CardGroup>
          )}
        </div>

        <ConfirmDialog
          open={deletePackTarget !== null}
          title="删除动画包？"
          description={
            deletePackTarget
              ? `确定删除自定义动画包「${deletePackTarget.name}」？若正在使用将自动回退至内置形象。`
              : undefined
          }
          confirmLabel="删除"
          danger
          onClose={() => setDeletePackTarget(null)}
          onConfirm={() => {
            if (!deletePackTarget) return;
            const id = deletePackTarget.id;
            setDeletePackTarget(null);
            void pet.removePack(id);
          }}
        />
      </div>
      <PageColumnResizeHandles
        stageRef={stageRef}
        scrollElementRef={scrollRef}
        padClassName="px-7"
        horizontalPadPx={56}
      />
    </div>
  );
}
