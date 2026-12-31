import type { StylePackChrome } from "../../../core/stylePack";
import { FloatingIslandsDesktopShell } from "../FloatingIslandsDesktopShell";
import { LiquidGlassLockscreenShell } from "./LiquidGlassLockscreenShell";
import { LiquidGlassMobileShell } from "./LiquidGlassMobileShell";
import { LiquidGlassWindowControls } from "./LiquidGlassWindowControls";

export {
  FloatingIslandsDesktopShell,
  LiquidGlassLockscreenShell,
  LiquidGlassMobileShell,
  LiquidGlassWindowControls,
};

/**
 * 液态玻璃（`mio_liquid_glass`）4 / 4 全量原生外壳覆写表（100% 独立原生实现、模块级冻结稳定引用）。
 */
export const LIQUID_GLASS_CHROME: Required<StylePackChrome> = Object.freeze({
  DesktopShell: FloatingIslandsDesktopShell,
  MobileShell: LiquidGlassMobileShell,
  LockscreenShell: LiquidGlassLockscreenShell,
  WindowControls: LiquidGlassWindowControls,
});
