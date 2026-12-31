import type { ChatMessagePart, PartPatch } from "./types";

/**
 * 流式分片增量归约器（严格对齐 Kotlin `PartPatchCodec.kt`）。
 * 保持不可变更新，只克隆发生变更的分片对象，避免未变前序块触发重绘。
 */
export function applyPartPatches(
  current: ChatMessagePart[],
  ops: PartPatch[],
): ChatMessagePart[] {
  let next = current.slice();

  for (const op of ops) {
    switch (op.type) {
      case "reset": {
        next = op.parts.slice();
        break;
      }
      case "append_part": {
        next.push(op.part);
        break;
      }
      case "replace_part": {
        if (op.index >= 0 && op.index <= next.length) {
          next[op.index] = op.part;
        }
        break;
      }
      case "append_text": {
        const target = next[op.index];
        if (target && target.type === "text") {
          next[op.index] = {
            ...target,
            content: `${target.content}${op.delta}`,
          };
        } else {
          next.push({ type: "text", content: op.delta });
        }
        break;
      }
      case "append_thinking": {
        const target = next[op.index];
        if (target && target.type === "thinking") {
          next[op.index] = {
            ...target,
            content: `${target.content}${op.delta}`,
            finishedAt: op.finishedAt ?? target.finishedAt ?? null,
          };
        } else {
          next.push({
            type: "thinking",
            content: op.delta,
            createdAt: Date.now(),
            finishedAt: op.finishedAt ?? null,
          });
        }
        break;
      }
      case "append_tool_arguments": {
        const target = next[op.index];
        if (target && target.type === "tool") {
          next[op.index] = {
            ...target,
            arguments: `${target.arguments}${op.delta}`,
          };
        }
        break;
      }
    }
  }

  return next;
}
