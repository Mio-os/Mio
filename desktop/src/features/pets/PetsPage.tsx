import { useEffect, useId, useRef, useState } from "react";
import { useShallow } from "zustand/react/shallow";
import { getShellCapabilities, hasNodeCapability } from "@/api/capabilities";
import {
  AppIcons,
  Badge,
  Button,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  FieldLabel,
  IconButton,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  Select,
  Slider,
  StatusBanner,
  Surface,
  SwitchRow,
  type SegmentedOption,
} from "@/designsystem";
import { PageStageShell } from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";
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
  const bindKindLabelId = useId();
  const [tab, setTab] = useState<PetsTab>("stage");
  const [deletePackTarget, setDeletePackTarget] = useState<PetPackEntry | null>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);

  const pet = usePetStore(
    useShallow((s) => ({
      running: s.running,
      inAppEnabled: s.inAppEnabled,
      desktopOverlayEnabled: s.desktopOverlayEnabled,
      autoRoam: s.autoRoam,
      speechBubble: s.speechBubble,
      ttsAutoRead: s.ttsAutoRead,
      bindKind: s.bindKind,
      bindId: s.bindId,
      sizePx: s.sizePx,
      packs: s.packs,
      selectedPackId: s.selectedPackId,
      pendingPackId: s.pendingPackId,
      loadedPack: s.loadedPack,
      loadingPack: s.loadingPack,
      error: s.error,
      notice: s.notice,
      initPacks: s.initPacks,
      clearBanner: s.clearBanner,
      toggleRunning: s.toggleRunning,
      updateSettings: s.updateSettings,
      selectPack: s.selectPack,
      importZip: s.importZip,
      removePack: s.removePack,
    })),
  );
  const shellCaps = getShellCapabilities();
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const voiceSupported = !serverInfo || hasNodeCapability(serverInfo, "voice");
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

  const displayedPackId = pet.pendingPackId ?? pet.selectedPackId;
  const selectedPackEntry =
    pet.packs.find((p) => p.id === displayedPackId) ?? pet.packs[0] ?? null;
  const isSwitchingTarget = Boolean(pet.pendingPackId && pet.pendingPackId !== pet.selectedPackId);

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
    <PageStageShell contentClassName="gap-5">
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
              <Button
                onClick={() => fileInputRef.current?.click()}
                variant="primary"
              >
                <AppIcons.Add className="h-3.5 w-3.5" />
                <span>导入 ZIP</span>
              </Button>
            )}
          </div>
          <StatusBanner error={pet.error} notice={pet.notice} onDismiss={pet.clearBanner} />

          {tab === "stage" && (
            <div className="grid grid-cols-1 gap-6 lg:grid-cols-[1.15fr_1fr]">
              <Surface slot="card" className="flex flex-col gap-4 rounded-mio-lg p-5">
                <div className="flex items-center justify-between gap-3">
                  <div className="min-w-0">
                    <div className="text-mio-xs text-[var(--mio-text-muted)]">当前动画包</div>
                    <div className="mio-ink-heading truncate text-mio-lg font-semibold">
                      {pet.loadedPack?.entry.name ?? "Mio 小团子"}
                    </div>
                  </div>
                  <Button
                    variant={pet.running ? "danger" : "primary"}
                    pill
                    onClick={() => pet.toggleRunning()}
                    className="h-9 px-4"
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
                  </Button>
                </div>

                <PetCanvasStage pack={pet.loadedPack} visible={visible && tab === "stage"} />
              </Surface>

              <div className="flex flex-col gap-5">
                <div className="grid grid-cols-2 gap-x-6 gap-y-4 px-2 pt-1">
                  <div>
                    <div className="text-mio-xs text-[var(--mio-text-muted)]">运行状态</div>
                    <div className="mio-ink-metric mt-0.5 text-mio-xl font-semibold">
                      {pet.running ? "运行中" : "已休眠"}
                    </div>
                  </div>
                  <div>
                    <div className="text-mio-xs text-[var(--mio-text-muted)]">可用动作</div>
                    <div className="mio-ink-metric mt-0.5 font-mono text-mio-xl font-semibold">
                      {pet.loadedPack?.entry.clipCount ?? 12}
                    </div>
                  </div>
                  <div>
                    <div className="text-mio-xs text-[var(--mio-text-muted)]">绑定目标</div>
                    <div className="mt-0.5 truncate text-mio-md font-medium text-[var(--mio-text)]">
                      {bindSummary}
                    </div>
                  </div>
                  <div>
                    <div className="text-mio-xs text-[var(--mio-text-muted)]">显示宿主</div>
                    <div className="mt-0.5 truncate text-mio-md font-medium text-[var(--mio-text)]">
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
                  {voiceSupported && (
                    <SwitchRow
                      label="任务完成语音播报"
                      description="使用已启用的 TTS 渠道朗读任务完成摘要"
                      checked={pet.ttsAutoRead}
                      onChange={(v) => pet.updateSettings({ ttsAutoRead: v })}
                      className="pt-2.5"
                    />
                  )}
                </CardGroup>
              </div>
            </div>
          )}

          {tab === "packs" && (
            <MasterDetailLayout
              leftWidth={268}
              mobileLayout="stack"
              mobileStackOrder="detail-first"
              listTitle={`动画包（${pet.packs.length}）`}
              emptyIcon="Pets"
              listEmpty={pet.packs.length === 0}
              listContent={pet.packs.map((entry) => {
                const selected = entry.id === displayedPackId;
                const activeLoaded = entry.id === pet.selectedPackId;
                return (
                  <ListRow
                    key={entry.id}
                    appearance="grouped"
                    active={selected}
                    stopTrailingPropagation
                    onClick={() => void pet.selectPack(entry.id)}
                    leading={
                      <span
                        className={`flex h-7 w-7 items-center justify-center rounded-mio-pill ${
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
                    badge={<Badge>{PET_FORMAT_LABELS[entry.format]}</Badge>}
                    subtitle={`${entry.clipCount} 个动作${
                      selected && isSwitchingTarget
                        ? " · 切换中…"
                        : activeLoaded
                          ? " · 使用中"
                          : ""
                    }`}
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
                        <span className="flex h-9 w-9 items-center justify-center rounded-mio-pill bg-[var(--mio-accent-soft)]/65 text-[var(--mio-accent)]">
                          <AppIcons.Pets className="h-5 w-5" />
                        </span>
                      }
                      title={selectedPackEntry.name}
                      subtitle={`${PET_FORMAT_LABELS[selectedPackEntry.format]} · ${selectedPackEntry.clipCount} 个动作 · 兼容 mio-pet-v1 与精灵图 ZIP`}
                      actions={
                        <Badge tone="accent" size="sm">
                          {pet.loadingPack ? "切换中…" : "当前使用"}
                        </Badge>
                      }
                    />
                    <PetCanvasStage
                      pack={isSwitchingTarget ? null : pet.loadedPack}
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
                <FieldLabel label="Agent 联动目标" labelId={bindKindLabelId}>
                  <SegmentedPill<PetBindKind>
                    value={pet.bindKind}
                    onChange={(bindKind) => pet.updateSettings({ bindKind, bindId: "" })}
                    size="md"
                    fullWidth
                    ariaLabelledBy={bindKindLabelId}
                    options={[
                      { value: "active", label: "当前对话" },
                      { value: "session", label: "指定会话" },
                      { value: "assistant", label: "指定角色卡" },
                    ]}
                  />
                </FieldLabel>

                {pet.bindKind === "session" && (
                  <FieldLabel label="选择会话">
                    <Select
                      value={pet.bindId}
                      onChange={(e) => pet.updateSettings({ bindId: e.target.value })}
                    >
                      <option value="">请选择会话…</option>
                      {sessions.map((s) => (
                        <option key={s.id} value={s.id}>
                          {s.title || s.id.slice(0, 8)}
                        </option>
                      ))}
                    </Select>
                  </FieldLabel>
                )}

                {pet.bindKind === "assistant" && (
                  <FieldLabel label="选择角色卡">
                    <Select
                      value={pet.bindId}
                      onChange={(e) => pet.updateSettings({ bindId: e.target.value })}
                    >
                      <option value="">请选择角色卡…</option>
                      {assistants.map((a) => (
                        <option key={a.id} value={a.id}>
                          {a.name}
                        </option>
                      ))}
                    </Select>
                  </FieldLabel>
                )}
              </div>

              <FieldLabel label={`伙伴显示尺寸（${pet.sizePx} px）`}>
                <Slider
                  label="伙伴显示尺寸"
                  min={96}
                  max={220}
                  step={4}
                  value={pet.sizePx}
                  onChange={(val) => pet.updateSettings({ sizePx: val })}
                  className="w-full"
                />
              </FieldLabel>
            </CardGroup>
          )}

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
    </PageStageShell>
  );
}
