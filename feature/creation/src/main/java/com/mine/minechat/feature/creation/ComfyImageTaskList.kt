package com.mine.minechat.feature.creation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.domain.generation.ComfyImageJobs
import com.mine.minechat.core.domain.generation.ImageJob
import com.mine.minechat.feature.creation.component.creationCardColor
import kotlinx.coroutines.launch

private val jobSpinnerSize = 16.dp
private val jobSpinnerStroke = 2.dp
private val jobTextGap = 2.dp

@Composable
internal fun ComfyImageTaskCard(job: ImageJob, jobs: ComfyImageJobs) {
    val scope = rememberCoroutineScope()
    val shape = RoundedCornerShape(Dimens.cardGroupCorner)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = creationCardColor(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(Dimens.spacingM),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            if (job.state != "已暂停" && job.state != "失败") {
                CircularProgressIndicator(modifier = Modifier.size(jobSpinnerSize), strokeWidth = jobSpinnerStroke)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(jobTextGap)) {
                Text("ComfyUI 图片任务 · ${job.state}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.textColors.primary)
                if (job.detail.isNotBlank()) {
                    Text(job.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.textColors.secondary)
                }
            }
            if (job.state == "已暂停") {
                TextButton(onClick = { scope.launch { jobs.resume(job.id, "library") } }) {
                    Text("继续查询")
                }
            }
        }
    }
}
