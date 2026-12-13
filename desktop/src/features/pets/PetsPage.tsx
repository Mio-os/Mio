import { useEffect, useRef, useState } from "react";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { FIELD_CLS, FieldLabel, PRIMARY_BTN_CLS, StatusBanner } from "@/designsystem";
import { PageColumnResizeHandles } from "@/shared/layout/PageColumnResizeHandles";
import { getShellCapabilities } from "@/api/capabilities";
import { useChatStore } from "@/store/chatStore";
import { usePetStore, type PetBindKind } from "@/store/petStore";
import { loadPetPack } from "./core/petPackStorage";
import { PET_FORMAT_LABELS, type LoadedPetPack, type PetPackEntry } from "./core/petPackSpec";
import { PetCanvasStage } from "./PetCanvasStage";

type PetsTab = "stage" | "packs" | "config";

interface PetsPageProps {
  visible?: boolean;
}

/**
 * 全屏覆盖页：伙伴（交互预览舞台 + 动画包导入管理 + 双宿主互斥与 Agent 状态联动配置）。
 */
export function PetsPage({ visible = true }: PetsPageProps) {
  const [tab, setTab] = useState<PetsTab>("stage");
  const [auditionPack, setAuditionPack] = useState<LoadedPetPack | null>(null);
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
    return () => {
      auditionPack?.dispose();
    };
  }, [auditionPack]);

  useEffect(() => {
    if (!pet.notice) return;
    const timer = window.setTimeout(() => {
      usePetStore.getState().clearBanner();
    }, 4200);
    return () => window.clearTimeout(timer);
  }, [pet.notice]);

  async function openPackAudition(entry: PetPackEntry) {
    auditionPack?.dispose();
    const loaded = await loadPetPack(entry.id).catch(() => null);
    if (loaded) setAuditionPack(loaded);
  }

  const tabs: readonly SegmentedOption<PetsTab>[] = [
    { value: "stage", label: "舞台与运行", icon: <AppIcons.Pets className="h-3.5 w-3.5" /> },
    { value: "packs", label: `动画包 (${pet.packs.length})`, icon: <AppIcons.Layers className="h-3.5 w-3.5" /> },
    { value: "config", label: "绑定与尺寸", icon: <AppIcons.ConfigBox className="h-3.5 w-3.5" /> },
  ];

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
              className="mio-tactile inline-flex h-8 shrink-0 cursor-pointer items-center gap-1.5 rounded-full bg-[var(--mio-accent)] px-3.5 text-[12.5px] font-medium text-[var(--mio-accent-fg)]"
            >
              <AppIcons.Add className="h-4 w-4" />
              <span>导入 ZIP</span>
            </button>
          )}
        </div>
        <StatusBanner error={pet.error} notice={pet.notice} />

          {tab === "stage" && (
            <div className="grid grid-cols-1 gap-6 lg:grid-cols-[1.15fr_1fr]">
              {/* 左侧：实时交互舞台卡（认领 card 材质槽） */}
              <div className="mio-slot-card flex flex-col gap-4 rounded-[22px] p-5">
                <div className="flex items-center justify-between">
                  <div>
                    <div className="text-[11.5px] text-[var(--mio-text-muted)]">当前动画包</div>
                    <div className="mio-ink-heading text-[16px] font-semibold">
                      {pet.loadedPack?.entry.name ?? "Mio 小团子"}
                    </div>
                  </div>
                  <button
                    type="button"
                    onClick={() => pet.toggleRunning()}
                    className={
                      pet.running
                        ? "mio-tactile inline-flex h-10 cursor-pointer items-center gap-2 rounded-full bg-[var(--mio-danger-soft)] px-5 text-[13px] font-medium text-[var(--mio-danger)]"
                        : `${PRIMARY_BTN_CLS} h-10 rounded-full px-5`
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

              {/* 右侧：无框指标摘要 + 快捷开关卡 */}
              <div className="flex flex-col gap-5">
                <div className="grid grid-cols-2 gap-x-6 gap-y-4 px-1 pt-1">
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

                <EntityCard className="flex flex-col gap-3.5">
                  <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">快捷控制</div>
                  <div className="flex items-center justify-between">
                    <span className="text-[13px] text-[var(--mio-text)]">应用内悬浮显示</span>
                    <TactileSwitch
                      checked={pet.inAppEnabled}
                      onChange={(v) => pet.updateSettings({ inAppEnabled: v })}
                      label="应用内悬浮显示"
                    />
                  </div>
                  <div className="flex items-center justify-between">
                    <div>
                      <div className="text-[13px] text-[var(--mio-text)]">Windows 系统桌面悬浮窗</div>
                      <div className="text-[11px] text-[var(--mio-text-muted)]">
                        {shellCaps.desktopPetOverlay
                          ? pet.inAppEnabled
                            ? "双开时主窗显示应用内，切后台自动交接至桌面悬浮"
                            : "无边框透明置顶小窗，支持拖出应用外"
                          : "仅在 Tauri 桌面客户端中启用"}
                      </div>
                    </div>
                    <TactileSwitch
                      checked={shellCaps.desktopPetOverlay && pet.desktopOverlayEnabled}
                      disabled={!shellCaps.desktopPetOverlay}
                      onChange={(v) => pet.updateSettings({ desktopOverlayEnabled: v })}
                      label="系统桌面悬浮窗"
                    />
                  </div>
                  <div className="flex items-center justify-between">
                    <span className="text-[13px] text-[var(--mio-text)]">自主漫游与爬墙</span>
                    <TactileSwitch
                      checked={pet.autoRoam}
                      onChange={(v) => pet.updateSettings({ autoRoam: v })}
                      label="自主漫游"
                    />
                  </div>
                  <div className="flex items-center justify-between">
                    <span className="text-[13px] text-[var(--mio-text)]">状态与台词气泡</span>
                    <TactileSwitch
                      checked={pet.speechBubble}
                      onChange={(v) => pet.updateSettings({ speechBubble: v })}
                      label="状态气泡"
                    />
                  </div>
                  <div className="flex items-center justify-between">
                    <div>
                      <div className="text-[13px] text-[var(--mio-text)]">任务完成语音播报</div>
                      <div className="text-[11px] text-[var(--mio-text-muted)]">
                        使用已启用的 TTS 渠道朗读任务完成摘要
                      </div>
                    </div>
                    <TactileSwitch
                      checked={pet.ttsAutoRead}
                      onChange={(v) => pet.updateSettings({ ttsAutoRead: v })}
                      label="任务完成语音播报"
                    />
                  </div>
                </EntityCard>
              </div>
            </div>
          )}

          {tab === "packs" && (
            <EntityCard className="flex flex-col gap-2.5">
              <div className="flex items-center justify-between">
                <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">
                  动画包（{pet.packs.length}）
                </span>
                <span className="text-[11.5px] text-[var(--mio-text-muted)]">
                  兼容安卓 mio-pet-v1 与 Codex / DSH 精灵图 ZIP 包
                </span>
              </div>

              <div className="flex flex-col gap-2">
                {pet.packs.map((entry) => {
                  const selected = entry.id === pet.selectedPackId;
                  return (
                    <div
                      key={entry.id}
                      onClick={() => void openPackAudition(entry)}
                      className={`mio-tactile flex cursor-pointer items-center justify-between gap-3 rounded-[14px] border px-4 py-3 ${
                        selected
                          ? "border-[var(--mio-accent)]/65 bg-[var(--mio-accent-soft)]/40"
                          : "border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35"
                      }`}
                    >
                      <div className="flex min-w-0 items-center gap-3">
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            void pet.selectPack(entry.id);
                          }}
                          aria-label={`选用 ${entry.name}`}
                          className={`flex h-5 w-5 shrink-0 cursor-pointer items-center justify-center rounded-full border-2 ${
                            selected
                              ? "border-[var(--mio-accent)] bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]"
                              : "border-[var(--mio-outline)]"
                          }`}
                        >
                          {selected && <span className="h-2 w-2 rounded-full bg-current" />}
                        </button>
                        <div className="min-w-0">
                          <div className="flex items-center gap-2">
                            <span className="truncate text-[13.5px] font-medium text-[var(--mio-text)]">
                              {entry.name}
                            </span>
                            <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px] text-[var(--mio-text-muted)]">
                              {PET_FORMAT_LABELS[entry.format]}
                            </span>
                          </div>
                          <div className="text-[11.5px] text-[var(--mio-text-muted)]">
                            {entry.clipCount} 个动作 · 点击预览全部动作
                          </div>
                        </div>
                      </div>

                      {!entry.builtIn && (
                        <IconButton
                          label="删除动画包"
                          size="sm"
                          danger
                          onClick={(e) => {
                            e.stopPropagation();
                            setDeletePackTarget(entry);
                          }}
                        >
                          <AppIcons.Delete className="h-3.5 w-3.5" />
                        </IconButton>
                      )}
                    </div>
                  );
                })}
              </div>
            </EntityCard>
          )}

          {tab === "config" && (
            <EntityCard className="flex flex-col gap-4">
              <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
                绑定会话与外观尺寸
              </div>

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
            </EntityCard>
          )}
      </div>

      {/* 动画包全动作实时预览弹窗 */}
      <ModalDialog
        open={auditionPack !== null}
        onClose={() => {
          auditionPack?.dispose();
          setAuditionPack(null);
        }}
        maxWidthClass="max-w-[440px]"
      >
        {auditionPack && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="truncate text-[15px] font-semibold text-[var(--mio-text)]">
                {auditionPack.entry.name}
              </span>
              <IconButton
                label="关闭"
                size="sm"
                onClick={() => {
                  auditionPack.dispose();
                  setAuditionPack(null);
                }}
              >
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="p-5">
              <PetCanvasStage pack={auditionPack} size={180} showActionChips />
            </div>
          </>
        )}
      </ModalDialog>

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
