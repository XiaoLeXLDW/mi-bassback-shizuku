param(
    [ValidateSet('Debug', 'Release')][string]$Variant = 'Debug',
    [switch]$LocalReleaseSigning,
    [switch]$Online,
    [string]$IconKit = ''
)

$ErrorActionPreference = 'Stop'
$Variant = if ($Variant -eq 'Release') { 'Release' } else { 'Debug' }
$lower = $Variant.ToLowerInvariant()
$signingNames = @('BASSBACK_KEYSTORE','BASSBACK_STORE_PASSWORD','BASSBACK_KEY_ALIAS','BASSBACK_KEY_PASSWORD')
$provided = @($signingNames | Where-Object { $null -ne [Environment]::GetEnvironmentVariable($_) })
$complete = @($provided | Where-Object { ![string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($_)) })
if ($provided.Count -and $complete.Count -ne 4) {
    throw 'Supply all four BASSBACK signing variables or unset all four.'
}
if ($LocalReleaseSigning -and ($Variant -ne 'Release' -or $provided.Count)) {
    throw 'LocalReleaseSigning requires Release without external signing variables.'
}
$signedRelease = $Variant -eq 'Release' -and ($LocalReleaseSigning -or $complete.Count -eq 4)

function Invoke-BassBackBuild {
    . (Join-Path $PSScriptRoot 'prepare-build.ps1')
    if (![string]::IsNullOrWhiteSpace($IconKit)) {
        & "$PSScriptRoot\verify-repository.ps1" -IconKit $IconKit
    } else {
        & "$PSScriptRoot\verify-repository.ps1"
    }
    if ($LocalReleaseSigning) { & "$PSScriptRoot\local-release-signing.ps1" }
    $gradleArgs = @('-p', $project, '--no-daemon', '--console=plain')
    if (!$Online) { $gradleArgs += '--offline' }
    $gradleArgs += @(":app:test${Variant}UnitTest", ":app:lint$Variant", ":app:assemble$Variant")
    & "$project\gradlew.bat" @gradleArgs
    if ($LASTEXITCODE -ne 0) { throw "Gradle failed with exit $LASTEXITCODE" }

    $build = "$project\app\build"
    foreach ($task in @("test${Variant}UnitTest", 'testStellarLifecycle')) {
        $total = 0
        foreach ($file in Get-ChildItem -LiteralPath "$build\test-results\$task" -File -Filter 'TEST-*.xml') {
            [xml]$result = Get-Content -LiteralPath $file.FullName -Raw -Encoding UTF8
            $suite = $result.testsuite
            if ([int]$suite.failures + [int]$suite.errors + [int]$suite.skipped -ne 0) { throw "Nonpassing suite $($suite.name)" }
            $total += [int]$suite.tests
        }
        if (!$total) { throw "No tests executed in $task" }
        Write-Host "$task passed $total tests."
    }
    [xml]$report = Get-Content -LiteralPath "$build\reports\lint-results-$lower.xml" -Raw -Encoding UTF8
    if ($report.SelectNodes("//issue[@severity='Error' or @severity='Fatal']").Count) { throw 'Lint errors found.' }
    Write-Host "Lint $Variant passed with $($report.SelectNodes("//issue[@severity='Warning']").Count) warnings."

    $apkDir = "$build\outputs\apk\$lower"
    $output = Get-Content -Raw -LiteralPath "$apkDir\output-metadata.json" | ConvertFrom-Json
    if ($output.elements.Count -ne 1 -or $output.applicationId -ne 'moe.xldw.bassback') { throw 'Unexpected APK metadata.' }
    $apk = Join-Path $apkDir $output.elements[0].outputFile
    $tools = "$sdk\build-tools\35.0.0"
    $badging = (& "$tools\aapt2.exe" dump badging $apk) -join "`n"
    if ($LASTEXITCODE -or $badging -notmatch "package: name='moe\.xldw\.bassback' versionCode='2' versionName='1\.0\.0'" -or
        $badging -notmatch "minSdkVersion:'29'" -or $badging -notmatch "targetSdkVersion:'35'" -or
        $badging -notmatch "compileSdkVersion='35'") { throw 'APK version, package or SDK mismatch.' }
    $tree = (& "$tools\aapt2.exe" dump xmltree $apk --file AndroidManifest.xml) -join "`n"
    if ($LASTEXITCODE) { throw 'Unable to inspect the packaged AndroidManifest.xml.' }
    if ($Variant -eq 'Release') {
        if ($badging -match 'application-debuggable' -or
            $tree -match 'android:debuggable(?:\(0x[0-9a-f]+\))?=(?!false\b|0x0+\b)') {
            throw 'Release APK is debuggable.'
        }
        Write-Host 'Release debuggable=false.'
    }
    $permissionDump = @(& "$tools\aapt2.exe" dump permissions $apk)
    if ($LASTEXITCODE) { throw 'Unable to inspect APK permissions.' }
    & "$PSScriptRoot\verify-apk-permissions.ps1" -PermissionDump $permissionDump -ManifestTree $tree
    foreach ($name in @('moe.xldw.bassback.stellar.NativeStellarProvider','rikka.shizuku.ShizukuProvider',
            'moe.xldw.bassback.BassBackTileService','moe.xldw.bassback.MainActivity',
            'android.permission.BIND_QUICK_SETTINGS_TILE','moe.shizuku.client.V3_SUPPORT','roro.stellar.permissions',
            'roro.stellar.manager','moe.shizuku.privileged.api','android.intent.category.LAUNCHER')) {
        if (!$tree.Contains($name)) { throw "Missing manifest entry $name" }
    }
    & "$PSScriptRoot\verify-payload.ps1" -Apk $apk -BuildTools $tools -WorkDir "$build\verification\$lower"
    $signing = if ($Variant -eq 'Debug' -or $signedRelease) { 'signed' } else { 'unsigned' }
    # Windows PowerShell 5.1 treats redirected stderr (including the JVM's
    # JAVA_TOOL_OPTIONS banner) as errors. Check apksigner's exit code and text below.
    $previousPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        # Include API 24-27 in the signature check so v2 is verified even when v3 is present.
        $verifyArgs = @('verify','--verbose','--print-certs')
        if ($signedRelease) { $verifyArgs += @('--min-sdk-version','24') }
        $signature = (& "$env:JAVA_HOME\bin\java.exe" -jar "$tools\lib\apksigner.jar" @verifyArgs $apk 2>&1 |
            ForEach-Object { $_.ToString() }) -join "`n"
        $verifyCode = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $previousPreference
    }
    if ($signing -eq 'unsigned') {
        if (!$verifyCode -or $signature -notmatch 'Missing META-INF/MANIFEST.MF|No signatures|No JAR signatures') {
            throw "Expected unsigned release. $signature"
        }
        Write-Host 'Confirmed unsigned Release.'
    } else {
        if ($verifyCode -or $signature -notmatch 'Verified using v2 scheme .*: true' -or
            ($signedRelease -and $signature -notmatch 'Verified using v3 scheme .*: true')) {
            throw "Invalid $Variant signature. $signature"
        }
        $signature -split '\r?\n' | Where-Object { $_ -match '^Verified using v[23] scheme|^Signer #1 certificate SHA-256 digest:' } |
            ForEach-Object { Write-Host $_ }
    }
    & "$tools\zipalign.exe" -c 4 $apk
    if ($LASTEXITCODE) { throw 'APK is not zip-aligned.' }
    Write-Host 'zipalign -c 4 passed.'

    $dist = Join-Path $project 'dist'
    New-Item -ItemType Directory -Force -Path $dist | Out-Null
    $name = "BassBack-1.0.0-$lower-$signing.apk"
    $target = Join-Path $dist $name
    Copy-Item -LiteralPath $apk -Destination $target -Force
    $hash = (Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash.ToLowerInvariant()
    if ((Get-FileHash -LiteralPath $apk).Hash -ne $hash) { throw 'APK copy hash mismatch.' }
    Set-Content -LiteralPath "$target.sha256" -Value "$hash  $name" -Encoding ascii
    Write-Host "$target ($((Get-Item -LiteralPath $target).Length) bytes) SHA-256 $hash"
}

$before = @{}
foreach ($key in @('JAVA_HOME','JAVA_TOOL_OPTIONS','ANDROID_HOME','ANDROID_SDK_ROOT','ANDROID_USER_HOME',
                   'ANDROID_PREFS_ROOT','GRADLE_USER_HOME','TEMP','TMP') + $signingNames) {
    $before[$key] = [Environment]::GetEnvironmentVariable($key)
}
try {
    Invoke-BassBackBuild
} finally {
    foreach ($key in $before.Keys) { [Environment]::SetEnvironmentVariable($key, $before[$key]) }
}
