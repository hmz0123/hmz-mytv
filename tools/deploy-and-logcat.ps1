<#
.SYNOPSIS
    mytv-android 一键流程：安装 dist\hmz-mytv-<版本>-debug.apk -> 冷启动主界面 -> 抓取 logcat。

.DESCRIPTION
    步骤：
      1. 校验 adb 通道（device 状态，非 unauthorized）
      2. 签名比对：拉取电视上现装 APK，与本地产物比较证书 SHA-256；
         不一致则直接中止（exit 2），绝不自动卸载或覆盖重装。
      3. adb install -r 覆盖安装
      4. force-stop 后 am start -W 冷启动，保证是真正的冷启动
      5. 等待 N 秒后抓取 logcat，落盘并输出摘要（FATAL / Exception / MediaCodec / 渲染焦点）

.NOTES
    安全边界：只执行 install -r / force-stop / am start / logcat，
    不改动电视上的系统设置，不卸载任何应用。
    日志默认落在 $env:TEMP\mytv-logs\，属于中间产物，不污染工程目录。

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File tools\deploy-and-logcat.ps1

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File tools\deploy-and-logcat.ps1 -WaitSeconds 45

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File tools\deploy-and-logcat.ps1 -CheckSignatureOnly   # 只比对签名，不安装
#>
[CmdletBinding()]
param(
    [string]$Device = "192.168.1.100:5555",  # 使用时通过 -Device 传入电视 IP:5555
    [string]$Apk = "",
    [string]$Adb = "",
    [string]$ApkSigner = "",
    [string]$Package = "top.yogiczy.mytv",
    [int]$WaitSeconds = 30,
    [string]$OutDir = "",
    [switch]$CheckSignatureOnly
)

$ErrorActionPreference = "Continue"

# ---------- 工具：统一输出 ----------
function Info($msg) { Write-Host "[INFO ] $msg" -ForegroundColor Cyan }
function Ok($msg)   { Write-Host "[ OK  ] $msg" -ForegroundColor Green }
function Warn($msg) { Write-Host "[WARN ] $msg" -ForegroundColor Yellow }
function Die($msg)  { Write-Host "[FAIL ] $msg" -ForegroundColor Red; exit 2 }

# ---------- 1. 解析 adb ----------
if (-not $Adb) {
    $candidates = @("D:\Android\Sdk\platform-tools\adb.exe", "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe")
    foreach ($c in $candidates) { if (Test-Path $c) { $Adb = $c; break } }
    if (-not $Adb) {
        $cmd = Get-Command adb -ErrorAction SilentlyContinue
        if ($cmd) { $Adb = $cmd.Source }
    }
}
if (-not $Adb -or -not (Test-Path $Adb)) { Die "找不到 adb，请用 -Adb 指定路径（如 D:\Android\Sdk\platform-tools\adb.exe）" }

# ---------- 2. 解析 APK ----------
# 与 Gradle 统一产物规范保持一致：dist\hmz-mytv-<版本>-debug.apk（取最新一份）
if (-not $Apk) {
    $distDir = Join-Path (Split-Path $PSScriptRoot -Parent) "dist"
    $latestDebug = Get-ChildItem $distDir -Filter "hmz-mytv-*-debug.apk" -ErrorAction SilentlyContinue |
                   Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if ($latestDebug) { $Apk = $latestDebug.FullName }
}
if (-not $Apk) { Die "找不到 APK：先执行 gradlew assembleDebug，产物统一位于 dist\hmz-mytv-<版本>-debug.apk" }
if (-not (Test-Path $Apk)) { Die "找不到 APK：$Apk" }
$Apk = (Resolve-Path $Apk).Path
$apkInfo = Get-Item $Apk
Info "APK      : $Apk"
Info ("APK 大小 : {0:N1} MB   构建时间: {1}" -f ($apkInfo.Length / 1MB), $apkInfo.LastWriteTime)

