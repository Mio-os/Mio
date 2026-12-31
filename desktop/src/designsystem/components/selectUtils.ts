import {
  Children,
  Fragment,
  isValidElement,
  type ReactElement,
  type ReactNode,
} from "react";
import { getActiveAppliedStylePack } from "../core/stylePackApplier";

export interface SelectOptionItem {
  value: string;
  label: string;
  description?: string;
  group?: string;
  /** 可选稳定分组键（如 providerId），确保重名分组绝不误合并 */
  groupKey?: string;
  /** 可选分组段头小图标 */
  groupIcon?: ReactNode;
  icon?: ReactNode;
  disabled?: boolean;
  keywords?: string;
}

export interface SelectMenuCoords {
  top?: number;
  bottom?: number;
  left: number;
  width: number;
  placement: "bottom" | "top";
  maxListHeight: number;
}

const ESTIMATED_MENU_MAX_H = 320;
export const DEFAULT_POPOVER_IDEAL_MAX_H = 420;
const SEARCH_CHROME_H = 46;
const PLAIN_CHROME_H = 14;

function extractNodeText(node: ReactNode): string {
  if (node == null || typeof node === "boolean") return "";
  if (typeof node === "string" || typeof node === "number") return String(node);
  if (Array.isArray(node)) return node.map(extractNodeText).join("");
  if (isValidElement<{ children?: ReactNode }>(node)) {
    return extractNodeText(node.props.children);
  }
  return "";
}

export function parseSelectOptionsFromChildren(
  children: ReactNode,
  group?: string,
): SelectOptionItem[] {
  const result: SelectOptionItem[] = [];
  Children.forEach(children, (child) => {
    if (!isValidElement(child)) return;
    if (child.type === Fragment) {
      const frag = child as ReactElement<{ children?: ReactNode }>;
      result.push(...parseSelectOptionsFromChildren(frag.props.children, group));
      return;
    }
    if (child.type === "optgroup") {
      const optgroup = child as ReactElement<{ label?: string; children?: ReactNode }>;
      result.push(
        ...parseSelectOptionsFromChildren(optgroup.props.children, optgroup.props.label),
      );
      return;
    }
    if (child.type === "option") {
      const opt = child as ReactElement<{
        value?: string | number;
        disabled?: boolean;
        children?: ReactNode;
      }>;
      const label = extractNodeText(opt.props.children).trim();
      const rawValue = opt.props.value !== undefined ? String(opt.props.value) : label;
      result.push({
        value: rawValue,
        label: label || rawValue,
        group,
        disabled: Boolean(opt.props.disabled),
      });
    }
  });
  return result;
}

export function computeSelectMenuCoords(
  triggerRect: DOMRect,
  align: "left" | "right",
  minWidth: number,
  naturalContentH: number,
  showSearch: boolean,
): SelectMenuCoords {
  const vv = typeof window !== "undefined" ? window.visualViewport : null;
  const vpLeft = vv && vv.width > 0 ? vv.offsetLeft : 0;
  const vpTop = vv && vv.height > 0 ? vv.offsetTop : 0;
  const layoutVh = Math.max(window.innerHeight || 768, 180);
  const vw = Math.max((vv && vv.width > 0 ? vv.width : window.innerWidth) || 1024, 180);
  const vh = Math.max((vv && vv.height > 0 ? vv.height : layoutVh), 180);
  const { anchorGapPx, viewportEdgeGapPx } = getActiveAppliedStylePack().tokens.baselines;
  const width = Math.min(Math.max(triggerRect.width, minWidth), vw - viewportEdgeGapPx * 2);

  const minLeft = vpLeft + viewportEdgeGapPx;
  const maxRight = vpLeft + vw - viewportEdgeGapPx;
  const rawLeft = align === "right" ? triggerRect.right - width : triggerRect.left;
  const left = Math.max(minLeft, Math.min(rawLeft, maxRight - width));

  const rawIdeal =
    typeof document !== "undefined"
      ? parseFloat(
          getComputedStyle(document.documentElement).getPropertyValue("--mio-popover-ideal-max-h"),
        )
      : NaN;
  const idealMaxH =
    Number.isFinite(rawIdeal) && rawIdeal > 0 ? rawIdeal : DEFAULT_POPOVER_IDEAL_MAX_H;
  const popoverMaxH = Math.min(Math.round(vh * 0.68), idealMaxH);
  const chromeH = showSearch ? SEARCH_CHROME_H : PLAIN_CHROME_H;
  const idealTotalH = popoverMaxH + chromeH;

  const minTop = vpTop + viewportEdgeGapPx;
  const maxBottom = vpTop + vh - viewportEdgeGapPx;
  const spaceBelow = Math.max(0, maxBottom - triggerRect.bottom - anchorGapPx);
  const spaceAbove = Math.max(0, triggerRect.top - minTop - anchorGapPx);
  const desiredH =
    naturalContentH > 0
      ? Math.min(naturalContentH + chromeH, idealTotalH)
      : Math.min(ESTIMATED_MENU_MAX_H, idealTotalH);
  const openAbove = spaceBelow < desiredH && spaceAbove > spaceBelow;
  const availSpace = openAbove ? spaceAbove : spaceBelow;
  const maxListHeight = Math.max(48, Math.min(popoverMaxH, Math.floor(availSpace - chromeH)));

  if (openAbove) {
    // 向上展开直接锚定 bottom，彻底免疫首帧/旧 maxListHeight 误差，绝不遮盖触发器
    const bottom = Math.max(
      viewportEdgeGapPx + Math.max(0, layoutVh - (vpTop + vh)),
      layoutVh - triggerRect.top + anchorGapPx,
    );
    return { bottom, left, width, placement: "top", maxListHeight };
  }
  const top = Math.max(minTop, triggerRect.bottom + anchorGapPx);
  return { top, left, width, placement: "bottom", maxListHeight };
}
