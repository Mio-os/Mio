import type { KnowledgeDocument, KnowledgeSearchHit } from "@/api/configTypes";
import {
  AppIcons,
  Button,
  ButtonLabel,
  EmptyState,
  IconButton,
  Surface,
  TextInput,
} from "@/designsystem";

interface KnowledgeDocsTabProps {
  docs: KnowledgeDocument[];
  staleCount: number;
  renamingDoc: { id: string; name: string } | null;
  query: string;
  hits: KnowledgeSearchHit[];
  searching: boolean;
  searchedQuery: string | null;
  uploading?: boolean;
  rebuilding?: boolean;
  renamingBusy?: boolean;
  retryingDocId?: string | null;
  onUploadFile: (file: File) => void;
  onRebuild: () => void;
  onStartRename: (doc: KnowledgeDocument) => void;
  onRenameDraftChange: (next: { id: string; name: string } | null) => void;
  onCommitRename: (doc: KnowledgeDocument, nextName: string) => void;
  onRetryDoc: (doc: KnowledgeDocument) => void;
  onRequestDeleteDoc: (doc: KnowledgeDocument) => void;
  onQueryChange: (value: string) => void;
  onSearch: () => void;
}

/** 知识库「文档与检索」页签：文档导入/重命名/重试/删除 + 带加载态与 0 命中反馈的检索测试。 */
export function KnowledgeDocsTab({
  docs,
  staleCount,
  renamingDoc,
  query,
  hits,
  searching,
  searchedQuery,
  uploading = false,
  rebuilding = false,
  renamingBusy = false,
  retryingDocId = null,
  onUploadFile,
  onRebuild,
  onStartRename,
  onRenameDraftChange,
  onCommitRename,
  onRetryDoc,
  onRequestDeleteDoc,
  onQueryChange,
  onSearch,
}: KnowledgeDocsTabProps) {
  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <span className="text-mio-base font-semibold text-[var(--mio-text)]">
            文档（{docs.length}）
          </span>
          {staleCount > 0 && (
            <span className="rounded-mio-pill bg-[var(--mio-accent-soft)]/80 px-2 py-0.5 text-mio-xs font-medium text-[var(--mio-accent-soft-fg)]">
              {staleCount} 份待重建索引
            </span>
          )}
        </div>
        <div className="flex items-center gap-2">
          <ButtonLabel variant="secondary">
            <span>{uploading ? "导入中…" : "导入文档"}</span>
            <input
              type="file"
              disabled={uploading}
              className="hidden"
              onChange={(e) => {
                const f = e.target.files?.[0];
                if (f && !uploading) onUploadFile(f);
                e.target.value = "";
              }}
            />
          </ButtonLabel>
          <Button disabled={rebuilding} onClick={onRebuild} variant="secondary">
            {rebuilding ? "重建中…" : "重建索引"}
          </Button>
        </div>
      </div>

      {docs.length === 0 ? (
        <EmptyState className="py-5" />
      ) : (
        <div className="divide-y-mio-hairline divide-[var(--mio-border)]/60">
          {docs.map((d) => (
            <div
              key={d.id}
              className="flex items-center justify-between gap-2 py-2 text-mio-sm"
            >
              {renamingDoc?.id === d.id ? (
                <TextInput
                  autoFocus
                  value={renamingDoc.name}
                  onChange={(e) => onRenameDraftChange({ ...renamingDoc, name: e.target.value })}
                  onBlur={() => {
                    const nextName = renamingDoc.name.trim();
                    onRenameDraftChange(null);
                    if (nextName && nextName !== d.name) {
                      onCommitRename(d, nextName);
                    }
                  }}
                  onKeyDown={(e) => {
                    if (e.key === "Enter") (e.target as HTMLInputElement).blur();
                    if (e.key === "Escape") {
                      e.preventDefault();
                      onRenameDraftChange(null);
                    }
                  }}
                  className="flex-1 py-1"
                />
              ) : (
                <span className="truncate text-[var(--mio-text)]">{d.name}</span>
              )}
              <div className="flex shrink-0 items-center gap-1.5">
                <span className="text-mio-xs text-[var(--mio-text-muted)]">
                  {d.status === "READY"
                    ? "就绪"
                    : d.status === "INDEXING"
                      ? "索引中"
                      : d.status === "PENDING"
                        ? "等待索引"
                        : d.status === "FAILED"
                          ? "失败"
                          : d.status}
                </span>
                <IconButton
                  label="重试索引"
                  size="sm"
                  disabled={retryingDocId === d.id}
                  onClick={() => onRetryDoc(d)}
                >
                  <AppIcons.Refresh className="h-3.5 w-3.5" />
                </IconButton>
                <IconButton
                  label="重命名文档"
                  size="sm"
                  disabled={renamingBusy}
                  onClick={() => onStartRename(d)}
                >
                  <AppIcons.Edit className="h-3.5 w-3.5" />
                </IconButton>
                <IconButton
                  label="删除文档"
                  size="sm"
                  danger
                  onClick={() => onRequestDeleteDoc(d)}
                >
                  <AppIcons.Delete className="h-3.5 w-3.5" />
                </IconButton>
              </div>
            </div>
          ))}
        </div>
      )}

      <div className="flex flex-col gap-2.5 border-t-mio-hairline border-[var(--mio-border)]/70 pt-3">
        <span className="text-mio-base font-semibold text-[var(--mio-text)]">检索测试</span>
        <div className="flex gap-2">
          <TextInput
            value={query}
            onChange={(e) => onQueryChange(e.target.value)}
            onKeyDown={(e) => e.key === "Enter" && onSearch()}
            placeholder="输入检索关键词"
          />
          <Button disabled={searching || !query.trim()} onClick={onSearch} variant="primary">
            {searching ? "检索中…" : "检索"}
          </Button>
        </div>
        {searching ? (
          <div className="py-2 text-mio-sm text-[var(--mio-text-muted)]">正在检索匹配片段…</div>
        ) : searchedQuery !== null && hits.length === 0 ? (
          <Surface
            slot="controlInset"
            className="rounded-mio-sm px-3 py-3 text-mio-sm text-[var(--mio-text-muted)]"
          >
            暂无匹配片段（关键词：「{searchedQuery}」）
          </Surface>
        ) : hits.length > 0 ? (
          <div className="flex flex-col gap-2">
            <div className="text-mio-xs text-[var(--mio-text-muted)]">
              命中 {hits.length} 条匹配片段
            </div>
            {hits.map((h, i) => (
              <Surface
                key={h.chunkId || i}
                slot="controlInset"
                className="rounded-mio-sm p-2.5 text-mio-sm"
              >
                <div className="flex justify-between text-mio-xs text-[var(--mio-text-muted)]">
                  <span>{h.docName || "命中片段"}</span>
                  <span>{(h.score * 100).toFixed(1)}%</span>
                </div>
                <div className="mt-1 whitespace-pre-wrap text-[var(--mio-text)]">{h.text}</div>
              </Surface>
            ))}
          </div>
        ) : null}
      </div>
    </div>
  );
}
