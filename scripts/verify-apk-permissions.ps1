param(
    [Parameter(Mandatory)][string[]]$PermissionDump,
    [Parameter(Mandatory)][string]$ManifestTree
)
$ErrorActionPreference = 'Stop'

# Check the binary manifest too. SDK-qualified elements can be absent from
# the normal permission listing. Component android:permission guards are not requests.
$expected = "uses-permission: name='moe.shizuku.manager.permission.API_V23'"
$requests = @($PermissionDump | Where-Object { $_ -cmatch '^\s*uses-permission' })
$nodes = [regex]::Matches($ManifestTree, '(?m)^[ \t]*E: uses-permission[^\r\n]*')
if ($requests.Count -ne 1 -or $requests[0].Trim() -cne $expected -or
    $nodes.Count -ne 1 -or $nodes[0].Value -cnotmatch 'E: uses-permission\s') {
    throw "Expected only $expected. Found $($nodes.Count) manifest requests. $($requests -join ', ')"
}
if ($ManifestTree -cnotmatch 'android:name\(0x01010003\)="moe\.shizuku\.client\.V3_SUPPORT"[^\r\n]*\r?\n\s*A: [^\r\n]*android:value\(0x01010024\)=true\b') {
    throw 'Shizuku V3_SUPPORT metadata must be true.'
}
Write-Host "APK permission requests = 1 ($expected). Android platform permission requests = 0."
