param(
    [Parameter(Mandatory)][string]$Apk,
    [Parameter(Mandatory)][string]$BuildTools,
    [Parameter(Mandatory)][string]$WorkDir
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
$project = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
if (![IO.Path]::GetFullPath($WorkDir).StartsWith("$project\app\build\", [StringComparison]::OrdinalIgnoreCase)) {
    throw 'DEX inspection must use a project build directory.'
}
New-Item -ItemType Directory -Path $WorkDir -Force | Out-Null
$archive = [IO.Compression.ZipFile]::OpenRead($Apk)
try {
    foreach ($file in @('LICENSE','THIRD_PARTY_NOTICES.md','Apache-2.0.txt','MPL-2.0.txt',
                        'Mi-Browser-Redirector-MIT.txt','Shizuku-API-MIT.txt')) {
        $entry = $archive.GetEntry("assets/licenses/$file")
        if (!$entry -or !$entry.Length) { throw "Missing license asset $file" }
    }
    # Windows dexdump cannot always map compressed APK members. Only inspect
    # the current archive's classes*.dex, never earlier scratch extractions.
    $classes = @{}
    foreach ($dex in $archive.Entries | Where-Object { $_.FullName -cmatch '^classes[0-9]*\.dex$' }) {
        $path = Join-Path $WorkDir $dex.Name
        [IO.Compression.ZipFileExtensions]::ExtractToFile($dex, $path, $true)
        & "$BuildTools\dexdump.exe" -n $path | ForEach-Object {
            if ($_ -match "Class descriptor\s*: 'L([^;]+);'") { $classes[$Matches[1]] = $true }
        }
        if ($LASTEXITCODE) { throw "Could not read $path" }
    }
    foreach ($name in @('rikka/shizuku/ShizukuProvider','rikka/shizuku/Shizuku','rikka/sui/Sui',
            'moe/xldw/bassback/stellar/NativeStellarProvider','moe/xldw/bassback/BassBackUserService',
            'moe/xldw/bassback/MainActivity','moe/xldw/bassback/BassBackTileService',
            'moe/xldw/bassback/audio/RelayEngine','moe/xldw/bassback/audio/PcmRelay')) {
        if (!$classes.ContainsKey($name)) { throw "Missing runtime class $name" }
    }
    if ($classes.Keys -match '^(android/|org/junit/|moe/xldw/bassback/.*Test$)') {
        throw 'Framework or test fixture classes packaged in APK.'
    }
    Write-Host "Verified packaged notices and $($classes.Count) DEX classes."
} finally {
    $archive.Dispose()
}