# ---------- 3. 解析 apksigner ----------
if (-not $ApkSigner) {
    $btRoot = "D:\Android\Sdk\build-tools"
    if (Test-Path $btRoot) {
        $latest = Get-ChildItem $btRoot -Directory |
                  Sort-Object { [version]($_.Name -replace '[^0-9\.].*$','') } -ErrorAction SilentlyContinue |
                  Select-Object -Last 1
        if ($latest) {
            $cand = Join-Path $latest.FullName "apksigner.bat"
            if (Test-Path $cand) { $ApkSigner = $cand }
        }
    }
}

# 取 APK 的签名证书 SHA-256（无 apksigner 时返回 $null）
function Get-CertSha256($path) {
    if (-not $ApkSigner -or -not (Test-Path $ApkSigner)) { return $null }
    $out = & $ApkSigner verify --print-certs $path 2>&1
    $line = $out | Select-String -Pattern "SHA-256 digest:\s*([0-9a-fA-F]+)" | Select-Object -First 1
    if ($line -and $line.Matches.Count -gt 0) { return $line.Matches[0].Groups[1].Value.ToLower() }
    return $null
}

# ---------- 4. 校验设备 ----------
& $Adb connect $Device | Out-Null
$devLine = (& $Adb devices | Select-String -Pattern ([regex]::Escape($Device)))
if (-not $devLine) { Die "adb devices 中找不到 $Device，请确认电视已开启网络调试且与本机同网段" }
if ($devLine -match "unauthorized") { Die "$Device 处于 unauthorized，请在电视上点「允许 USB 调试」后重试" }
if ($devLine -notmatch "\sdevice$") { Die "$Device 状态异常：$devLine" }
Ok "设备已连接：$Device"

# ---------- 5. 签名比对（关键安全闸门） ----------
$installedPath = (& $Adb -s $Device shell "pm path $Package" 2>&1) -join ""
$installedPath = ($installedPath -replace "package:", "").Trim()

$localCert = Get-CertSha256 $Apk
if (-not $localCert) { Warn "未找到 apksigner，跳过签名比对（无法提前发现 UPDATE_INCOMPATIBLE）" }

if ($installedPath) {
    Info "电视现装包：$installedPath"
    if ($localCert) {
        $tmpInstalled = Join-Path $env:TEMP ("mytv_installed_{0}.apk" -f (Get-Random))
        & $Adb -s $Device pull $installedPath $tmpInstalled 2>&1 | Out-Null
        $remoteCert = Get-CertSha256 $tmpInstalled
        Remove-Item $tmpInstalled -Force -ErrorAction SilentlyContinue
        if ($remoteCert) {
            Info "本地 APK 证书 SHA-256  : $localCert"
            Info "现装包证书 SHA-256      : $remoteCert"
            if ($localCert -ne $remoteCert) {
                Warn "签名不一致，安装会触发 INSTALL_FAILED_UPDATE_INCOMPATIBLE。"
                Warn "按约定不自动卸载。请人工确认后执行："
                Warn "  ""$Adb"" -s $Device uninstall $Package"
                Die "已中止，未做任何变更。"
            }
            Ok "签名一致，可安全覆盖安装（不会触发 UPDATE_INCOMPATIBLE）"
        } else {
            Warn "无法读取现装包证书，跳过比对"
        }
    }
} else {
    Info "电视上未安装 $Package，本次为首装"
}

if ($CheckSignatureOnly) { Ok "仅比对签名模式，结束（未安装、未启动）"; exit 0 }

# ---------- 6. 安装 ----------
Info "开始覆盖安装..."
$installOut = (& $Adb -s $Device install -r -d $Apk 2>&1) -join "`n"
if ($installOut -notmatch "Success") {
    Die "安装失败：`n$installOut"
}
Ok "安装成功"
$verName = (& $Adb -s $Device shell "dumpsys package $Package | grep versionName" 2>&1) -join ""
Info ("现装版本：" + ($verName -replace ".*versionName=", "").Trim())

