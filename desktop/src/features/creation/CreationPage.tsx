import { useEffect, useRef, useState } from "react";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { StatusBanner } from "@/designsystem";
import { PageColumnResizeHandles } from "@/shared/layout/PageColumnResizeHandles";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";
import { useNodeStore } from "@/store/nodeStore";
import { CreationGallery } from "./CreationGallery";
import { isVideoTaskActive, useCreationStore } from "./creationStore";
import { ImageComposerCard } from "./ImageComposerCard";
import { VideoComposerCard } from "./VideoComposerCard";

type CreationMode = "image" | "video";

interface CreationPageProps {
  visible?: boolean;
}

/**
 * 全屏覆盖页：创作库（图片/视频双输入台热保活切模式不丢草稿 + 实时队列 + 作品画廊；隐藏时暂停轮询零耗电）。
 */
export function CreationPage({ visible = true }: CreationPageProps) {
  const [mode, setMode] = useState<CreationMode>("image");
  const client = useNodeStore((s) => s.client);
  const store = useCreationStore();

  useEffect(() => {
    if (!visible || !client) return;
    void store.hydrate(client);
  }, [visible, client]);

  const activeVideoCount = store.videoTasks.filter(isVideoTaskActive).length;
  const activeComfyCount = store.comfyJobs.filter(
    (j) => j.owner === "library" && j.state !== "已保存" && j.state !== "失败" && j.state !== "已暂停",
  ).length;
  const hasRunning = activeVideoCount > 0 || activeComfyCount > 0;

  useEffect(() => {
    if (!visible || !client || !hasRunning) return;
    const timer = window.setInterval(() => {
      void store.refreshWorks(client);
    }, 4000);
    return () => window.clearInterval(timer);
  }, [visible, client, hasRunning]);

  const completedVideos = store.videoTasks.filter((t) => t.phase === "DONE");

  const tabs: readonly SegmentedOption<CreationMode>[] = [
    {
      value: "image",
      label: activeComfyCount > 0 ? `图片创作 (${activeComfyCount})` : "图片创作",
      icon: <AppIcons.Creation className="h-3.5 w-3.5" />,
    },
    {
      value: "video",
      label: activeVideoCount > 0 ? `视频创作 (${activeVideoCount})` : "视频创作",
      icon: <AppIcons.Video className="h-3.5 w-3.5" />,
    },
  ];

  function handleModeChange(next: CreationMode) {
    if (next !== mode) {
      store.clearFeedback();
      setMode(next);
    }
  }

  const stageRef = useRef<HTMLDivElement>(null);
  const scrollRef = useRef<HTMLDivElement>(null);

  return (
    <div ref={stageRef} className="relative flex min-h-0 min-w-0 flex-1 overflow-hidden">
      <div
        ref={scrollRef}
        className="mio-scroll-reserved mio-scroll-top-fade mt-[var(--mio-top-bar-inset,54px)] min-h-0 flex-1 pl-7 pr-[22px] pb-8 pt-4"
      >
        <div className="mx-auto flex w-full max-w-[var(--mio-page-column)] flex-col gap-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="text-[13px] font-medium text-[var(--mio-text-muted)]">图片与视频创作工作台</div>
          <SegmentedPill value={mode} options={tabs} onChange={handleModeChange} size="sm" />
        </div>
        {!client ? (
          <DisconnectedCard />
        ) : (
          <>
            <StatusBanner error={store.error} notice={store.notice} />

            <div className={mode === "image" ? "block" : "hidden"}>
              <ImageComposerCard
                client={client}
                imageModels={store.imageModels}
                imageProfiles={store.imageProfiles}
                comfyJobs={store.comfyJobs}
                busy={store.generatingImage}
                onGenerate={(src, p, ratio, args) =>
                  store.generateImage(client, src, p, ratio, args)
                }
                onResumeComfy={(id) => store.resumeComfyJob(client, id)}
              />
            </div>
            <div className={mode === "video" ? "block" : "hidden"}>
              <VideoComposerCard
                client={client}
                videoProfiles={store.videoProfiles}
                videoTasks={store.videoTasks}
                busy={store.submittingVideo}
                loadWorkflow={(pid) => store.loadVideoWorkflow(client, pid)}
                onSubmit={(pid, p, args) => store.submitVideo(client, pid, p, args)}
                onStop={(id) => store.stopVideo(client, id)}
                onResume={(id) => store.resumeVideo(client, id)}
                onDelete={(id) => store.deleteVideo(client, id)}
              />
            </div>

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
      <PageColumnResizeHandles
        stageRef={stageRef}
        scrollElementRef={scrollRef}
        padClassName="px-7"
        horizontalPadPx={56}
      />
    </div>
  );
}
