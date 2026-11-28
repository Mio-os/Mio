package com.mine.mio.di

import android.content.Context
import android.os.Build
import com.mine.mio.core.backup.BackupHostInfo
import com.mine.mio.core.backup.BackupPaths
import com.mine.mio.core.backup.di.dataBackupCoreModule
import java.io.File
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

internal fun androidBackupPaths(context: Context): BackupPaths = BackupPaths(
    filesDir = context.filesDir,
    databasesDir = context.getDatabasePath(BackupPaths.MAIN_DB).parentFile
        ?: File(context.filesDir.parentFile, "databases"),
    sharedPrefsDir = File(context.applicationInfo.dataDir, "shared_prefs"),
)

internal fun androidBackupHostInfo(context: Context): BackupHostInfo {
    val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
    val versionCode = info?.let {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.longVersionCode
        else @Suppress("DEPRECATION") it.versionCode.toLong()
    } ?: 0L
    return BackupHostInfo(
        appVersionName = info?.versionName.orEmpty(),
        appVersionCode = versionCode,
        device = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
    )
}

internal val dataBackupAndroidModule = module {
    includes(
        dataBackupCoreModule(
            paths = { androidBackupPaths(androidContext()) },
            hostInfo = { androidBackupHostInfo(androidContext()) },
        ),
    )
}
