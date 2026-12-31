import type { WebSearchQueryResult } from "@/api/runtimeTypes";
import { Button, EmptyState, TextInput } from "@/designsystem";

interface WebSearchTestTabProps {
  query: string;
  busy: boolean;
  result: WebSearchQueryResult | null;
  onChangeQuery: (next: string) => void;
  onRunTest: () => void;
}

/** 联网搜索「检索测试」原位测活子面板。 */
export function WebSearchTestTab({
  query,
  busy,
  result,
  onChangeQuery,
  onRunTest,
}: WebSearchTestTabProps) {
  return (
    <div className="flex flex-col gap-3">
      <div className="flex items-center gap-2">
        <TextInput
          value={query}
          onChange={(e) => onChangeQuery(e.target.value)}
          onKeyDown={(e) => e.key === "Enter" && onRunTest()}
          placeholder="输入关键词测试连通性…"
          className="flex-1"
        />
        <Button disabled={busy || !query.trim()} onClick={onRunTest} variant="primary">
          {busy ? "检索中…" : "测试检索"}
        </Button>
      </div>

      {result?.error && (
        <div className="rounded-mio-sm border-mio-hairline border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-mio-sm text-[var(--mio-danger)]">
          {result.error}
        </div>
      )}

      {result && !result.error && (
        <div className="flex flex-col gap-2">
          {result.results.length === 0 ? (
            <EmptyState className="py-6" />
          ) : (
            result.results.map((hit, i) => {
              const safeUrl = /^https?:\/\//i.test(hit.url.trim()) ? hit.url.trim() : null;
              const inner = (
                <>
                  <div className="truncate text-mio-base font-medium text-[var(--mio-accent)]">
                    {hit.title || hit.url}
                  </div>
                  {hit.snippet && (
                    <div className="mt-1 line-clamp-2 text-mio-sm text-[var(--mio-text-muted)]">
                      {hit.snippet}
                    </div>
                  )}
                </>
              );
              return safeUrl ? (
                <a
                  key={`${hit.url}-${i}`}
                  href={safeUrl}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="mio-pressable block rounded-mio-md border-mio-hairline border-[var(--mio-border)]/70 px-3 py-2"
                >
                  {inner}
                </a>
              ) : (
                <div
                  key={`${hit.url}-${i}`}
                  className="block rounded-mio-md border-mio-hairline border-[var(--mio-border)]/70 px-3 py-2"
                >
                  {inner}
                </div>
              );
            })
          )}
        </div>
      )}
    </div>
  );
}
