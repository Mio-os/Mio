import { useState } from "react";
import {
  MIO_CHANGELOG_URL,
  MIO_GUIDE_URL,
  checkMioReleaseUpdate,
  formatReleaseBytes,
  formatReleaseDate,
  getCurrentDesktopVersion,
  type ReleaseCheckResult,
} from "@/api/releaseChecker";
import { AppIcons, Badge, Button, CardGroup, showToast } from "@/designsystem";

export function AppUpdateCard() {
  const currentVersion = getCurrentDesktopVersion();
  const [checking, setChecking] = useState(false);
  const [result, setResult] = useState<ReleaseCheckResult | null>(null);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  const handleCheckUpdate = async () => {
    setChecking(true);
    setErrorMsg(null);
    try {
      const checked = await checkMioReleaseUpdate(currentVersion, "windows");
      setResult(checked);
      if (checked.status === "update_available") {
        showToast(`发现新版本 v${checked.latestVersion}`, "info");
      } else {
        showToast(`当前已是最新版本 v${checked.latestVersion}`, "success");
      }
    } catch (error) {
      const msg = error instanceof Error ? error.message : String(error);
      setErrorMsg(msg);
    } finally {
      setChecking(false);
    }
  };

  const handleCopySha = async (sha256: string) => {
    try {
      await navigator.clipboard.writeText(sha256);
      showToast("已复制安装包 SHA-256 校验值", "success");
    } catch (error) {
      showToast(
        `复制失败：${error instanceof Error ? error.message : String(error)}`,
        "error",
      );
    }
  };

  return (
    <CardGroup
      title="版本与更新"
      titleAction={
        <Button size="xs" variant="secondary" disabled={checking} onClick={handleCheckUpdate}>
          {checking ? (
            <AppIcons.Loading className="h-3.5 w-3.5 animate-spin" />
          ) : (
            <AppIcons.Refresh className="h-3.5 w-3.5" />
          )}
          <span>{checking ? "检查中…" : "检查更新"}</span>
        </Button>
      }
      divided
      bodyClassName="flex flex-col"
    >
      <div className="flex flex-wrap items-center justify-between gap-3 pb-3">
        <div>
          <div className="flex items-center gap-2 text-[13px] font-medium text-[var(--mio-text)]">
            <span>Mio 桌面客户端</span>
            <Badge tone="neutral" size="sm">
              v{currentVersion}
            </Badge>
            {result?.status === "update_available" && (
              <Badge tone="accent" size="sm">
                有新版 v{result.latestVersion}
              </Badge>
            )}
            {result?.status === "up_to_date" && (
              <Badge tone="success" size="sm">
                已是最新
              </Badge>
            )}
          </div>
          <div className="mt-0.5 text-[11.5px] text-[var(--mio-text-muted)]">
            仅向 mio.minestars.cn 只读拉取版本清单，版本比对在本地完成，不上传任何设备信息
          </div>
        </div>
        <div className="flex items-center gap-2">
          <a
            href={MIO_GUIDE_URL}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex items-center gap-1 rounded-lg border border-[var(--mio-border)] px-2.5 py-1 text-[11.5px] text-[var(--mio-text-muted)] transition-colors hover:text-[var(--mio-text)]"
          >
            <span>使用指南</span>
            <AppIcons.OpenExternal className="h-3 w-3" />
          </a>
          <a
            href={MIO_CHANGELOG_URL}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex items-center gap-1 rounded-lg border border-[var(--mio-border)] px-2.5 py-1 text-[11.5px] text-[var(--mio-text-muted)] transition-colors hover:text-[var(--mio-text)]"
          >
            <span>更新日志</span>
            <AppIcons.OpenExternal className="h-3 w-3" />
          </a>
        </div>
      </div>

      {errorMsg && (
        <div className="py-3 text-[12px] text-[var(--mio-danger)]">
          {errorMsg}
        </div>
      )}

      {result && (
        <div className="flex flex-col gap-2.5 pt-3">
          <div className="flex flex-wrap items-center justify-between gap-2 text-[12px]">
            <span className="font-medium text-[var(--mio-text)]">
              {result.status === "update_available"
                ? `可升级至 v${result.latestVersion}（${result.artifact.fileName}）`
                : `官网最新稳定记录：v${result.latestVersion}`}
            </span>
            <span className="font-mono text-[11px] text-[var(--mio-text-muted)]">
              {formatReleaseBytes(result.artifact.sizeBytes)} · 发布于 {formatReleaseDate(result.updatedAt)}
            </span>
          </div>

          {result.highlights.length > 0 && (
            <ul className="m-0 list-disc space-y-1 pl-4 text-[12px] leading-relaxed text-[var(--mio-text-muted)]">
              {result.highlights.map((line, idx) => (
                <li key={idx}>{line}</li>
              ))}
            </ul>
          )}

          <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
            <button
              type="button"
              onClick={() => handleCopySha(result.artifact.sha256)}
              className="inline-flex items-center gap-1.5 font-mono text-[11px] text-[var(--mio-text-muted)] transition-colors hover:text-[var(--mio-text)]"
              title={result.artifact.sha256}
            >
              <AppIcons.Copy className="h-3 w-3" />
              <span>
                SHA-256: {result.artifact.sha256.slice(0, 12)}…{result.artifact.sha256.slice(-8)}
              </span>
            </button>

            <a
              href={result.downloadUrl}
              target="_blank"
              rel="noopener noreferrer"
              className="inline-flex items-center gap-1.5 rounded-lg border border-[var(--mio-accent)] px-3 py-1.5 text-[12px] font-medium text-[var(--mio-accent)] transition-opacity hover:opacity-85"
            >
              <span>{result.status === "update_available" ? "前往下载新版" : "重新下载便携包"}</span>
              <AppIcons.OpenExternal className="h-3.5 w-3.5" />
            </a>
          </div>
        </div>
      )}
    </CardGroup>
  );
}
