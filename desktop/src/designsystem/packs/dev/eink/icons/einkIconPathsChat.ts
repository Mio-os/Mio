import type { EinkIconSpec } from "./einkIconFactory";

/**
 * 电子墨水屏（`dev_eink`）聊天、消息、输入舱、媒体与工具过程图标（37 枚 · 1.35px 锐利钢笔细线）。
 */
export const EINK_ICON_PATHS_CHAT = {
  Chat: {
    paths: ["M3.5 5h17v12.5h-9.8l-4 3v-3H3.5V5Z", "M7.5 9.8h9", "M7.5 13h6"],
  },
  Assistant: {
    circles: [{ cx: 12, cy: 12, r: 8 }],
    paths: ["M9 10.4h.4", "M14.6 10.4h.4", "M9.2 14.6c.9.9 1.8 1.3 2.8 1.3s1.9-.4 2.8-1.3"],
  },
  CharacterCard: {
    rects: [{ x: 4.5, y: 3.8, width: 15, height: 16.4 }],
    circles: [{ cx: 12, cy: 9.6, r: 2.3 }],
    paths: ["M7.8 16.8c.9-1.8 2.4-2.6 4.2-2.6s3.3.8 4.2 2.6"],
  },
  Model: {
    paths: ["M12 3.6 4.6 7.8v8.4L12 20.4l7.4-4.2V7.8L12 3.6Z", "M4.6 7.8 12 12l7.4-4.2", "M12 12v8.4"],
  },
  Attach: {
    paths: ["M19 11 11.2 18.8a4.2 4.2 0 0 1-6-6l8.4-8.4a2.7 2.7 0 0 1 3.8 3.8l-8 8a1.3 1.3 0 0 1-1.8-1.8l7-7"],
  },
  Image: {
    rects: [{ x: 3.8, y: 4.6, width: 16.4, height: 14.8 }],
    circles: [{ cx: 8.6, cy: 9.2, r: 1.4 }],
    paths: ["M4.2 16.8 9.2 12l3.4 3.4 2.6-2.4 4.6 4"],
  },
  Send: {
    paths: ["M20 4.5 10.5 14", "M20 4.5 14.2 19.8l-3.7-5.8-5.8-3.7L20 4.5Z"],
  },
  Stop: {
    rects: [{ x: 6, y: 6, width: 12, height: 12 }],
  },
  Copy: {
    rects: [{ x: 8.5, y: 8.5, width: 11, height: 11 }],
    paths: ["M6 15.5H4.5v-11h11V6"],
  },
  Copied: {
    paths: ["M5 12.5 9.6 17 19 7.2"],
  },
  Regenerate: {
    paths: ["M18.8 12a6.8 6.8 0 1 1-1.7-4.5", "M19 4.6v3.6h-3.6"],
  },
  Edit: {
    paths: ["M15.8 4.6 19.4 8.2 9.2 18.4 4.6 19.4 5.6 14.8 15.8 4.6Z", "M13.6 6.8l3.6 3.6"],
  },
  Delete: {
    paths: ["M4.5 6.8h15", "M9.2 6.8V4.4h5.6v2.4", "M6.5 6.8l1 12.8h9l1-12.8", "M10.2 10.8v5.4", "M13.8 10.8v5.4"],
  },
  Branch: {
    circles: [
      { cx: 7, cy: 6.2, r: 1.9 },
      { cx: 17, cy: 7.2, r: 1.9 },
      { cx: 7, cy: 17.8, r: 1.9 },
    ],
    paths: ["M7 8.1v7.8", "M17 9.1c0 3.6-2.4 5.5-10 6.2"],
  },
  ResetAfter: {
    paths: ["M4.6 9.2h4.2V5", "M5.2 9.2a7.4 7.4 0 1 1 1.5 8.2"],
  },
  Todo: {
    rects: [{ x: 4.5, y: 4.5, width: 15, height: 15 }],
    paths: ["M8 12.2 10.8 15 16 9.2"],
  },
  Goal: {
    circles: [
      { cx: 12, cy: 12, r: 8.2 },
      { cx: 12, cy: 12, r: 4.4 },
      { cx: 12, cy: 12, r: 1, fill: "currentColor" },
    ],
  },
  Promote: {
    paths: ["M12 19V5.4", "M6.6 10.8 12 5.4l5.4 5.4"],
  },
  Demote: {
    paths: ["M12 5v13.6", "M6.6 13.2 12 18.6l5.4-5.4"],
  },
  Mic: {
    rects: [{ x: 9.2, y: 3.8, width: 5.6, height: 10.4, rx: 2.8 }],
    paths: ["M6 11.4a6 6 0 0 0 12 0", "M12 17.4v3", "M8.8 20.4h6.4"],
  },
  MicOff: {
    paths: [
      "M4 4l16 16",
      "M9.2 9.2v2.2a2.8 2.8 0 0 0 4.8 2",
      "M14.8 10.4V6.6a2.8 2.8 0 0 0-5.1-1.6",
      "M6 11.4a6 6 0 0 0 9.6 4.8",
      "M12 17.4v3",
    ],
  },
  Speak: {
    paths: ["M4 9.8h4l4.8-4.2v12.8L8 14.2H4V9.8Z", "M16 9a4.4 4.4 0 0 1 0 6", "M18.6 6.4a7.8 7.8 0 0 1 0 11.2"],
  },
  BatchSelect: {
    rects: [{ x: 4.4, y: 4.4, width: 15.2, height: 15.2 }],
    paths: ["M8.2 12.2 10.8 14.8 16 9.4"],
  },
  Pin: {
    paths: ["M14.4 4.6 19.4 9.6l-2.6 1.8-2.4 2.4.6 3.6-2.4-2.4-4.8 4.8", "M14.4 4.6 12.6 7.2 10.2 9.6 6.6 9l5.4 5.4"],
  },
  Unpin: {
    paths: ["M4 4l16 16", "M14.4 4.6 19.4 9.6l-2.6 1.8-1.2 1.2", "M10.2 14.2 5.4 19", "M8.4 9.4 6.6 9l4.2 4.2"],
  },
  JumpToBottom: {
    paths: ["M12 4.5v12", "M7.2 11.8 12 16.6l4.8-4.8", "M6 19.6h12"],
  },
  Thinking: {
    paths: ["M12 3.8a6.2 6.2 0 0 0-3.6 11.2c.6.5 1 1.2 1 2v.6h5.2V17c0-.8.4-1.5 1-2A6.2 6.2 0 0 0 12 3.8Z", "M9.6 20h4.8"],
  },
  Tool: {
    paths: ["M14.8 5a4.6 4.6 0 0 0-5.6 5.6L4.5 15.3l3.2 3.2 4.7-4.7a4.6 4.6 0 0 0 5.6-5.6l-2.4 2.4-2.8-2.8L14.8 5Z"],
  },
  ToolGoogle: {
    paths: ["M19.4 12.2a7.6 7.6 0 1 1-2.2-5.4", "M19.4 12.2H12"],
  },
  ToolWebFetch: {
    circles: [{ cx: 12, cy: 12, r: 8 }],
    paths: ["M4 12h16", "M12 4v16", "M16.2 15.8 19.6 19.2"],
  },
  ToolDevice: {
    rects: [{ x: 6.4, y: 3.6, width: 11.2, height: 16.8 }],
    paths: ["M10.4 17.2h3.2"],
  },
  Terminal: {
    rects: [{ x: 3.8, y: 4.8, width: 16.4, height: 14.4 }],
    paths: ["M7.6 9.6 10.6 12.2 7.6 14.8", "M12.6 14.8h3.8"],
  },
  Code: {
    paths: ["M8.4 8 4 12l4.4 4", "M15.6 8 20 12l-4.4 4", "M13.6 6 10.4 18"],
  },
  Loading: {
    paths: ["M12 3.8a8.2 8.2 0 1 1-7.1 4.1"],
  },
} as const satisfies Record<string, EinkIconSpec>;
