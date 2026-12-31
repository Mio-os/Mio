import type { NeumorphismIconSpec } from "./neumorphismIconFactory";

/**
 * 纯新拟态（`mio_neumorphism`）导航、工作台、外观与连接域 2.0px 浮雕线条图标（36 枚）。
 */
export const NEUMORPHISM_ICON_PATHS_NAV = {
  Back: "M15 6L9 12L15 18",
  Work: {
    rects: [{ x: 3.5, y: 7.5, width: 17, height: 12, rx: 3 }],
    paths: ["M9 7.5V5.5A1.5 1.5 0 0 1 10.5 4H13.5A1.5 1.5 0 0 1 15 5.5V7.5", "M3.5 13H20.5"],
  },
  Home: {
    paths: [
      "M4 10.8L12 4L20 10.8",
      "M6.5 9.5V19A1.5 1.5 0 0 0 8 20.5H16A1.5 1.5 0 0 0 17.5 19V9.5",
      "M10 20.5V15A2 2 0 0 1 14 15V20.5",
    ],
  },
  Pets: {
    paths: ["M8.5 15.5C8.5 13.3 10.1 12 12 12C13.9 12 15.5 13.3 15.5 15.5C15.5 17.8 14 19 12 19C10 19 8.5 17.8 8.5 15.5Z"],
    circles: [
      { cx: 6.5, cy: 10.5, r: 1.5 },
      { cx: 10, cy: 7.5, r: 1.5 },
      { cx: 14, cy: 7.5, r: 1.5 },
      { cx: 17.5, cy: 10.5, r: 1.5 },
    ],
  },
  Creation: {
    paths: [
      "M12 3.5L13.9 8.6L19 10.5L13.9 12.4L12 17.5L10.1 12.4L5 10.5L10.1 8.6L12 3.5Z",
      "M18.5 15.5V19.5",
      "M16.5 17.5H20.5",
    ],
  },
  Settings: {
    paths: [
      "M12 3.5V5.5",
      "M12 18.5V20.5",
      "M3.5 12H5.5",
      "M18.5 12H20.5",
      "M6 6L7.4 7.4",
      "M16.6 16.6L18 18",
      "M18 6L16.6 7.4",
      "M7.4 16.6L6 18",
    ],
    circles: [{ cx: 12, cy: 12, r: 3.5 }],
  },
  Video: {
    rects: [{ x: 3.5, y: 6.5, width: 12.5, height: 11, rx: 2.5 }],
    paths: ["M16 10.2L20.5 7.5V16.5L16 13.8"],
  },
  Workspace: "M3.5 7.5A2 2 0 0 1 5.5 5.5H9.5L11.5 8H18.5A2 2 0 0 1 20.5 10V17A2 2 0 0 1 18.5 19H5.5A2 2 0 0 1 3.5 17V7.5Z",
  WorkspaceOpen: {
    paths: [
      "M3.5 17.5V7A2 2 0 0 1 5.5 5H9.3L11.3 7.5H17.5A2 2 0 0 1 19.5 9.5V10.5",
      "M4.2 18.5L6.5 11.5H20.5L18.2 18.5H4.2Z",
    ],
  },
  SidebarToggle: {
    rects: [{ x: 3.5, y: 4.5, width: 17, height: 15, rx: 2.8 }],
    paths: ["M9.5 4.5V19.5"],
  },
  ViewChat: {
    rects: [{ x: 3.5, y: 4.5, width: 17, height: 15, rx: 2.8 }],
    paths: ["M3.5 10H20.5", "M10.5 10V19.5"],
  },
  ViewObserver: {
    paths: ["M3 12C5.2 8.2 8.3 6.5 12 6.5C15.7 6.5 18.8 8.2 21 12C18.8 15.8 15.7 17.5 12 17.5C8.3 17.5 5.2 15.8 3 12Z"],
    circles: [{ cx: 12, cy: 12, r: 2.6 }],
  },
  ViewTrace: {
    paths: ["M12 7.5V12L15 14", "M5 8.5A8 8 0 1 1 4.5 14.5", "M4.5 4.5V8.5H8.5"],
  },
  ViewStats: {
    paths: ["M5.5 18.5V13.5", "M10 18.5V8.5", "M14.5 18.5V11.5", "M19 18.5V6", "M3.5 18.5H20.5"],
  },
  ConfigBox: {
    paths: ["M4.5 7.5H19.5", "M4.5 12H19.5", "M4.5 16.5H19.5"],
    circles: [
      { cx: 9, cy: 7.5, r: 1.8, filled: true },
      { cx: 15.5, cy: 12, r: 1.8, filled: true },
      { cx: 10.5, cy: 16.5, r: 1.8, filled: true },
    ],
  },
  BackgroundCenter: {
    rects: [{ x: 4, y: 4.5, width: 16, height: 15, rx: 3 }],
    paths: ["M8 9.5H16", "M8 14.5H13.5"],
  },
  InspectorToggle: {
    rects: [{ x: 3.5, y: 4.5, width: 17, height: 15, rx: 2.8 }],
    paths: ["M14.5 4.5V19.5", "M17 9H18", "M17 12.5H18"],
  },
  NewChat: {
    paths: [
      "M14.5 4.5H7A3 3 0 0 0 4 7.5V15A3 3 0 0 0 7 18H8.5L11.5 20.5L14.5 18H17A3 3 0 0 0 20 15V10.5",
      "M17.5 4.5V9.5",
      "M15 7H20",
    ],
  },
  Add: {
    paths: ["M12 5.5V18.5", "M5.5 12H18.5"],
  },
  Minus: "M5.5 12H18.5",
  MoreVertical: {
    paths: ["M12 5.5H12.01"],
    circles: [
      { cx: 12, cy: 6, r: 1.35, filled: true },
      { cx: 12, cy: 12, r: 1.35, filled: true },
      { cx: 12, cy: 18, r: 1.35, filled: true },
    ],
  },
  Search: {
    paths: ["M16 16L20 20"],
    circles: [{ cx: 10.8, cy: 10.8, r: 6.3 }],
  },
  Close: {
    paths: ["M6.5 6.5L17.5 17.5", "M17.5 6.5L6.5 17.5"],
  },
  Layers: {
    paths: ["M12 4L3.5 8.5L12 13L20.5 8.5L12 4Z", "M3.5 12.8L12 17.3L20.5 12.8", "M3.5 16.8L12 21L20.5 16.8"],
  },
  OpenExternal: {
    paths: [
      "M14 4.5H19.5V10",
      "M11 13L19.5 4.5",
      "M19.5 14V17.5A2 2 0 0 1 17.5 19.5H6.5A2 2 0 0 1 4.5 17.5V6.5A2 2 0 0 1 6.5 4.5H10",
    ],
  },
  Browser: {
    paths: ["M3.8 12H20.2", "M12 3.8C14.5 6.2 15.8 9 15.8 12C15.8 15 14.5 17.8 12 20.2C9.5 17.8 8.2 15 8.2 12C8.2 9 9.5 6.2 12 3.8Z"],
    circles: [{ cx: 12, cy: 12, r: 8.2 }],
  },
  Preference: {
    paths: ["M4.5 8H19.5", "M4.5 16H19.5"],
    circles: [
      { cx: 15, cy: 8, r: 2.2 },
      { cx: 9, cy: 16, r: 2.2 },
    ],
  },
  Theme: {
    paths: [
      "M12 4A8 8 0 1 0 19.8 13.8C19.5 12.6 18.4 12 17.2 12H15.5A2.5 2.5 0 0 1 15.5 7H17.4A8 8 0 0 0 12 4Z",
    ],
    circles: [
      { cx: 8.2, cy: 10.2, r: 1.1, filled: true },
      { cx: 9.2, cy: 14.8, r: 1.1, filled: true },
      { cx: 13.2, cy: 16.2, r: 1.1, filled: true },
    ],
  },
  Light: {
    paths: [
      "M12 3.5V5.5",
      "M12 18.5V20.5",
      "M3.5 12H5.5",
      "M18.5 12H20.5",
      "M6 6L7.4 7.4",
      "M16.6 16.6L18 18",
      "M18 6L16.6 7.4",
      "M7.4 16.6L6 18",
    ],
    circles: [{ cx: 12, cy: 12, r: 3.8 }],
  },
  Dark: "M19.2 14.2A7.5 7.5 0 0 1 9.8 4.8A7.8 7.8 0 1 0 19.2 14.2Z",
  System: {
    rects: [{ x: 3.5, y: 4.5, width: 17, height: 11.5, rx: 2.2 }],
    paths: ["M8.5 19.5H15.5", "M12 16V19.5"],
  },
  Server: {
    rects: [
      { x: 4, y: 4.5, width: 16, height: 6.2, rx: 2 },
      { x: 4, y: 13.3, width: 16, height: 6.2, rx: 2 },
    ],
    paths: ["M13 7.6H17", "M13 16.4H17"],
    circles: [
      { cx: 7.5, cy: 7.6, r: 1, filled: true },
      { cx: 7.5, cy: 16.4, r: 1, filled: true },
    ],
  },
  Online: {
    paths: ["M4.5 9.8A11.5 11.5 0 0 1 19.5 9.8", "M7.5 13A7.2 7.2 0 0 1 16.5 13", "M10.2 16.2A3 3 0 0 1 13.8 16.2"],
    circles: [{ cx: 12, cy: 19, r: 1.2, filled: true }],
  },
  Offline: {
    paths: ["M4.5 9.8A11.5 11.5 0 0 1 19.5 9.8", "M7.5 13A7.2 7.2 0 0 1 16.5 13", "M4.5 4.5L19.5 19.5"],
    circles: [{ cx: 12, cy: 19, r: 1.2, filled: true }],
  },
  Heartbeat: "M3.5 12H7.2L9.6 6.5L13.2 17.5L16.2 10.5L17.8 12H20.5",
  Refresh: {
    paths: ["M19.5 12A7.5 7.5 0 1 1 17.2 6.6", "M19.5 4.5V8.5H15.5"],
  },
} as const satisfies Record<string, NeumorphismIconSpec>;
