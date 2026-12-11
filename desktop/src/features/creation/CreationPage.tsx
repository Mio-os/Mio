import { useEffect, useState } from "react";
import {
  FolderTroughTabs,
  OverlayFolderShell,
  type FolderTroughTab,
} from "@/designsystem/components/OverlayFolderShell";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { DisconnectedCard, StatusBanner } from "@/features/settings/sections/SocketGuard";
import { useNodeStore } from "@/store/nodeStore";
import { CreationGallery } from "./CreationGallery";
import { isVideoTaskActive, useCreationStore } from "./creationStore";
import { ImageComposerCard } from "./ImageComposerCard";
import { VideoComposerCard } from "./VideoComposerCard";

type CreationMode = "image" | "video";

interface CreationPageProps {
  onBack: () => void;
}

/**
 * 全屏覆盖页：创作库（文件夹凸耳外壳 + 图片/视频创作工作台 + 实时任务队列 + 瀑布流作品画廊）。
 */
export function CreationPage({ onBack }: CreationPageProps) {
  const [mode, setMode] = useState<CreationMode>("image");
  const client = useNodeStore((s) => s.client);
  const store = useCreationStore();

  useEffect(() => {
    if (!client) return;
    void store.hydrate(client);
  }, [client]);

  // 有活跃 ComfyUI / 视频任务时每 4 秒轻量轮询兜底（与 SSE 失效刷新互补）
  const activeVideoCount = store.videoTasks.filter(isVideoTaskActive).length;
  const activeComfyCount = store.comfyJobs.filter(
    (j) => j.owner === "library" && j.state !== "已保存" && j.state !== "失败" && j.state !== "已暂停",
  ).length;
  const hasRunning = activeVideoCount > 0 || activeComfyCount > 0;

  useEffect(() => {
    if (!client || !hasRunning) return;
    const timer = window.setInterval(() => {
      void store.refreshWorks(client);
    }, 4000);
    return () => window.clearInterval(timer);
  }, [client, hasRunning]);

  const completedVideos = store.videoTasks.filter((t) => t.phase === "DONE");

  const tabs: readonly FolderTroughTab<CreationMode>[] = [
    {
      value: "image",
      label: "图片创作",
      icon: <AppIcons.Creation className="h-4 w-4" />,
      badge: activeComfyCount,
    },
    {
      value: "video",
      label: "视频创作",
      icon: <AppIcons.Video className="h-4 w-4" />,
      badge: activeVideoCount,
    },
  ];

  return (
    <OverlayFolderShell
      title="创作库"
      onBack={onBack}
      troughRight={<FolderTroughTabs value={mode} options={tabs} onChange={setMode} />}
    >
      <div className="min-h-0 flex-1 overflow-y-auto px-7 pb-8 pt-6">
        <div className="mx-auto flex w-full max-w-[var(--mio-page-column)] flex-col gap-5">
          {!client ? (
            <DisconnectedCard />
          ) : (
            <>
              <StatusBanner error={store.error} notice={store.notice} />

              {mode === "image" ? (
                <ImageComposerCard
                  imageModels={store.imageModels}
                  imageProfiles={store.imageProfiles}
                  comfyJobs={store.comfyJobs}
                  busy={store.generatingImage}
                  onGenerate={(src, p, ratio, fields) =>
                    store.generateImage(client, src, p, ratio, fields)
                  }
                  onResumeComfy={(id) => store.resumeComfyJob(client, id)}
                />
              ) : (
                <VideoComposerCard
                  videoProfiles={store.videoProfiles}
                  videoTasks={store.videoTasks}
                  busy={store.submittingVideo}
                  loadWorkflow={(pid) => store.loadVideoWorkflow(client, pid)}
                  onSubmit={(pid, p, fields) => store.submitVideo(client, pid, p, fields)}
                  onStop={(id) => store.stopVideo(client, id)}
                  onResume={(id) => store.resumeVideo(client, id)}
                  onDelete={(id) => store.deleteVideo(client, id)}
                />
              )}

              <CreationGallery
                mode={mode}
                client={client}
                images={store.images}
                completedVideos={completedVideos}
                onDeleteImage={(ref) => store.deleteImage(client, ref)}
                onDeleteVideo={(id) => store.deleteVideo(client, id)}
              />
            </>
          )}
        </div>
      </div>
    </OverlayFolderShell>
  );
}
