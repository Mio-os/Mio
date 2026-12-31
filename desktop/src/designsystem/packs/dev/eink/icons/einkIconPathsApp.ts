import type { EinkIconSpec } from "./einkIconFactory";

/**
 * 电子墨水屏（`dev_eink`）外观、连接、权限、设置与系统工具图标（36 枚 · 1.35px 锐利钢笔细线）。
 */
export const EINK_ICON_PATHS_APP = {
  Preference: {
    circles: [
      { cx: 15.6, cy: 7, r: 1.6 },
      { cx: 8.8, cy: 12, r: 1.6 },
      { cx: 16.4, cy: 17, r: 1.6 },
    ],
    paths: ["M4 7h10", "M17.2 7H20", "M4 12h3.2", "M10.4 12H20", "M4 17h10.8", "M18 17h2"],
  },
  Theme: {
    circles: [{ cx: 12, cy: 12, r: 8.2 }],
    paths: ["M12 3.8v16.4", "M12 7.5h7.2", "M12 12h8.2", "M12 16.5h7.2"],
  },
  Light: {
    circles: [{ cx: 12, cy: 12, r: 3.8 }],
    paths: [
      "M12 3v2.4",
      "M12 18.6V21",
      "M3 12h2.4",
      "M18.6 12H21",
      "M5.6 5.6l1.7 1.7",
      "M16.7 16.7l1.7 1.7",
      "M18.4 5.6l-1.7 1.7",
      "M7.3 16.7l-1.7 1.7",
    ],
  },
  Dark: {
    paths: ["M19.2 14.8A7.6 7.6 0 0 1 9.2 4.8a7.8 7.8 0 1 0 10 10Z"],
  },
  System: {
    rects: [{ x: 3.5, y: 4.5, width: 17, height: 11.5 }],
    paths: ["M8.5 19.5h7", "M12 16v3.5"],
  },
  Server: {
    rects: [
      { x: 4, y: 4.5, width: 16, height: 6 },
      { x: 4, y: 13.5, width: 16, height: 6 },
    ],
    circles: [
      { cx: 7.4, cy: 7.5, r: 0.85, fill: "currentColor" },
      { cx: 7.4, cy: 16.5, r: 0.85, fill: "currentColor" },
    ],
    paths: ["M11 7.5h5.8", "M11 16.5h5.8"],
  },
  Online: {
    circles: [{ cx: 12, cy: 19, r: 0.9, fill: "currentColor" }],
    paths: [
      "M4 9.6a11.4 11.4 0 0 1 16 0",
      "M7 13a7.2 7.2 0 0 1 10 0",
      "M10 16.2a3 3 0 0 1 4 0",
    ],
  },
  Offline: {
    circles: [{ cx: 12, cy: 19, r: 0.9, fill: "currentColor" }],
    paths: [
      "M4 4l16 16",
      "M4 9.6a11.4 11.4 0 0 1 5.8-2.7",
      "M14.2 7.1a11.4 11.4 0 0 1 5.8 2.5",
      "M7.2 13a7.2 7.2 0 0 1 4-1.8",
    ],
  },
  Heartbeat: {
    paths: ["M3 12h4.2l2-5.4 3.6 10.8 2.2-5.4H21"],
  },
  Refresh: {
    paths: ["M19.2 11.5a7.4 7.4 0 1 1-2-5.1", "M19.4 4.4v3.8h-3.8"],
  },
  Save: {
    paths: ["M4.5 4h11.6L20 7.9V20H4.5V4Z", "M8 4v4.8h7V4", "M8 20v-5.8h8V20"],
  },
  Agent: {
    rects: [{ x: 4.5, y: 7.5, width: 15, height: 11.5 }],
    circles: [
      { cx: 9.4, cy: 12.6, r: 1, fill: "currentColor" },
      { cx: 14.6, cy: 12.6, r: 1, fill: "currentColor" },
    ],
    paths: ["M12 3.8v3.7", "M9.5 16h5"],
  },
  Permission: {
    paths: ["M12 3.5 5 6.4v5.5c0 4.3 2.9 7.3 7 8.6 4.1-1.3 7-4.3 7-8.6V6.4L12 3.5Z", "M9 12.2l2.1 2.1 4.2-4.4"],
  },
  ShieldReadOnly: {
    paths: ["M12 3.5 5 6.4v5.5c0 4.3 2.9 7.3 7 8.6 4.1-1.3 7-4.3 7-8.6V6.4L12 3.5Z", "M9 12h6"],
  },
  ShieldAuto: {
    paths: ["M12 3.5 5 6.4v5.5c0 4.3 2.9 7.3 7 8.6 4.1-1.3 7-4.3 7-8.6V6.4L12 3.5Z", "M12.6 8.4 9.8 12.4h4.4l-2.8 4"],
  },
  ShieldFull: {
    circles: [{ cx: 12, cy: 15.6, r: 0.8, fill: "currentColor" }],
    paths: ["M12 3.5 5 6.4v5.5c0 4.3 2.9 7.3 7 8.6 4.1-1.3 7-4.3 7-8.6V6.4L12 3.5Z", "M12 8.2v4.4"],
  },
  User: {
    circles: [{ cx: 12, cy: 8.2, r: 3.5 }],
    paths: ["M4.8 19.5c1.3-3.2 4-4.8 7.2-4.8s5.9 1.6 7.2 4.8"],
  },
  Key: {
    circles: [{ cx: 8.2, cy: 13.8, r: 3.6 }],
    paths: ["M10.9 11.2 18.8 4.6", "M16.4 6.6l2 2", "M14.3 8.4l1.7 1.7"],
  },
  Plugin: {
    paths: ["M9 4v3.6", "M15 4v3.6", "M6.5 7.6h11v3.6a5.5 5.5 0 0 1-11 0V7.6Z", "M12 16.7V20"],
  },
  Preset: {
    rects: [{ x: 4.5, y: 3.8, width: 15, height: 16.4 }],
    paths: ["M8 8.5h8", "M8 12.2h8", "M8 16h5"],
  },
  Knowledge: {
    paths: ["M4 5h6.6c.8 0 1.4.4 1.4 1v13.5c0-.6-.6-1-1.4-1H4V5Z", "M20 5h-6.6c-.8 0-1.4.4-1.4 1v13.5c0-.6.6-1 1.4-1H20V5Z"],
  },
  Skill: {
    paths: ["M12 3.8 14.3 9l5.5.6-4.1 3.7 1.1 5.5L12 16l-4.8 2.8 1.1-5.5L4.2 9.6 9.7 9 12 3.8Z"],
  },
  Memory: {
    rects: [{ x: 6.5, y: 6.5, width: 11, height: 11 }],
    paths: [
      "M9.5 3.5v3",
      "M14.5 3.5v3",
      "M9.5 17.5v3",
      "M14.5 17.5v3",
      "M3.5 9.5h3",
      "M3.5 14.5h3",
      "M17.5 9.5h3",
      "M17.5 14.5h3",
      "M9.5 9.5h5v5h-5z",
    ],
  },
  Container: {
    rects: [{ x: 3.8, y: 4.5, width: 16.4, height: 15 }],
    paths: ["M3.8 9h16.4", "M8 13l2.6 2.2L8 17.4", "M12.5 17h3.8"],
  },
  Automation: {
    paths: ["M13.2 3.6 6.2 13h5l-1 7.4 7.6-9.6h-5l.4-7.2Z"],
  },
  Schedule: {
    circles: [{ cx: 12, cy: 12, r: 8.2 }],
    paths: ["M12 7.2V12l3.4 2"],
  },
  ContextCompress: {
    paths: ["M4 12h16", "M12 4v5", "M9.4 6.5 12 9.1l2.6-2.6", "M12 20v-5", "M9.4 17.5 12 14.9l2.6 2.6"],
  },
  Database: {
    paths: [
      "M5 6.8c0 1.5 3.1 2.6 7 2.6s7-1.1 7-2.6S15.9 4.2 12 4.2 5 5.3 5 6.8Z",
      "M5 6.8v10.4c0 1.5 3.1 2.6 7 2.6s7-1.1 7-2.6V6.8",
      "M5 12c0 1.5 3.1 2.6 7 2.6s7-1.1 7-2.6",
    ],
  },
  Storage: {
    rects: [{ x: 3.8, y: 5, width: 16.4, height: 14 }],
    paths: ["M3.8 13h16.4", "M7.5 16h2.5", "M15.5 16h1"],
  },
  Usage: {
    circles: [{ cx: 12, cy: 12, r: 8.2 }],
    paths: ["M12 12V3.8", "M12 12l6.4 4.2"],
  },
  Debug: {
    rects: [{ x: 8, y: 8, width: 8, height: 10.8, rx: 3.5 }],
    paths: ["M9.2 5 10.8 8", "M14.8 5 13.2 8", "M4 11.4h4", "M16 11.4h4", "M4.5 15.6H8", "M16 15.6h3.5"],
  },
  Export: {
    paths: ["M12 4.2v10.4", "M8.2 8 12 4.2 15.8 8", "M4.8 14.8v4.8h14.4v-4.8"],
  },
  Import: {
    paths: ["M12 4.2v10.4", "M8.2 10.8 12 14.6l3.8-3.8", "M4.8 14.8v4.8h14.4v-4.8"],
  },
  ContainerInfo: {
    circles: [
      { cx: 12, cy: 12, r: 8.2 },
      { cx: 12, cy: 8.3, r: 0.85, fill: "currentColor" },
    ],
    paths: ["M12 11.2v5.2"],
  },
  SettingsUi: {
    rects: [{ x: 3.6, y: 4.5, width: 16.8, height: 15 }],
    paths: ["M3.6 9h16.8", "M8.8 9v10.5"],
  },
  ChevronsUpDown: {
    paths: ["M8 9.2 12 5.4l4 3.8", "M8 14.8 12 18.6l4-3.8"],
  },
} as const satisfies Record<string, EinkIconSpec>;
