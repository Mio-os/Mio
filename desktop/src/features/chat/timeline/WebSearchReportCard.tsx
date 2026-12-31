import { AppIcons, Surface } from "@/designsystem";

interface NormalizedSearchSource {
  title?: string;
  url?: string;
}

interface NormalizedSearchReport {
  queries: string[];
  sources: NormalizedSearchSource[];
  running: boolean;
  error: string | null;
}

/**
 * 统一解析双核（Rust `SearchUpdate` + JVM `NativeSearchReport`）与旧格式 `web_search` 部件：
 * - Rust: `{ provider, status, queries, sources }`
 * - JVM:  `{ channel, used, citations, running, error, answer }`
 * - 兼容旧字段: `{ query, sources }`
 */
export function normalizeWebSearchReport(raw: unknown): NormalizedSearchReport {
  const rep = (raw && typeof raw === "object" ? raw : {}) as Record<string, unknown>;
  const queries: string[] = [];
  if (Array.isArray(rep.queries)) {
    for (const q of rep.queries) {
      if (typeof q === "string" && q.trim()) queries.push(q.trim());
    }
  } else if (typeof rep.query === "string" && rep.query.trim()) {
    queries.push(rep.query.trim());
  }

  const seenUrls = new Set<string>();
  const sources: NormalizedSearchSource[] = [];
  const pushList = (list: unknown) => {
    if (!Array.isArray(list)) return;
    for (const item of list) {
      if (!item || typeof item !== "object") continue;
      const obj = item as Record<string, unknown>;
      const title = typeof obj.title === "string" && obj.title.trim() ? obj.title.trim() : undefined;
      const url = typeof obj.url === "string" && obj.url.trim() ? obj.url.trim() : undefined;
      if (!title && !url) continue;
      const dedupKey = url || title || "";
      if (seenUrls.has(dedupKey)) continue;
      seenUrls.add(dedupKey);
      sources.push({ title, url });
    }
  };
  pushList(rep.sources);
  pushList(rep.citations);

  const status = typeof rep.status === "string" ? rep.status.toLowerCase() : "";
  const running = status === "searching" || status === "running" || Boolean(rep.running);
  const error = typeof rep.error === "string" && rep.error.trim() ? rep.error.trim() : null;

  return { queries, sources, running, error };
}

export function WebSearchReportCard({ report }: { report: unknown }) {
  const normalized = normalizeWebSearchReport(report);
  const querySummary =
    normalized.queries.length > 0 ? normalized.queries.slice(0, 3).join(" · ") : "";

  return (
    <Surface
      slot="details"
      className="my-2 flex flex-col gap-1.5 rounded-mio-md px-3.5 py-2.5 text-mio-sm"
    >
      <div className="flex items-center gap-1.5 font-medium text-[var(--mio-text)]">
        {normalized.running ? (
          <AppIcons.Loading className="h-3.5 w-3.5 shrink-0 animate-spin text-[var(--mio-accent)]" />
        ) : (
          <AppIcons.Search className="h-3.5 w-3.5 shrink-0 text-[var(--mio-accent)]" />
        )}
        <span className="truncate">
          {normalized.running ? "正在联网搜索" : "联网搜索"}
          {querySummary ? ` · ${querySummary}` : ""}
        </span>
      </div>
      {normalized.error && (
        <div className="text-mio-xs text-[var(--mio-danger)]">{normalized.error}</div>
      )}
      {normalized.sources.length > 0 && (
        <div className="flex flex-wrap gap-1.5">
          {normalized.sources.slice(0, 8).map((s, si) => {
            const label = s.title || s.url || `来源 ${si + 1}`;
            const isLink = Boolean(s.url && /^https?:\/\//i.test(s.url));
            return isLink ? (
              <a
                key={si}
                href={s.url}
                target="_blank"
                rel="noopener noreferrer"
                title={s.url}
                className="max-w-[220px] truncate rounded-mio-pill bg-[var(--mio-surface)] px-2 py-0.5 text-mio-xs text-[var(--mio-accent)] underline-offset-2 hover:underline"
              >
                {label}
              </a>
            ) : (
              <span
                key={si}
                className="max-w-[220px] truncate rounded-mio-pill bg-[var(--mio-surface)] px-2 py-0.5 text-mio-xs text-[var(--mio-text-muted)]"
              >
                {label}
              </span>
            );
          })}
        </div>
      )}
    </Surface>
  );
}
