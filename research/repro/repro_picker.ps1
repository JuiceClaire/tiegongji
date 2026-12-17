# ============================================================================
# 88铁公鸡「截图记账」闪退 复现/回归闸门（真机 release 包）
#
# 背景：v0.5.0 release 因 R8 剥掉 ai.onnxruntime JNI 反射目标，选图即 SIGABRT。
#       修复 = app/proguard-rules.pro 整包 keep ai.onnxruntime.**（2026-12-17）。
# 路径：记一笔 → 从相册选支付截图 → 系统相册选微信支付截图(00:18:44) → OCR
# 判定：RED = 进程死亡/crash buffer 出现本包崩溃；GREEN = 25s 存活且无新崩溃
# 前提：手机相册里有 2026-12-17 00:18:44 的微信支付截图（示例超市 ¥XX.XX）；
#       屏幕亮着、已解锁。换测试图改下面 $descPattern。
# 用法：powershell -NoProfile -ExecutionPolicy Bypass -File repro_picker.ps1
# ============================================================================
param([string]$Pkg = "com.tiegongji88", [int]$WaitSec = 25, [string]$descPattern = "12:18:44")
$adb = "C:\Users\86183\AppData\Local\Android\Sdk\platform-tools\adb.exe"
$out = "D:\SaveHub_Zcode\test2\research\repro"

function Dump-Ui {
    & $adb shell uiautomator dump /sdcard/tg_ui.xml 2>$null | Out-Null
    & $adb pull /sdcard/tg_ui.xml "$out\ui.xml" 2>$null | Out-Null
    try { return [xml]([System.IO.File]::ReadAllText("$out\ui.xml", [System.Text.Encoding]::UTF8)) } catch { return $null }
}
function Get-Center([string]$bounds) {
    if ($bounds -match '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') {
        $x1 = [int]$Matches[1]; $y1 = [int]$Matches[2]; $x2 = [int]$Matches[3]; $y2 = [int]$Matches[4]
        $cx = ($x1 + $x2) / 2; $cy = ($y1 + $y2) / 2
        return @($cx, $cy)
    }
    return $null
}
function Tap($pt) { & $adb shell input tap $pt[0] $pt[1] }
function Wait-Node([string]$xpath, [int]$timeoutSec = 15) {
    $deadline = (Get-Date).AddSeconds($timeoutSec)
    while ((Get-Date) -lt $deadline) {
        $xml = Dump-Ui
        if ($xml) {
            $n = $xml.SelectSingleNode($xpath)
            if ($n) { return $n }
        }
        Start-Sleep -Milliseconds 1500
    }
    return $null
}

& $adb shell am force-stop $Pkg
& $adb logcat -b crash -c 2>$null
& $adb shell "am start -n $Pkg/.MainActivity" | Out-Null

# 1) 等首页就绪，点底部「记一笔」tab（Compose 语义节点 bounds 为 0，用已验证坐标）
$homeNode = Wait-Node "//node[@text='本月支出']" 20
if (-not $homeNode) { Write-Output "VERDICT: RED (setup: 首页没起来)"; exit 2 }
Tap @(320, 2199)

# 2) 等「从相册选支付截图」按钮出现并点击
$btn = Wait-Node "//node[@text='从相册选支付截图']" 15
if (-not $btn) { Write-Output "VERDICT: RED (setup: 找不到选图按钮)"; exit 2 }
Tap (Get-Center $btn.bounds)

# 3) 相册里按 content-desc 找测试截图，找不到就上滑
$target = $null
for ($i = 0; $i -lt 4; $i++) {
    $node = Wait-Node "//node[contains(@content-desc,'$descPattern')]" 8
    if ($node) { $target = Get-Center $node.bounds; break }
    & $adb shell input swipe 540 1800 540 700 300
    Start-Sleep -Seconds 1
}
if (-not $target) { Write-Output "VERDICT: RED (setup: 相册里找不到测试截图)"; exit 2 }

$pidBefore = (& $adb shell pidof $Pkg).Trim()
Write-Output "pid before pick: $pidBefore"
Tap $target

# 4) 监测崩溃
$deadline = (Get-Date).AddSeconds($WaitSec)
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds 2
    $crash = & $adb logcat -b crash -d 2>$null | Select-String -Pattern "Cmdline: $Pkg|>>> $Pkg <<<"
    $alive = (& $adb shell pidof $Pkg)
    $alive = if ($alive) { $alive.Trim() } else { "" }
    if ($crash) {
        Write-Output "VERDICT: RED (native crash)"
        & $adb logcat -b crash -d 2>$null | Select-String -Pattern "Abort message|in call to|from ai\.|signal " | Select-Object -First 6 | ForEach-Object { $_.Line }
        exit 1
    }
    if (-not $alive -or $alive -ne $pidBefore) { Write-Output "VERDICT: RED (process died: '$pidBefore' -> '$alive')"; exit 1 }
}
Write-Output "VERDICT: GREEN (alive ${WaitSec}s after pick, pid $pidBefore)"
& $adb shell screencap -p /sdcard/tg_green.png
& $adb pull /sdcard/tg_green.png "$out\green_result.png" | Out-Null
& $adb shell rm /sdcard/tg_green.png
exit 0