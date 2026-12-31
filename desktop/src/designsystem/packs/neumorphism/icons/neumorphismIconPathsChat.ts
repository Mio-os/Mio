import type { NeumorphismIconSpec } from "./neumorphismIconFactory";

/**
 * 纯新拟态（`mio_neumorphism`）聊天消息、输入舱、语音、窗口与认证域 2.0px 浮雕线条图标（36 枚）。
 */
export const NEUMORPHISM_ICON_PATHS_CHAT = {
  Chat: {
    paths: [
      "M5.5 5.5H18.5A2 2 0 0 1 20.5 7.5V15A2 2 0 0 1 18.5 17H10.5L6.5 20V17H5.5A2 2 0 0 1 3.5 15V7.5A2 2 0 0 1 5.5 5.5Z",
      "M8 10.5H16",
      "M8 13.5H13",
    ],
  },
  Assistant: {
    paths: [
      "M12 4L14.3 9.2L19.5 11.5L14.3 13.8L12 19L9.7 13.8L4.5 11.5L9.7 9.2L12 4Z",
    ],
    circles: [{ cx: 12, cy: 11.5, r: 1.4, filled: true }],
  },
  CharacterCard: {
    rects: [{ x: 4.5, y: 4, width: 15, height: 16, rx: 2.8 }],
    paths: ["M8.5 16.5C9.2 14.5 10.5 13.8 12 13.8C13.5 13.8 14.8 14.5 15.5 16.5"],
    circles: [{ cx: 12, cy: 9.8, r: 2.2 }],
  },
  Model: {
    paths: ["M12 3.8L19 7.8V16.2L12 20.2L5 16.2V7.8L12 3.8Z", "M12 12L19 7.8", "M12 12L5 7.8", "M12 12V20.2"],
  },
  Attach: "M16.5 7.5L9.5 14.5A2.4 2.4 0 1 0 12.9 17.9L19.2 11.6A4.2 4.2 0 0 0 13.3 5.7L6.7 12.3A6 6 0 0 0 15.2 20.8L19.5 16.5",
  Image: {
    rects: [{ x: 4, y: 5, width: 16, height: 14, rx: 2.6 }],
    paths: ["M5.5 16.5L10 12L13.5 15.2L16.2 12.8L19.5 16.5"],
    circles: [{ cx: 9, cy: 9.2, r: 1.4 }],
  },
  Send: {
    paths: ["M4.5 11.5L19.5 4.8L15.2 19.5L11.5 13.2L4.5 11.5Z", "M11.5 13.2L19.5 4.8"],
  },
  Stop: {
    rects: [{ x: 6.5, y: 6.5, width: 11, height: 11, rx: 2.5 }],
    paths: ["M9.5 12H14.5"],
  },
  Copy: {
    rects: [{ x: 8.5, y: 8.5, width: 11, height: 11, rx: 2.2 }],
    paths: ["M15.5 8.5V6.7A2.2 2.2 0 0 0 13.3 4.5H6.7A2.2 2.2 0 0 0 4.5 6.7V13.3A2.2 2.2 0 0 0 6.7 15.5H8.5"],
  },
  Copied: "M5.5 12.5L9.8 16.8L18.8 7.5",
  Regenerate: {
    paths: ["M18.8 9.2A7.2 7.2 0 0 0 6.2 7.2", "M5.2 14.8A7.2 7.2 0 0 0 17.8 16.8", "M19 5.5V9.5H15", "M5 18.5V14.5H9"],
  },
  Edit: {
    paths: ["M4.8 19.2L8.8 18.4L18.5 8.7A1.9 1.9 0 0 0 15.8 6L6.1 15.7L4.8 19.2Z", "M14.2 7.6L16.9 10.3"],
  },
  Delete: {
    paths: ["M4.5 7H19.5", "M9.5 4.5H14.5", "M6.5 7L7.5 18.5A1.5 1.5 0 0 0 9 20H15A1.5 1.5 0 0 0 16.5 18.5L17.5 7", "M10.2 11V16.2", "M13.8 11V16.2"],
  },
  Branch: {
    paths: ["M7.5 8.5V15.5", "M16.5 8.5C16.5 12 14 13.5 7.5 13.5"],
    circles: [
      { cx: 7.5, cy: 6.2, r: 2.2 },
      { cx: 16.5, cy: 6.2, r: 2.2 },
      { cx: 7.5, cy: 17.8, r: 2.2 },
    ],
  },
  ResetAfter: {
    paths: ["M5.5 10.5A7 7 0 1 1 7.2 16.8", "M5.5 6V10.5H10"],
  },
  Todo: {
    rects: [{ x: 4.5, y: 4.5, width: 15, height: 15, rx: 3 }],
    paths: ["M8.5 12.2L11 14.7L15.8 9.6"],
  },
  Goal: {
    paths: ["M12 12L17.5 6.5"],
    circles: [
      { cx: 12, cy: 12, r: 8 },
      { cx: 12, cy: 12, r: 4.2 },
      { cx: 12, cy: 12, r: 1.2, filled: true },
    ],
  },
  Promote: {
    paths: ["M12 19V5.5", "M6.8 10.8L12 5.5L17.2 10.8"],
  },
  Demote: {
    paths: ["M12 5V18.5", "M6.8 13.2L12 18.5L17.2 13.2"],
  },
  Mic: {
    rects: [{ x: 9, y: 4, width: 6, height: 10, rx: 3 }],
    paths: ["M6 11.5A6 6 0 0 0 18 11.5", "M12 17.5V20.5", "M9 20.5H15"],
  },
  MicOff: {
    paths: [
      "M9 9.5V11A3 3 0 0 0 14.3 13",
      "M9.4 5.4A3 3 0 0 1 15 7V10.5",
      "M6 11.5A6 6 0 0 0 16.3 15.6",
      "M12 17.5V20.5",
      "M4.5 4.5L19.5 19.5",
    ],
  },
  Speak: {
    paths: ["M4.5 9.8H8L13 5.5V18.5L8 14.2H4.5V9.8Z", "M16.5 9.2A4 4 0 0 1 16.5 14.8", "M19 6.8A7.5 7.5 0 0 1 19 17.2"],
  },
  BatchSelect: {
    rects: [{ x: 4.5, y: 4.5, width: 15, height: 15, rx: 2.8 }],
    paths: ["M8.5 12L10.8 14.3L15.8 9.2"],
  },
  Pin: {
    paths: ["M9 5H15L14 10.5L17 13.5H7L10 10.5L9 5Z", "M12 13.5V19.5"],
  },
  Unpin: {
    paths: ["M9.5 5H15L14.2 9.5", "M10 10.5L7 13.5H14.5", "M12 13.5V19.5", "M4.5 4.5L19.5 19.5"],
  },
  JumpToBottom: {
    paths: ["M12 5V15.5", "M7.5 11.2L12 15.8L16.5 11.2", "M6.5 19H17.5"],
  },
  ChevronLeft: "M14.5 6.5L9 12L14.5 17.5",
  ChevronRight: "M9.5 6.5L15 12L9.5 17.5",
  ChevronsUpDown: {
    paths: ["M8.5 9.5L12 6L15.5 9.5", "M8.5 14.5L12 18L15.5 14.5"],
  },
  WindowMaximize: {
    rects: [{ x: 5.5, y: 5.5, width: 13, height: 13, rx: 2.4 }],
    paths: ["M5.5 9.5H18.5"],
  },
  WindowRestore: {
    rects: [{ x: 5, y: 8.5, width: 10.5, height: 10.5, rx: 2 }],
    paths: ["M9 8.5V6.8A1.8 1.8 0 0 1 10.8 5H17.2A1.8 1.8 0 0 1 19 6.8V13.2A1.8 1.8 0 0 1 17.2 15H15.5"],
  },
  Lock: {
    rects: [{ x: 5, y: 10.5, width: 14, height: 9.5, rx: 2.5 }],
    paths: ["M8.5 10.5V7.8A3.5 3.5 0 0 1 15.5 7.8V10.5"],
    circles: [{ cx: 12, cy: 15.2, r: 1.1, filled: true }],
  },
  Unlock: {
    rects: [{ x: 5, y: 10.5, width: 14, height: 9.5, rx: 2.5 }],
    paths: ["M8.5 10.5V7.8A3.5 3.5 0 0 1 15.2 6.5"],
    circles: [{ cx: 12, cy: 15.2, r: 1.1, filled: true }],
  },
  LogOut: {
    paths: ["M10 4.5H6.5A2 2 0 0 0 4.5 6.5V17.5A2 2 0 0 0 6.5 19.5H10", "M14.5 8L19.5 12L14.5 16", "M19.5 12H9.5"],
  },
  Eye: {
    paths: ["M3.2 12C5.4 8.3 8.5 6.5 12 6.5C15.5 6.5 18.6 8.3 20.8 12C18.6 15.7 15.5 17.5 12 17.5C8.5 17.5 5.4 15.7 3.2 12Z"],
    circles: [{ cx: 12, cy: 12, r: 2.6 }],
  },
  EyeOff: {
    paths: [
      "M4.5 4.5L19.5 19.5",
      "M10.5 7A7.5 7.5 0 0 1 20.8 12A10.2 10.2 0 0 1 17.6 15.8",
      "M6.5 8.2A10.4 10.4 0 0 0 3.2 12C5.4 15.7 8.5 17.5 12 17.5A7.6 7.6 0 0 0 14.8 17",
    ],
  },
} as const satisfies Record<string, NeumorphismIconSpec>;
