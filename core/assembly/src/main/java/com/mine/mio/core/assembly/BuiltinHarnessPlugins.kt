package com.mine.mio.core.assembly

import com.mine.mio.core.agent.orchestrate.ContextBudgetImpl
import com.mine.mio.core.agent.orchestrate.MemoryExtractionTurnHook
import com.mine.mio.core.agent.orchestrate.PreCompactionTurnHook
import com.mine.mio.core.agent.orchestrate.RoundAutomationTurnHook
import com.mine.mio.core.agent.orchestrate.RunInterventionTurnHook
import com.mine.mio.core.agent.runtime.DefaultLlmRetryHook
import com.mine.mio.core.agent.runtime.ImageOffloadConfig
import com.mine.mio.core.agent.runtime.ImageOffloadRecoveryHook
import com.mine.mio.core.agent.runtime.LlmRetryConfig
import com.mine.mio.core.domain.context.ContextViewStore
import com.mine.mio.core.domain.harness.GoalRoundDriverPlugin
import com.mine.mio.core.domain.harness.HarnessContext
import com.mine.mio.core.domain.harness.HarnessManifest
import com.mine.mio.core.domain.harness.HarnessPlugin
import com.mine.mio.core.domain.harness.HarnessPluginCatalog
import com.mine.mio.core.domain.harness.UnitHarnessPlugin
import com.mine.mio.core.domain.lifecycle.SessionLifecycleHook
import com.mine.mio.core.domain.lifecycle.SessionLifecycleInput
import com.mine.mio.core.domain.lifecycle.SessionLifecycleSource
import com.mine.mio.core.domain.memory.MemoryExtractionPort
import com.mine.mio.core.domain.prompt.memory.StorySceneMemory
import com.mine.mio.core.domain.prompt.pipeline.PresetlessMemoryContributor
import com.mine.mio.core.domain.prompt.pipeline.PresetlessSkillCatalogContributor
import com.mine.mio.core.domain.prompt.pipeline.ProjectSkillHistoryContributor
import com.mine.mio.core.domain.prompt.pipeline.WorkspaceEnvironmentContributor
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.task.PreCompactionCache
import com.mine.mio.core.domain.tool.DoomLoopGuardConfig
import com.mine.mio.core.domain.tool.DoomLoopGuardHook
import com.mine.mio.core.domain.tool.ToolRevealRegistry
import com.mine.mio.core.runtime.RuntimeTimeline
import com.mine.mio.core.tools.ToolOutputSpillConfig
import com.mine.mio.core.tools.ToolOutputSpillHook
import com.mine.mio.core.tools.ToolOutputSpillStore
import org.koin.core.Koin
import org.koin.core.qualifier.Qualifier

// 出厂内置能力插件标识：供声明式 HarnessManifest 按 ID 启停与配置覆盖。
object BuiltinHarnessPluginIds {
    const val DOOM_LOOP = "builtin.doom_loop"
    const val IMAGE_OFFLOAD = "builtin.image_offload"
    const val LLM_RETRY = "builtin.llm_retry"
    const val TOOL_OUTPUT_SPILL = "builtin.tool_output_spill"
    const val STORY_SCENE_PERSISTENCE = "builtin.story_scene_persistence"
    const val PROMPT_CONTRIBUTORS = "builtin.prompt_contributors"
    const val SESSION_CLEANUP = "builtin.session_cleanup"
    const val RUN_INTERVENTION = "builtin.run_intervention"
    const val PRE_COMPACTION = "builtin.pre_compaction"
    const val ROUND_AUTOMATION = "builtin.round_automation"
    const val MEMORY_EXTRACTION = "builtin.memory_extraction"
    const val GOAL_CONTINUATION = GoalRoundDriverPlugin.PLUGIN_ID
}

