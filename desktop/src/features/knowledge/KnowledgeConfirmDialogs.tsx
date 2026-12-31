import type { KnowledgeBase, KnowledgeDocument } from "@/api/configTypes";
import type { ModelInfo } from "@/api/types";
import { ConfirmDialog } from "@/designsystem";
import type { KnowledgeFormDraft } from "./KnowledgeConfigForm";

export function createNewKnowledgeDraft(models: ModelInfo[]): KnowledgeFormDraft {
  return {
    id: `kb-${Date.now()}`,
    name: "",
    embeddingModelId: models.find((m) => m.type === "EMBEDDING")?.id ?? "",
    rerankModelId: "",
    topK: "5",
    threshold: "0.5",
    dimensions: "",
    createdAt: Date.now(),
  };
}

const MAX_KNOWLEDGE_UPLOAD_BYTES = 40 * 1024 * 1024;

export async function fileToBase64(file: File): Promise<string> {
  if (file.size > MAX_KNOWLEDGE_UPLOAD_BYTES) {
    throw new Error(`上传文件超过 40 MiB 上限：${file.name}`);
  }
  const buf = await file.arrayBuffer();
  const bytes = new Uint8Array(buf);
  const chunks: string[] = [];
  for (let i = 0; i < bytes.length; i += 0x8000) {
    chunks.push(String.fromCharCode(...bytes.subarray(i, i + 0x8000)));
  }
  return btoa(chunks.join(""));
}

interface KnowledgeConfirmDialogsProps {
  deleteKbTarget: KnowledgeBase | null;
  deleteDocTarget: KnowledgeDocument | null;
  onCloseKb: () => void;
  onCloseDoc: () => void;
  onConfirmDeleteKb: (target: KnowledgeBase) => Promise<void>;
  onConfirmDeleteDoc: (target: KnowledgeDocument) => Promise<void>;
}

/** 知识库与知识文档破坏性删除二次确认弹窗组。 */
export function KnowledgeConfirmDialogs({
  deleteKbTarget,
  deleteDocTarget,
  onCloseKb,
  onCloseDoc,
  onConfirmDeleteKb,
  onConfirmDeleteDoc,
}: KnowledgeConfirmDialogsProps) {
  return (
    <>
      <ConfirmDialog
        open={deleteKbTarget !== null}
        title="删除知识库？"
        description={
          deleteKbTarget
            ? `确定删除知识库「${deleteKbTarget.name}」及其全部文档与向量索引？此操作不可撤销。`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={onCloseKb}
        onConfirm={async () => {
          if (!deleteKbTarget) return;
          await onConfirmDeleteKb(deleteKbTarget);
        }}
      />

      <ConfirmDialog
        open={deleteDocTarget !== null}
        title="删除知识文档？"
        description={
          deleteDocTarget
            ? `确定从知识库中删除文档「${deleteDocTarget.name}」及其索引分块？`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={onCloseDoc}
        onConfirm={async () => {
          if (!deleteDocTarget) return;
          await onConfirmDeleteDoc(deleteDocTarget);
        }}
      />
    </>
  );
}
