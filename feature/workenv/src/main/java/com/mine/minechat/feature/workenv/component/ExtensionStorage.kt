package com.mine.minechat.feature.workenv.component

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.Settings
import java.io.File

/**
 * M6 工作区拓展的 **feature 侧**系统查询（UI 用；core:workenv 引擎侧另有一份等价的只读查询，
 * 因为 feature 不依赖 core:workenv 实现模块）。
 *
 * 只做「现在有没有权限 / 跳哪个设置页 / SAF 树 URIs → 真实路径」，不持久化任何状态。
 */
internal object ExtensionStorage {

    fun isGranted(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }

    fun managementIntent(context: Context): Intent {
        // Android 11+ 是「特殊应用权限」，不是运行时弹窗；优先直达本应用的全文件访问页，
        // 其次全文件访问列表页，最后应用详情页（OEM 精简设置时唯一保底）。
        // ⚠ MANAGE_ALL_FILES_ACCESS_PERMISSION 不接受 package: data；带包名的是
        // MANAGE_APP_ALL_FILES_ACCESS_PERMISSION（2026-11-01 闪退根因）。
        val packageUri = Uri.parse("package:${context.packageName}")
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri))
                add(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
            add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
        }
        val pm = context.packageManager
        return candidates.firstOrNull { it.resolveActivity(pm) != null } ?: candidates.last()
    }

    fun legacyPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            emptyArray()
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }

    fun resolveTreePath(context: Context, uri: Uri): String? {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
        val volumeId = docId.substringBefore(':', "")
        val relative = docId.substringAfter(':', "").trim('/')
        val volumeRoot = when {
            volumeId.isBlank() || volumeId.equals("primary", ignoreCase = true) ->
                Environment.getExternalStorageDirectory()?.canonicalFile
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                context.getSystemService(StorageManager::class.java)
                    ?.storageVolumes
                    ?.firstOrNull { it.uuid?.equals(volumeId, ignoreCase = true) == true }
                    ?.directory
            }
            else -> null
        } ?: return null
        val dir = if (relative.isEmpty()) volumeRoot else File(volumeRoot, relative)
        val canonical = runCatching { dir.canonicalFile }.getOrNull() ?: return null
        return canonical.takeIf { it.isDirectory && it.canRead() }?.path
    }
}
