import { useEffect, useRef, useState } from "react";
import type { NodeFileStat, NodeFileText } from "@/api/runtimeTypes";
import {
  AppIcons,
  Button,
  DetailPanelHeader,
  IconButton,
  ImageWithFallback,
  ModalDialog,
  showToast,
  StatusBanner,
  Surface,
} from "@/designsystem";
import { useClientScope } from "../hooks/useClientScope";
import { formatBytes } from "../node/DisconnectedCard";
import { copyTextToClipboard } from "../utils/clipboard";
import { useNodeStore } from "@/store/nodeStore";

interface NodeFilePreviewModalProps {
  open: boolean;
  path: string;
  title?: string;
  onClose: () => void;
}

/**
 * 节点受控文件预览弹窗（用于消息内 `deliverable` 交付卡一键查看文本/图片或下载到本地）。
 */
export function NodeFilePreviewModal({
  open,
  path,
  title,
  onClose,
}: NodeFilePreviewModalProps) {
  if (!open) return null;
  return <NodeFilePreviewModalContent path={path} title={title} onClose={onClose} />;
}

function NodeFilePreviewModalContent({
  path,
  title,
  onClose,
}: Omit<NodeFilePreviewModalProps, "open">) {
  const client = useNodeStore((s) => s.client);
  const scope = useClientScope(client);
  const mountedRef = useRef(true);
  const [stat, setStat] = useState<NodeFileStat | null>(null);
  const [textData, setTextData] = useState<NodeFileText | null>(null);
  const [imageUrl, setImageUrl] = useState<string | null>(null);
  const [loading, setLoading] = useState(() => Boolean(path && client));
  const [downloading, setDownloading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      scope.invalidateChannel("download");
    };
  }, [scope]);

  useEffect(() => {
    scope.invalidateChannel("download");
    setDownloading(false);
    if (!path || !client) {
      setStat(null);
      setTextData(null);
      setImageUrl(null);
      setError(null);
      setLoading(false);
      return;
    }
    let cancelled = false;
    let objUrl: string | null = null;
    setLoading(true);
    setError(null);
    setStat(null);
    setTextData(null);
    setImageUrl(null);

    (async () => {
      try {
        const st = await client.statNodeFile(path);
        if (cancelled) return;
        setStat(st);
        if (st.isText) {
          const txt = await client.readNodeFileText(path, 512 * 1024);
          if (!cancelled) setTextData(txt);
        } else if (st.mimeType.startsWith("image/")) {
          const blob = await client.fetchNodeFileRaw(path);
          if (!cancelled) {
            objUrl = URL.createObjectURL(blob);
            setImageUrl(objUrl);
          }
        }
      } catch (e) {
        if (!cancelled) setError(e instanceof Error ? e.message : String(e));
      } finally {
        if (!cancelled) setLoading(false);
      }
    })();

    return () => {
      cancelled = true;
      if (objUrl) URL.revokeObjectURL(objUrl);
    };
  }, [path, client, scope]);

  async function handleDownload() {
    if (!path || downloading) return;
    const run = scope.beginChannel("download");
    if (!run) return;
    setDownloading(true);
    try {
      const blob = await run.client.fetchNodeFileRaw(path);
      if (!mountedRef.current || !run.isCurrent()) return;
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = stat?.name || path.split(/[\\/]/).pop() || "deliverable";
      document.body.appendChild(a);
      a.click();
      a.remove();
      window.setTimeout(() => URL.revokeObjectURL(url), 10_000);
      showToast("已触发文件下载", "success");
    } catch (e) {
      if (mountedRef.current && run.isCurrent()) {
        showToast(`下载失败：${e instanceof Error ? e.message : String(e)}`, "error");
      }
    } finally {
      if (mountedRef.current && run.isCurrent()) {
        setDownloading(false);
      }
    }
  }

  return (
    <ModalDialog
      open
      onClose={onClose}
      maxWidthClass="max-w-[var(--mio-dialog-w-lg)]"
    >
      <DetailPanelHeader
        title={title || stat?.name || path.split(/[\\/]/).pop() || "文件预览"}
        subtitle={
          <span className="font-mono">
            {path}
            {stat ? ` · ${formatBytes(stat.sizeBytes)} · ${stat.mimeType}` : ""}
          </span>
        }
        actions={
          <div className="flex shrink-0 items-center gap-mio-xs">
            {textData && (
              <Button
                onClick={() => {
                  void copyTextToClipboard(textData.text).then((ok) => {
                    if (ok) showToast("已复制文件内容", "success");
                    else showToast("复制文件内容失败：当前环境不支持自动复制，请长按手动复制", "error");
                  });
                }}
                variant="secondary"
              >
                复制
              </Button>
            )}
            <Button
              disabled={downloading || !client}
              onClick={() => void handleDownload()}
              variant="primary"
            >
              {downloading ? "下载中…" : "下载"}
            </Button>
            <IconButton label="关闭" size="sm" onClick={onClose}>
              <AppIcons.Close className="h-mio-icon-sm w-mio-icon-sm" />
            </IconButton>
          </div>
        }
        className="min-h-mio-touch shrink-0 py-mio-sm pl-mio-base pr-mio-compact sm:pl-mio-lg"
      />

      {!loading && !error && imageUrl ? (
        <div className="flex min-h-0 flex-1 justify-center overflow-auto p-mio-base">
          <Surface
            slot="imageBlock"
            radius="sm"
            className="inline-flex max-h-full max-w-full overflow-hidden"
          >
            <ImageWithFallback
              src={imageUrl}
              alt={stat?.name || "图片预览"}
              className="max-h-full max-w-full object-contain"
              fallback={
                <div className="my-auto flex min-h-[calc(var(--mio-touch-min)*4)] w-full flex-col items-center justify-center gap-mio-md py-mio-xl text-mio-base text-[var(--mio-text-muted)]">
                  <AppIcons.Image className="h-mio-icon-xl w-mio-icon-xl opacity-45" />
                  <span>图片加载或解码失败</span>
                </div>
              }
            />
          </Surface>
        </div>
      ) : (
        <div className="mio-scroll-hidden min-h-0 flex-1 overflow-auto p-mio-base">
          {loading && (
            <div className="flex items-center justify-center gap-mio-md py-mio-2xl text-mio-base text-[var(--mio-text-muted)]">
              <AppIcons.Loading className="h-mio-icon-sm w-mio-icon-sm animate-spin text-[var(--mio-accent)]" />
              <span>正在读取文件…</span>
            </div>
          )}

          {error && <StatusBanner error={error} />}

          {!loading && !error && textData && (
            <div className="space-y-mio-md">
              {textData.truncated && (
                <Surface
                  slot="foldedBoxDialog"
                  radius="sm"
                  className="px-mio-compact py-mio-xs text-mio-xs text-[var(--mio-text-muted)]"
                >
                  文件较大，当前预览前 {formatBytes(textData.text.length)}（总计{" "}
                  {formatBytes(textData.totalBytes)}），点击右上角「下载」获取完整文件。
                </Surface>
              )}
              <Surface
                as="pre"
                slot="codeBlock"
                radius="md"
                className="m-0 select-text overflow-x-auto p-mio-base font-mono text-mio-sm leading-relaxed whitespace-pre-wrap break-words text-[var(--mio-text)]"
              >
                {textData.text}
              </Surface>
            </div>
          )}

          {!loading && !error && stat && !textData && !imageUrl && (
            <div className="py-mio-2xl text-center text-mio-base text-[var(--mio-text-muted)]">
              二进制文件（{stat.mimeType}，{formatBytes(stat.sizeBytes)}），请点击右上角「下载」查看。
            </div>
          )}
        </div>
      )}
    </ModalDialog>
  );
}
