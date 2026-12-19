package com.mine.mio.core.server.api

import com.mine.mio.core.model.AgentConfigBaseline
import com.mine.mio.core.model.AgentConfigOverrides
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SkillSummary
import com.mine.mio.core.model.generation.ImageCreationSource
import kotlinx.serialization.Serializable

@Serializable
data class NameDto(val name: String)

@Serializable
data class CreateRegexGroupDto(
    val name: String,
    val ownerAssistantId: String? = null,
)

@Serializable
data class CreateHostWorkEnvDto(
    val name: String,
    val hostPath: String,
    val directAccess: Boolean = false,
)

@Serializable
data class CreateWorkspaceDto(
    val name: String,
    val path: String,
)

@Serializable
data class WorkEnvWriteTextDto(
    val relPath: String,
    val content: String,
    val encodingName: String = "UTF-8",
)

@Serializable
data class WorkEnvCreateEntryDto(
    val relDir: String,
    val name: String,
    val isDirectory: Boolean,
)

@Serializable
data class WorkEnvImportDto(
    val relDir: String,
    val name: String,
    val base64: String,
)

@Serializable
data class StringValueDto(val value: String? = null)

@Serializable
data class HostDirectoryCreateDto(
    val workenvId: String = "",
    val parentPath: String = "",
    val name: String,
)

@Serializable
data class IntValueDto(val value: Int)

@Serializable
data class KnowledgeDocSourceDto(val name: String, val text: String)

@Serializable
data class KnowledgeUploadDto(
    val fileName: String,
    val mime: String = "text/plain",
    val base64: String,
)

@Serializable
data class KnowledgeSearchQueryDto(val query: String)

@Serializable
data class MemoryWriteDto(
    val scope: MemoryScope,
    val category: MemoryCategory,
    val name: String,
    val content: String,
    val ifVersion: String? = null,
)

@Serializable
data class MemoryReplaceDto(
    val scope: MemoryScope,
    val category: MemoryCategory,
    val name: String,
    val oldStr: String,
    val newStr: String,
    val ifVersion: String? = null,
)

@Serializable
data class MemoryAppendDto(
    val scope: MemoryScope,
    val category: MemoryCategory,
    val name: String,
    val line: String,
    val ifVersion: String? = null,
)

@Serializable
data class MemoryFieldsDto(
    val scope: MemoryScope,
    val category: MemoryCategory,
    val name: String,
    val newName: String,
    val description: String,
    val aliases: List<String> = emptyList(),
    val body: String,
)

@Serializable
data class MemoryDeleteDto(
    val scope: MemoryScope,
    val category: MemoryCategory,
    val name: String,
    val ifVersion: String? = null,
)

@Serializable
data class MemoryPinDto(
    val scope: MemoryScope,
    val category: MemoryCategory,
    val name: String,
    val pinned: Boolean,
)

@Serializable
data class MemoryReorderDto(
    val scope: MemoryScope,
    val category: MemoryCategory,
    val orderedNames: List<String>,
)

@Serializable
data class SkillListDto(
    val summaries: List<SkillSummary> = emptyList(),
    val errorMessage: String? = null,
)

@Serializable
data class BundledSkillDto(
    val id: String,
    val name: String,
    val description: String,
    val sourceLabel: String,
)

@Serializable
data class SkillTextWriteDto(val relPath: String, val content: String)

@Serializable
data class SkillPathDto(val relPath: String)

@Serializable
data class ToolDescriptionOverrideDto(val toolName: String, val description: String)

@Serializable
data class ToolSettingsDto(
    val vercelGatewayApiKey: String = "",
    val hanimeCookie: String = "",
    val mcpLongTaskServerIds: Set<String> = emptySet(),
    val mcpOAuthTokens: Map<String, String> = emptyMap(),
)

@Serializable
data class MediaImageEntryDto(
    val reference: String,
    val time: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val creation: ImageCreationSource? = null,
)

@Serializable
data class MediaPublishCreationDto(
    val base64: String,
    val mime: String = "image/png",
    val source: ImageCreationSource,
)

@Serializable
data class MediaSettingsDto(
    val cloudOutput: Boolean = false,
    val r2Endpoint: String = "",
    val r2Bucket: String = "",
    val connected: Boolean = false,
)

@Serializable
data class ConnectR2Dto(
    val endpoint: String,
    val bucket: String,
    val accessKey: String,
    val secret: String,
)

@Serializable
data class CloudOutputDto(
    val enabled: Boolean,
)

@Serializable
data class MediaImageInfoDto(
    val title: String,
    val sha256: String? = null,
    val mime: String? = null,
    val sizeBytes: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val time: Long? = null,
    val description: String? = null,
    val hasCloudObject: Boolean = false,
    val sourceUrl: String? = null,
    val deleted: Boolean = false,
    val originalFileName: String? = null,
)

@Serializable
data class GalleryImageStorageDto(val count: Int, val localBytes: Long)

@Serializable
data class MediaUploadDto(
    val name: String,
    val mime: String = "image/png",
    val base64: String,
)

@Serializable
data class MediaUploadResponseDto(
    val reference: String,
    val signedPath: String,
)

@Serializable
data class SignedMediaUrlDto(
    val path: String,
    val expiresAtEpochSec: Long,
)

@Serializable
data class AutomationConfigBaseResponseDto(
    val baseline: AgentConfigBaseline? = null,
)

@Serializable
data class AutomationCreateDto(
    val task: AutomationTask,
    val overrides: AgentConfigOverrides = AgentConfigOverrides(),
    val sessionAssistantId: String? = null,
)

@Serializable
data class AutomationScopeDto(
    val anchorType: String,
    val anchorId: String = "",
    val assistantId: String? = null,
)

@Serializable
data class AutomationBindingPatchDto(
    val fieldName: String,
    val values: SessionConfig? = null,
)

@Serializable
data class AutomationManualRunDto(
    val sessionId: String = "",
)
