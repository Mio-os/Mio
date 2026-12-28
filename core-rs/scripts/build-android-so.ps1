param(
    [string]$NdkRoot = "",
    [ValidateSet("release", "debug")]
    [string]$Profile = "release"
)

$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$coreRs = Join-Path $repoRoot "core-rs"
$outDir = Join-Path $repoRoot "android\platform\rustcore\src\main\jniLibs\arm64-v8a"

if (-not $NdkRoot) {
    $sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "D:\AndroidDev\AndroidSDK" }
    $ndkDir = Join-Path $sdk "ndk"
    $latest = Get-ChildItem $ndkDir -Directory | Sort-Object Name -Descending | Select-Object -First 1
    if (-not $latest) { throw "未找到 Android NDK：$ndkDir" }
    $NdkRoot = $latest.FullName
}

$binDir = Join-Path $NdkRoot "toolchains\llvm\prebuilt\windows-x86_64\bin"
$clang = Join-Path $binDir "aarch64-linux-android26-clang.cmd"
$ar = Join-Path $binDir "llvm-ar.exe"
$readelf = Join-Path $binDir "llvm-readelf.exe"

if (-not (Test-Path $clang)) { throw "未找到 NDK Clang：$clang" }
if (-not (Test-Path $ar)) { throw "未找到 NDK llvm-ar：$ar" }

Write-Host "[mio-android-so] NDK: $NdkRoot"
Write-Host "[mio-android-so] Target: aarch64-linux-android ($Profile)"

$env:CC_aarch64_linux_android = $clang
$env:AR_aarch64_linux_android = $ar
$env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = $clang
$env:CARGO_TARGET_AARCH64_LINUX_ANDROID_AR = $ar
$rustFlags = "-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-z,common-page-size=16384"
if ($Profile -eq "release") {
    # Release 已启用 panic = "abort"，显式关闭 Rust 与内嵌 C 库（SQLite / QuickJS）的异常展开表，消除 ~2.1 MB 废 .eh_frame
    $rustFlags += " -C force-unwind-tables=no"
    $env:CFLAGS_aarch64_linux_android = "-Oz -fno-asynchronous-unwind-tables -fno-unwind-tables"
}
$env:CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS = $rustFlags

# rquickjs-sys 未预打包 aarch64-linux-android.rs，但其 LP64 AArch64 C ABI 与 linux-gnu / linux-musl 完全一致；
# 若本机未装 libclang 走 bindgen，则校验 gnu==musl 后自动补齐 aarch64-linux-android.rs 绑定文件。
$cargoHome = if ($env:CARGO_HOME) { $env:CARGO_HOME } else { Join-Path $HOME ".cargo" }
$registrySrc = Join-Path $cargoHome "registry\src"
if (Test-Path $registrySrc) {
    Get-ChildItem -Path $registrySrc -Directory | ForEach-Object {
        Get-ChildItem -Path $_.FullName -Directory -Filter "rquickjs-sys-*" | ForEach-Object {
            $bDir = Join-Path $_.FullName "src\bindings"
            $dst = Join-Path $bDir "aarch64-linux-android.rs"
            $gnu = Join-Path $bDir "aarch64-unknown-linux-gnu.rs"
            $musl = Join-Path $bDir "aarch64-unknown-linux-musl.rs"
            if (-not (Test-Path $dst) -and (Test-Path $gnu) -and (Test-Path $musl)) {
                $h1 = (Get-FileHash $gnu -Algorithm SHA256).Hash
                $h2 = (Get-FileHash $musl -Algorithm SHA256).Hash
                if ($h1 -eq $h2) {
                    Copy-Item -Force $gnu $dst
                    Write-Host "[mio-android-so] Seeded LP64 AArch64 QuickJS binding: $dst"
                }
            }
        }
    }
}

$argsList = @("build", "--manifest-path", (Join-Path $coreRs "Cargo.toml"), "-p", "mio-ffi", "--target", "aarch64-linux-android")
if ($Profile -eq "release") { $argsList += "--release" }

& cargo @argsList
if ($LASTEXITCODE -ne 0) { throw "cargo build aarch64-linux-android 失败（exit=$LASTEXITCODE）" }

$targetDir = if ($env:CARGO_TARGET_DIR) { $env:CARGO_TARGET_DIR } else { Join-Path $coreRs "target" }
$soSrc = Join-Path $targetDir "aarch64-linux-android\$Profile\libmio_ffi.so"
if (-not (Test-Path $soSrc)) { throw "未找到编译产物：$soSrc" }

New-Item -ItemType Directory -Force -Path $outDir | Out-Null
$soDst = Join-Path $outDir "libmio_ffi.so"
Copy-Item -Force $soSrc $soDst

$sizeMb = [math]::Round((Get-Item $soDst).Length / 1MB, 2)
$gitRev = (& git -C $repoRoot rev-parse --short HEAD 2>$null)
if (-not $gitRev) { $gitRev = "unknown" }
$soSha = (Get-FileHash -LiteralPath $soDst -Algorithm SHA256).Hash
Write-Host "[mio-android-so] 输出成功: $soDst ($sizeMb MB, git=$($gitRev.Trim()), sha256=$($soSha.Substring(0,16)))"

if (Test-Path $readelf) {
    $loadLines = & $readelf -lW $soDst | Select-String "LOAD"
    Write-Host "[mio-android-so] ELF LOAD alignment check:"
    $badAlign = @()
    $loadLines | ForEach-Object {
        $txt = $_.Line
        Write-Host "  $txt"
        if ($txt -notmatch "0x4000\s*$") { $badAlign += $txt }
    }
    if ($badAlign.Count -gt 0) {
        throw "16KB ELF 对齐门禁失败！以下 LOAD 段不是 0x4000 对齐：`n$($badAlign -join "`n")"
    }
}
