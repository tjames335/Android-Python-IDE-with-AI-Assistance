$ErrorActionPreference = 'Stop'
$keyDir = Join-Path $env:LOCALAPPDATA 'PyPocket\Signing'
$store = Join-Path $keyDir 'release.p12'
$passwordFile = Join-Path $keyDir 'release.dpapi'
if (!(Test-Path -LiteralPath $store) -or !(Test-Path -LiteralPath $passwordFile)) {
    throw 'Restore the original PyPocket signing key and credentials before building an update.'
}
$original = @{}
foreach ($name in 'STORE_PASSWORD','KEY_PASSWORD','KEYSTORE_PATH') {
    $original[$name] = [Environment]::GetEnvironmentVariable($name)
}
Push-Location $PSScriptRoot
try {
    $secret = Get-Content -LiteralPath $passwordFile | ConvertTo-SecureString
    $env:KEYSTORE_PATH = $store
    $env:STORE_PASSWORD = [Net.NetworkCredential]::new('', $secret).Password
    $env:KEY_PASSWORD = $env:STORE_PASSWORD
    & .\gradlew.bat :app:assembleRelease --no-configuration-cache --no-daemon --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Release build failed.' }
    $out = Join-Path $PSScriptRoot 'apk'
    [void][IO.Directory]::CreateDirectory($out)
    Copy-Item -LiteralPath 'app\build\outputs\apk\release\app-release.apk' -Destination (Join-Path $out 'release.apk')
} finally {
    foreach ($name in $original.Keys) {
        [Environment]::SetEnvironmentVariable($name, $original[$name])
    }
    Pop-Location
}
