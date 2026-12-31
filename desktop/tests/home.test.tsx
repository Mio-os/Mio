import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { AssistantUsageSummary, DailyUsagePoint, ModelUsageSummary, UsageMetrics, UsageStats } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import {
  recordAndReadClientActivity,
  resetClientActivitySessionFlag,
  touchActiveDay,
} from "@/features/home/clientActivity";
import { HomeBreakdownCard } from "@/features/home/HomeBreakdownCard";
import {
  calcAvgTtftSec,
  calcCacheHitPercent,
  calcTokenComposition,
  calcTokensPerSec,
  calcTrendWindowSummary,
  formatCompactCount,
  formatDurationCompact,
  normalizeDailySeries,
} from "@/features/home/homeMetrics";
import { HomePage } from "@/features/home/HomePage";
import { HomeTrendChart } from "@/features/home/HomeTrendChart";
import { useNavStore } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";

function makeMetrics(overrides: Partial<UsageMetrics> = {}): UsageMetrics {
  return {
    promptTokens: 1000,
    completionTokens: 500,
    cachedTokens: 800,
    userMessages: 4,
    assistantMessages: 4,
    requestCount: 4,
    modelTimeMs: 10_000,
    toolTimeMs: 2_500,
    ttftSumMs: 3_200,
    ttftCount: 4,
    ...overrides,
  };
}

function makeZeroSeries(days = 30): DailyUsagePoint[] {
  return Array.from({ length: days }, (_, idx) => ({
    day: `2026-12-${String((idx % 28) + 1).padStart(2, "0")}`,
    promptTokens: 0,
    completionTokens: 0,
    cachedTokens: 0,
    userMessages: 0,
    assistantMessages: 0,
    requestCount: 0,
  }));
}

describe("主页核心公式与本机活跃统计（真数据校验）", () => {
  beforeEach(() => {
    localStorage.clear();
    resetClientActivitySessionFlag();
  });

  it("缓存命中率按 promptTokens 作分母（800/1000 = 80%，绝不再算成 44%）", () => {
    expect(calcCacheHitPercent(makeMetrics({ promptTokens: 1000, cachedTokens: 800 }))).toBe(80);
    expect(calcCacheHitPercent(makeMetrics({ promptTokens: 0, cachedTokens: 0 }))).toBe(0);
    expect(calcCacheHitPercent(makeMetrics({ promptTokens: 500, cachedTokens: 900 }))).toBe(100);
  });

  it("均速、首字、三色构成条、耗时与大数字格式化口径一致", () => {
    const m = makeMetrics();
    expect(calcTokensPerSec(m)).toBe(50);
    expect(calcAvgTtftSec(m)).toBe(0.8);
    const comp = calcTokenComposition(m);
    expect(comp.hasAny).toBe(true);
    expect(Math.round(comp.cachedPct + comp.freshPromptPct + comp.completionPct)).toBe(100);
    expect(formatCompactCount(1_250_000)).toBe("1.25M");
    expect(formatCompactCount(12_340)).toBe("12.3K");
    expect(formatDurationCompact(7_260_000)).toBe("2h 1m");
  });

  it("跨自然日 touchActiveDay 补记当日与连登天数，但绝不重复加启动次数", () => {
    const d1 = recordAndReadClientActivity(new Date(2026, 11, 10, 9, 0));
    expect(d1.launchCount).toBe(1);
    expect(d1.streakDays).toBe(1);
    const d2 = touchActiveDay(new Date(2026, 11, 11, 8, 0));
    expect(d2.launchCount).toBe(1);
    expect(d2.totalActiveDays).toBe(2);
    expect(d2.streakDays).toBe(2);
  });

  it("calcTrendWindowSummary 仅聚合可见趋势窗口", () => {
    const pts: DailyUsagePoint[] = [
      { day: "2026-12-01", promptTokens: 100, completionTokens: 50, cachedTokens: 40, userMessages: 1, assistantMessages: 1, requestCount: 1 },
      { day: "2026-12-02", promptTokens: 300, completionTokens: 150, cachedTokens: 200, userMessages: 2, assistantMessages: 2, requestCount: 2 },
    ];
    const sum = calcTrendWindowSummary(pts);
    expect(sum.promptTokens).toBe(400);
    expect(sum.completionTokens).toBe(200);
    expect(sum.cachedTokens).toBe(240);
    expect(sum.requests).toBe(3);
    expect(sum.dailyAverageTokens).toBe(300);
  });

  it("normalizeDailySeries 面对单日或稀疏节点数据自动向前补齐连续 7/30 自然日", () => {
    const today = new Date(2026, 11, 14);
    const oneDay: DailyUsagePoint[] = [
      { day: "2026-12-14", promptTokens: 1200, completionTokens: 300, cachedTokens: 0, userMessages: 2, assistantMessages: 2, requestCount: 2 },
    ];
    const s7 = normalizeDailySeries(oneDay, 7, today);
    expect(s7).toHaveLength(7);
    expect(s7[0].day).toBe("2026-12-08");
    expect(s7[6].day).toBe("2026-12-14");
    expect(s7.slice(0, 6).every((p) => p.promptTokens === 0)).toBe(true);
    expect(s7[6].promptTokens).toBe(1200);
  });
});

