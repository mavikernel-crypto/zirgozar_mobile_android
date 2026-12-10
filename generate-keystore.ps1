# Run this script once in PowerShell to create your permanent Android Release Keystore
$ErrorActionPreference = "Stop"
$ksFile = "zirgozar-release.jks"
$pass = Read-Host "Enter a strong password for your Keystore (min 6 chars)"

keytool -genkeypair -v -keystore $ksFile -storetype PKCS12 `
  -keyalg RSA -keysize 2048 -validity 10000 `
  -alias zirgozar -storepass $pass -keypass $pass `
  -dname "CN=Zirgozar Mobile, OU=maviamin, O=maviamin, L=Tehran, C=IR"

$b64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($ksFile))
$b64 | Out-File -FilePath "KEYSTORE_BASE64.txt" -Encoding ascii -NoNewline

Write-Host "`nDone! Add these 4 Repository Secrets in GitHub (Settings -> Secrets and variables -> Actions):" -ForegroundColor Green
Write-Host "  1. KEYSTORE_BASE64   -> copy entire contents of KEYSTORE_BASE64.txt"
Write-Host "  2. KEYSTORE_PASSWORD -> $pass"
Write-Host "  3. KEY_ALIAS         -> zirgozar"
Write-Host "  4. KEY_PASSWORD      -> $pass"
