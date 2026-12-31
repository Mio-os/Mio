import type { ExtendColors } from "./types";

function rgbHex(r: number, g: number, b: number): string {
  const h = (n: number) => n.toString(16).padStart(2, "0");
  return `#${h(r)}${h(g)}${h(b)}`.toUpperCase();
}

const LIGHT_EXTEND_COLORS: ExtendColors = Object.freeze({
  red1: rgbHex(255, 236, 232), red2: rgbHex(253, 205, 197), red3: rgbHex(251, 172, 163),
  red4: rgbHex(249, 137, 129), red5: rgbHex(247, 101, 96), red6: rgbHex(245, 63, 63),
  red7: rgbHex(203, 39, 45), red8: rgbHex(161, 21, 30), red9: rgbHex(119, 8, 19),
  red10: rgbHex(77, 0, 10),
  orange1: rgbHex(255, 247, 232), orange2: rgbHex(255, 228, 186), orange3: rgbHex(255, 207, 139),
  orange4: rgbHex(255, 182, 93), orange5: rgbHex(255, 154, 46), orange6: rgbHex(255, 125, 0),
  orange7: rgbHex(210, 95, 0), orange8: rgbHex(166, 69, 0), orange9: rgbHex(121, 46, 0),
  orange10: rgbHex(77, 27, 0),
  green1: rgbHex(232, 255, 234), green2: rgbHex(175, 240, 181), green3: rgbHex(123, 225, 136),
  green4: rgbHex(76, 210, 99), green5: rgbHex(35, 195, 67), green6: rgbHex(0, 180, 42),
  green7: rgbHex(0, 154, 41), green8: rgbHex(0, 128, 38), green9: rgbHex(0, 102, 34),
  green10: rgbHex(0, 77, 28),
  blue1: rgbHex(232, 247, 255), blue2: rgbHex(195, 231, 254), blue3: rgbHex(159, 212, 253),
  blue4: rgbHex(123, 192, 252), blue5: rgbHex(87, 169, 251), blue6: rgbHex(52, 145, 250),
  blue7: rgbHex(32, 108, 207), blue8: rgbHex(17, 75, 163), blue9: rgbHex(6, 48, 120),
  blue10: rgbHex(0, 26, 77),
  gray1: rgbHex(247, 248, 250), gray2: rgbHex(242, 243, 245), gray3: rgbHex(229, 230, 235),
  gray4: rgbHex(201, 205, 212), gray5: rgbHex(169, 174, 184), gray6: rgbHex(134, 144, 156),
  gray7: rgbHex(107, 119, 133), gray8: rgbHex(78, 89, 105), gray9: rgbHex(39, 46, 59),
  gray10: rgbHex(29, 33, 41),
  onScrim: "#FFFFFF",
  meshBase: "#F5E6FF", meshBlob1: "#D4A5FF", meshBlob2: "#A5D6FF", meshBlob3: "#FFC8A5",
  pillGlowBlue: "#4285F4", pillGlowRed: "#EA4335", pillGlowYellow: "#FBBC05", pillGlowGreen: "#34A853",
  comfyModel: "#A492CF", comfyClip: "#C8A442", comfyVae: "#CA796B",
  comfyConditioning: "#D28E59", comfyLatent: "#BC81AA", comfyImage: "#6CA4CF",
  comfyMask: "#78AF88", comfyVideo: "#5EAFAC", comfyFallback: "#919CAC",
});

const DARK_EXTEND_COLORS: ExtendColors = Object.freeze({
  red1: rgbHex(77, 0, 10), red2: rgbHex(119, 6, 17), red3: rgbHex(161, 22, 31),
  red4: rgbHex(203, 46, 52), red5: rgbHex(245, 78, 78), red6: rgbHex(247, 105, 101),
  red7: rgbHex(249, 141, 134), red8: rgbHex(251, 176, 167), red9: rgbHex(253, 209, 202),
  red10: rgbHex(255, 240, 236),
  orange1: rgbHex(77, 27, 0), orange2: rgbHex(121, 48, 4), orange3: rgbHex(166, 75, 10),
  orange4: rgbHex(210, 105, 19), orange5: rgbHex(255, 141, 31), orange6: rgbHex(255, 150, 38),
  orange7: rgbHex(255, 179, 87), orange8: rgbHex(255, 205, 135), orange9: rgbHex(255, 227, 184),
  orange10: rgbHex(255, 247, 232),
  green1: rgbHex(0, 77, 28), green2: rgbHex(4, 102, 37), green3: rgbHex(10, 128, 45),
  green4: rgbHex(18, 154, 55), green5: rgbHex(29, 180, 64), green6: rgbHex(39, 195, 70),
  green7: rgbHex(80, 210, 102), green8: rgbHex(126, 225, 139), green9: rgbHex(178, 240, 183),
  green10: rgbHex(235, 255, 236),
  blue1: rgbHex(0, 26, 77), blue2: rgbHex(5, 47, 120), blue3: rgbHex(19, 76, 163),
  blue4: rgbHex(41, 113, 207), blue5: rgbHex(70, 154, 250), blue6: rgbHex(90, 170, 251),
  blue7: rgbHex(125, 193, 252), blue8: rgbHex(161, 213, 253), blue9: rgbHex(198, 232, 254),
  blue10: rgbHex(234, 248, 255),
  gray1: rgbHex(23, 23, 26), gray2: rgbHex(46, 46, 48), gray3: rgbHex(72, 72, 73),
  gray4: rgbHex(95, 95, 96), gray5: rgbHex(120, 120, 122), gray6: rgbHex(146, 146, 147),
  gray7: rgbHex(171, 171, 172), gray8: rgbHex(197, 197, 197), gray9: rgbHex(223, 223, 223),
  gray10: rgbHex(246, 246, 246),
  onScrim: "#FFFFFF",
  meshBase: "#1A0A2E", meshBlob1: "#4A1A7A", meshBlob2: "#1A3A6A", meshBlob3: "#6A2A1A",
  pillGlowBlue: "#4285F4", pillGlowRed: "#EA4335", pillGlowYellow: "#FBBC05", pillGlowGreen: "#34A853",
  comfyModel: "#A492CF", comfyClip: "#C8A442", comfyVae: "#CA796B",
  comfyConditioning: "#D28E59", comfyLatent: "#BC81AA", comfyImage: "#6CA4CF",
  comfyMask: "#78AF88", comfyVideo: "#5EAFAC", comfyFallback: "#919CAC",
});

/** L1 独立色彩源基线：与 Android `ExtendColorsBaselines.kt` 100% 逐槽等值的浅色 68 槽扩展色板。 */
export function lightExtendColors(): ExtendColors {
  return LIGHT_EXTEND_COLORS;
}

/** L1 独立色彩源基线：与 Android `ExtendColorsBaselines.kt` 100% 逐槽等值的深色 68 槽扩展色板。 */
export function darkExtendColors(): ExtendColors {
  return DARK_EXTEND_COLORS;
}
