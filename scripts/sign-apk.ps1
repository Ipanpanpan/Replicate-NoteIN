param(
    [string]$Unsigned,
    [string]$Output
)

$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
if (!$Unsigned) { $Unsigned = Join-Path $project 'app/build/outputs/apk/release/app-release-unsigned.apk' }
if (!$Output) { $Output = Join-Path $project 'dist/PenaRingan-1.3.0.apk' }
if (!(Test-Path -LiteralPath $Unsigned -PathType Leaf)) { throw 'Build APK release sebelum menandatangani.' }
if (!$env:JAVA_HOME) { throw 'Atur JAVA_HOME ke JDK lokal.' }

$sdk = $env:ANDROID_HOME
if (!$sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
$tools = Join-Path $sdk 'build-tools/36.1.0'
$keyFolder = Join-Path $env:LOCALAPPDATA 'PenaRingan/signing'
$key = Join-Path $keyFolder 'penaringan.p12'
$password = Join-Path $keyFolder 'keystore-password.txt'
$keyExists = Test-Path -LiteralPath $key -PathType Leaf
$passwordExists = Test-Path -LiteralPath $password -PathType Leaf
if ($keyExists -ne $passwordExists) {
    throw 'Kunci atau berkas sandi hilang. Pulihkan pasangan asli agar APK pembaruan tetap kompatibel.'
}

if (!$keyExists) {
    New-Item -ItemType Directory -Force -Path $keyFolder | Out-Null
    $secretBytes = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($secretBytes) } finally { $rng.Dispose() }
    [IO.File]::WriteAllText($password, [Convert]::ToBase64String($secretBytes))
    [Array]::Clear($secretBytes, 0, $secretBytes.Length)
    $keyOptions = @(
        '-genkeypair', '-noprompt', '-keystore', $key, '-storetype', 'PKCS12',
        '-storepass:file', $password, '-alias', 'penaringan', '-dname', 'CN=PenaRingan',
        '-keyalg', 'RSA', '-keysize', '3072', '-validity', '10000'
    )
    & "$env:JAVA_HOME/bin/keytool.exe" @keyOptions
    if ($LASTEXITCODE -ne 0) { throw 'Gagal membuat kunci aplikasi.' }
}

$outputPath = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Output)
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $outputPath) | Out-Null
$aligned = Join-Path ([IO.Path]::GetTempPath()) ('penaringan-' + [Guid]::NewGuid() + '.apk')
try {
    & "$tools/zipalign.exe" -P 16 -f 4 $Unsigned $aligned
    if ($LASTEXITCODE -ne 0) { throw 'Gagal menyiapkan APK.' }
    $signOptions = @(
        'sign', '--ks', $key, '--ks-type', 'PKCS12', '--ks-key-alias', 'penaringan',
        '--ks-pass', "file:$password", '--v4-signing-enabled', 'false', '--out', $outputPath, $aligned
    )
    & "$tools/apksigner.bat" @signOptions
    if ($LASTEXITCODE -ne 0) { throw 'Gagal menandatangani APK.' }
    & "$tools/apksigner.bat" verify --verbose $outputPath
    if ($LASTEXITCODE -ne 0) { throw 'Verifikasi tanda tangan APK gagal.' }
    $hash = Get-FileHash -Algorithm SHA256 -LiteralPath $outputPath
    $name = Split-Path -Leaf $outputPath
    Set-Content -LiteralPath "$outputPath.sha256" -Encoding ascii -Value "$($hash.Hash.ToLowerInvariant())  $name"
    $hash
} finally {
    if (Test-Path -LiteralPath $aligned) { Remove-Item -LiteralPath $aligned }
}
