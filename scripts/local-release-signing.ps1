# Invoked only by build.ps1 -Variant Release -LocalReleaseSigning.
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$folder = Join-Path $root '.local\signing'
$store = Join-Path $folder 'bassback-release.jks'
$config = Join-Path $folder 'bassback-release.properties'
foreach ($path in @("$root\.local", $folder, $store, $config)) {
    if ((Test-Path -LiteralPath $path) -and
        ((Get-Item -Force -LiteralPath $path).Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'Signing paths must not be links.'
    }
}
$hasStore = Test-Path -LiteralPath $store
if ($hasStore -ne (Test-Path -LiteralPath $config)) {
    throw 'Incomplete signing pair. Restore the original keystore and properties from backup.'
}

function New-BassBackPassword {
    $bytes = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    return [BitConverter]::ToString($bytes).Replace('-', '')
}

$env:BASSBACK_KEYSTORE = $store
$env:BASSBACK_KEY_ALIAS = 'bassback'
if ($hasStore) {
    $lines = [IO.File]::ReadAllLines($config)
    if ($lines.Count -ne 2 -or $lines[0] -cnotmatch '^storePassword=[0-9A-F]{64}$' -or
        $lines[1] -cnotmatch '^keyPassword=[0-9A-F]{64}$') {
        throw 'Invalid local signing configuration. Restore the original pair.'
    }
    $env:BASSBACK_STORE_PASSWORD = $lines[0].Split('=')[1]
    $env:BASSBACK_KEY_PASSWORD = $lines[1].Split('=')[1]
    Write-Host 'Reusing the existing BassBack release certificate.'
    return
}

if (!(Test-Path -LiteralPath $folder)) {
    New-Item -ItemType Directory -Path $folder | Out-Null
}
# Keep credentials private to the Windows account that creates them.
$acl = Get-Acl -LiteralPath $folder
$acl.SetAccessRuleProtection($true, $false)
$user = [Security.Principal.WindowsIdentity]::GetCurrent().User
$rule = [Security.AccessControl.FileSystemAccessRule]::new($user, 'FullControl',
    'ContainerInherit, ObjectInherit', 'None', 'Allow')
$acl.SetAccessRule($rule)
Set-Acl -LiteralPath $folder -AclObject $acl
$env:BASSBACK_STORE_PASSWORD = New-BassBackPassword
$env:BASSBACK_KEY_PASSWORD = New-BassBackPassword
# Exclusive creation prevents concurrent first builds from replacing credentials.
$file = [IO.File]::Open($config, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
try {
    $data = [Text.Encoding]::ASCII.GetBytes("storePassword=$env:BASSBACK_STORE_PASSWORD" +
        [Environment]::NewLine + "keyPassword=$env:BASSBACK_KEY_PASSWORD" + [Environment]::NewLine)
    $file.Write($data, 0, $data.Length)
} finally {
    $file.Dispose()
}
$today = [DateTime]::Today
$days = ($today.AddYears(30) - $today).Days
& "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -noprompt -storetype JKS -keystore $store -alias $env:BASSBACK_KEY_ALIAS `
    -keyalg RSA -keysize 2048 -sigalg SHA256withRSA -validity $days -dname 'CN=BassBack Release' `
    -storepass:env BASSBACK_STORE_PASSWORD -keypass:env BASSBACK_KEY_PASSWORD
if ($LASTEXITCODE -ne 0 -or !(Test-Path -LiteralPath $store -PathType Leaf)) {
    throw 'Local release key creation failed. No existing key will be regenerated.'
}
