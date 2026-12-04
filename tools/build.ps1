# Muse 聊天背景图替换 —— 手动构建脚本
# 用法：
#   powershell -ExecutionPolicy Bypass -File tools/build.ps1

$ErrorActionPreference = "Stop"

# ---- 配置 ----
$ANDROID = "$env:LOCALAPPDATA\Android\Sdk"
$BT      = "$ANDROID\build-tools\35.0.0"
$PLAT    = "$ANDROID\platforms\android-35\android.jar"
$ROOT    = Split-Path -Parent $PSScriptRoot
$APP     = Join-Path $ROOT "app"
$OUT     = Join-Path $APP "release"
$WORK    = Join-Path $ROOT "build-tmp"
$VERSION = "v16"

# Xposed API（从阿里云镜像下载）
$XP_URL = "https://maven.aliyun.com/repository/public/de/robv/android/xposed/api/82/api-82.jar"

Write-Host "=== Muse 背景图构建 ===" -ForegroundColor Cyan

# ---- 1. 准备环境 ----
if (-not (Test-Path $PLAT)) { throw "找不到 Android SDK: $PLAT" }
if (-not (Test-Path $BT))   { throw "找不到 build-tools: $BT" }

New-Item -ItemType Directory -Force -Path $WORK, $OUT | Out-Null

$xpJar = Join-Path $WORK "xposed-api-82.jar"
if (-not (Test-Path $xpJar)) {
    Write-Host "[1/6] 下载 Xposed API..." -ForegroundColor Yellow
    $env:PYTHONIOENCODING = "utf-8"
    python -c @"
import urllib.request
req = urllib.request.Request('$XP_URL', headers={'User-Agent':'Mozilla/5.0'})
with urllib.request.urlopen(req, timeout=60) as r:
    open(r'$xpJar','wb').write(r.read())
print('下载完成')
"@
} else {
    Write-Host "[1/6] Xposed API 已存在" -ForegroundColor Green
}

# ---- 2. 编译 Java ----
Write-Host "[2/6] 编译 Java..." -ForegroundColor Yellow
$classes = Join-Path $WORK "classes"
Remove-Item $classes -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $classes | Out-Null

$srcs = Get-ChildItem (Join-Path $APP "src\main\java") -Recurse -Filter "*.java" |
        ForEach-Object { $_.FullName }
Write-Host "      源文件: $($srcs.Count) 个"

javac -nowarn -source 8 -target 8 -encoding UTF-8 `
      -bootclasspath $PLAT -classpath $xpJar -d $classes @($srcs)
if ($LASTEXITCODE -ne 0) { throw "Java 编译失败" }

$cls = Get-ChildItem $classes -Recurse -Filter "*.class"
Write-Host "      生成 class: $($cls.Count) 个" -ForegroundColor Green

# ---- 3. 转 dex ----
Write-Host "[3/6] 转换 dex..." -ForegroundColor Yellow
$dex = Join-Path $WORK "classes.dex"
Remove-Item $dex -Force -ErrorAction SilentlyContinue
& "$BT\d8.bat" --output $WORK --lib $PLAT --lib $xpJar --min-api 29 `
               @($cls.FullName) | Out-Null
if (-not (Test-Path $dex)) { throw "dex 生成失败" }

# ---- 4. 编译资源 + 链接 ----
Write-Host "[4/6] 打包资源..." -ForegroundColor Yellow
$resZip = Join-Path $WORK "res.zip"
$baseApk = Join-Path $WORK "base.apk"
Remove-Item $resZip, $baseApk -Force -ErrorAction SilentlyContinue

& "$BT\aapt2.exe" compile --dir (Join-Path $APP "src\main\res") -o $resZip | Out-Null
& "$BT\aapt2.exe" link -o $baseApk `
    --manifest (Join-Path $APP "src\main\AndroidManifest.xml") `
    -I $PLAT $resZip --auto-add-overlay | Out-Null
if (-not (Test-Path $baseApk)) { throw "资源链接失败" }

# ---- 5. 合并 dex + assets ----
Write-Host "[5/6] 合并 dex 与 assets..." -ForegroundColor Yellow
$stage = Join-Path $WORK "stage"
Remove-Item $stage -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path "$stage\assets" | Out-Null

Copy-Item $baseApk (Join-Path $stage "mod.apk")
Copy-Item $dex    (Join-Path $stage "classes.dex")
Copy-Item (Join-Path $APP "src\main\assets\xposed_init") (Join-Path $stage "assets\")

Push-Location $stage
& "$BT\aapt.exe" add mod.apk classes.dex | Out-Null
& "$BT\aapt.exe" add mod.apk assets/xposed_init | Out-Null
Pop-Location

$unsigned = Join-Path $WORK "unsigned.apk"
Copy-Item (Join-Path $stage "mod.apk") $unsigned -Force

# ---- 6. 对齐 + 签名 ----
Write-Host "[6/6] 对齐并签名..." -ForegroundColor Yellow
$aligned = Join-Path $WORK "aligned.apk"
$ks = "$env:USERPROFILE\.android\debug.keystore"

& "$BT\zipalign.exe" -f 4 $unsigned $aligned | Out-Null

if (-not (Test-Path $ks)) {
    Write-Host "      生成调试 keystore..." -ForegroundColor Yellow
    keytool -genkeypair -v -keystore $ks -storepass android -keypass android `
            -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 `
            -dname "CN=Android Debug,O=Android,C=US" | Out-Null
}

$final = Join-Path $OUT "MuseBgReplacer-$VERSION.apk"
& "$BT\apksigner.bat" sign --ks $ks --ks-pass pass:android --key-pass pass:android `
    --ks-key-alias androiddebugkey --out $final $aligned | Out-Null

if (-not (Test-Path $final)) { throw "签名失败" }

# ---- 完成 ----
$size = [math]::Round((Get-Item $final).Length / 1KB, 1)
Write-Host ""
Write-Host "=== 构建成功 ===" -ForegroundColor Green
Write-Host "APK: $final" -ForegroundColor White
Write-Host "大小: $size KB" -ForegroundColor White
Write-Host ""
Write-Host ""
Write-Host "安装命令：" -ForegroundColor Gray
Write-Host "  adb install -r `"$final`"" -ForegroundColor Gray
