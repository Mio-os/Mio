import { useShallow } from "zustand/react/shallow";
import {
  AppIcons,
  CardGroup,
  STYLE_KIT_LIST,
  type StyleKitDefinition,
} from "@/designsystem";
import { useThemeStore } from "@/store/themeStore";

/**
 * 迷你界面骨架示意图（按 shellVariant 绘制 3 套辨识度鲜明的窗口形态与表面物理层级）。
 */
function StyleKitWireframePreview({ kit }: { kit: StyleKitDefinition }) {
  const outerR = Math.max(6, Math.round(kit.chrome.frameOuterRadiusPx * 0.55));
  const panelR = Math.max(4, Math.round(kit.radii.lg * 0.5));
  const bubbleR = Math.max(4, Math.round(kit.radii.md * 0.55));

  if (kit.shellVariant === "monolith_slab") {
    return (
      <div
        aria-hidden="true"
        style={{
          borderRadius: `${outerR}px`,
          backgroundColor: "var(--mio-neu-base)",
        }}
        className="relative flex h-[112px] w-full flex-col overflow-hidden border border-[var(--mio-neu-rim-dark)] p-2"
      >
        {/* 平顶一体硬件顶栏：居中内凹槽 + 同色外凸活化胶囊 + 5px LED 指示灯 */}
        <div className="mb-2 flex h-4.5 shrink-0 items-center justify-between px-0.5">
          <span className="flex items-center gap-1">
            <span className="mio-neu-dot" />
            <span className="h-1.5 w-7 rounded-full bg-[var(--mio-text)]/45" />
          </span>
          <span className="mio-neu-well flex items-center gap-1 rounded-full px-1.5 py-0.5">
            <span className="mio-neu-ctrl flex items-center gap-0.5 rounded-full px-1.5 py-0.5">
              <span className="mio-neu-dot" />
              <span className="h-1 w-2.5 rounded-full bg-[var(--mio-accent)]/75" />
            </span>
            <span className="h-1 w-2.5 rounded-full bg-[var(--mio-text-muted)]/35" />
          </span>
          <span className="flex items-center gap-1">
            <span className="mio-neu-ctrl h-2 w-2 rounded-full" />
            <span className="mio-neu-ctrl h-2 w-2 rounded-full" />
          </span>
        </div>

        {/* 同色双影微浮雕卡片 + 内凹代码槽 + 蚀刻分割线 */}
        <div className="flex min-h-0 flex-1 gap-2">
          <div
            style={{ borderRadius: `${panelR}px` }}
            className="mio-neu-ctrl flex w-[32%] shrink-0 flex-col justify-between p-1.5"
          >
            <span className="flex items-center gap-1">
              <span className="mio-neu-dot" />
              <span className="h-1.5 w-3/4 rounded-full bg-[var(--mio-accent)]/75" />
            </span>
            <span
              style={{
                height: "2px",
                background:
                  "linear-gradient(to bottom, var(--mio-neu-etch-dark) 50%, var(--mio-neu-etch-light) 50%)",
              }}
              className="w-full"
            />
            <span className="h-1.5 w-2/3 rounded-full bg-[var(--mio-text-muted)]/35" />
          </div>

          <div className="flex min-w-0 flex-1 flex-col justify-between gap-1.5">
            <div className="flex justify-end">
              <span
                style={{ borderRadius: `${bubbleR}px` }}
                className="mio-neu-ctrl h-3.5 w-[56%]"
              />
            </div>
            <div
              style={{ borderRadius: `${panelR}px` }}
              className="mio-neu-ctrl flex flex-1 flex-col justify-center gap-1 p-1.5"
            >
              <span className="h-1.5 w-4/5 rounded-full bg-[var(--mio-text)]/40" />
              <span className="mio-neu-well h-3 w-full rounded-mio-xs" />
            </div>
          </div>
        </div>
      </div>
    );
  }

  if (kit.shellVariant === "floating_islands") {
    return (
      <div
        aria-hidden="true"
        style={{
          borderRadius: `${outerR}px`,
          backgroundColor: "var(--mio-lg-canvas)",
        }}
        className="relative flex h-[112px] w-full flex-col overflow-hidden border border-[var(--mio-lg-sep)] p-2"
      >
        {/* 分离式无色水晶悬浮岛顶栏 */}
        <div className="mb-2 flex h-4.5 shrink-0 items-center justify-between gap-1">
          <span className="mio-lg-island flex h-3.5 w-9 items-center justify-center rounded-full px-1">
            <span className="h-1.5 w-6 rounded-full bg-[var(--mio-text)]/45" />
          </span>
          <span className="mio-lg-island flex items-center gap-1 rounded-full p-0.5">
            <span className="mio-lg-active-pill h-2 w-4 rounded-full" />
            <span className="h-1.5 w-3 rounded-full bg-[var(--mio-text-muted)]/35" />
          </span>
          <span className="mio-lg-island flex items-center gap-0.5 rounded-full px-1.5 py-0.5">
            <span className="h-1.5 w-1.5 rounded-full bg-[var(--mio-text-muted)]/40" />
            <span className="h-1.5 w-1.5 rounded-full bg-[var(--mio-text-muted)]/40" />
          </span>
        </div>

        {/* 高对比清爽内容卡片 + 16px 缩进发丝线 + 主色用户气泡 */}
        <div className="flex min-h-0 flex-1 gap-1.5">
          <div
            style={{
              borderRadius: `${panelR}px`,
              backgroundColor: "var(--mio-lg-sheet)",
            }}
            className="flex w-[34%] shrink-0 flex-col justify-center gap-1.5 p-1.5"
          >
            <span className="h-1.5 w-4/5 rounded-full bg-[var(--mio-text)]/40" />
            <span className="ml-2 h-px w-[calc(100%-8px)] bg-[var(--mio-lg-sep)]" />
            <span className="h-1.5 w-3/5 rounded-full bg-[var(--mio-text-muted)]/35" />
          </div>

          <div className="flex min-w-0 flex-1 flex-col justify-between gap-1.5">
            <div className="flex justify-end">
              <span
                style={{ borderRadius: `${bubbleR}px` }}
                className="h-3.5 w-[52%] bg-[var(--mio-accent)]"
              />
            </div>
            <div
              style={{
                borderRadius: `${panelR}px`,
                backgroundColor: "var(--mio-lg-sheet)",
              }}
              className="flex flex-1 flex-col justify-center gap-1 p-1.5"
            >
              <span className="h-1.5 w-4/5 rounded-full bg-[var(--mio-text)]/40" />
              <span
                style={{ backgroundColor: "var(--mio-lg-code-bg)" }}
                className="h-3 w-full rounded-mio-xs border border-[var(--mio-lg-sep)]"
              />
            </div>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div
      aria-hidden="true"
      style={{ borderRadius: `${outerR}px` }}
      className="mio-bg-canvas relative flex h-[112px] w-full flex-col overflow-hidden border border-[var(--mio-hairline)] p-1.5"
    >
      {/* 顶部双凸耳画框与居中悬浮胶囊示意 */}
      <div className="mb-1.5 flex h-4.5 shrink-0 items-center justify-between px-1">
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
            <span className="mt-0.5 h-3 w-full rounded-mio-xs border border-[var(--mio-hairline)] bg-[var(--mio-bg)]/70" />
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
      <div className="grid grid-cols-1 gap-3.5 sm:grid-cols-3">
        {STYLE_KIT_LIST.map((kit) => {
          const active = kit.id === theme.styleKitId;
          return (
            <button
              key={kit.id}
              type="button"
              aria-pressed={active}
              onClick={() => theme.setStyleKitId(kit.id)}
              className={`mio-pressable flex cursor-pointer flex-col gap-2.5 rounded-[var(--mio-radius-lg)] border bg-[var(--mio-slot-card-bg)] p-3 text-left ${
                active
                  ? "border-[var(--mio-accent)] ring-1 ring-[var(--mio-accent)]/20"
                  : "border-[var(--mio-hairline)]"
              }`}
            >
              <StyleKitWireframePreview kit={kit} />

              <div className="flex flex-col gap-1 px-0.5">
                <div className="flex items-center justify-between gap-2">
                  <span className="truncate text-mio-base font-semibold text-[var(--mio-text)]">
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
                <div className="text-mio-xs leading-relaxed text-[var(--mio-text-muted)]">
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
