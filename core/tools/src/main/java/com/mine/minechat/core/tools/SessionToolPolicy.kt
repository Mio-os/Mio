package com.mine.minechat.core.tools

import com.mine.minechat.core.domain.tool.PermissionEnvironment
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.RunSource
import kotlinx.serialization.json.JsonPrimitive
import com.mine.minechat.core.model.SessionStorageAccess
import com.mine.minechat.core.model.ToolAccess
import com.mine.minechat.core.model.SessionPermission
import com.mine.minechat.core.model.ToolApprovalPolicy
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolSource

internal enum class ToolAdmission { ALLOW, ASK, DENY }

internal fun targetSession(call: ToolCallContext): String? =
    (call.arguments["session_id"] as? JsonPrimitive)?.content?.trim()
        ?.takeIf { call.name == "session_config_update" && it.isNotBlank() && it != call.sessionId }

internal fun interactive(call: ToolCallContext): Boolean =
    interactive(call.sessionId, call.runSource, call.interactiveDelegation)

internal fun interactive(sessionId: String, source: RunSource?, delegated: Boolean) =
    sessionId.isNotBlank() && (source == RunSource.USER || (source == RunSource.SUBAGENT && delegated))

internal object SessionToolPolicy {
    fun decide(mode: SessionPermission, tool: ToolDefinition, environment: PermissionEnvironment): ToolAdmission {
        val access = access(tool)
        if (access == ToolAccess.NATIVE && (environment.storage != SessionStorageAccess.SHARED || !environment.nativeShell)) {
            return ToolAdmission.DENY
        }
        if (environment.storage == SessionStorageAccess.SHARED &&
            (tool.name == "workenv_bg_run" || (mode != SessionPermission.FULL && access == ToolAccess.SHELL))
        ) return ToolAdmission.DENY
        return decide(mode, tool, access)
    }

    fun decide(mode: SessionPermission, tool: ToolDefinition, access: ToolAccess): ToolAdmission {
        if (tool.approval == ToolApprovalPolicy.DENY) return ToolAdmission.DENY
        if (access == ToolAccess.NATIVE && mode != SessionPermission.FULL) return ToolAdmission.DENY
        if (mode == SessionPermission.PLAN) {
            return if (access == ToolAccess.READ && tool.approval == ToolApprovalPolicy.ALLOW) {
                ToolAdmission.ALLOW
            } else {
                ToolAdmission.DENY
            }
        }
        if (access in mandatoryApproval) return ToolAdmission.ASK
        if (mode == SessionPermission.FULL) return ToolAdmission.ALLOW
        return if (tool.approval == ToolApprovalPolicy.ASK || access in guardedApproval) {
            ToolAdmission.ASK
        } else {
            ToolAdmission.ALLOW
        }
    }

    fun access(tool: ToolDefinition): ToolAccess = when {
        tool.source != ToolSource.LOCAL -> ToolAccess.UNKNOWN
        tool.access != ToolAccess.UNKNOWN -> tool.access
        tool.name in reads -> ToolAccess.READ
        tool.name in changes -> ToolAccess.CHANGE
        else -> ToolAccess.UNKNOWN
    }

    private val mandatoryApproval = setOf(ToolAccess.NATIVE, ToolAccess.UNKNOWN, ToolAccess.ALWAYS_ASK)
    private val guardedApproval = setOf(ToolAccess.CHANGE, ToolAccess.SHELL)
    private val reads = setOf(
        "search_tools", "ask_user_question", "session_search", "agent_list", "job_list", "todo_read",
        "workenv_bg_status", "workenv_bg_output", "read_image", "skill_list", "skill", "search_knowledge", "web_search", "url_content",
        "google_search", "google_news", "google_images", "hanime_search", "hanime_details", "moegirl_search", "moegirl_page", "moegirl_sections",
        "assistant_list", "assistant_get", "preset_list", "preset_get", "worldbook_list", "worldbook_get",
        "regex_list", "regex_get", "schedule_list", "memory_search", "memory_read", "memory_list",
    )
    private val changes = setOf(
        "workenv_bg_cancel", "todo_write", "present", "goal_set", "goal_complete", "agent_run", "agent_send", "agent_interrupt",
        "assistant_create", "assistant_update", "assistant_delete", "assistant_copy", "assistant_card_import",
        "preset_create", "preset_update", "preset_delete", "preset_entry_update", "worldbook_create",
        "worldbook_update", "worldbook_delete", "worldbook_entry_upsert", "worldbook_entry_delete",
        "regex_upsert", "regex_delete", "regex_group",
        "schedule_create", "schedule_update", "schedule_delete", "generate_image",
        "memory_write", "memory_delete", "session_config_update", "global_config_update",
    )
}
