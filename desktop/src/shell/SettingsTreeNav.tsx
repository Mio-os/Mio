import { useEffect, useMemo, useState } from "react";
import { hasNodeCapability } from "@/api/capabilities";
import { AppIcons } from "@/designsystem";
import {
  SETTINGS_ROUTE_TREE,
  findSettingsSectionLabel,
  isSecuritySectionAvailable,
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
  /** 是否收折为极简图标窄条（宽屏支持在完整树形目录与图标窄条之间一键切换） */
  collapsed?: boolean;
  /** 一键收折/展开回调（移动抽屉态不传，隐藏收折按钮） */
  onToggleCollapsed?: () => void;
  /** 点击折叠父分组展开时是否顺带跳进第 1 个子页（桌面常驻侧栏为 true，移动抽屉必须为 false） */
  autoSelectFirstOnExpand?: boolean;
  /** 受控展开映射（用于在移动端抽屉开关间保留用户已展开的分组） */
  expandedMap?: Record<string, boolean>;
  onExpandedMapChange?: (next: Record<string, boolean>) => void;
  /** 移动端抽屉右上角关闭回调 */
  onCloseDrawer?: () => void;
}

/**
 * 桌面端精修两级设置导航（完整树形目录 + 可选收折极简图标窄条）：
 * - 宽态：饱满主题色激活父胶囊（`+`/`−` 折叠指示）+ 左侧细竖引导线与主题锚点圆点 + 悬浮高亮圆角子胶囊；
 * - 窄态：60px 胶囊图标窄条，激活分组下沿居中竖线展开子项图标，一键直达所有二级设置页；
 * - 全部颜色严格消费 Mio 语义 Token，无缝适配 4 套预设、自定义 M3 主题、明暗模式与材质包。
 */
