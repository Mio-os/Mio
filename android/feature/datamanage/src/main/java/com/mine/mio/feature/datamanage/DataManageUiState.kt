package com.mine.mio.feature.datamanage

import com.mine.mio.core.model.DataBackupInspection
import com.mine.mio.core.model.DataBackupProgress

enum class DataManageMode {
    Idle,
    ExportConfirm,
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
    val error: String? = null,
    val exportedBytes: Long? = null,
    val restartMessage: String? = null,
    val canRestartLocalApp: Boolean = true,
)