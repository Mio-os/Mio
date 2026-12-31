import type { BrutalistIconSpec } from "./brutalistIconFactory";

/**
 * 粗野主义（`dev_brutalist`）外观、连接、权限、设置与系统工具图标（36 枚 · 2.4px 工业硬角几何）。
 */
export const BRUTALIST_ICON_PATHS_APP = {
  Preference: {
    rects: [
      { x: 14, y: 4.5, width: 4, height: 4 },
      { x: 6, y: 10, width: 4, height: 4 },
      { x: 15, y: 15.5, width: 4, height: 4 },
    ],
    paths: ["M3 6.5h11", "M18 6.5h3", "M3 12h3", "M10 12h11", "M3 17.5h12", "M19 17.5h2"],
  },
  Theme: {
    rects: [
      { x: 3, y: 3, width: 8, height: 8 },
      { x: 13, y: 3, width: 8, height: 8, fill: "currentColor" },
      { x: 3, y: 13, width: 8, height: 8, fill: "currentColor" },
      { x: 13, y: 13, width: 8, height: 8 },
    ],
  },
  Light: {
    rects: [{ x: 8, y: 8, width: 8, height: 8 }],
    paths: [
      "M12 2v3",
      "M12 19v3",
      "M2 12h3",
      "M19 12h3",
      "M4.5 4.5l2 2",
      "M17.5 17.5l2 2",
      "M19.5 4.5l-2 2",
      "M6.5 17.5l-2 2",
    ],
  },
  Dark: {
    paths: ["M19 15 15 19H7l-3-4V7l4-3h5l-3 5 4 5 5 1Z"],
  },
  System: {
    rects: [{ x: 3, y: 4, width: 18, height: 12 }],
    paths: ["M8 20h8", "M12 16v4"],
  },
  Server: {
    rects: [
      { x: 3, y: 4, width: 18, height: 6.5 },
      { x: 3, y: 13.5, width: 18, height: 6.5 },
      { x: 6, y: 6.2, width: 2, height: 2, fill: "currentColor" },
      { x: 6, y: 15.7, width: 2, height: 2, fill: "currentColor" },
    ],
    paths: ["M11 7.2h7", "M11 16.7h7"],
  },
  Online: {
    rects: [{ x: 10.5, y: 17, width: 3, height: 3, fill: "currentColor" }],
    paths: ["M3 9 8 5h8l5 4", "M6 12.5 9.5 9.5h5l3.5 3", "M9 15.5h6"],
  },
  Offline: {
    rects: [{ x: 10.5, y: 17, width: 3, height: 3, fill: "currentColor" }],
    paths: ["M4 4l16 16", "M3 9 8 5h2", "M15 5h1l5 4", "M6 12.5l3-2.5"],
  },
  Heartbeat: {
    paths: ["M2 12h4l3-7 4 14 3-7h6"],
  },
  Refresh: {
    paths: ["M19 12v7H5V5h14v4", "M19 9h-5", "M19 9V4"],
  },
  Save: {
    paths: ["M4 4h13l3 3v13H4V4Z", "M8 4v5h7V4", "M7 20v-6h10v6"],
  },
  Agent: {
    rects: [
      { x: 4, y: 7, width: 16, height: 13 },
      { x: 8, y: 11.5, width: 2.5, height: 2.5, fill: "currentColor" },
      { x: 13.5, y: 11.5, width: 2.5, height: 2.5, fill: "currentColor" },
    ],
    paths: ["M12 3v4", "M9 16.5h6"],
  },
  Permission: {
    paths: ["M12 3 4 6v7l8 8 8-8V6l-8-3Z", "M8.5 12l2.5 2.5 4.5-5"],
  },
  ShieldReadOnly: {
    paths: ["M12 3 4 6v7l8 8 8-8V6l-8-3Z", "M8.5 12h7"],
  },
  ShieldAuto: {
    paths: ["M12 3 4 6v7l8 8 8-8V6l-8-3Z", "M13 8l-3.5 4.5h5L11 17"],
  },
  ShieldFull: {
    rects: [{ x: 11, y: 14.5, width: 2, height: 2, fill: "currentColor" }],
    paths: ["M12 3 4 6v7l8 8 8-8V6l-8-3Z", "M12 8v4.5"],
  },
  User: {
    rects: [{ x: 8, y: 4, width: 8, height: 7 }],
    paths: ["M4 20v-4l3-2h10l3 2v4"],
  },
  Key: {
    rects: [{ x: 4, y: 10, width: 8, height: 8 }],
    paths: ["M12 12l8-8", "M17 7l3 3", "M14.5 9.5l2.5 2.5"],
  },
  Plugin: {
    rects: [{ x: 6, y: 8, width: 12, height: 8 }],
    paths: ["M9 4v4", "M15 4v4", "M12 16v4"],
  },
  Preset: {
    rects: [{ x: 4, y: 3, width: 16, height: 18 }],
    paths: ["M8 8h8", "M8 12h8", "M8 16h5"],
  },
  Knowledge: {
    paths: ["M3 4h9v16H3V4Z", "M12 4h9v16h-9V4Z", "M6 9h3", "M15 9h3"],
  },
  Skill: {
    paths: ["M12 3 15 9h6l-4.5 4 1.5 7-6-3.5L6 20l1.5-7L3 9h6l3-6Z"],
  },
  Memory: {
    rects: [{ x: 6, y: 6, width: 12, height: 12 }],
    paths: [
      "M9 3v3",
      "M15 3v3",
      "M9 18v3",
      "M15 18v3",
      "M3 9h3",
      "M3 15h3",
      "M18 9h3",
      "M18 15h3",
      "M10 10h4v4h-4z",
    ],
  },
  Container: {
    rects: [{ x: 3, y: 4, width: 18, height: 16 }],
    paths: ["M3 9h18", "M7 13l3 2.5L7 18", "M12 17.5h5"],
  },
  Automation: {
    paths: ["M14 3 5 13h6l-1 8 9-10h-6l1-8Z"],
  },
  Schedule: {
    rects: [{ x: 4, y: 4, width: 16, height: 16 }],
    paths: ["M12 7v5h4"],
  },
  ContextCompress: {
    paths: ["M3 12h18", "M12 3v6", "M9 6l3 3 3-3", "M12 21v-6", "M9 18l3-3 3 3"],
  },
  Database: {
    rects: [
      { x: 4, y: 4, width: 16, height: 5 },
      { x: 4, y: 9, width: 16, height: 5.5 },
      { x: 4, y: 14.5, width: 16, height: 5.5 },
    ],
  },
  Storage: {
    rects: [{ x: 3, y: 5, width: 18, height: 14 }],
    paths: ["M3 13h18", "M7 16h3", "M15 16h2"],
  },
  Usage: {
    rects: [{ x: 4, y: 4, width: 16, height: 16 }],
    paths: ["M12 4v8h8", "M12 12l5 5"],
  },
  Debug: {
    rects: [{ x: 7, y: 7, width: 10, height: 12 }],
    paths: ["M9 4l2 3", "M15 4l-2 3", "M3 11h4", "M17 11h4", "M3 16h4", "M17 16h4"],
  },
  Export: {
    paths: ["M12 4v11", "M8 8l4-4 4 4", "M4 15v5h16v-5"],
  },
  Import: {
    paths: ["M12 4v11", "M8 11l4 4 4-4", "M4 15v5h16v-5"],
  },
  ContainerInfo: {
    rects: [
      { x: 4, y: 4, width: 16, height: 16 },
      { x: 11, y: 7.5, width: 2, height: 2, fill: "currentColor" },
    ],
    paths: ["M12 11.5v5"],
  },
  SettingsUi: {
    rects: [{ x: 3, y: 4, width: 18, height: 16 }],
    paths: ["M3 9h18", "M9 9v11"],
  },
  ChevronsUpDown: {
    paths: ["M7 9l5-4 5 4", "M7 15l5 4 5-4"],
  },
} as const satisfies Record<string, BrutalistIconSpec>;
