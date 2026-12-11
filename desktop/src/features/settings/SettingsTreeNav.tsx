import { useEffect, useMemo, useState } from "react";
import { hasNodeCapability, type NodeCapability } from "@/api/capabilities";
import { AppIcons, type AppIconName } from "@/designsystem/icons/AppIcons";
import type { SettingsSectionId } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";

export interface SettingsTreeNode {
  id: string;
  label: string;
  icon: AppIconName;
  section?: SettingsSectionId;
  requiredCapability?: NodeCapability;
  children?: readonly SettingsTreeNode[];
}

export const SETTINGS_TREE: readonly SettingsTreeNode[] = [
  {
    id: "group_appearance",
    label: "外观",
    icon: "Preference",
    children: [
      { id: "appearance_theme", label: "主题配色", icon: "Theme", section: "appearance_theme" },
      { id: "appearance_surface", label: "明暗与材质", icon: "Light", section: "appearance_surface" },
      { id: "appearance_bg", label: "聊天背景", icon: "Image", section: "appearance_bg" },
      { id: "appearance_font", label: "字体排版", icon: "Edit", section: "appearance_font" },
    ],
  },
  {
    id: "group_chat",
    label: "聊天",
    icon: "Chat",
    children: [
      { id: "chat_render", label: "内容渲染", icon: "Code", section: "chat_render" },
      { id: "chat_display", label: "消息展示", icon: "ViewChat", section: "chat_display" },
      { id: "chat_behavior", label: "交互与动效", icon: "Thinking", section: "chat_behavior" },
    ],
  },
  {
    id: "global_config",
    label: "通用与启动",
    icon: "ConfigBox",
    section: "global_config",
  },
  {
    id: "group_services",
    label: "服务与模型",
    icon: "Server",
    children: [
      { id: "nodes", label: "服务器节点", icon: "Server", section: "nodes" },
      {
        id: "group_providers",
        label: "提供商",
        icon: "Model",
        children: [
          { id: "providers_general", label: "通用模型", icon: "Model", section: "providers_general" },
          { id: "providers_image", label: "图像生成", icon: "Image", section: "providers_image", requiredCapability: "creation" },
          { id: "providers_asr", label: "语音识别", icon: "Heartbeat", section: "providers_asr", requiredCapability: "voice" },
          { id: "providers_tts", label: "语音合成", icon: "Chat", section: "providers_tts", requiredCapability: "voice" },
          { id: "providers_video", label: "视频生成", icon: "Video", section: "providers_video", requiredCapability: "creation" },
        ],
      },
      { id: "assistants", label: "角色卡", icon: "Assistant", section: "assistants" },
      {
        id: "group_prompts",
        label: "提示注入",
        icon: "Preset",
        children: [
          { id: "prompts_presets", label: "提示预设", icon: "Preset", section: "prompts_presets" },
          { id: "prompts_regex", label: "显示正则", icon: "Layers", section: "prompts_regex" },
        ],
      },
    ],
  },
  {
    id: "group_capabilities",
    label: "能力与扩展",
    icon: "Plugin",
    children: [
      {
        id: "group_tools",
        label: "工具与 MCP",
        icon: "Tool",
        children: [
          { id: "tools_mcp", label: "MCP 服务", icon: "Plugin", section: "tools_mcp" },
          { id: "tools_catalog", label: "工具目录", icon: "Tool", section: "tools_catalog" },
          { id: "tools_search", label: "联网搜索", icon: "Browser", section: "tools_search", requiredCapability: "web_search" },
          { id: "tools_plugins", label: "插件管理", icon: "Layers", section: "tools_plugins", requiredCapability: "plugins" },
        ],
      },
      { id: "skills", label: "技能", icon: "Skill", section: "skills", requiredCapability: "skills" },
      { id: "knowledge", label: "知识库", icon: "Knowledge", section: "knowledge", requiredCapability: "knowledge" },
      { id: "memory", label: "记忆", icon: "Memory", section: "memory", requiredCapability: "memory" },
      { id: "workenv", label: "工作环境", icon: "WorkEnv", section: "workenv", requiredCapability: "workenv" },
      { id: "automation", label: "自动化", icon: "Automation", section: "automation", requiredCapability: "automation" },
    ],
  },
  {
    id: "group_data",
    label: "数据与媒体",
    icon: "Database",
    children: [
      { id: "data_backup", label: "数据与备份", icon: "Database", section: "data_backup" },
      { id: "media", label: "媒体管理", icon: "Storage", section: "media", requiredCapability: "media" },
    ],
  },
  {
    id: "group_debug",
    label: "调试与诊断",
    icon: "Debug",
    children: [
      { id: "netcapture", label: "网络抓包", icon: "Heartbeat", section: "netcapture" },
      { id: "logs", label: "运行日志与调试", icon: "Debug", section: "logs" },
    ],
  },
];

