param([string]$IconKit = '')
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$main = [IO.Path]::Combine($root, 'app', 'src', 'main')

function Assert-BassBackSourcePath([string]$RelativePath) {
    if ($RelativePath -match '\.(jks|keystore|p12|pfx|key)$|(^|/)(key|[^/]*(signing|keystore|release)[^/]*)\.properties$') {
        throw "Signing material in source: $RelativePath"
    }
    if ($RelativePath -match '\.properties$') {
        $path = [IO.Path]::Combine($root, ($RelativePath -replace '/', [IO.Path]::DirectorySeparatorChar))
        if ((Test-Path -LiteralPath $path -PathType Leaf) -and
            (Select-String -LiteralPath $path -Quiet -Pattern '^\s*[\w.-]*(store[._-]?password|key[._-]?password|key[._-]?alias|store[._-]?file|keystore|private[._-]?key)\s*[:=]')) {
            throw "Signing configuration in source: $RelativePath"
        }
    }
}

$secretPatterns = @(
    '-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----',
    '\bgh[pousr]_[A-Za-z0-9]{30,}\b',
    '\bgithub_pat_[A-Za-z0-9_]{40,}\b',
    '\bAKIA[0-9A-Z]{16}\b'
)
$textExtensions = @('.md', '.txt', '.java', '.aidl', '.xml', '.gradle', '.properties', '.ps1', '.yml', '.yaml', '.json')

function Assert-BassBackFileContent([IO.FileInfo]$Item, [string]$RelativePath) {
    if ($Item.Length -gt 2MB) { throw "Unexpected large source file: $RelativePath" }
    if ($Item.Extension -notin $textExtensions) { return }
    $body = [IO.File]::ReadAllText($Item.FullName)
    foreach ($pattern in $secretPatterns) {
        if ($body -match $pattern) { throw "Possible credential in $RelativePath" }
    }
    if ($Item.Extension -eq '.ps1') {
        $parseErrors = $null
        [void][Management.Automation.Language.Parser]::ParseFile($Item.FullName, [ref]$null, [ref]$parseErrors)
        if ($parseErrors) {
            throw "PowerShell parse error in ${RelativePath}: $($parseErrors[0].Message)"
        }
    }
    if ($Item.Extension -eq '.md') {
        $withoutCode = [regex]::Replace($body, '(?ms)^```.*?^```[^\r\n]*', '')
        foreach ($link in [regex]::Matches($withoutCode, '\]\(([^)\s]+)(?:\s+"[^"]*")?\)')) {
            $target = $link.Groups[1].Value.Trim('<', '>')
            if ($target -match '^(?:[a-zA-Z][a-zA-Z0-9+.-]*:|#|/)') { continue }
            $target = [Uri]::UnescapeDataString(($target -split '[#?]', 2)[0])
            if ($target) {
                $resolved = Join-Path $Item.DirectoryName ($target -replace '/', [IO.Path]::DirectorySeparatorChar)
                if (!(Test-Path -LiteralPath $resolved)) {
                    throw "Broken local link in ${RelativePath}: $target"
                }
            }
        }
    }
}

