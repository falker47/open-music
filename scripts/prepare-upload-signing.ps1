# Create (once) or re-check the Play UPLOAD key for Songstash. Never a QA key.
# Folder, file, alias and OPEN_MUSIC_* names predate the rename (#30) and stay:
# they locate the existing key and the Actions secret (docs/RELEASE_SIGNING.md).
# Requires JDK keytool (from JAVA_HOME or Android Studio) and PowerShell 5+.
# Run locally, never in CI. Nothing confidential is printed: only PUBLIC fingerprints.
# Guide: docs/RELEASE_SIGNING.md
$ErrorActionPreference = 'Stop'
$keytool = Get-Command keytool -ErrorAction SilentlyContinue
if ($null -eq $keytool -and $env:JAVA_HOME) {
    $candidate = Join-Path $env:JAVA_HOME 'bin\keytool.exe'
    if (Test-Path $candidate) { $keytool = Get-Item $candidate }
}
if ($null -eq $keytool -and $env:ProgramFiles) {
    $candidate = Join-Path $env:ProgramFiles 'Android\Android Studio\jbr\bin\keytool.exe'
    if (Test-Path $candidate) { $keytool = Get-Item $candidate }
}
if ($null -eq $keytool) { throw 'JDK keytool not found. Install JDK 17 or Android Studio.' }
$tool = if ($keytool -is [System.IO.FileInfo]) { $keytool.FullName } else { $keytool.Source }
$directory = Join-Path ([Environment]::GetFolderPath('UserProfile')) '.open-music'
New-Item -ItemType Directory -Path $directory -Force | Out-Null
$path = Join-Path $directory 'open-music-upload.p12'
$alias = 'openmusic-upload'
$existing = Test-Path $path
# An existing upload key is never replaced: Play would reject AABs signed by a new one.
$prompt = if ($existing) { 'Enter the EXISTING upload key password (no key rotation)' } else { 'Create an upload key password (at least 16 characters)' }
$securePassword = Read-Host $prompt -AsSecureString
$password = [System.Net.NetworkCredential]::new('', $securePassword).Password
if ($password.Length -lt 16 -or $password.Contains([char]10) -or $password.Contains([char]13)) {
    throw 'Password must have at least 16 characters and no newlines.'
}
# keytool reads the password from this process environment (:env), never from its command line.
$env:OPEN_MUSIC_UPLOAD_KEYTOOL_PASSWORD = $password
try {
    if (-not $existing) {
        $generate = @(
            '-genkeypair', '-noprompt', '-storetype', 'PKCS12', '-keystore', $path,
            '-storepass:env', 'OPEN_MUSIC_UPLOAD_KEYTOOL_PASSWORD',
            '-alias', $alias, '-keypass:env', 'OPEN_MUSIC_UPLOAD_KEYTOOL_PASSWORD',
            '-keyalg', 'RSA', '-keysize', '4096', '-validity', '10000',
            '-dname', 'CN=Songstash Upload, O=Songstash'
        )
        & $tool @generate
        if ($LASTEXITCODE -ne 0) { throw 'Could not create the upload keystore.' }
    }
    $list = @(
        '-list', '-v', '-storetype', 'PKCS12', '-keystore', $path,
        '-storepass:env', 'OPEN_MUSIC_UPLOAD_KEYTOOL_PASSWORD', '-alias', $alias
    )
    $certificate = & $tool @list 2>&1
    if ($LASTEXITCODE -ne 0) { throw 'Upload keystore/password check failed; nothing copied.' }

    # The payload goes only to the local clipboard, never to screen or repository.
    $payload = @{
        keystoreBase64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($path))
        password = $password
    } | ConvertTo-Json -Compress
    Set-Clipboard -Value $payload
    Write-Host "Upload key preserved: $path"
    Write-Host 'Paste the clipboard ONLY into the GitHub Actions repository secret OPEN_MUSIC_UPLOAD_SIGNING, then clear the clipboard.'
    Write-Host 'Store the password in your password manager and keep an offline copy of the .p12 (see docs/RELEASE_SIGNING.md).'
    Write-Host 'PUBLIC certificate fingerprints (safe to share and commit):'
    $certificate | Select-String -Pattern 'SHA1:', 'SHA256:'
} finally {
    Remove-Item Env:OPEN_MUSIC_UPLOAD_KEYTOOL_PASSWORD -ErrorAction SilentlyContinue
    $password = $null
    $payload = $null
}
