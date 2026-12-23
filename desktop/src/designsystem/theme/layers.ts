/**
 * 桌面端全局空间几何与 Z-Index 层级唯一注册表（归属 `designsystem/theme/`）：
 * 顶栏高度、画框圆角与全局堆叠顺序全部由此统一派发，杜绝顶栏/剪裁路径/浮层/弹窗/桌宠各自写死数字而撞层。
 */

export const TOP_BAR_HEIGHT_PX = 54;
export const FRAME_OUTER_RADIUS_PX = 20;
/** 浮层/下拉菜单距视口边缘的统一安全留白（与 tokens.css `--mio-viewport-edge-gap` 同值） */
export const VIEWPORT_EDGE_GAP_PX = 12;
/** 浮层/下拉菜单距触发锚点的统一垂直间隙（JS 碰撞定位算法常量） */
export const ANCHOR_GAP_PX = 6;

export const Z_LAYER = {
  canvas: 0,
  content: 10,
  floating: 20,
  frame: 30,
  drawer: 30,
  header: 40,
  pet: 42,
  popover: 45,
  modal: 50,
  modalPopover: 55,
  toast: 60,
} as const;

export type ZLayerName = keyof typeof Z_LAYER;

export const Z_CLASS: Record<ZLayerName, string> = {
  canvas: "z-0",
  content: "z-10",
  floating: "z-20",
  frame: "z-30",
  drawer: "z-30",
  header: "z-40",
  pet: "z-[42]",
  popover: "z-[45]",
  modal: "z-50",
  modalPopover: "z-[55]",
  toast: "z-[60]",
};