function Assert-BassBackSources([string]$Folder) {
    foreach ($item in Get-ChildItem -LiteralPath $Folder -Force) {
        $rel = $item.FullName.Substring($root.Length + 1).Replace('\','/')
        if ($rel -in @('.git','.gradle','.gradle-user-home','.tools','.local','.idea','build','app/build','dist')) { continue }
        if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Unexpected source link $rel" }
        if ($item.PSIsContainer) { Assert-BassBackSources $item.FullName }
        else {
            Assert-BassBackSourcePath $rel
            Assert-BassBackFileContent ([IO.FileInfo]$item) $rel
        }
    }
}

# Source archives have no Git index. Also check forced additions when Git is present.
$ignore = Get-Content -LiteralPath (Join-Path $root '.gitignore')
foreach ($rule in @('.local/','*.jks','*.keystore','*release*.properties','*signing*.properties')) {
    if ($ignore -cnotcontains $rule) { throw "Missing signing exclusion $rule" }
}
Assert-BassBackSources $root
$gitDir = Join-Path $root '.git'
if (Test-Path -LiteralPath $gitDir) {
    $tracked = & git -C $root -c core.quotepath=false ls-files --cached
    if ($LASTEXITCODE) { throw 'Cannot inspect the Git index.' }
    foreach ($path in $tracked) {
        if ($path -match '^\.local/signing/') { throw 'Local signing directory must never be tracked.' }
        if ($path -match '^(dist|\.local|\.gradle|\.gradle-user-home|\.tools)/|(^|/)local\.properties$') {
            throw "Ignored local path tracked in Git index: $path"
        }
        Assert-BassBackSourcePath $path
    }
}
Write-Host 'Signing files, local links, and script syntax verified.'

$wrapperJar = [IO.Path]::Combine($root, 'gradle', 'wrapper', 'gradle-wrapper.jar')
if (!(Test-Path -LiteralPath $wrapperJar -PathType Leaf) -or
    (Get-FileHash -LiteralPath $wrapperJar -Algorithm SHA256).Hash.ToLowerInvariant() -ne '498495120a03b9a6ab5d155f5de3c8f0d986a449153702fb80fc80e134484f17') {
    throw 'Gradle 8.9 Wrapper JAR is missing or checksum mismatched.'
}
$wrapperProps = Get-Content -LiteralPath ([IO.Path]::Combine($root, 'gradle', 'wrapper', 'gradle-wrapper.properties')) -Raw
if ($wrapperProps -notmatch 'distributionSha256Sum=d725d707bfabd4dfdc958c624003b3c80accc03f7037b5122c4b1d0ef15cecab') {
    throw 'Gradle 8.9 distribution SHA-256 checksum missing or changed.'
}
Write-Host 'Gradle 8.9 Wrapper checksums verified.'

function Assert-BassBackTree([string]$Tree, [string]$Baseline) {
    $folder = (Resolve-Path -LiteralPath $Tree).Path.TrimEnd('\','/')
    $expected = @(Get-Content -Encoding UTF8 -LiteralPath (Join-Path $PSScriptRoot "$Baseline.sha256") | Where-Object { $_ -ne '' })
    $actual = @(Get-ChildItem -LiteralPath $folder -Recurse -Force | ForEach-Object {
        $rel = $_.FullName.Substring($folder.Length + 1).Replace('\','/')
        if ($_.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Unexpected link $rel" }
        if ($_.PSIsContainer) { "DIR  $rel/" }
        else { "$((Get-FileHash -Algorithm SHA256 -LiteralPath $_.FullName).Hash.ToUpperInvariant())  $rel" }
    })
    $differences = Compare-Object -ReferenceObject $expected -DifferenceObject $actual -CaseSensitive
    if ($differences) { throw "Content changed in $folder -- $($differences | Out-String)" }
    Write-Host "$Baseline unchanged ($($actual.Count) files and directories)."
}

foreach ($file in Get-ChildItem -LiteralPath ([IO.Path]::Combine($root, 'app', 'src')) -Recurse -File -Filter AndroidManifest.xml) {
    [xml]$doc = Get-Content -LiteralPath $file.FullName -Encoding UTF8 -Raw
    if ($doc.SelectNodes("//*[starts-with(local-name(), 'uses-permission')]").Count -ne 0) {
        throw "Permission request in $($file.FullName)"
    }
}
[xml]$manifest = Get-Content -LiteralPath (Join-Path $main 'AndroidManifest.xml') -Encoding UTF8 -Raw
$ns = 'http://schemas.android.com/apk/res/android'
$app = $manifest.manifest.application
if ($app.GetAttribute('icon', $ns) -ne '@mipmap/ic_launcher' -or
    $app.GetAttribute('roundIcon', $ns) -ne '@mipmap/ic_launcher_round' -or
    $app.GetAttribute('localeConfig', $ns) -ne '@xml/locales_config') {
    throw 'Incorrect app icon or locale declarations.'
}
Write-Host 'Source manifest permission requests = 0.'
Assert-BassBackTree (Join-Path $root 'branding') 'branding'

$resolvedKit = $null
if ($PSBoundParameters.ContainsKey('IconKit') -and ![string]::IsNullOrWhiteSpace($IconKit)) {
    if (!(Test-Path -LiteralPath $IconKit -PathType Container)) {
        throw "Specified IconKit directory not found: $IconKit"
    }
    $resolvedKit = $IconKit
} elseif (![string]::IsNullOrWhiteSpace($env:MOE_ICON_KIT)) {
    if (!(Test-Path -LiteralPath $env:MOE_ICON_KIT -PathType Container)) {
        throw "MOE_ICON_KIT directory not found: $env:MOE_ICON_KIT"
    }
    $resolvedKit = $env:MOE_ICON_KIT
} else {
    $siblingKit = Join-Path (Split-Path -Parent $root) 'moe-icon-kit'
    if (Test-Path -LiteralPath $siblingKit -PathType Container) {
        $resolvedKit = $siblingKit
    }
}
if ($resolvedKit) {
    Assert-BassBackTree $resolvedKit 'moe-icon-kit'
} else {
    Write-Host 'External moe-icon-kit not present; verified locked in-repo branding baseline.'
}

$source = [IO.Path]::Combine($root, 'branding', 'generated', 'android-res')
$resRoot = Join-Path $main 'res'
$files = @(Get-ChildItem -LiteralPath $source -File -Recurse)
if ($files.Count -eq 0) { throw 'No approved icons.' }
foreach ($file in $files) {
    $rel = $file.FullName.Substring($source.Length + 1).Replace('\', '/')
    $copy = Join-Path $resRoot ($rel -replace '/', [IO.Path]::DirectorySeparatorChar)
    if ((Get-FileHash -LiteralPath $file.FullName).Hash -ne (Get-FileHash -LiteralPath $copy).Hash) {
        throw "Icon differs from approved source -- $rel"
    }
}
$icons = @(Get-ChildItem -LiteralPath $resRoot -File -Recurse | Where-Object { $_.Name -match '^(ic_launcher|brand_app_icon)' })
if ($icons.Count -ne $files.Count) { throw 'Unapproved icon variants found.' }
Write-Host "Verified $($files.Count) approved Android resources by SHA-256."