function containsSection(node: SettingsTreeNode, target: SettingsSectionId): boolean {
  if (node.section === target) return true;
  return node.children?.some((c) => containsSection(c, target)) ?? false;
}

function findFirstSection(node: SettingsTreeNode): SettingsSectionId | null {
  if (node.section) return node.section;
  if (!node.children) return null;
  for (const child of node.children) {
    const found = findFirstSection(child);
    if (found) return found;
  }
  return null;
}

function collectAncestorIds(
  nodes: readonly SettingsTreeNode[],
  target: SettingsSectionId,
): string[] {
  for (const n of nodes) {
    if (n.section === target) return [];
    if (n.children) {
      const sub = collectAncestorIds(n.children, target);
      if (sub.length > 0 || n.children.some((c) => c.section === target)) {
        return [n.id, ...sub];
      }
    }
  }
  return [];
}

export function findSectionLabel(
  target: SettingsSectionId,
  nodes: readonly SettingsTreeNode[] = SETTINGS_TREE,
): string {
  for (const n of nodes) {
    if (n.section === target) return n.label;
    if (n.children) {
      const found = findSectionLabel(target, n.children);
      if (found) return found;
    }
  }
  return "";
}

interface SettingsTreeNavProps {
  activeSection: SettingsSectionId;
  onSelectSection: (section: SettingsSectionId) => void;
}

/**
 * 现代嵌套树形设置导航（对标参考图风格）：
 * - 可展开父节点带 `+` / `−` 指示，选中态高对比胶囊；
 * - 展开后左侧细竖引导线 + 选中项圆点 + 悬浮白底圆角胶囊；
 * - 原生递归支持二级与三级内嵌展开。
 */
