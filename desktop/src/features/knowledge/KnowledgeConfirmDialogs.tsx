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

export async function fileToBase64(file: File): Promise<string> {
  const buf = await file.arrayBuffer();
  const bytes = new Uint8Array(buf);
  let binary = "";
  for (let i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
  return btoa(binary);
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
