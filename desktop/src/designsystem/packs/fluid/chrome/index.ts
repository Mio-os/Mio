import type { StylePackChrome } from "../../../core/stylePack";
import { FluidDesktopShell } from "../FluidDesktopShell";
import { FluidLockscreenShell } from "./FluidLockscreenShell";
import { FluidMobileShell } from "./FluidMobileShell";
import { FluidWindowControls } from "./FluidWindowControls";

export {
  FluidDesktopShell,
  FluidLockscreenShell,
  FluidMobileShell,
  FluidWindowControls,
};

/**
 * Mio 流体画框（`mio_fluid`）4 / 4 全量原生外壳覆写表（100% 独立原生实现、模块级冻结稳定引用）。
 */
export const FLUID_CHROME: Required<StylePackChrome> = Object.freeze({
  DesktopShell: FluidDesktopShell,
  MobileShell: FluidMobileShell,
  LockscreenShell: FluidLockscreenShell,
  WindowControls: FluidWindowControls,
});
