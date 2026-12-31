import { Blend, Hct, hexFromArgb } from "@material/material-color-utilities";
import type { ColorScheme48, M3SchemeVariant, ThemeColorMode, ThemeSpec } from "../types";
import { ColorSpec2021 } from "./colorSpec2021";
import { ColorSpec2025 } from "./colorSpec2025";
import { ColorSpec2026 } from "./colorSpec2026";
import { McuTonalPalette } from "./contrast";
import { DynamicScheme, registerColorSpecLookup } from "./dynamicColor";
import type { ColorSpec, McuVariant, Platform, SpecVersion } from "./types";

const SPEC_2021: ColorSpec = new ColorSpec2021();
const SPEC_2025: ColorSpec = new ColorSpec2025();
const SPEC_2026: ColorSpec = new ColorSpec2026();

export const ColorSpecs = {
  get(specVersion: SpecVersion = "SPEC_2021"): ColorSpec {
    switch (specVersion) {
      case "SPEC_2025":
        return SPEC_2025;
      case "SPEC_2026":
        return SPEC_2026;
      default:
        return SPEC_2021;
    }
  },
};

registerColorSpecLookup((v) => ColorSpecs.get(v));

function getCmfErrorHue(primaryHue: number, tertiaryHue: number): number {
  if (primaryHue <= 8) {
    return tertiaryHue <= 24 ? 28.0 : tertiaryHue <= 32 ? 16.0 : 20.0;
  }
  if (primaryHue <= 16) {
    return tertiaryHue <= 24 ? 32.0 : tertiaryHue <= 32 ? 20.0 : 24.0;
  }
  if (primaryHue <= 20) {
    return tertiaryHue <= 28 ? 32.0 : tertiaryHue <= 32 ? 24.0 : 28.0;
  }
  if (primaryHue <= 28) {
    return tertiaryHue <= 24 ? 32.0 : 16.0;
  }
  if (primaryHue <= 32) {
    return tertiaryHue <= 20 ? 24.0 : tertiaryHue <= 28 ? 16.0 : 20.0;
  }
  if (primaryHue <= 40) {
    return tertiaryHue > 20 && tertiaryHue <= 28 ? 16.0 : 24.0;
  }
  if (primaryHue <= 152) {
    return tertiaryHue > 24 && tertiaryHue <= 36 ? 20.0 : 32.0;
  }
  if (primaryHue <= 272) {
    return tertiaryHue > 20 && tertiaryHue <= 28 ? 16.0 : 24.0;
  }
  return tertiaryHue > 12 && tertiaryHue <= 28 ? 32.0 : 16.0;
}

function buildCmfTertiaryPalette(sourceColorHctList: readonly Hct[]): McuTonalPalette {
  const first = sourceColorHctList[0];
  const second = sourceColorHctList[1] ?? first;
  if ((first.toInt() >>> 0) === (second.toInt() >>> 0)) {
    return McuTonalPalette.fromHueAndChroma(first.hue, first.chroma * 0.75);
  }
  return McuTonalPalette.fromHueAndChroma(second.hue, second.chroma);
}

/** 与 Android `SchemeCmf.kt` 1:1 数学等价的双源色 CMF 方案。 */
export function createSchemeCmf(
  sourceColorHctList: readonly Hct[],
  isDark: boolean,
  contrastLevel: number,
  specVersion: SpecVersion = "SPEC_2026",
  platform: Platform = DynamicScheme.DEFAULT_PLATFORM,
): DynamicScheme {
  if (specVersion !== "SPEC_2026") {
    throw new Error("SchemeCmf can only be used with spec version 2026.");
  }
  const first = sourceColorHctList[0];
  const tertiary = buildCmfTertiaryPalette(sourceColorHctList);
  return new DynamicScheme({
    sourceColorHctList,
    variant: "CMF",
    isDark,
    contrastLevel,
    platform,
    specVersion,
    primaryPalette: McuTonalPalette.fromHueAndChroma(first.hue, first.chroma),
    secondaryPalette: McuTonalPalette.fromHueAndChroma(first.hue, first.chroma * 0.5),
    tertiaryPalette: tertiary,
    neutralPalette: McuTonalPalette.fromHueAndChroma(first.hue, first.chroma * 0.2),
    neutralVariantPalette: McuTonalPalette.fromHueAndChroma(first.hue, first.chroma * 0.2),
    errorPalette: McuTonalPalette.fromHueAndChroma(
      getCmfErrorHue(first.hue, tertiary.hue),
      Math.max(first.chroma, 50.0),
    ),
  });
}

