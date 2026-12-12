/**
 * 跨业务共享表现层模块唯一出口（对应安卓 `:client:contentui / renderengine / hostfs`）：
 * 允许依赖 `@/designsystem`、`@/api`、`@/store`；严禁反向依赖 `shell/` 或 `features/`。
 */

export { MarkdownRenderer } from "./render/MarkdownRenderer";
export { A2uiCard } from "./render/A2uiCard";
export { HostDirectoryBrowserPanel } from "./hostfs/HostDirectoryBrowserPanel";
export { DisconnectedCard, formatBytes } from "./node/DisconnectedCard";
export {
  LOCAL_TOOL_SECTIONS,
  resolveToolGroupId,
  getLocalToolGroupMeta,
  groupLocalToolCatalog,
  type LocalToolGroupMeta,
  type LocalToolSectionId,
  type LocalToolSectionDef,
  type GroupedToolSet,
  type GroupedToolSection,
} from "./tools/localToolMeta";
