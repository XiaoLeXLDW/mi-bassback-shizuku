# Dot-source this file to prepare an isolated Windows build.
$ErrorActionPreference = 'Stop'
$project = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$seedRoot = $env:BASSBACK_OFFLINE_SEED
$allowOnline = [bool]$Online
$env:GRADLE_USER_HOME = Join-Path $project '.gradle-user-home'
$env:ANDROID_USER_HOME = Join-Path $project '.local\home\.android'
$env:ANDROID_PREFS_ROOT = Join-Path $project '.local\home'
$env:TEMP = Join-Path $project '.local\tmp'
$env:TMP = $env:TEMP
$env:JAVA_TOOL_OPTIONS = "-XX:-UsePerfData " + '"-Duser.home=' + $env:ANDROID_PREFS_ROOT + '" "-Djava.io.tmpdir=' + $env:TEMP + '"'
New-Item -ItemType Directory -Force -Path $env:ANDROID_USER_HOME,$env:TEMP,$env:GRADLE_USER_HOME | Out-Null

$localAppDataJdk = if ($env:LOCALAPPDATA) { Join-Path $env:LOCALAPPDATA 'Programs\Microsoft\jdk-17' } else { $null }
$programFilesJdks = @()
if (Test-Path -LiteralPath 'C:\Program Files\Microsoft') {
    $programFilesJdks = @(Get-ChildItem -LiteralPath 'C:\Program Files\Microsoft' -Directory -Filter 'jdk-17*' -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending | ForEach-Object { $_.FullName })
}
$jdk = @($env:JAVA_HOME) + $programFilesJdks + @($localAppDataJdk) |
    Where-Object { $_ -and (Test-Path -LiteralPath "$_\bin\javac.exe") -and (Test-Path -LiteralPath "$_\release") -and
        (Select-String -LiteralPath "$_\release" -Pattern '^JAVA_VERSION="17[."]' -Quiet) } |
    Select-Object -First 1
if (!$jdk) { throw 'Set JAVA_HOME to JDK 17.' }
$env:JAVA_HOME = $jdk.TrimEnd('\')

function Test-BassBackSdk([string]$Path) {
    return ($Path -and (Test-Path -LiteralPath "$Path\platforms\android-35\android.jar") -and
        (Test-Path -LiteralPath "$Path\build-tools\35.0.0\aapt2.exe") -and
        (Test-Path -LiteralPath "$Path\build-tools\35.0.0\apksigner.bat"))
}
$defaultLocalSdk = if ($env:LOCALAPPDATA) { Join-Path $env:LOCALAPPDATA 'Android\Sdk' } else { $null }
$seedSdk = if ($seedRoot) { Join-Path $seedRoot '.tools\android-sdk' } else { $null }
$sourceSdk = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$project\.tools\android-sdk", "$project\.local\sdk-35", $seedSdk, $defaultLocalSdk) |
    Where-Object { Test-BassBackSdk $_ } | Select-Object -First 1
if (!$sourceSdk) { throw 'Missing Android SDK Platform 35 or Build Tools 35.0.0. Set ANDROID_HOME or place packages in .tools/android-sdk.' }
$sourceSdk = (Resolve-Path -LiteralPath $sourceSdk).Path

# Never point AGP's SDK metadata writer at another project. Reuse just these
# two installed packages without invoking sdkmanager or adb.
$sdk = $sourceSdk
if (!$sourceSdk.StartsWith("$project\", [StringComparison]::OrdinalIgnoreCase)) {
    $sdk = "$project\.local\sdk-35"
    if (!(Test-Path -LiteralPath "$sdk\source.txt") -or (Get-Content "$sdk\source.txt" -Raw).Trim() -ne $sourceSdk -or !(Test-BassBackSdk $sdk)) {
        foreach ($sub in @('platforms\android-35','build-tools\35.0.0')) {
            $parent = Split-Path -Parent "$sdk\$sub"
            New-Item -ItemType Directory -Force -Path $parent | Out-Null
            Copy-Item -LiteralPath "$sourceSdk\$sub" -Destination $parent -Recurse -Force
        }
        [IO.File]::WriteAllText("$sdk\source.txt", $sourceSdk)
    }
}
$env:ANDROID_HOME = $env:ANDROID_SDK_ROOT = $sdk
$properties = "# Local SDK packages" + [Environment]::NewLine + "sdk.dir=$($sdk.Replace('\','/'))" + [Environment]::NewLine
[IO.File]::WriteAllText("$project\local.properties", $properties)

# Copy Gradle's relocatable dependency cache when BASSBACK_OFFLINE_SEED is set.
# Do not reuse locks, daemon state, user init scripts, transforms, or signing keys.
if ($seedRoot) {
    $seed = Join-Path $seedRoot '.gradle-user-home'
    foreach ($sub in @('wrapper\dists\gradle-8.9-bin','caches\modules-2\files-2.1','caches\modules-2\metadata-2.106')) {
        $target = "$env:GRADLE_USER_HOME\$sub"
        if (!(Test-Path -LiteralPath $target) -and (Test-Path -LiteralPath "$seed\$sub")) {
            $parent = Split-Path -Parent $target
            New-Item -ItemType Directory -Force -Path $parent | Out-Null
            Copy-Item -LiteralPath "$seed\$sub" -Destination $parent -Recurse -Exclude '*.lck','*.lock'
        }
    }
}
if (!$allowOnline -and !(Test-Path "$env:GRADLE_USER_HOME\wrapper\dists\gradle-8.9-bin\*\gradle-8.9\lib\gradle-launcher-8.9.jar")) {
    throw 'Gradle 8.9 is missing from .gradle-user-home. Run .\scripts\build.ps1 -Online once (or set BASSBACK_OFFLINE_SEED) to populate the local cache.'
}
Write-Host "JDK $env:JAVA_HOME | SDK $sdk | Gradle cache $env:GRADLE_USER_HOME"
