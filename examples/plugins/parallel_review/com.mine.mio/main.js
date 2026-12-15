// 官方多路并行分析与审校插件 v1.0.0
// 展示 Mio 生产级钩子编排范式：
// 1. attachment = "opt_in"：由助手/会话配置按需挂载（enabledHooks），不污染全局。
// 2. turn.before：Promise.all 并行两路分析 + mio.turn.reportActivity 实时进度投影。
// 3. turn.after：回复生成后自动审校，存在风险或遗漏时追加审校提示。

const trimStr = (v) => (v === undefined || v === null ? "" : String(v).trim());

async function readConfig() {
  const all = await mio.config.all();
  const flag = (k, defVal) => {
    const raw = trimStr(all[k]).toLowerCase();
    if (!raw) return defVal;
    return raw !== "false" && raw !== "0";
  };
  const minChars = parseInt(trimStr(all.min_reply_chars), 10);
  return {
    enableBefore: flag("enable_before", true),
    enableAfter: flag("enable_after", true),
    useRunTask: flag("use_run_task", false),
    helperModelId: trimStr(all.helper_model_id) || undefined,
    minReplyChars: Number.isFinite(minChars) && minChars >= 0 ? minChars : 20,
  };
}

async function on_before_turn(ctx) {
  const cfg = await readConfig();
  if (!cfg.enableBefore) return {};

  const inputText = trimStr(ctx && ctx.inputText);
  if (!inputText) return {};

  await mio.turn.reportActivity("并行分析需求与风险 (2/2)");

  const reqA = mio.llm.complete({
    modelId: cfg.helperModelId,
    systemPrompt: "你是需求拆解员。用不超过 3 条简短要点提炼用户核心目标，不要客套。",
    prompt: inputText,
    temperature: 0.2,
    maxTokens: 256,
  });

  const reqB = cfg.useRunTask
    ? mio.agent.runTask({
        modelId: cfg.helperModelId,
        systemPrompt: "你是风险核查员。指出该需求最容易踩坑的 1~2 个边界条件，简洁输出。",
        prompt: inputText,
        maxSteps: 3,
        temperature: 0.2,
        maxTokens: 256,
      })
    : mio.llm.complete({
        modelId: cfg.helperModelId,
        systemPrompt: "你是风险核查员。指出该需求最容易踩坑的 1~2 个边界条件，简洁输出。",
        prompt: inputText,
        temperature: 0.2,
        maxTokens: 256,
      });

  const [points, risks] = await Promise.all([reqA, reqB]);
  const sections = [];
  if (trimStr(points && points.text)) sections.push("核心要点：\n" + trimStr(points.text));
  if (trimStr(risks && risks.text)) sections.push("边界提醒：\n" + trimStr(risks.text));
  if (sections.length === 0) return {};

  return {
    promptAdditions: ["[前置并行分析]\n" + sections.join("\n\n")],
  };
}

async function on_after_turn(ctx) {
  const cfg = await readConfig();
  if (!cfg.enableAfter) return { action: "keep" };

  const reply = trimStr(ctx && ctx.candidateText);
  if (reply.length < cfg.minReplyChars) return { action: "keep" };

  await mio.turn.reportActivity("正在审校回复质量");

  const review = await mio.llm.complete({
    modelId: cfg.helperModelId,
    systemPrompt: "你是质量审校员。检查回复有无明显事实错误、逻辑矛盾或危险指令。无问题只回复 OK；有问题用 1~2 句直接指出。",
    prompt: reply,
    temperature: 0.1,
    maxTokens: 200,
  });

  const note = trimStr(review && review.text);
  if (!note || /^ok[.!。！]*$/i.test(note)) {
    return { action: "keep" };
  }

  return {
    action: "append",
    text: "\n\n---\n**[审校提示]** " + note,
  };
}
