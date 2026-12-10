import { memo } from "react";
import { Streamdown } from "streamdown";
import { code } from "@streamdown/code";
import { createMathPlugin } from "@streamdown/math";

const mathPlugin = createMathPlugin({ singleDollarTextMath: true });
const plugins = { code, math: mathPlugin };

interface MarkdownRendererProps {
  content: string;
  streaming?: boolean;
}

/**
 * 流式块级记忆化 Markdown 渲染器：
 * - 基于 Streamdown（自动闭合半截语法 + 仅增量更新末尾活动块）；
 * - 集成 Shiki（VS Code 级双主题代码高亮）与 KaTeX（含 `$...$` 行内公式）。
 */
export const MarkdownRenderer = memo(function MarkdownRenderer({
  content,
  streaming = false,
}: MarkdownRendererProps) {
  return (
    <div className="mio-markdown">
      <Streamdown isAnimating={streaming} plugins={plugins}>
        {content}
      </Streamdown>
    </div>
  );
});
