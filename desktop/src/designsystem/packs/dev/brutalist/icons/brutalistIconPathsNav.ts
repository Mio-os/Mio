import type { BrutalistIconSpec } from "./brutalistIconFactory";

/**
 * 粗野主义（`dev_brutalist`）导航、外壳、窗口与基础动作图标（36 枚 · 2.4px 工业硬角几何）。
 */
export const BRUTALIST_ICON_PATHS_NAV = {
  Back: {
    paths: ["M20 12H5", "M11 6 5 12l6 6"],
  },
  Work: {
    rects: [{ x: 3, y: 7, width: 18, height: 13 }],
    paths: ["M8 7V4h8v3", "M3 12h18", "M10 12v3h4v-3"],
  },
  Home: {
    paths: ["M3 11 12 3l9 8", "M5 10v10h14V10", "M10 20v-6h4v6"],
  },
  Pets: {
    rects: [
      { x: 5, y: 6, width: 3, height: 3 },
      { x: 10.5, y: 4, width: 3, height: 3 },
      { x: 16, y: 6, width: 3, height: 3 },
    ],
    paths: ["M6 12h12v7H6z", "M9 19v-3h6v3"],
  },
  Creation: {
    paths: [
      "M12 3 15 9l6 3-6 3-3 6-3-6-6-3 6-3 3-6Z",
      "M19 4v3",
      "M17.5 5.5h3",
    ],
  },
  Settings: {
    rects: [{ x: 9, y: 9, width: 6, height: 6 }],
    paths: [
      "M10 3h4v3h2l2-2 2 2-2 2v2h3v4h-3v2l2 2-2 2-2-2h-2v3h-4v-3H8l-2 2-2-2 2-2v-2H3v-4h3V8L4 6l2-2 2 2h2V3Z",
    ],
  },
  Video: {
    rects: [{ x: 3, y: 6, width: 13, height: 12 }],
    paths: ["M16 10 21 7v10l-5-3"],
  },
  Workspace: {
    paths: ["M3 5h7l2 3h9v11H3V5Z"],
  },
  WorkspaceOpen: {
    paths: ["M3 19V5h7l2 3h7v3", "M3 19 6 11h15l-3 8H3Z"],
  },
  SidebarToggle: {
    rects: [{ x: 3, y: 4, width: 18, height: 16 }],
    paths: ["M9 4v16", "M5.5 9h1", "M5.5 13h1"],
  },
  ViewChat: {
    rects: [{ x: 3, y: 4, width: 18, height: 16 }],
    paths: ["M3 10h18", "M10 10v10"],
  },
  ViewObserver: {
    rects: [{ x: 10, y: 10, width: 4, height: 4 }],
    paths: ["M2 12 7 6h10l5 6-5 6H7l-5-6Z"],
  },
  ViewTrace: {
    rects: [
      { x: 4, y: 4, width: 4, height: 4 },
      { x: 16, y: 10, width: 4, height: 4 },
      { x: 4, y: 16, width: 4, height: 4 },
    ],
    paths: ["M8 6h4v6h4", "M8 18h4v-6"],
  },
  ViewStats: {
    paths: ["M3 20h18", "M6 20v-7h3v7", "M11 20V6h3v14", "M16 20v-10h3v10"],
  },
  ConfigBox: {
    rects: [
      { x: 7, y: 5, width: 4, height: 4 },
      { x: 13, y: 10, width: 4, height: 4 },
      { x: 8, y: 15, width: 4, height: 4 },
    ],
    paths: ["M3 7h4", "M11 7h10", "M3 12h10", "M17 12h4", "M3 17h5", "M12 17h9"],
  },
  BackgroundCenter: {
    rects: [{ x: 4, y: 4, width: 16, height: 16 }],
    paths: ["M8 9h8", "M8 13h5", "M15 15l3 3"],
  },
  InspectorToggle: {
    rects: [{ x: 3, y: 4, width: 18, height: 16 }],
    paths: ["M15 4v16", "M7 9h4", "M7 14h3"],
  },
  NewChat: {
    paths: ["M12 4H3v13h4v4l4-4h9v-5", "M18 3v7", "M14.5 6.5h7"],
  },
  Add: {
    paths: ["M12 4v16", "M4 12h16"],
  },
  Minus: {
    paths: ["M4 12h16"],
  },
  MoreVertical: {
    rects: [
      { x: 10.5, y: 4.5, width: 3, height: 3, fill: "currentColor" },
      { x: 10.5, y: 10.5, width: 3, height: 3, fill: "currentColor" },
      { x: 10.5, y: 16.5, width: 3, height: 3, fill: "currentColor" },
    ],
  },
  Search: {
    rects: [{ x: 4, y: 4, width: 12, height: 12 }],
    paths: ["M16 16l4.5 4.5"],
  },
  Close: {
    paths: ["M5 5l14 14", "M19 5 5 19"],
  },
  Layers: {
    paths: ["M12 3 3 8l9 5 9-5-9-5Z", "M3 13l9 5 9-5", "M3 17l9 4 9-4"],
  },
  OpenExternal: {
    paths: ["M14 4h6v6", "M11 13l9-9", "M19 14v6H4V5h6"],
  },
  Browser: {
    rects: [{ x: 3, y: 4, width: 18, height: 16 }],
    paths: ["M3 9h18", "M10 9v11", "M14 9v11"],
  },
  WindowMaximize: {
    rects: [{ x: 4, y: 4, width: 16, height: 16 }],
    paths: ["M4 8h16"],
  },
  WindowRestore: {
    rects: [{ x: 7, y: 7, width: 13, height: 13 }],
    paths: ["M4 16V4h12"],
  },
  Lock: {
    rects: [{ x: 4, y: 10, width: 16, height: 10 }],
    paths: ["M8 10V5h8v5", "M12 14v3"],
  },
  Unlock: {
    rects: [{ x: 4, y: 10, width: 16, height: 10 }],
    paths: ["M8 10V5h8v2", "M12 14v3"],
  },
  LogOut: {
    paths: ["M10 4H4v16h6", "M15 8l5 4-5 4", "M10 12h9"],
  },
  Eye: {
    rects: [{ x: 10.5, y: 10.5, width: 3, height: 3, fill: "currentColor" }],
    paths: ["M2 12 7 6h10l5 6-5 6H7l-5-6Z"],
  },
  EyeOff: {
    paths: ["M4 4l16 16", "M2 12 7 6h5", "M17 6l5 6-3 3.6", "M7 18l-5-6", "M11 18h6"],
  },
  ChevronDown: {
    paths: ["M6 9l6 6 6-6"],
  },
  ChevronLeft: {
    paths: ["M15 6l-6 6 6 6"],
  },
  ChevronRight: {
    paths: ["M9 6l6 6-6 6"],
  },
} as const satisfies Record<string, BrutalistIconSpec>;