export function SettingsTreeNav({
  activeSection,
  onSelectSection,
  collapsed = false,
  onToggleCollapsed,
  autoSelectFirstOnExpand = true,
  expandedMap,
  onExpandedMapChange,
  onCloseDrawer,
}: SettingsTreeNavProps) {
  const serverInfo = useNodeStore((s) => s.serverInfo);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const showSecurity = isSecuritySectionAvailable(activeNodeId);

  const visibleTree = useMemo(() => {
    function filterNodes(nodes: readonly SettingsTreeNode[]): SettingsTreeNode[] {
      const out: SettingsTreeNode[] = [];
      for (const n of nodes) {
        if (n.section === "security" && !showSecurity) continue;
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
  }, [serverInfo, showSecurity]);

  const [localExpanded, setLocalExpanded] = useState<Record<string, boolean>>(() => {
    const init: Record<string, boolean> = {};
    for (const id of collectAncestorIds(SETTINGS_TREE, activeSection)) {
      init[id] = true;
    }
    return init;
  });
  const expanded = expandedMap ?? localExpanded;
  const updateExpanded = (updater: (prev: Record<string, boolean>) => Record<string, boolean>) => {
    if (expandedMap && onExpandedMapChange) {
      const next = updater(expandedMap);
      if (next !== expandedMap) onExpandedMapChange(next);
    } else {
      setLocalExpanded(updater);
    }
  };

  useEffect(() => {
    const ancestors = collectAncestorIds(SETTINGS_TREE, activeSection);
    if (ancestors.length === 0) return;
    updateExpanded((prev) => {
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
      updateExpanded((prev) => ({ ...prev, [node.id]: willOpen }));
      if (autoSelectFirstOnExpand && willOpen && !containsSection(node, activeSection)) {
        const first = findFirstSection(node);
        if (first) onSelectSection(first);
      }
    } else if (node.section) {
      onSelectSection(node.section);
    }
  }

  function handleRailGroupClick(group: SettingsTreeNode) {
    if (containsSection(group, activeSection)) return;
    const first = findFirstSection(group);
    if (first) onSelectSection(first);
  }

  if (collapsed) {
    return (
      <div className="flex h-full flex-col">
        <div className="flex h-[48px] shrink-0 flex-col items-center justify-center gap-1.5 pt-1">
          {onToggleCollapsed && (
            <button
              type="button"
              onClick={onToggleCollapsed}
              aria-label="展开设置导航"
              title="展开完整设置目录"
              className="mio-icon-btn mio-tactile flex h-8 w-8 cursor-pointer items-center justify-center rounded-full text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
            >
              <AppIcons.ChevronRight className="h-4 w-4" />
            </button>
          )}
          <span aria-hidden="true" className="h-px w-6 bg-[var(--mio-hairline)]" />
        </div>

        <nav
          aria-label="设置导航"
          data-collapsed="true"
          className="mio-scroll-hidden flex min-h-0 flex-1 flex-col items-center gap-2 overflow-y-auto px-1.5 pb-5 pt-2.5"
        >
          {visibleTree.map((group) => {
            const GroupIcon = AppIcons[group.icon];
            const isBranchActive = containsSection(group, activeSection);
            const children = group.children ?? [];

            return (
              <div key={group.id} className="flex flex-col items-center">
                <button
                  type="button"
                  aria-label={group.label}
                  aria-expanded={isBranchActive}
                  title={group.label}
                  onClick={() => handleRailGroupClick(group)}
                  style={
                    isBranchActive ? { boxShadow: "var(--mio-shadow-nav-parent)" } : undefined
                  }
                  className={`flex h-9 w-9 cursor-pointer items-center justify-center rounded-full ${
                    isBranchActive
                      ? "mio-tactile mio-nav-parent-active bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]"
                      : "mio-pressable text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
                  }`}
                >
                  <GroupIcon className="h-[17px] w-[17px] shrink-0" />
                </button>

                {isBranchActive && children.length > 0 && (
                  <div className="relative flex flex-col items-center gap-1.5 py-2">
                    <span
                      aria-hidden="true"
                      className="pointer-events-none absolute bottom-2 left-1/2 top-0 w-px -translate-x-1/2 bg-[var(--mio-nav-guide)]"
                    />
                    {children.map((child) => {
                      const ChildIcon = AppIcons[child.icon];
                      const active = child.section === activeSection;
                      return (
                        <button
                          key={child.id}
                          type="button"
                          aria-label={child.label}
                          aria-current={active ? "page" : undefined}
                          title={child.label}
                          onClick={() => handleNodeClick(child)}
                          style={
                            active ? { boxShadow: "var(--mio-shadow-nav-child)" } : undefined
                          }
                          className={`relative z-10 flex h-[30px] w-[30px] cursor-pointer items-center justify-center rounded-full border ${
                            active
                              ? "mio-tactile border-[var(--mio-nav-active-border)] bg-[var(--mio-nav-active-bg)] text-[var(--mio-accent)]"
                              : "mio-pressable border-[var(--mio-hairline)] bg-[var(--mio-surface-low)] text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
                          }`}
                        >
                          <ChildIcon className="h-mio-icon-xs w-mio-icon-xs shrink-0" />
                        </button>
                      );
                    })}
                  </div>
                )}
              </div>
            );
          })}
        </nav>
      </div>
    );
  }

  return (
    <div className="flex h-full flex-col">
      <div className="flex h-mio-touch shrink-0 items-center justify-between gap-2 border-b border-[var(--mio-hairline)] px-3.5">
        <div className="flex min-w-0 items-center gap-2">
          <span className="flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-[var(--mio-accent-soft)]/80 text-[var(--mio-accent)]">
            <AppIcons.Settings className="h-3.5 w-3.5" />
          </span>
          <span className="truncate text-mio-base font-semibold tracking-[-0.01em] text-[var(--mio-text)]">
            设置
          </span>
        </div>
        {onToggleCollapsed && (
          <button
            type="button"
            onClick={onToggleCollapsed}
            aria-label="收起设置导航"
            title="收起为图标窄条"
            className="mio-icon-btn mio-tactile flex h-7 w-7 shrink-0 cursor-pointer items-center justify-center rounded-full text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
          >
            <AppIcons.ChevronLeft className="h-3.5 w-3.5" />
          </button>
        )}
        {!onToggleCollapsed && onCloseDrawer && (
          <button
            type="button"
            onClick={onCloseDrawer}
            aria-label="关闭设置目录"
            title="关闭设置目录"
            className="mio-icon-btn mio-tactile flex h-8 w-8 shrink-0 cursor-pointer items-center justify-center rounded-full text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
          >
            <AppIcons.Close className="h-4 w-4" />
          </button>
        )}
      </div>

      <nav
        aria-label="设置导航"
        data-collapsed="false"
        className="mio-scroll-hidden flex min-h-0 flex-1 flex-col gap-1.5 overflow-y-auto px-2.5 pb-5 pt-2.5"
      >
        {visibleTree.map((group) => {
          const GroupIcon = AppIcons[group.icon];
          const isOpen = Boolean(expanded[group.id]);
          const isBranchActive = containsSection(group, activeSection);
          const isParentHighlighted = isBranchActive && isOpen;

          return (
            <div key={group.id} className="flex flex-col">
              <button
                type="button"
                aria-expanded={isOpen}
                onClick={() => handleNodeClick(group)}
                style={
                  isParentHighlighted
                    ? { boxShadow: "var(--mio-shadow-nav-parent)" }
                    : undefined
                }
                className={`flex w-full cursor-pointer items-center justify-between gap-2 rounded-full px-3 py-mio-md text-left text-mio-base font-medium ${
                  isParentHighlighted
                    ? "mio-tactile mio-nav-parent-active bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]"
                    : isBranchActive
                      ? "mio-pressable font-semibold text-[var(--mio-accent)]"
                      : "mio-pressable text-[var(--mio-text)]/85 hover:text-[var(--mio-text)]"
                }`}
              >
                <span className="flex min-w-0 items-center gap-2.5">
                  <GroupIcon
                    className={`h-mio-icon-sm w-mio-icon-sm shrink-0 ${
                      isParentHighlighted
                        ? "opacity-95"
                        : isBranchActive
                          ? "text-[var(--mio-accent)]"
                          : "opacity-75"
                    }`}
                  />
                  <span className="truncate">{group.label}</span>
                </span>
                <span className={`shrink-0 ${isParentHighlighted ? "opacity-85" : "opacity-55"}`}>
                  {isOpen ? (
                    <AppIcons.Minus className="h-3.5 w-3.5" />
                  ) : (
                    <AppIcons.Add className="h-3.5 w-3.5" />
                  )}
                </span>
              </button>

              <div
                aria-hidden={!isOpen}
                inert={!isOpen || undefined}
                className={`grid transition-[grid-template-rows,opacity,visibility] duration-200 ease-[var(--mio-ease-out)] ${
                  isOpen
                    ? "visible grid-rows-[1fr] opacity-100"
                    : "invisible pointer-events-none grid-rows-[0fr] opacity-0"
                }`}
              >
                <div className="min-h-0 overflow-hidden">
                  <div className="relative mb-1.5 ml-mio-xl mt-1.5 flex flex-col gap-1 pl-3.5">
                    <span
                      aria-hidden="true"
                      className="pointer-events-none absolute bottom-3 left-0 top-3 w-px bg-[var(--mio-nav-guide)]"
                    />
                    {(group.children ?? []).map((child) => {
                      const ChildIcon = AppIcons[child.icon];
                      const active = child.section === activeSection;
                      return (
                        <div key={child.id} className="relative">
                          {active && (
                            <span
                              aria-hidden="true"
                              className="pointer-events-none absolute -left-[16.5px] top-1/2 h-[6px] w-[6px] -translate-y-1/2 rounded-full bg-[var(--mio-accent)] ring-2 ring-[var(--mio-surface)]"
                            />
                          )}
                          <button
                            type="button"
                            tabIndex={isOpen ? 0 : -1}
                            aria-current={active ? "page" : undefined}
                            onClick={() => handleNodeClick(child)}
                            style={
                              active ? { boxShadow: "var(--mio-shadow-nav-child)" } : undefined
                            }
                            className={`flex w-full cursor-pointer items-center gap-2.5 rounded-full border px-3 py-mio-sm text-left text-mio-sm ${
                              active
                                ? "mio-tactile border-[var(--mio-nav-active-border)] bg-[var(--mio-nav-active-bg)] font-medium text-[var(--mio-text)]"
                                : "mio-pressable border-transparent text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
                            }`}
                          >
                            <ChildIcon
                              className={`h-[15px] w-[15px] shrink-0 ${
                                active ? "text-[var(--mio-accent)]" : "opacity-70"
                              }`}
                            />
                            <span className="truncate">{child.label}</span>
                          </button>
                        </div>
                      );
                    })}
                  </div>
                </div>
              </div>
            </div>
          );
        })}
      </nav>
    </div>
  );
}