describe("主页趋势图与分布卡无头组件测试", () => {
  beforeEach(() => {
    localStorage.clear();
    useNodeStore.setState({ client: null, activeNodeId: "test-node", status: "connected" });
  });

  it("后端默认返回 30 条全 0 点时，趋势图必须进入「暂无」空态而非画空柱", () => {
    render(
      <HomeTrendChart
        dailySeries={makeZeroSeries(30)}
        trendMetric="tokens"
        trendWindow={7}
        nodeId="test-node"
      />,
    );
    expect(screen.getByText("暂无")).toBeInTheDocument();
    expect(screen.queryByRole("img", { name: "每日用量趋势柱状图" })).not.toBeInTheDocument();
  });

  it("用量分布默认折叠 Top 5、模型主标题严格用 modelWireId、展开全部与角色卡头像加载正常", async () => {
    const fetchBlob = vi.fn().mockResolvedValue(new Blob(["fake-img"], { type: "image/png" }));
    useNodeStore.setState({
      client: { fetchAssistantAvatarBlob: fetchBlob } as unknown as MioBackendClient,
      activeNodeId: "node-a",
    });

    const models: ModelUsageSummary[] = Array.from({ length: 7 }, (_, i) => ({
      modelWireId: `wire/model-${i + 1}`,
      displayName: `显示名 ${i + 1}`,
      providerType: "OpenAI",
      promptTokens: (7 - i) * 1000,
      completionTokens: 200,
      cachedTokens: 0,
      assistantMessages: 2,
      requestCount: 3,
      modelTimeMs: 1000,
    }));
    const assistants: AssistantUsageSummary[] = [
      {
        assistantId: "a-hero",
        name: "小蝶助手",
        avatar: "avatars/hero.png",
        promptTokens: 2000,
        completionTokens: 500,
        cachedTokens: 0,
        userMessages: 5,
        assistantMessages: 5,
        requestCount: 5,
        sessionCount: 1,
      },
    ];

    render(<HomeBreakdownCard models={models} assistants={assistants} />);

    // 模型行主标题必须是 wireId，且默认仅展示前 5 项
    expect(screen.getByText("wire/model-1")).toBeInTheDocument();
    expect(screen.getByText("wire/model-5")).toBeInTheDocument();
    expect(screen.queryByText("wire/model-6")).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "展开全部 (7)" }));
    expect(screen.getByText("wire/model-7")).toBeInTheDocument();

    // 切到角色卡页签应拉取相对路径头像并展示消息数
    fireEvent.click(screen.getByRole("tab", { name: "按角色卡" }));
    expect(screen.getByText("10 条消息 · 5 次请求")).toBeInTheDocument();
    await waitFor(() => {
      expect(fetchBlob).toHaveBeenCalledWith("a-hero");
    });
  });

  it("停留在主页收到 SSE markUsageStale() 后会自动重拉用量统计", async () => {
    const baseStats: UsageStats = {
      today: makeMetrics({ promptTokens: 1000, cachedTokens: 800 }),
      last7Days: makeMetrics(),
      last30Days: makeMetrics(),
      total: makeMetrics(),
      dailySeries: makeZeroSeries(7),
      byModel: [],
      byModelToday: [],
      byModel7d: [],
      byModel30d: [],
      byAssistant: [],
      byAssistantToday: [],
      byAssistant7d: [],
      byAssistant30d: [],
      nodeProfile: null,
    };
    const getUsageStats = vi
      .fn()
      .mockResolvedValueOnce(baseStats)
      .mockResolvedValueOnce({
        ...baseStats,
        today: makeMetrics({ promptTokens: 2000, cachedTokens: 1600, requestCount: 9 }),
      });

    usePageCacheStore.setState({
      nodeId: "node-live",
      usageStats: null,
      usageUpdatedAt: 0,
      usageLoading: false,
    });
    useNodeStore.setState({
      client: { getUsageStats } as unknown as MioBackendClient,
      activeNodeId: "node-live",
      status: "connected",
      serverInfo: {
        nodeId: "node-live",
        name: "TestNode",
        osName: "Windows",
        arch: "x86_64",
        protocolVersion: 1,
        capabilities: [],
        platform: "desktop",
        runtimeMode: "sidecar",
      },
    });

    render(<HomePage visible={true} />);
    await waitFor(() => expect(getUsageStats).toHaveBeenCalledTimes(1));

    // 模拟停留在主页期间收到 SSE 用量失效信号
    act(() => {
      usePageCacheStore.getState().markUsageStale();
    });

    await waitFor(() => expect(getUsageStats).toHaveBeenCalledTimes(2), { timeout: 2000 });
  });

  it("未连接状态下点击左侧节点卡可直达「服务器节点」设置页", () => {
    const openSpy = vi.fn();
    useNavStore.setState({ openSettingsSection: openSpy });
    useNodeStore.setState({
      client: null,
      activeNodeId: "n-off",
      status: "disconnected",
      serverInfo: null,
    });

    render(<HomePage visible={true} />);
    fireEvent.click(screen.getByText("前往服务器节点 →"));
    expect(openSpy).toHaveBeenCalledWith("nodes");
  });
});
