package com.mine.minechat.feature.datamanage

import com.mine.minechat.core.model.DataBackupInspection
import com.mine.minechat.core.model.DataBackupProgress
import com.mine.minechat.core.model.RestoreReport

enum class DataManageMode {
    Idle,
    ExportConfirm,
    ImportPassphrase,
    ImportPreview,
    Progress,
    Restart,
}

enum class DataManageOperation {
    None,
    Export,
    Import,
}

data class DataManageUiState(
    val loading: Boolean = true,
    val estimateBytes: Long = 0,
    val mode: DataManageMode = DataManageMode.Idle,
    val operation: DataManageOperation = DataManageOperation.None,
    val progress: DataBackupProgress? = null,
    val inspection: DataBackupInspection? = null,
    val lastReport: RestoreReport? = null,
    val message: String? = null,
    val error: String? = null,
    val exportedBytes: Long? = null,
    val restartMessage: String? = null,
)