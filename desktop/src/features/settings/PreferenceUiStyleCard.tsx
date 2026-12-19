import { useShallow } from "zustand/react/shallow";
import {
  AppIcons,
  CardGroup,
  STYLE_KIT_LIST,
  type StyleKitDefinition,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";

/**
 * 迷你界面骨架示意图（纯消费当前 Mio 语义色板，直观展示不同 UI 风格的窗口画框、侧栏与圆角层次）。
 */
function StyleKitWireframePreview({ kit }: { kit: StyleKitDefinition }) {
  const outerR = Math.max(6, Math.round(kit.chrome.frameOuterRadiusPx * 0.55));
  const panelR = Math.max(4, Math.round(kit.radii.lg * 0.5));
  const bubbleR = Math.max(4, Math.round(kit.radii.md * 0.55));

  return (
    <div
      aria-hidden="true"
      style={{ borderRadius: `${outerR}px` }}
      className="mio-bg-canvas relative flex h-[112px] w-full flex-col overflow-hidden border border-[var(--mio-hairline)] p-1.5"
    >
      {/* 顶部双凸耳画框与居中悬浮胶囊示意 */}
      <div className="mb-1.5 flex h-[18px] shrink-0 items-center justify-between px-1">
        <span className="h-2.5 w-10 rounded-full border border-[var(--mio-hairline)] bg-[var(--mio-surface)]/85" />
        <span className="flex items-center gap-1 rounded-full border border-[var(--mio-hairline)] bg-[var(--mio-surface)]/90 px-2 py-0.5">
          <span className="h-1.5 w-1.5 rounded-full bg-[var(--mio-accent)]" />
          <span className="h-1.5 w-3 rounded-full bg-[var(--mio-text-muted)]/35" />
          <span className="h-1.5 w-1.5 rounded-full bg-[var(--mio-text-muted)]/35" />
        </span>
        <span className="flex items-center gap-0.5">
          <span className="h-1.5 w-1.5 rounded-full bg-[var(--mio-text-muted)]/35" />
          <span className="h-1.5 w-1.5 rounded-full bg-[var(--mio-text-muted)]/35" />
          <span className="h-1.5 w-1.5 rounded-full bg-[var(--mio-accent)]/70" />
        </span>
      </div>

      {/* 左右双栏骨架：左侧导航面板 + 右侧气泡与内嵌代码槽 */}
      <div className="flex min-h-0 flex-1 gap-1.5">
        <div
          style={{ borderRadius: `${panelR}px` }}
          className="flex w-[30%] shrink-0 flex-col gap-1 border border-[var(--mio-hairline)] bg-[var(--mio-surface)]/80 p-1.5"
        >
          <span className="h-2.5 w-full rounded-full bg-[var(--mio-accent)]" />
          <div className="ml-1.5 flex flex-col gap-1 border-l border-[var(--mio-nav-guide)] pl-1.5">
            <span className="h-2 w-4/5 rounded-full border border-[var(--mio-hairline)] bg-[var(--mio-surface)]" />
            <span className="h-1.5 w-3/5 rounded-full bg-[var(--mio-text-muted)]/25" />
          </div>
          <span className="mt-auto h-1.5 w-2/3 rounded-full bg-[var(--mio-text-muted)]/20" />
        </div>

        <div className="flex min-w-0 flex-1 flex-col justify-between gap-1.5 px-0.5">
          <div className="flex justify-end">
            <span
              style={{ borderRadius: `${bubbleR}px` }}
              className="h-4 w-[54%] border border-[var(--mio-accent)]/25 bg-[var(--mio-user-bubble)]"
            />
          </div>
          <div
            style={{ borderRadius: `${panelR}px` }}
            className="flex flex-1 flex-col justify-center gap-1 border border-[var(--mio-hairline)] bg-[var(--mio-surface)]/85 p-1.5"
          >
            <span className="h-1.5 w-4/5 rounded-full bg-[var(--mio-text)]/35" />
            <span className="h-1.5 w-3/5 rounded-full bg-[var(--mio-text-muted)]/25" />
            <span className="mt-0.5 h-3 w-full rounded-[4px] border border-[var(--mio-hairline)] bg-[var(--mio-bg)]/70" />
          </div>
        </div>
      </div>
    </div>
  );
}

/**
 * 外观设置第 1 块：UI 风格骨架卡片（与安卓外观页 1:1 对齐）。
 * 卡片统一采用与下方分区一致的清爽表面底色，选中态仅以主色描边与对号标记区分；
 * 颜色模式收口至「通用与布局」首项，不再在此处重复摆放颜色模式或表面材质/微调面板。
 */
export function PreferenceUiStyleCard() {
  const theme = useThemeStore(
    useShallow((s) => ({
      styleKitId: s.styleKitId,
      setStyleKitId: s.setStyleKitId,
    })),
  );

  return (
    <CardGroup title="UI 风格">
      <div className="grid grid-cols-1 gap-3.5 sm:grid-cols-2">
        {STYLE_KIT_LIST.map((kit) => {
          const active = kit.id === theme.styleKitId;
          return (
            <button
              key={kit.id}
              type="button"
              aria-pressed={active}
              onClick={() => theme.setStyleKitId(kit.id)}
              className={`mio-pressable flex cursor-pointer flex-col gap-2.5 rounded-[var(--mio-radius-lg)] border bg-[var(--mio-surface)] p-3 text-left ${
                active
                  ? "border-[var(--mio-accent)] ring-1 ring-[var(--mio-accent)]/20"
                  : "border-[var(--mio-hairline)]"
              }`}
            >
              <StyleKitWireframePreview kit={kit} />

              <div className="flex flex-col gap-1 px-0.5">
                <div className="flex items-center justify-between gap-2">
                  <span className="truncate text-[13.5px] font-semibold text-[var(--mio-text)]">
                    {kit.label}
                  </span>
                  {active && (
                    <span
                      aria-label="当前启用"
                      className="inline-flex h-5 w-5 shrink-0 items-center justify-center rounded-full bg-[var(--mio-accent)]/14 text-[var(--mio-accent)]"
                    >
                      <AppIcons.Copied className="h-3 w-3" />
                    </span>
                  )}
                </div>
                <div className="text-[11.5px] leading-relaxed text-[var(--mio-text-muted)]">
                  {kit.description}
                </div>
              </div>
            </button>
          );
        })}
      </div>
    </CardGroup>
  );
}
