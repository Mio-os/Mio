param(
    [string]$NdkRoot = "",
    [ValidateSet("release", "debug")]
    [string]$Profile = "release"
)

$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$coreRs = Join-Path $repoRoot "core-rs"
$outDir = Join-Path $repoRoot "platform\android\rustcore\src\main\jniLibs\arm64-v8a"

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
$env:CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS = "-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-z,common-page-size=16384"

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
Write-Host "[mio-android-so] 输出成功: $soDst ($sizeMb MB)"

if (Test-Path $readelf) {
    $loadLines = & $readelf -lW $soDst | Select-String "LOAD"
    Write-Host "[mio-android-so] ELF LOAD alignment check:"
    $loadLines | ForEach-Object { Write-Host "  $_" }
}
