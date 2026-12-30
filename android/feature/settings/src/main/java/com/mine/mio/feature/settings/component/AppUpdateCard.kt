package com.mine.mio.feature.settings.component

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.settings.MIO_CHANGELOG_URL
import com.mine.mio.feature.settings.MIO_GUIDE_URL
import com.mine.mio.feature.settings.R
import com.mine.mio.feature.settings.ReleaseCheckOutcome
import com.mine.mio.feature.settings.checkMioReleaseUpdate
import com.mine.mio.feature.settings.formatReleaseSizeMb
import kotlinx.coroutines.launch

private fun readInstalledVersionName(context: Context): String = try {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName?.takeIf { it.isNotBlank() }
        ?: "0.0.1-beta.1"
} catch (_: Exception) {
    // best-effort: 单元测试或极少数 ROM 未返回包信息时回落默认版本号
    "0.0.1-beta.1"
}

private fun openExternalBrowser(
    context: Context,
    url: String,
    fallbackError: String,
    snackbar: AppSnackbarState,
) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        snackbar.show(fallbackError, AppSnackbarType.Error)
    }
}

private fun copyShaToClipboard(
    context: Context,
    sha256: String,
    copiedMessage: String,
    snackbar: AppSnackbarState,
) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    if (clipboard != null) {
        clipboard.setPrimaryClip(ClipData.newPlainText("Mio SHA-256", sha256))
        snackbar.show(copiedMessage, AppSnackbarType.Success)
    }
}

@Composable
internal fun AppUpdateCard() {
    val context = LocalContext.current
    val snackbar = rememberAppSnackbarState()
    val scope = rememberCoroutineScope()
    val currentVersion = remember(context) { readInstalledVersionName(context) }

    var checking by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<ReleaseCheckOutcome?>(null) }

    val noBrowserText = stringResource(R.string.settings_update_no_browser)
    val copiedText = stringResource(R.string.settings_update_sha_copied)

    val statusText = when (val state = outcome) {
        null -> stringResource(R.string.settings_update_privacy_hint, currentVersion)
        is ReleaseCheckOutcome.UpdateAvailable -> stringResource(
            R.string.settings_update_available_desc,
            state.info.latestVersion,
            formatReleaseSizeMb(state.info.sizeBytes),
            state.info.publishedDate,
        )
        is ReleaseCheckOutcome.UpToDate -> stringResource(
            R.string.settings_update_latest_desc,
            state.info.latestVersion,
            state.info.publishedDate,
        )
        is ReleaseCheckOutcome.Failed -> state.message
    }
    val isFailure = outcome is ReleaseCheckOutcome.Failed

    val info = when (val state = outcome) {
        is ReleaseCheckOutcome.UpdateAvailable -> state.info
        is ReleaseCheckOutcome.UpToDate -> state.info
        else -> null
    }

    CardGroup(title = { Text(stringResource(R.string.settings_sub_app_update)) }) {
        item(
            headlineContent = {
                Text(stringResource(R.string.settings_item_app_version, currentVersion))
            },
            supportingContent = {
                Text(
                    text = statusText,
                    color = if (isFailure) {
                        MaterialTheme.textColors.danger
                    } else {
                        MaterialTheme.textColors.secondary
                    },
                )
            },
            trailingContent = {
                MioTextButton(
                    enabled = !checking,
                    onClick = {
                        checking = true
                        scope.launch {
                            outcome = checkMioReleaseUpdate(currentVersion, "android")
                            checking = false
                        }
                    },
                ) {
                    Text(
                        stringResource(
                            if (checking) R.string.settings_item_checking_update
                            else R.string.settings_item_check_update,
                        ),
                    )
                }
            },
        )

        if (info != null) {
            val highlightLine = info.highlights.firstOrNull()
            val shortSha = if (info.sha256.length >= 20) {
                "${info.sha256.take(10)}…${info.sha256.takeLast(8)}"
            } else {
                info.sha256.ifBlank { "暂无" }
            }
            item(
                onClick = { openExternalBrowser(context, info.downloadUrl, noBrowserText, snackbar) },
                headlineContent = {
                    Text(
                        stringResource(
                            if (outcome is ReleaseCheckOutcome.UpdateAvailable) {
                                R.string.settings_update_download_new
                            } else {
                                R.string.settings_update_redownload
                            },
                        ),
                    )
                },
                supportingContent = {
                    Text(
                        text = buildString {
                            append(info.fileName)
                            if (!highlightLine.isNullOrBlank()) {
                                append("\n")
                                append(highlightLine)
                            }
                        },
                    )
                },
            )
            if (info.sha256.isNotBlank()) {
                item(
                    onClick = { copyShaToClipboard(context, info.sha256, copiedText, snackbar) },
                    headlineContent = { Text(stringResource(R.string.settings_update_sha_title)) },
                    supportingContent = { Text("SHA-256 · $shortSha") },
                )
            }
        }

        item(
            onClick = { openExternalBrowser(context, MIO_CHANGELOG_URL, noBrowserText, snackbar) },
            headlineContent = { Text(stringResource(R.string.settings_update_changelog)) },
            supportingContent = { Text(stringResource(R.string.settings_update_changelog_desc)) },
        )
        item(
            onClick = { openExternalBrowser(context, MIO_GUIDE_URL, noBrowserText, snackbar) },
            headlineContent = { Text(stringResource(R.string.settings_update_guide)) },
            supportingContent = { Text(stringResource(R.string.settings_update_guide_desc)) },
        )
    }
}
