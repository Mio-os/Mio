import { useEffect, useMemo, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import {
  SETTINGS_ROUTE_TREE,
  findSettingsSectionLabel,
  type SettingsRouteNode,
} from "@/shell/routeRegistry";
import type { SettingsSectionId } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";

export type SettingsTreeNode = SettingsRouteNode;
export const SETTINGS_TREE = SETTINGS_ROUTE_TREE;
export const findSectionLabel = findSettingsSectionLabel;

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

interface SettingsTreeNavProps {
  activeSection: SettingsSectionId;
  onSelectSection: (section: SettingsSectionId) => void;
}

/**
 * 桌面端克制两级设置导航（对齐 Linear / macOS Settings 信息层级）：
 * - 一级分组为安静可折叠标题，彻底移除高饱和实心父胶囊与装饰竖线圆点；
 * - 主题色只留给当前唯一激活的二级页面，消除全屏色彩噪声；
 * - 紧凑垂直节奏 + 底部安全留白，保证 5 大分组完整可视不截断。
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

  return (
    <nav aria-label="设置导航" className="flex flex-col gap-1 pb-6">
      {visibleTree.map((group) => {
        const GroupIcon = AppIcons[group.icon];
        const isOpen = Boolean(expanded[group.id]);
        const isBranchActive = containsSection(group, activeSection);

        return (
          <div key={group.id} className="flex flex-col">
            <button
              type="button"
              aria-expanded={isOpen}
              onClick={() => handleNodeClick(group)}
              className={`mio-pressable flex w-full cursor-pointer items-center justify-between gap-2 rounded-[9px] px-2.5 py-[7px] text-left text-[12.5px] font-semibold tracking-[0.01em] ${
                isBranchActive
                  ? "text-[var(--mio-text)]"
                  : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
              }`}
            >
              <span className="flex min-w-0 items-center gap-2">
                <GroupIcon
                  className={`h-[15px] w-[15px] shrink-0 ${
                    isBranchActive ? "text-[var(--mio-accent)]" : "opacity-75"
                  }`}
                />
                <span className="truncate">{group.label}</span>
              </span>
              <AppIcons.ChevronRight
                className={`h-3.5 w-3.5 shrink-0 opacity-60 transition-transform duration-150 ${
                  isOpen ? "rotate-90" : ""
                }`}
              />
            </button>

            <div
              className={`grid transition-[grid-template-rows,opacity] duration-150 ease-out ${
                isOpen ? "grid-rows-[1fr] opacity-100" : "grid-rows-[0fr] opacity-0"
              }`}
            >
              <div className="overflow-hidden">
                <div className="flex flex-col gap-0.5 pb-1.5 pl-3 pt-0.5">
                  {(group.children ?? []).map((child) => {
                    const ChildIcon = AppIcons[child.icon];
                    const active = child.section === activeSection;
                    return (
                      <button
                        key={child.id}
                        type="button"
                        aria-current={active ? "page" : undefined}
                        onClick={() => handleNodeClick(child)}
                        className={`mio-pressable flex w-full cursor-pointer items-center gap-2.5 rounded-[9px] px-2.5 py-[6.5px] text-left text-[13px] ${
                          active
                            ? "bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                            : "text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
                        }`}
                      >
                        <ChildIcon
                          className={`h-[15px] w-[15px] shrink-0 ${
                            active ? "text-[var(--mio-accent)]" : "opacity-75"
                          }`}
                        />
                        <span className="truncate">{child.label}</span>
                      </button>
                    );
                  })}
                </div>
              </div>
            </div>
          </div>
        );
      })}
    </nav>
  );
}