export function SettingsTreeNav({ activeSection, onSelectSection }: SettingsTreeNavProps) {
  const serverInfo = useNodeStore((s) => s.serverInfo);

  const visibleTree = useMemo(() => {
    function filterNodes(nodes: readonly SettingsTreeNode[]): SettingsTreeNode[] {
      const out: SettingsTreeNode[] = [];
      for (const n of nodes) {
        if (!hasNodeCapability(serverInfo, n.requiredCapability)) continue;
        if (n.children) {
          const kids = filterNodes(n.children);
          if (kids.length === 0) continue;
          out.push({ ...n, children: kids });
        } else {
          out.push(n);
        }
      }
      return out;
    }
    return filterNodes(SETTINGS_TREE);
  }, [serverInfo]);

  const [expanded, setExpanded] = useState<Record<string, boolean>>(() => {
    const init: Record<string, boolean> = {};
    for (const id of collectAncestorIds(SETTINGS_TREE, activeSection)) {
      init[id] = true;
    }
    return init;
  });

  useEffect(() => {
    const ancestors = collectAncestorIds(SETTINGS_TREE, activeSection);
    if (ancestors.length === 0) return;
    setExpanded((prev) => {
      let changed = false;
      const next = { ...prev };
      for (const id of ancestors) {
        if (!next[id]) {
          next[id] = true;
          changed = true;
        }
      }
      return changed ? next : prev;
    });
  }, [activeSection]);

  function handleNodeClick(node: SettingsTreeNode) {
    if (node.children && node.children.length > 0) {
      const willOpen = !expanded[node.id];
      setExpanded((prev) => ({ ...prev, [node.id]: willOpen }));
      if (willOpen && !containsSection(node, activeSection)) {
        const first = findFirstSection(node);
        if (first) onSelectSection(first);
      }
    } else if (node.section) {
      onSelectSection(node.section);
    }
  }

  function renderNodes(nodes: readonly SettingsTreeNode[], depth: number) {
    return (
      <div className={depth === 0 ? "flex flex-col gap-1" : "flex flex-col gap-0.5"}>
        {nodes.map((node) => {
          const Icon = AppIcons[node.icon];
          const hasChildren = Boolean(node.children && node.children.length > 0);
          const isOpen = Boolean(expanded[node.id]);
          const isLeafActive = node.section === activeSection;
          const isBranchActive = hasChildren && containsSection(node, activeSection);

          const pillClass =
            depth === 0
              ? isLeafActive || (isBranchActive && isOpen)
                ? "bg-[var(--mio-accent)] text-[var(--mio-accent-fg)] font-medium shadow-[0_6px_18px_-8px_color-mix(in_srgb,var(--mio-accent)_50%,transparent)]"
                : "text-[var(--mio-text)]"
              : isLeafActive
                ? "bg-[var(--mio-accent-soft)]/80 text-[var(--mio-accent-soft-fg)] font-medium shadow-[var(--mio-highlight-top)]"
                : isBranchActive
                  ? "text-[var(--mio-accent)] font-medium"
                  : "text-[var(--mio-text-muted)]";

          return (
            <div key={node.id} className="relative">
              {/* 子节点处于激活态时，在左侧垂直引导线上点亮主题色小圆点 */}
              {depth > 0 && (isLeafActive || (isBranchActive && !isOpen)) && (
                <span
                  aria-hidden="true"
                  className="pointer-events-none absolute -left-[14.5px] top-1/2 h-[5px] w-[5px] -translate-y-1/2 rounded-full bg-[var(--mio-accent)]"
                />
              )}

              <button
                type="button"
                onClick={() => handleNodeClick(node)}
                className={`mio-tactile flex w-full cursor-pointer items-center justify-between gap-2.5 rounded-full px-3.5 text-left transition-colors ${
                  depth === 0 ? "py-2.5 text-[13.5px]" : "py-2 text-[13px]"
                } ${pillClass}`}
              >
                <span className="flex min-w-0 items-center gap-2.5">
                  <Icon className="h-[18px] w-[18px] shrink-0" />
                  <span className="truncate">{node.label}</span>
                </span>
                {hasChildren && (
                  <span className="shrink-0 opacity-75">
                    {isOpen ? (
                      <AppIcons.Minus className="h-3.5 w-3.5" />
                    ) : (
                      <AppIcons.Add className="h-3.5 w-3.5" />
                    )}
                  </span>
                )}
              </button>

              {hasChildren && (
                <div
                  className={`grid transition-[grid-template-rows,opacity] duration-200 ease-out ${
                    isOpen ? "grid-rows-[1fr] opacity-100" : "grid-rows-[0fr] opacity-0"
                  }`}
                >
                  <div className="overflow-hidden">
                    <div className="relative ml-[18px] mt-1 mb-1.5 border-l border-[var(--mio-border)] pl-3">
                      {renderNodes(node.children!, depth + 1)}
                    </div>
                  </div>
                </div>
              )}
            </div>
          );
        })}
      </div>
    );
  }

  return (
    <nav aria-label="设置导航" className="pb-6">
      {renderNodes(visibleTree, 0)}
    </nav>
  );
}
