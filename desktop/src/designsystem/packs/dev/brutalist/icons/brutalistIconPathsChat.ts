import type { BrutalistIconSpec } from "./brutalistIconFactory";

/**
 * 粗野主义（`dev_brutalist`）聊天、消息、输入舱、媒体与工具过程图标（37 枚 · 2.4px 工业硬角几何）。
 */
export const BRUTALIST_ICON_PATHS_CHAT = {
  Chat: {
    paths: ["M3 4h18v13H10l-4 4v-4H3V4Z", "M7 9h10", "M7 13h6"],
  },
  Assistant: {
    rects: [
      { x: 4, y: 4, width: 16, height: 16 },
      { x: 8, y: 9, width: 2.2, height: 2.2, fill: "currentColor" },
      { x: 13.8, y: 9, width: 2.2, height: 2.2, fill: "currentColor" },
    ],
    paths: ["M8 15h8"],
  },
  CharacterCard: {
    rects: [
      { x: 4, y: 3, width: 16, height: 18 },
      { x: 9.5, y: 7, width: 5, height: 5 },
    ],
    paths: ["M7 18v-2l2-1.5h6l2 1.5v2"],
  },
  Model: {
    paths: ["M12 3 4 7.5v9L12 21l8-4.5v-9L12 3Z", "M4 7.5 12 12l8-4.5", "M12 12v9"],
  },
  Attach: {
    paths: ["M19 10 10 19H5v-5L14 5h5v5l-7 7h-2v-2l6-6"],
  },
  Image: {
    rects: [
      { x: 3, y: 4, width: 18, height: 16 },
      { x: 7, y: 8, width: 3, height: 3 },
    ],
    paths: ["M4 17l5-5 4 4 3-3 5 4"],
  },
  Send: {
    dataIconAttr: "Send",
    paths: ["M3 4h18v16H3z", "M7 12h10", "M13 8l4 4-4 4"],
  },
  Stop: {
    rects: [{ x: 5, y: 5, width: 14, height: 14 }],
  },
  Copy: {
    rects: [{ x: 8, y: 8, width: 12, height: 12 }],
    paths: ["M5 16H4V4h12v1"],
  },
  Copied: {
    paths: ["M4 12.5 9.5 18 20 6.5"],
  },
  Regenerate: {
    paths: ["M19 13v6H5V5h11", "M16 5h4v4"],
  },
  Edit: {
    paths: ["M15 4l5 5-11 11H4v-5L15 4Z", "M12 7l5 5"],
  },
  Delete: {
    paths: ["M4 7h16", "M9 7V4h6v3", "M6 7l1 13h10l1-13", "M10 11v5", "M14 11v5"],
  },
  Branch: {
    rects: [
      { x: 4.5, y: 4, width: 4, height: 4 },
      { x: 15.5, y: 5, width: 4, height: 4 },
      { x: 4.5, y: 16, width: 4, height: 4 },
    ],
    paths: ["M6.5 8v8", "M17.5 9v5h-11"],
  },
  ResetAfter: {
    paths: ["M4 9h5V4", "M5 9V5h14v14H6"],
  },
  Todo: {
    rects: [{ x: 4, y: 4, width: 16, height: 16 }],
    paths: ["M8 12l3 3 5-6"],
  },
  Goal: {
    rects: [
      { x: 3, y: 3, width: 18, height: 18 },
      { x: 7, y: 7, width: 10, height: 10 },
      { x: 10.5, y: 10.5, width: 3, height: 3, fill: "currentColor" },
    ],
  },
  Promote: {
    paths: ["M12 19V5", "M6 11l6-6 6 6"],
  },
  Demote: {
    paths: ["M12 5v14", "M6 13l6 6 6-6"],
  },
  Mic: {
    rects: [{ x: 9, y: 3, width: 6, height: 11 }],
    paths: ["M6 11v5h12v-5", "M12 16v4", "M8 20h8"],
  },
  MicOff: {
    paths: ["M4 4l16 16", "M9 9v5h5", "M15 11V4H9v2", "M6 11v5h9", "M12 16v4"],
  },
  Speak: {
    paths: ["M3 9h5l5-5v16l-5-5H3V9Z", "M17 8v8", "M20 5v14"],
  },
  BatchSelect: {
    rects: [{ x: 4, y: 4, width: 16, height: 16 }],
    paths: ["M8 12.5 11 15.5 16.5 9"],
  },
  Pin: {
    paths: ["M14 4l6 6-3 2-2 2 1 4-3-3-6 5", "M14 4l-2 3-3 2-3-1 6 6"],
  },
  Unpin: {
    paths: ["M4 4l16 16", "M14 4l6 6-3 2-1 1", "M10 14l-5 5", "M8 9 6 8l4 4"],
  },
  JumpToBottom: {
    paths: ["M12 4v12", "M7 11l5 5 5-5", "M5 20h14"],
  },
  Thinking: {
    paths: ["M7 4h10v9l-2 2v3H9v-3l-2-2V4Z", "M9 20h6"],
  },
  Tool: {
    paths: ["M14 4h6v6l-3 2-8 8H4v-5l8-8 2-3Z", "M15 7l2 2"],
  },
  ToolGoogle: {
    paths: ["M19 8V4H5v16h14v-8h-7"],
  },
  ToolWebFetch: {
    rects: [{ x: 4, y: 4, width: 14, height: 14 }],
    paths: ["M4 11h14", "M11 4v14", "M16 16l4.5 4.5"],
  },
  ToolDevice: {
    rects: [{ x: 6, y: 3, width: 12, height: 18 }],
    paths: ["M10 17.5h4"],
  },
  Terminal: {
    rects: [{ x: 3, y: 4, width: 18, height: 16 }],
    paths: ["M7 9l3.5 3L7 15", "M12.5 15h4.5"],
  },
  Code: {
    paths: ["M8 7 3 12l5 5", "M16 7l5 5-5 5", "M13.5 5l-3 14"],
  },
  Loading: {
    paths: ["M12 4h8v8", "M20 12v8h-8", "M12 20H4v-8"],
  },
} as const satisfies Record<string, BrutalistIconSpec>;
