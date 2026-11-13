package com.mine.minechat.core.domain.attachment.filekind

// 扩展名表（判定层第 2 层）：魔数未命中时的归类权威，也是预算估算的唯一无 IO 判据。
// 单一权威源——导入甄别 / 应用内库路由 / workenv 可读错误 / 预算计额全吃这一张表；
// 未知后缀一律回落内容扫描（FileClassifier 第 3 层），绝不瞎猜。
// ⚠ .ts 归 Text（TypeScript 优先；真 MPEG-TS 走 0x47 三点魔数）；.svg 归 Text（XML 源码，
// 模型读源码比被 vision 通道静默丢掉有用）；.svgz 是 gzip 容器归 Archive。
object ExtensionTable {

    private val all: Map<String, FileKind> = buildMap {
        putAll(MEDIA_ENTRY)
        putAll(TEXT_ENTRY)
        putAll(OTHER_ENTRY)
    }

    // 文件名（可含路径）→ 型；无后缀/未知后缀返回 null（交内容扫描）
    fun kindOf(fileName: String): FileKind? {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return if (ext.isEmpty()) null else all[ext]
    }
}

// 图片 / 视频 / 音频（媒体族）
private val MEDIA_ENTRY: Map<String, FileKind> = mapOf(
    "jpg" to FileKind.Image, "jpeg" to FileKind.Image, "jpe" to FileKind.Image,
    "jfif" to FileKind.Image, "png" to FileKind.Image, "apng" to FileKind.Image,
    "gif" to FileKind.Image, "webp" to FileKind.Image, "heic" to FileKind.Image,
    "heif" to FileKind.Image, "hif" to FileKind.Image, "avif" to FileKind.Image,
    "bmp" to FileKind.Image, "dib" to FileKind.Image, "tif" to FileKind.Image,
    "tiff" to FileKind.Image, "ico" to FileKind.Image, "icns" to FileKind.Image,
    "psd" to FileKind.Image, "dds" to FileKind.Image,
    "mp4" to FileKind.Video, "m4v" to FileKind.Video, "mov" to FileKind.Video,
    "webm" to FileKind.Video, "mkv" to FileKind.Video, "avi" to FileKind.Video,
    "flv" to FileKind.Video, "f4v" to FileKind.Video, "3gp" to FileKind.Video,
    "3g2" to FileKind.Video, "mpg" to FileKind.Video, "mpeg" to FileKind.Video,
    "mpe" to FileKind.Video, "m1v" to FileKind.Video, "m2v" to FileKind.Video,
    "mts" to FileKind.Video, "m2ts" to FileKind.Video, "wmv" to FileKind.Video,
    "asf" to FileKind.Video, "rm" to FileKind.Video, "rmvb" to FileKind.Video,
    "ogv" to FileKind.Video, "divx" to FileKind.Video,
    "mp3" to FileKind.Audio, "wav" to FileKind.Audio, "wave" to FileKind.Audio,
    "flac" to FileKind.Audio, "ogg" to FileKind.Audio, "oga" to FileKind.Audio,
    "opus" to FileKind.Audio, "m4a" to FileKind.Audio, "m4b" to FileKind.Audio,
    "aac" to FileKind.Audio, "wma" to FileKind.Audio, "aiff" to FileKind.Audio,
    "aif" to FileKind.Audio, "aifc" to FileKind.Audio, "au" to FileKind.Audio,
    "amr" to FileKind.Audio, "mid" to FileKind.Audio, "midi" to FileKind.Audio,
    "mka" to FileKind.Audio,
)

// PDF / 办公文档 / 压缩包 / 二进制（含字体、模型权重、可执行）
private val OTHER_ENTRY: Map<String, FileKind> = mapOf(
    "pdf" to FileKind.Pdf,
    "doc" to FileKind.Office, "docx" to FileKind.Office, "xls" to FileKind.Office,
    "xlsx" to FileKind.Office, "xlsm" to FileKind.Office, "ppt" to FileKind.Office,
    "pptx" to FileKind.Office, "odt" to FileKind.Office, "ods" to FileKind.Office,
    "odp" to FileKind.Office, "rtf" to FileKind.Office, "epub" to FileKind.Office,
    "wps" to FileKind.Office,
    "zip" to FileKind.Archive, "7z" to FileKind.Archive, "tar" to FileKind.Archive,
    "gz" to FileKind.Archive, "tgz" to FileKind.Archive, "bz2" to FileKind.Archive,
    "xz" to FileKind.Archive, "rar" to FileKind.Archive, "zst" to FileKind.Archive,
    "lz4" to FileKind.Archive, "br" to FileKind.Archive, "iso" to FileKind.Archive,
    "cab" to FileKind.Archive, "deb" to FileKind.Archive, "rpm" to FileKind.Archive,
    "svgz" to FileKind.Archive,
    "apk" to FileKind.Binary, "jar" to FileKind.Binary, "dex" to FileKind.Binary,
    "exe" to FileKind.Binary, "dll" to FileKind.Binary, "so" to FileKind.Binary,
    "dylib" to FileKind.Binary, "bin" to FileKind.Binary, "dat" to FileKind.Binary,
    "class" to FileKind.Binary, "obj" to FileKind.Binary, "lib" to FileKind.Binary,
    "ttf" to FileKind.Binary, "otf" to FileKind.Binary, "woff" to FileKind.Binary,
    "woff2" to FileKind.Binary, "eot" to FileKind.Binary, "db" to FileKind.Binary,
    "sqlite" to FileKind.Binary, "sqlite3" to FileKind.Binary,
    "gguf" to FileKind.Binary, "safetensors" to FileKind.Binary, "onnx" to FileKind.Binary,
    "tflite" to FileKind.Binary, "pt" to FileKind.Binary, "wasm" to FileKind.Binary,
)
