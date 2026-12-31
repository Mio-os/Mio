/**
 * 跨业务共享表现层模块唯一派发总出口（对应安卓 `:client:contentui / renderengine / hostfs`）：
 * 允许依赖 `@/designsystem`、`@/api`、`@/store`；严禁反向依赖 `shell/` 或 `features/`；
 * 外部模块一律从 `@/shared` 导入，禁止穿透内部子路径。
 */

export { isPlainProseText, MarkdownRenderer } from "./render/MarkdownRenderer";
export {
  A2uiCard,
  A2UI_MAX_ARRAY_LENGTH,
  A2UI_MAX_NESTING_DEPTH,
  A2UI_MAX_PAYLOAD_BYTES,
  A2UI_MAX_TOTAL_NODES,
  parseA2uiEnvelopes,
  type ParsedA2uiEnvelopes,
} from "./render/A2uiCard";
export { HostDirectoryBrowserPanel } from "./hostfs/HostDirectoryBrowserPanel";
export { NodeFilePreviewModal } from "./hostfs/NodeFilePreviewModal";
export { DisconnectedCard, formatBytes } from "./node/DisconnectedCard";
export { PageColumnResizeHandles } from "./layout/PageColumnResizeHandles";
export { PageStageShell, type PageStageShellProps } from "./layout/PageStageShell";
export { ModelSelect, type ModelSelectProps } from "./components/ModelSelect";
export {
  ModelOptionList,
  buildModelSelectOptions,
  groupModelsByProvider,
  type ModelOptionListProps,
  type ModelEmptyOption,
  type ModelGroupSection,
} from "./components/ModelOptionList";
export { ModelCapsule, type ModelCapsuleProps } from "./components/ModelCapsule";
export {
  ThinkingLevelSelector,
  type ThinkingLevelSelectorProps,
} from "./components/ThinkingLevelSelector";
export {
  isDirectAvatarUrl,
  hasUploadedAssistantAvatar,
  purgeAssistantAvatarCache,
  invalidateAssistantAvatar,
  useAssistantAvatarMap,
  type AvatarRefItem,
} from "./media/assistantAvatar";
export {
  optimizeImageForUpload,
  type UploadImagePreset,
  type OptimizedUploadImage,
} from "./media/imageUploadOptimizer";
export {
  seedUserAvatarCache,
  purgeUserAvatarCache,
  useUserAvatarUrl,
} from "./media/userAvatar";
export {
  LOCAL_TOOL_SECTIONS,
  CANONICAL_LOCAL_TOOL_GROUP_IDS,
  isCanonicalLocalToolGroup,
  resolveToolGroupId,
  getLocalToolGroupMeta,
  groupLocalToolCatalog,
  type LocalToolGroupMeta,
  type LocalToolSectionId,
  type LocalToolSectionDef,
  type GroupedToolSet,
  type GroupedToolSection,
  type GroupCatalogOptions,
} from "./tools/localToolMeta";
export {
  KNOWLEDGE_TOP_K_MIN,
  KNOWLEDGE_TOP_K_MAX,
  KNOWLEDGE_DIMENSIONS_MIN,
  KNOWLEDGE_DIMENSIONS_MAX,
  MEMORY_FILE_NAME_MAX_CHARS,
  validateHttpUrl,
  validateOptionalHttpUrl,
  validateWebSearchToolName,
  validateWebSearchInstanceUrl,
  validateRegexPattern,
  validateSkillName,
  validateSkillEntryRelPath,
  parseAndValidateKnowledgeConfig,
  validateMemoryFileName,
  validateContainerEntryName,
  validateCronExpression,
  formatSingleLineSummary,
  type KnowledgeConfigDraftInput,
  type KnowledgeConfigFieldErrors,
  type ParsedKnowledgeConfigValues,
  type KnowledgeConfigValidationResult,
} from "./validation";
export { copyTextToClipboard } from "./utils/clipboard";
export {
  UNGROUPED_REGEX_GROUP_ID,
  DISPLAY_REGEX_SLOW_THRESHOLD_MS,
  isDisplayRegexQuarantined,
  resetDisplayRegexQuarantine,
  sortDisplayRegexScripts,
  selectActiveDisplayRegexScripts,
  parseDisplayRegex,
  displayScriptApplies,
  applyDisplayRegex,
  transformDisplayMessageParts,
  computeReorderedRegexScripts,
  type DisplayRegexSelectionContext,
} from "./utils/displayRegex";
export {
  encodeAudioBlobToWavBase64,
  startVoiceRecording,
  stopActiveSpeech,
  speakMessageText,
  type ActiveVoiceRecorder,
} from "./voice/voiceRuntime";
export {
  useClientScope,
  type ClientRunScope,
  type ClientScopeController,
} from "./hooks/useClientScope";
export {
  IMAGE_PROTOCOL_SPECS,
  IMAGE_PROTOCOL_LIST,
  VIDEO_PROTOCOL_SPECS,
  VIDEO_PROTOCOL_LIST,
  MEDIA_PROTOCOL_SPECS,
  getImageProtocolSpec,
  getVideoProtocolSpec,
  allowedImageRatiosForProtocol,
  isWorkflowMediaProtocol,
  type ImageProtocolSpec,
  type VideoProtocolSpec,
} from "./utils/mediaProtocolSpecs";
export {
  DEFAULT_PRESET_LABEL,
  PRESET_BOUND_FALLBACK_LABEL,
  resolveEffectivePresetId,
  buildPresetSelectOptions,
  resolvePresetDisplayName,
  formatBindingSummary,
  type PresetLabelItem,
  type PresetSelectOption,
} from "./utils/presetBinding";