const VARIANT_MAP: Readonly<Record<M3SchemeVariant, McuVariant>> = Object.freeze({
  tonal_spot: "TONAL_SPOT",
  vibrant: "VIBRANT",
  expressive: "EXPRESSIVE",
  fruit_salad: "FRUIT_SALAD",
  rainbow: "RAINBOW",
  monochrome: "MONOCHROME",
  neutral: "NEUTRAL",
  fidelity: "FIDELITY",
  content: "CONTENT",
});

function createOfficialScheme(
  specVersion: SpecVersion,
  sourceHct: Hct,
  isDark: boolean,
  variant: McuVariant,
  contrastLevel: number,
): DynamicScheme {
  const colorSpec = ColorSpecs.get(specVersion);
  const platform = DynamicScheme.DEFAULT_PLATFORM;
  return new DynamicScheme({
    sourceColorHctList: [sourceHct],
    variant,
    isDark,
    contrastLevel,
    platform,
    specVersion,
    primaryPalette: colorSpec.getPrimaryPalette(variant, sourceHct, isDark, platform, contrastLevel),
    secondaryPalette: colorSpec.getSecondaryPalette(variant, sourceHct, isDark, platform, contrastLevel),
    tertiaryPalette: colorSpec.getTertiaryPalette(variant, sourceHct, isDark, platform, contrastLevel),
    neutralPalette: colorSpec.getNeutralPalette(variant, sourceHct, isDark, platform, contrastLevel),
    neutralVariantPalette: colorSpec.getNeutralVariantPalette(
      variant,
      sourceHct,
      isDark,
      platform,
      contrastLevel,
    ),
    errorPalette: colorSpec.getErrorPalette(variant, sourceHct, isDark, platform, contrastLevel),
  });
}

function createFusionScheme(
  sourceArgb: number,
  secondarySeedArgb: number | null,
  tertiarySeedArgb: number | null,
  isDark: boolean,
  contrastLevel: number,
): DynamicScheme {
  const base = createOfficialScheme(
    "SPEC_2021",
    Hct.fromInt(sourceArgb),
    isDark,
    "TONAL_SPOT",
    contrastLevel,
  );
  return new DynamicScheme({
    sourceColorHctList: base.sourceColorHctList,
    variant: base.variant,
    isDark,
    contrastLevel: base.contrastLevel,
    platform: base.platform,
    specVersion: base.specVersion,
    primaryPalette: base.primaryPalette,
    secondaryPalette:
      secondarySeedArgb !== null
        ? McuTonalPalette.fromInt(Blend.harmonize(secondarySeedArgb, sourceArgb))
        : base.secondaryPalette,
    tertiaryPalette:
      tertiarySeedArgb !== null
        ? McuTonalPalette.fromInt(Blend.harmonize(tertiarySeedArgb, sourceArgb))
        : base.tertiaryPalette,
    neutralPalette: base.neutralPalette,
    neutralVariantPalette: base.neutralVariantPalette,
    errorPalette: base.errorPalette,
  });
}

/** 与 Android `CustomThemeScheme.kt` 1:1 数学等价的 DynamicScheme 生成咽喉。 */
export function buildCustomDynamicScheme(params: {
  readonly colorMode: ThemeColorMode;
  readonly spec: ThemeSpec;
  readonly variant: M3SchemeVariant;
  readonly seedArgbs: readonly number[];
  readonly contrastLevel: number;
  readonly isDark: boolean;
}): DynamicScheme {
  const { colorMode, spec, variant, seedArgbs, contrastLevel, isDark } = params;
  const seedArgb = seedArgbs[0];
  const sourceHct = Hct.fromInt(seedArgb);
  if (colorMode === "one") {
    return createOfficialScheme(
      spec === "spec2025" ? "SPEC_2025" : "SPEC_2021",
      sourceHct,
      isDark,
      VARIANT_MAP[variant],
      contrastLevel,
    );
  }
  if (colorMode === "two" && spec === "spec2026") {
    const secondArgb = seedArgbs[1] ?? seedArgb;
    return createSchemeCmf([sourceHct, Hct.fromInt(secondArgb)], isDark, contrastLevel);
  }
  return createFusionScheme(
    seedArgb,
    seedArgbs[1] ?? null,
    seedArgbs[2] ?? null,
    isDark,
    contrastLevel,
  );
}

