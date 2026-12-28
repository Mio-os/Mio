package com.mine.mio.feature.home.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.MioDivider
import com.mine.mio.core.designsystem.format.compactNumber
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ClientActivityStats
import com.mine.mio.core.model.UsageMetrics
import com.mine.mio.core.model.UsageNodeProfile
import com.mine.mio.feature.home.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val appCardCorner = 22.dp
private val appTileCorner = 16.dp
private val appCardPad = 16.dp
private val appTileIconCircleSize = 22.dp
private val appTileIconGlyphSize = 13.dp
private val appTilePad = 12.dp
private val appGridGap = 10.dp

// 应用与节点概况卡：使用天数 / 启动次数 / 累计会话 / 助手与模型 + 节点与耗时摘要
@Composable
internal fun HomeAppInfoCard(
    nodeProfile: UsageNodeProfile,
    totalMetrics: UsageMetrics,
    clientActivity: ClientActivityStats,
    activeNodeName: String,
    isRemoteNode: Boolean,
    remoteOsName: String,
    modifier: Modifier = Modifier,
) {
    val shape = MaterialTheme.mioShapes.shapeFor(appCardCorner)
    val displayDays = maxOf(clientActivity.activeDays, nodeProfile.activeDays, if (clientActivity.launchCount > 0L) 1 else 0)
    val daysSub = if (isRemoteNode && nodeProfile.activeDays > 0) {
        stringResource(R.string.home_app_node_days, nodeProfile.activeDays)
    } else {
        firstUsedDate(clientActivity.firstLaunchAt, nodeProfile.firstUsedAt)?.let {
            stringResource(R.string.home_app_first_used, it)
        }
    }

    val iconPack = LocalMioIconPack.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape)
            .padding(appCardPad),
        verticalArrangement = Arrangement.spacedBy(appGridGap),
    ) {
        Text(
            text = stringResource(R.string.home_app_info_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.textColors.primary,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(appGridGap),
        ) {
            AppInfoTile(
                icon = iconPack.resolve(MioIconKey.History),
                label = stringResource(R.string.home_app_active_days),
                value = stringResource(R.string.home_app_days_value, displayDays),
                sub = daysSub,
                modifier = Modifier.weight(1f),
            )
            AppInfoTile(
                icon = iconPack.resolve(MioIconKey.ChatGauge),
                label = stringResource(R.string.home_app_launches),
                value = stringResource(R.string.home_app_times_value, clientActivity.launchCount.compactNumber()),
                sub = if (isRemoteNode && remoteOsName.isNotBlank()) "$activeNodeName · $remoteOsName" else activeNodeName,
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(appGridGap),
        ) {
            AppInfoTile(
                icon = iconPack.resolve(MioIconKey.ChatText),
                label = stringResource(R.string.home_app_sessions),
                value = nodeProfile.totalSessionsCreated.compactNumber(),
                sub = stringResource(
                    R.string.home_app_live_sessions,
                    nodeProfile.currentMainSessions,
                    nodeProfile.currentSubagentSessions,
                ),
                modifier = Modifier.weight(1f),
            )
            AppInfoTile(
                icon = iconPack.resolve(MioIconKey.SettingsAssistant),
                label = stringResource(R.string.home_app_assets),
                value = stringResource(
                    R.string.home_app_assets_value,
                    nodeProfile.assistantCount,
                    nodeProfile.modelCount,
                ),
                sub = stringResource(R.string.home_app_providers_sub, nodeProfile.providerCount),
                modifier = Modifier.weight(1f),
            )
        }

        if (totalMetrics.modelTimeMs > 0L || totalMetrics.toolTimeMs > 0L) {
            MioDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (totalMetrics.modelTimeMs > 0L) {
                    Text(
                        text = stringResource(R.string.home_app_model_time, formatDurationCompact(totalMetrics.modelTimeMs)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.textColors.secondary,
                    )
                }
                if (totalMetrics.toolTimeMs > 0L) {
                    Text(
                        text = stringResource(R.string.home_app_tool_time, formatDurationCompact(totalMetrics.toolTimeMs)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.textColors.secondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppInfoTile(
    icon: ImageVector,
    label: String,
    value: String,
    sub: String?,
    modifier: Modifier = Modifier,
) {
    val shape = MaterialTheme.mioShapes.shapeFor(appTileCorner)
    Column(
        modifier = modifier
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null), shape)
            .padding(appTilePad),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.sm),
        ) {
            val badgeShape = LocalMioStyleKit.current.tokens.shapes.pill
            val badgeStyle = SurfaceStyle(fill = SurfaceFill.Solid(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)))
            Box(
                modifier = Modifier
                    .size(appTileIconCircleSize)
                    .surface(badgeStyle, badgeShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(appTileIconGlyphSize),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!sub.isNullOrBlank()) {
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.textColors.tertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val DateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)

private fun firstUsedDate(clientFirst: Long, nodeFirst: Long): String? {
    val candidates = listOf(clientFirst, nodeFirst).filter { it > 0L }
    val earliest = candidates.minOrNull() ?: return null
    return Instant.ofEpochMilli(earliest).atZone(ZoneId.systemDefault()).toLocalDate().format(DateFmt)
}

private fun formatDurationCompact(ms: Long): String {
    val totalSec = ms / 1000L
    return when {
        totalSec < 60L -> "${totalSec}s"
        totalSec < 3600L -> "${totalSec / 60L}m ${totalSec % 60L}s"
        else -> "${totalSec / 3600L}h ${(totalSec % 3600L) / 60L}m"
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun HomeAppInfoCardPreview() {
    MioTheme {
        HomeAppInfoCard(
            nodeProfile = UsageNodeProfile(
                firstUsedAt = 1_760_000_000_000L,
                activeDays = 24,
                totalSessionsCreated = 84,
                currentMainSessions = 18,
                currentSubagentSessions = 7,
                assistantCount = 4,
                modelCount = 9,
                providerCount = 3,
            ),
            totalMetrics = UsageMetrics(modelTimeMs = 1_840_000, toolTimeMs = 210_000),
            clientActivity = ClientActivityStats(firstLaunchAt = 1_760_000_000_000L, launchCount = 142, activeDays = 28),
            activeNodeName = "Linux 云端",
            isRemoteNode = true,
            remoteOsName = "Linux",
            modifier = Modifier.padding(16.dp),
        )
    }
}
