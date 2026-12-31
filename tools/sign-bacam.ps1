$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$apk = Join-Path $root 'build/bacam/outputs/apk/release/app-release-unsigned.apk'
if (-not (Test-Path -LiteralPath $apk)) { throw 'Build the BACAM release first.' }
& python -B (Join-Path $PSScriptRoot 'verify_assets.py') --tempo $apk
if ($LASTEXITCODE) { throw 'BACAM asset verification failed.' }
$signer = Join-Path $root '.sdk/build-tools/36.0.0/apksigner.bat'
if (-not (Test-Path $signer)) { $signer = Join-Path $env:ANDROID_HOME 'build-tools/36.0.0/apksigner.bat' }
$private = Join-Path $env:LOCALAPPDATA 'BACAM\signing'
$null = New-Item -ItemType Directory -Path $private -Force
$store = Join-Path $private 'bacam.p12'
$secret = Join-Path $private 'pass.dpapi'
$metadata = Get-Content -Raw -LiteralPath (Join-Path (Split-Path $apk) 'output-metadata.json') | ConvertFrom-Json
$version = $metadata.elements[0].versionName
if ($metadata.applicationId -ne 'id.surya.bacam' -or !$version) { throw 'Unexpected BACAM release metadata.' }
$output = if ($version -match '^\d+\.\d+\.\d+$') {
    Join-Path $root "build/BACAM-$version-Stable.apk"
} else {
    Join-Path $root 'build/BACAM-preview.apk'
}
if ((Test-Path $store) -ne (Test-Path $secret)) { throw 'Incomplete BACAM signing identity. Restore both files first.' }
if (!(Test-Path $store) -and !(Test-Path $secret)) {
    $bytes = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    $rng.GetBytes($bytes)
    $rng.Dispose()
    ConvertTo-SecureString ([Convert]::ToBase64String($bytes)) -AsPlainText -Force |
        ConvertFrom-SecureString | Set-Content -LiteralPath $secret
}
$credential = [System.Net.NetworkCredential]::new('', (Get-Content $secret | ConvertTo-SecureString))
try {
    $env:BACAM_LOCAL_KEY = $credential.Password
    if (!(Test-Path $store)) {
        & keytool -genkeypair -keystore $store -alias bacam -storetype PKCS12 -storepass:env BACAM_LOCAL_KEY -keyalg RSA -keysize 3072 -validity 10950 -dname 'CN=BACAM Personal'
        if ($LASTEXITCODE) { throw 'Key generation failed' }
    }
    & $signer sign --ks $store --ks-pass env:BACAM_LOCAL_KEY --out $output $apk
    if ($LASTEXITCODE) { throw 'Signing failed' }
} finally {
    Remove-Item Env:BACAM_LOCAL_KEY -ErrorAction SilentlyContinue
}
& $signer verify --verbose $output
if ($LASTEXITCODE) { throw 'Verification failed' }
Get-FileHash $output