// 默认全量内置清单：任意宿主或纯最小 Agent 节点均可通过 withDisabled(...) / withConfig(...) 按需裁剪与调参。
fun defaultBuiltinHarnessManifest(): HarnessManifest = HarnessManifest.ofIds(
    BuiltinHarnessPluginIds.DOOM_LOOP,
    BuiltinHarnessPluginIds.IMAGE_OFFLOAD,
    BuiltinHarnessPluginIds.LLM_RETRY,
    BuiltinHarnessPluginIds.TOOL_OUTPUT_SPILL,
    BuiltinHarnessPluginIds.STORY_SCENE_PERSISTENCE,
    BuiltinHarnessPluginIds.PROMPT_CONTRIBUTORS,
    BuiltinHarnessPluginIds.SESSION_CLEANUP,
    BuiltinHarnessPluginIds.RUN_INTERVENTION,
    BuiltinHarnessPluginIds.PRE_COMPACTION,
    BuiltinHarnessPluginIds.ROUND_AUTOMATION,
    BuiltinHarnessPluginIds.MEMORY_EXTRACTION,
    BuiltinHarnessPluginIds.GOAL_CONTINUATION,
)

// 将出厂 12 项内置管道与事件驱动能力封装为独立声明式 HarnessPlugin（支持强类型 Config 覆盖）。
fun buildBuiltinHarnessCatalog(
    koin: Koin,
    localQualifier: Qualifier? = null,
): HarnessPluginCatalog = HarnessPluginCatalog(
    listOf(
        object : HarnessPlugin<DoomLoopGuardConfig> {
            override val id: String = BuiltinHarnessPluginIds.DOOM_LOOP
            override val defaultConfig: DoomLoopGuardConfig = DoomLoopGuardConfig()
            override fun apply(ctx: HarnessContext, config: DoomLoopGuardConfig) {
                ctx.registerStepHook(DoomLoopGuardHook.HOOK_ID, DoomLoopGuardHook(config), priority = 20)
            }
        },
        object : HarnessPlugin<ImageOffloadConfig> {
            override val id: String = BuiltinHarnessPluginIds.IMAGE_OFFLOAD
            override val defaultConfig: ImageOffloadConfig = ImageOffloadConfig()
            override fun apply(ctx: HarnessContext, config: ImageOffloadConfig) {
                ctx.registerStepHook(
                    ImageOffloadRecoveryHook.HOOK_ID,
                    ImageOffloadRecoveryHook(config),
                    priority = ImageOffloadRecoveryHook.DEFAULT_PRIORITY,
                )
            }
        },
        object : HarnessPlugin<LlmRetryConfig> {
            override val id: String = BuiltinHarnessPluginIds.LLM_RETRY
            override val defaultConfig: LlmRetryConfig = LlmRetryConfig()
            override fun apply(ctx: HarnessContext, config: LlmRetryConfig) {
                ctx.registerStepHook(
                    DefaultLlmRetryHook.HOOK_ID,
                    DefaultLlmRetryHook(config),
                    priority = DefaultLlmRetryHook.DEFAULT_PRIORITY,
                )
            }
        },
        object : HarnessPlugin<ToolOutputSpillConfig> {
            override val id: String = BuiltinHarnessPluginIds.TOOL_OUTPUT_SPILL
            override val defaultConfig: ToolOutputSpillConfig = ToolOutputSpillConfig()
            override fun apply(ctx: HarnessContext, config: ToolOutputSpillConfig) {
                ctx.registerStepHook(
                    ToolOutputSpillHook.HOOK_ID,
                    ToolOutputSpillHook(
                        config = config,
                        spillStore = koin.getOrNull(),
                        revealRegistry = koin.getOrNull(),
                    ),
                    priority = ToolOutputSpillHook.DEFAULT_PRIORITY,
                )
            }
        },
        GoalRoundDriverPlugin(),
        object : UnitHarnessPlugin(BuiltinHarnessPluginIds.STORY_SCENE_PERSISTENCE) {
            override fun apply(ctx: HarnessContext) {
                ctx.registerPersistencePartsFilter(
                    id = BuiltinHarnessPluginIds.STORY_SCENE_PERSISTENCE,
                    filter = StorySceneMemory::forPersistence,
                )
            }
        },
        object : UnitHarnessPlugin(BuiltinHarnessPluginIds.PROMPT_CONTRIBUTORS) {
            override fun apply(ctx: HarnessContext) {
                ctx.registerPromptContributor(ProjectSkillHistoryContributor())
                ctx.registerPromptContributor(WorkspaceEnvironmentContributor())
                koin.getOrNull<MemoryRepository>(localQualifier)?.let { memoryRepo ->
                    ctx.registerPromptContributor(
                        PresetlessMemoryContributor(
                            memoryRepo = memoryRepo,
                            sessionRepo = koin.getOrNull(localQualifier),
                        ),
                    )
                }
                koin.getOrNull<SkillRepository>(localQualifier)?.let { skillRepo ->
                    ctx.registerPromptContributor(PresetlessSkillCatalogContributor(skillRepo))
                }
            }
        },
        object : UnitHarnessPlugin(BuiltinHarnessPluginIds.SESSION_CLEANUP) {
            override fun apply(ctx: HarnessContext) {
                ctx.registerSessionHook(
                    object : SessionLifecycleHook {
                        override val id: String = BuiltinHarnessPluginIds.SESSION_CLEANUP
                        override val priority: Int = 900
                        override fun appliesTo(input: SessionLifecycleInput): Boolean =
                            input.source == SessionLifecycleSource.DELETE

                        override suspend fun onSessionEvent(input: SessionLifecycleInput): List<String> {
                            koin.getOrNull<ToolOutputSpillStore>()?.deleteSession(input.sessionId)
                            koin.getOrNull<ToolRevealRegistry>()?.clear(input.sessionId)
                            koin.getOrNull<PreCompactionCache>()?.clearSession(input.sessionId)
                            koin.getOrNull<ContextViewStore>()?.clear(input.sessionId)
                            runCatching { koin.getOrNull<MemoryExtractionPort>()?.clearCursor(input.sessionId) }
                            return emptyList()
                        }
                    },
                )
            }
        },
        object : UnitHarnessPlugin(BuiltinHarnessPluginIds.RUN_INTERVENTION) {
            override fun apply(ctx: HarnessContext) {
                ctx.registerTurnHook(
                    RunInterventionTurnHook(
                        models = koin.get(localQualifier),
                        providers = koin.get(localQualifier),
                        streams = koin.get(localQualifier),
                        catalog = lazy { koin.get() },
                        dispatcher = lazy { koin.get() },
                        descriptions = koin.get(localQualifier),
                        servers = koin.get(localQualifier),
                        reveals = koin.get(),
                        assembler = koin.get(),
                        recorder = koin.get(),
                        stepStore = koin.get(),
                        hooksProvider = ctx.pipelineRegistry::stepHookBusFor,
                    ),
                )
            }
        },
        object : UnitHarnessPlugin(BuiltinHarnessPluginIds.PRE_COMPACTION) {
            override fun apply(ctx: HarnessContext) {
                ctx.registerTurnHook(
                    PreCompactionTurnHook(
                        sessions = koin.get(localQualifier),
                        assistants = koin.get(localQualifier),
                        messages = koin.get(localQualifier),
                        preCompactor = { assistant, sid, chain ->
                            koin.get<ContextBudgetImpl>().tryPreCompact(assistant, sid, chain)
                        },
                    ),
                )
            }
        },
        object : UnitHarnessPlugin(BuiltinHarnessPluginIds.ROUND_AUTOMATION) {
            override fun apply(ctx: HarnessContext) {
                ctx.registerTurnHook(
                    RoundAutomationTurnHook(
                        automation = lazy { koin.get() },
                        onAttached = { sid -> koin.get<RuntimeTimeline>().changed(sid) },
                    ),
                )
            }
        },
        object : UnitHarnessPlugin(BuiltinHarnessPluginIds.MEMORY_EXTRACTION) {
            override fun apply(ctx: HarnessContext) {
                ctx.registerTurnHook(
                    MemoryExtractionTurnHook(
                        sessions = koin.get(localQualifier),
                        assistants = koin.get(localQualifier),
                        messages = koin.get(localQualifier),
                        models = koin.get(localQualifier),
                        providers = koin.get(localQualifier),
                        presets = koin.get(localQualifier),
                        streams = koin.get(localQualifier),
                        assembler = koin.get(),
                        catalog = lazy { koin.get() },
                        dispatcher = lazy { koin.get() },
                        descriptions = koin.get(localQualifier),
                        servers = koin.get(localQualifier),
                        reveals = koin.get(),
                        memoryPort = koin.get(),
                        hooksProvider = ctx.pipelineRegistry::stepHookBusFor,
                    ),
                )
            }
        },
    ),
)
