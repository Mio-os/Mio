import {
  createDesktopColorCatalogFacade,
  createDesktopColorSource,
} from "@/designsystem/color/colorCatalogAdapter";
import { registerDevStylePacksLoader } from "@/designsystem/core/devStylePackBridge";
import { bootstrapStyleSystem } from "@/designsystem/core/stylePackRegistry";
import { fluidPack } from "@/designsystem/packs/fluid";
import { liquidGlassPack } from "@/designsystem/packs/liquid_glass";
import { m3ePack } from "@/designsystem/packs/m3e";
import { neumorphismPack } from "@/designsystem/packs/neumorphism";

/**
 * 桌面端唯一合法的三层装配入口（L1 色彩源 + L2A 内核注册表 + L2B 4 套正式风格包）：
 * - 必须在 `main.tsx` 与测试 `setup.ts` 中严格早于 `useThemeStore` / `App` 同步导入执行；
 * - 除本模块与 `designsystem/` 内部外，任何业务代码与设置页严禁穿透导入 `color/` 或 `packs/`；
 * - 开发态试金石加载器仅在 `__MIO_DEV_STYLE_PACKS__` 编译期常量守卫下注入，Release 构建 0 字节消除。
 */
export function initializeDesktopStyleSystem(): void {
  bootstrapStyleSystem({
    colorSource: createDesktopColorSource(),
    colorCatalog: createDesktopColorCatalogFacade(),
    primaryPackId: fluidPack.id,
    builtInPacks: [fluidPack, neumorphismPack, liquidGlassPack, m3ePack],
  });
  if (__MIO_DEV_STYLE_PACKS__) {
    registerDevStylePacksLoader(() => import("@/designsystem/packs/dev"));
  }
}

initializeDesktopStyleSystem();
