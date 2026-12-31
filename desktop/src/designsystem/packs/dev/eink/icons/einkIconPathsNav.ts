import type { EinkIconSpec } from "./einkIconFactory";

/**
 * 电子墨水屏（`dev_eink`）导航、外壳、窗口与基础动作图标（36 枚 · 1.35px 锐利钢笔细线）。
 */
export const EINK_ICON_PATHS_NAV = {
  Back: {
    paths: ["M19.5 12H5", "M10.5 6.5 5 12l5.5 5.5"],
  },
  Work: {
    rects: [{ x: 3.5, y: 7.5, width: 17, height: 12 }],
    paths: ["M8.5 7.5V5h7v2.5", "M3.5 12h17", "M10.5 12v2.2h3V12"],
  },
  Home: {
    paths: ["M3.5 10.5 12 3.8l8.5 6.7", "M5.5 9.2V20h13V9.2", "M9.8 20v-6h4.4v6"],
  },
  Pets: {
    circles: [
      { cx: 7, cy: 8.5, r: 1.35 },
      { cx: 10.4, cy: 6.2, r: 1.35 },
      { cx: 13.6, cy: 6.2, r: 1.35 },
      { cx: 17, cy: 8.5, r: 1.35 },
    ],
    paths: ["M7.5 16.5c0-2.5 2-4.3 4.5-4.3s4.5 1.8 4.5 4.3c0 1.4-1 2.3-2.3 2.3h-4.4c-1.3 0-2.3-.9-2.3-2.3Z"],
  },
  Creation: {
    paths: [
      "M12 3.2 13.8 10.2 20.8 12 13.8 13.8 12 20.8 10.2 13.8 3.2 12 10.2 10.2 12 3.2Z",
      "M18.2 4.5v3",
      "M16.7 6h3",
    ],
  },
  Settings: {
    circles: [
      { cx: 12, cy: 12, r: 3.2 },
      { cx: 12, cy: 12, r: 6.8 },
    ],
    paths: [
      "M12 2.8v2.4",
      "M12 18.8v2.4",
      "M2.8 12h2.4",
      "M18.8 12h2.4",
      "M5.5 5.5l1.7 1.7",
      "M16.8 16.8l1.7 1.7",
      "M18.5 5.5l-1.7 1.7",
      "M7.2 16.8l-1.7 1.7",
    ],
  },
  Video: {
    rects: [{ x: 3.2, y: 6.4, width: 12.6, height: 11.2 }],
    paths: ["M15.8 10.2 20.8 7.5v9l-5-2.7"],
  },
  Workspace: {
    paths: ["M3.5 5.5h6.5l1.8 2.2h8.7v11H3.5V5.5Z"],
  },
  WorkspaceOpen: {
    paths: ["M3.5 18.5V5.5h6.5l1.8 2.2h6.8v2.8", "M3.5 18.5 6 10.5h14.5l-2.5 8H3.5Z"],
  },
  SidebarToggle: {
    rects: [{ x: 3.5, y: 4.5, width: 17, height: 15 }],
    paths: ["M9 4.5v15", "M5.5 8.5h1.5", "M5.5 12h1.5"],
  },
  ViewChat: {
    rects: [{ x: 3.5, y: 4.5, width: 17, height: 15 }],
    paths: ["M3.5 9.5h17", "M10 9.5v10"],
  },
  ViewObserver: {
    circles: [{ cx: 12, cy: 12, r: 2.8 }],
    paths: ["M2.5 12c2.4-3.8 5.8-5.8 9.5-5.8s7.1 2 9.5 5.8c-2.4 3.8-5.8 5.8-9.5 5.8S4.9 15.8 2.5 12Z"],
  },
  ViewTrace: {
    circles: [
      { cx: 6.2, cy: 6.5, r: 1.8 },
      { cx: 17.8, cy: 12, r: 1.8 },
      { cx: 6.2, cy: 17.5, r: 1.8 },
    ],
    paths: ["M8 6.5h4v5.5h4", "M8 17.5h4V12"],
  },
  ViewStats: {
    paths: ["M3.5 19.5h17", "M6.8 19.5v-6", "M12 19.5V6.5", "M17.2 19.5v-9.5"],
  },
  ConfigBox: {
    circles: [
      { cx: 8.8, cy: 7.2, r: 1.6 },
      { cx: 15.2, cy: 12, r: 1.6 },
      { cx: 10.2, cy: 16.8, r: 1.6 },
    ],
    paths: ["M4 7.2h3.2", "M10.4 7.2H20", "M4 12h9.6", "M16.8 12H20", "M4 16.8h4.6", "M11.8 16.8H20"],
  },
  BackgroundCenter: {
    rects: [{ x: 4, y: 4.5, width: 16, height: 15 }],
    paths: ["M7.5 9h9", "M7.5 13h5.5", "M15.5 15l2.5 2.5"],
  },
  InspectorToggle: {
    rects: [{ x: 3.5, y: 4.5, width: 17, height: 15 }],
    paths: ["M15 4.5v15", "M7 9.5h4.5", "M7 13.5h3.5"],
  },
  NewChat: {
    paths: ["M12.5 4.5h-9v12.8h4v3.2l3.4-3.2h8.6v-4.8", "M17.8 3.5v6", "M14.8 6.5h6"],
  },
  Add: {
    paths: ["M12 4.5v15", "M4.5 12h15"],
  },
  Minus: {
    paths: ["M4.5 12h15"],
  },
  MoreVertical: {
    circles: [
      { cx: 12, cy: 6, r: 1.15, fill: "currentColor" },
      { cx: 12, cy: 12, r: 1.15, fill: "currentColor" },
      { cx: 12, cy: 18, r: 1.15, fill: "currentColor" },
    ],
  },
  Search: {
    circles: [{ cx: 10.6, cy: 10.6, r: 6.2 }],
    paths: ["M15.2 15.2 20 20"],
  },
  Close: {
    paths: ["M5.5 5.5l13 13", "M18.5 5.5l-13 13"],
  },
  Layers: {
    paths: ["M12 3.8 3.5 8.4 12 13l8.5-4.6L12 3.8Z", "M3.5 12.6 12 17.2l8.5-4.6", "M3.5 16.4 12 20.8l8.5-4.4"],
  },
  OpenExternal: {
    paths: ["M14.5 4.5h5v5", "M11 13l8.5-8.5", "M18.5 13.5v6h-14v-14h6"],
  },
  Browser: {
    circles: [{ cx: 12, cy: 12, r: 8.4 }],
    paths: ["M3.6 12h16.8", "M12 3.6c2.6 2.3 3.8 5.1 3.8 8.4s-1.2 6.1-3.8 8.4", "M12 3.6c-2.6 2.3-3.8 5.1-3.8 8.4s1.2 6.1 3.8 8.4"],
  },
  WindowMaximize: {
    rects: [{ x: 4.5, y: 4.5, width: 15, height: 15 }],
  },
  WindowRestore: {
    rects: [{ x: 7.5, y: 7.5, width: 12, height: 12 }],
    paths: ["M4.5 15.5v-11h11"],
  },
  Lock: {
    rects: [{ x: 4.8, y: 10.5, width: 14.4, height: 9.5 }],
    paths: ["M8.2 10.5V7.8a3.8 3.8 0 0 1 7.6 0v2.7", "M12 14v2.6"],
  },
  Unlock: {
    rects: [{ x: 4.8, y: 10.5, width: 14.4, height: 9.5 }],
    paths: ["M8.2 10.5V7.8a3.8 3.8 0 0 1 7.2-1.8", "M12 14v2.6"],
  },
  LogOut: {
    paths: ["M10 4.5H4.5v15H10", "M15 8l4.5 4-4.5 4", "M9.5 12h10"],
  },
  Eye: {
    circles: [{ cx: 12, cy: 12, r: 2.5 }],
    paths: ["M2.8 12c2.2-3.6 5.6-5.5 9.2-5.5s7 1.9 9.2 5.5c-2.2 3.6-5.6 5.5-9.2 5.5S5 15.6 2.8 12Z"],
  },
  EyeOff: {
    paths: [
      "M4 4l16 16",
      "M9.8 9.8a2.8 2.8 0 0 0 4.2 4.2",
      "M6.4 7.5C4.8 8.7 3.6 10.2 2.8 12c2.2 3.6 5.6 5.5 9.2 5.5 1.6 0 3.1-.4 4.4-1",
      "M10.5 6.6c.5-.1 1-.1 1.5-.1 3.6 0 7 1.9 9.2 5.5-.5.9-1.2 1.8-2 2.6",
    ],
  },
  ChevronDown: {
    paths: ["M6.5 9.2 12 14.8l5.5-5.6"],
  },
  ChevronLeft: {
    paths: ["M14.8 6.5 9.2 12l5.6 5.5"],
  },
  ChevronRight: {
    paths: ["M9.2 6.5 14.8 12l-5.6 5.5"],
  },
} as const satisfies Record<string, EinkIconSpec>;
