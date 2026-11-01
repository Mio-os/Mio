package com.mine.minechat.core.workenv.probe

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
 * M6 全文件访问 / 目录树工具（只做系统事实查询，不存任何状态）。
 *
 * - API 30+：`MANAGE_EXTERNAL_STORAGE` 特殊应用权限（用户去系统设置手动开）；
 * - API 26–29：传统 `READ/WRITE_EXTERNAL_STORAGE` 运行时权限（Android 10 另需
 *   `android:requestLegacyExternalStorage="true"`，见 app manifest）。
 *
 * 授权状态**每次现查**：用户可在系统设置里随时撤销，不能缓存。
 */
object ExternalStorageAccess {

    /** 是否已拿到全文件访问。 */
    fun isGranted(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }

    /** 共享存储根（`/storage/emulated/0`）；不存在 = 跳过。 */
    fun sharedRoot(): File? = runCatching {
        Environment.getExternalStorageDirectory()?.canonicalFile
    }.getOrNull()

    /** 跳系统授权页：30+ 直达「所有文件访问」，26–29 退应用详情页。 */
    fun managementIntent(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // 应用级全文件访问页（带 package: data；ALL_FILES 列表页不接受 data，混用会 ActivityNotFound）
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            )
        } else {
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}"),
            )
        }

    /** API 26–29 需要动态申请的权限（30+ 返回空）。 */
    fun legacyPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            emptyArray()
        } else {
            arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            )
        }

    /**
     * SAF 树 URI → 真实路径；解析不出/不是目录 = null。
     * `primary:Download/foo` → `/storage/emulated/0/Download/foo`；非主卷在 API 30+ 用 StorageVolume。
     */
    fun resolveTreePath(context: Context, uri: Uri): String? {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
        val volumeId = docId.substringBefore(':', "")
        val relative = docId.substringAfter(':', "").trim('/')
        val volumeRoot = when {
            volumeId.isBlank() || volumeId.equals("primary", ignoreCase = true) -> sharedRoot()
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                val manager = context.getSystemService(StorageManager::class.java)
                manager?.storageVolumes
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
