package com.mine.mio.infra

import org.junit.Assert.assertEquals
import org.junit.Test

class MioDaemonServiceNotificationTextTest {

    @Test
    fun lanOnlyWithZeroActivePluginsDoesNotClaimFakeChannelPlugin() {
        assertEquals(
            "本机局域网服务运行中",
            MioDaemonService.formatNotificationText(activeCount = 0, exposeLan = true),
        )
    }

    @Test
    fun bothActivePluginsAndLanShowCombinedStatus() {
        assertEquals(
            "已托管 2 个后台扩展通道 · 局域网服务运行中",
            MioDaemonService.formatNotificationText(activeCount = 2, exposeLan = true),
        )
    }

    @Test
    fun pluginsOnlyAndFallbackTextAreAccurate() {
        assertEquals(
            "已托管 3 个后台扩展通道",
            MioDaemonService.formatNotificationText(activeCount = 3, exposeLan = false),
        )
        assertEquals(
            "后台服务运行中",
            MioDaemonService.formatNotificationText(activeCount = 0, exposeLan = false),
        )
    }

    @Test
    fun transientAiTasksAndBackgroundJobsCombineCleanlyWithPersistentChannelsAndLan() {
        assertEquals(
            "正在执行 2 项 AI 任务",
            MioDaemonService.formatNotificationText(
                activeCount = 0,
                exposeLan = false,
                activeAiTasks = 2,
                activeBgJobs = 0,
            ),
        )
        assertEquals(
            "1 个后台作业运行中",
            MioDaemonService.formatNotificationText(
                activeCount = 0,
                exposeLan = false,
                activeAiTasks = 0,
                activeBgJobs = 1,
            ),
        )
        assertEquals(
            "正在执行 1 项 AI 任务 · 3 个后台作业运行中 · 已托管 2 个后台扩展通道 · 局域网服务运行中",
            MioDaemonService.formatNotificationText(
                activeCount = 2,
                exposeLan = true,
                activeAiTasks = 1,
                activeBgJobs = 3,
            ),
        )
    }
}