# ---------- 7. 冷启动 ----------
$act = (& $Adb -s $Device shell "cmd package resolve-activity --brief -c android.intent.category.LAUNCHER $Package" 2>&1 | Select-Object -Last 1).Trim()
if (-not $act -or $act -notmatch "/") { Die "无法解析启动 Activity，请检查主 Activity 是否导出 LAUNCHER" }
Info "启动 Activity：$act"

& $Adb -s $Device logcat -c 2>&1 | Out-Null          # 清空 logcat
& $Adb -s $Device shell am force-stop $Package 2>&1 | Out-Null   # 确保冷启动
Start-Sleep -Seconds 2
$startOut = (& $Adb -s $Device shell am start -W -n $act 2>&1) -join "`n"
Write-Host $startOut
if ($startOut -match "LaunchState: COLD") { Ok "确认为冷启动" } else { Warn "LaunchState 非 COLD（可能仍是热启动）" }

# ---------- 8. 等待 + 抓日志 ----------
Info "等待 $WaitSeconds 秒采集运行日志..."
Start-Sleep -Seconds $WaitSeconds

if (-not $OutDir) { $OutDir = Join-Path $env:TEMP "mytv-logs" }
if (-not (Test-Path $OutDir)) { New-Item -ItemType Directory -Path $OutDir -Force | Out-Null }
$stamp   = Get-Date -Format "yyyyMMdd-HHmmss"
$logFile = Join-Path $OutDir "logcat-$stamp.txt"
$pidStr  = ((& $Adb -s $Device shell "pidof $Package" 2>&1) -join "").Trim()
& $Adb -s $Device logcat -d -v threadtime 2>&1 | Out-File -FilePath $logFile -Encoding UTF8
Ok "进程 PID：$(if($pidStr){$pidStr}else{'（未运行，疑似已退出！）'})"
Ok "日志已保存：$logFile"

# ---------- 9. 摘要分析 ----------
$lines = Get-Content $logFile
Write-Host "`n===== 日志摘要（共 $($lines.Count) 行）=====" -ForegroundColor White

$fatal = $lines | Select-String -Pattern "FATAL EXCEPTION|ANR in $([regex]::Escape($Package))|Process: $([regex]::Escape($Package)), PID"
if ($fatal) { Write-Host "[崩溃] 发现 $($fatal.Count) 条 FATAL/ANR：" -ForegroundColor Red; $fatal | Select-Object -First 20 | ForEach-Object { "  " + $_.Line } }
else { Write-Host "[崩溃] 无 FATAL / ANR" -ForegroundColor Green }

$appErr = $lines | Select-String -Pattern "\s\d+\s+[EW]\s+(AndroidRuntime|System\.err)"
if ($appErr) { Write-Host "[异常] $($appErr.Count) 条:" -ForegroundColor Yellow; $appErr | Select-Object -First 15 | ForEach-Object { "  " + $_.Line } }

$codec = $lines | Select-String -Pattern "MediaCodec|CCodec|ACodec|OMX|c2\.android"
if ($codec) { Write-Host "[解码] $($codec.Count) 条 MediaCodec 相关：" -ForegroundColor Yellow; $codec | Select-Object -First 15 | ForEach-Object { "  " + $_.Line } }
else { Write-Host "[解码] 无 MediaCodec 日志（未进入播放）" -ForegroundColor Green }

$ui = $lines | Select-String -Pattern "Skipped \d+ frames|Davey!|Slow dispatch|Slow delivery|focus.*(error|Error)|Unable to start activity"
if ($ui) { Write-Host "[渲染/焦点] $($ui.Count) 条：" -ForegroundColor Yellow; $ui | Select-Object -First 15 | ForEach-Object { "  " + $_.Line } }
else { Write-Host "[渲染/焦点] 无异常" -ForegroundColor Green }