/** 将 DynamicScheme 投影为完整 48 槽大写 `#RRGGBB`（键名与 Android `ThemeColorSlot` 0..47 1:1）。 */
export function dynamicSchemeToColorScheme48(scheme: DynamicScheme): ColorScheme48 {
  const mdc = SPEC_2026;
  const hex = (dc: (typeof mdc)["primary"]) => hexFromArgb(scheme.getArgb(dc)).toUpperCase();
  return Object.freeze({
    primary: hex(mdc.primary),
    onPrimary: hex(mdc.onPrimary),
    primaryContainer: hex(mdc.primaryContainer),
    onPrimaryContainer: hex(mdc.onPrimaryContainer),
    inversePrimary: hex(mdc.inversePrimary),
    secondary: hex(mdc.secondary),
    onSecondary: hex(mdc.onSecondary),
    secondaryContainer: hex(mdc.secondaryContainer),
    onSecondaryContainer: hex(mdc.onSecondaryContainer),
    tertiary: hex(mdc.tertiary),
    onTertiary: hex(mdc.onTertiary),
    tertiaryContainer: hex(mdc.tertiaryContainer),
    onTertiaryContainer: hex(mdc.onTertiaryContainer),
    background: hex(mdc.background),
    onBackground: hex(mdc.onBackground),
    surface: hex(mdc.surface),
    onSurface: hex(mdc.onSurface),
    surfaceVariant: hex(mdc.surfaceVariant),
    onSurfaceVariant: hex(mdc.onSurfaceVariant),
    surfaceTint: hex(mdc.surfaceTint),
    inverseSurface: hex(mdc.inverseSurface),
    inverseOnSurface: hex(mdc.inverseOnSurface),
    error: hex(mdc.error),
    onError: hex(mdc.onError),
    errorContainer: hex(mdc.errorContainer),
    onErrorContainer: hex(mdc.onErrorContainer),
    outline: hex(mdc.outline),
    outlineVariant: hex(mdc.outlineVariant),
    scrim: hex(mdc.scrim),
    surfaceBright: hex(mdc.surfaceBright),
    surfaceDim: hex(mdc.surfaceDim),
    surfaceContainer: hex(mdc.surfaceContainer),
    surfaceContainerHigh: hex(mdc.surfaceContainerHigh),
    surfaceContainerHighest: hex(mdc.surfaceContainerHighest),
    surfaceContainerLow: hex(mdc.surfaceContainerLow),
    surfaceContainerLowest: hex(mdc.surfaceContainerLowest),
    primaryFixed: hex(mdc.primaryFixed),
    primaryFixedDim: hex(mdc.primaryFixedDim),
    onPrimaryFixed: hex(mdc.onPrimaryFixed),
    onPrimaryFixedVariant: hex(mdc.onPrimaryFixedVariant),
    secondaryFixed: hex(mdc.secondaryFixed),
    secondaryFixedDim: hex(mdc.secondaryFixedDim),
    onSecondaryFixed: hex(mdc.onSecondaryFixed),
    onSecondaryFixedVariant: hex(mdc.onSecondaryFixedVariant),
    tertiaryFixed: hex(mdc.tertiaryFixed),
    tertiaryFixedDim: hex(mdc.tertiaryFixedDim),
    onTertiaryFixed: hex(mdc.onTertiaryFixed),
    onTertiaryFixedVariant: hex(mdc.onTertiaryFixedVariant),
  });
}

export { DynamicScheme, McuTonalPalette };
export type { ColorSpec, McuVariant, Platform, SpecVersion };
