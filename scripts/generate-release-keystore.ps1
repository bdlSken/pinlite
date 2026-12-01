$ErrorActionPreference = "Stop"

$RepoRoot = Split-Path -Parent $PSScriptRoot
$KeystoreFileName = "release-keystore.jks"
$KeystorePath = Join-Path $RepoRoot $KeystoreFileName
$PropsPath = Join-Path $RepoRoot "keystore.properties"

function Find-Keytool {
    $cmd = Get-Command keytool -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $fallback = "C:\Program Files\Microsoft\jdk-21.0.13.21-hotspot\bin\keytool.exe"
    if (Test-Path $fallback) { return $fallback }
    throw "keytool.exe non trovato nel PATH né in $fallback. Assicurati di avere JDK 17/21 installato."
}

function Read-PlainFromSecureString([Security.SecureString]$secure) {
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try {
        return [Runtime.InteropServices.Marshal]::PtrToStringAuto($bstr)
    } finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
    }
}

function Read-ConfirmedPassword([string]$promptLabel) {
    while ($true) {
        $s1 = Read-Host -Prompt $promptLabel -AsSecureString
        $p1 = Read-PlainFromSecureString $s1
        if ($p1.Length -lt 6) {
            Write-Host "La password deve contenere almeno 6 caratteri." -ForegroundColor Yellow
            continue
        }
        $s2 = Read-Host -Prompt "Conferma $promptLabel" -AsSecureString
        $p2 = Read-PlainFromSecureString $s2
        if ($p1 -cne $p2) {
            Write-Host "Le password non coincidono. Riprova." -ForegroundColor Yellow
            continue
        }
        return $p1
    }
}

function Escape-PropValue([string]$v) {
    return $v.Replace("\", "\\")
}

$keytool = Find-Keytool

Write-Host ""
Write-Host "=== PinLite: Generazione Keystore Release ===" -ForegroundColor Cyan
Write-Host "File di destinazione: $KeystorePath"
Write-Host ""

if (Test-Path $KeystorePath) {
    $overwrite = Read-Host "Esiste già $KeystoreFileName. Vuoi sovrascriverlo? (s/N)"
    if ($overwrite -notin @("s", "S", "y", "Y")) {
        Write-Host "Operazione annullata."
        exit 0
    }
    Remove-Item -Force $KeystorePath
}

$alias = Read-Host "Alias chiave [pinlite-release]"
if ([string]::IsNullOrWhiteSpace($alias)) { $alias = "pinlite-release" }

$cn = Read-Host "Nome e Cognome / Autore (CN) [PinLite Release]"
if ([string]::IsNullOrWhiteSpace($cn)) { $cn = "PinLite Release" }

$ou = Read-Host "Unità organizzativa (OU, opzionale - Invio per saltare)"
$org = Read-Host "Organizzazione (O, opzionale - Invio per saltare)"
$city = Read-Host "Città (L, opzionale - Invio per saltare)"
$state = Read-Host "Provincia / Stato (ST, opzionale - Invio per saltare)"
$country = Read-Host "Codice Paese 2 lettere (C) [IT]"
if ([string]::IsNullOrWhiteSpace($country)) { $country = "IT" }

$dnameParts = @("CN=$cn")
if (-not [string]::IsNullOrWhiteSpace($ou)) { $dnameParts += "OU=$ou" }
if (-not [string]::IsNullOrWhiteSpace($org)) { $dnameParts += "O=$org" }
if (-not [string]::IsNullOrWhiteSpace($city)) { $dnameParts += "L=$city" }
if (-not [string]::IsNullOrWhiteSpace($state)) { $dnameParts += "ST=$state" }
$dnameParts += "C=$($country.Trim().ToUpper())"
$dname = ($dnameParts | ForEach-Object { $_.Replace(",", "\,") }) -join ", "

Write-Host ""
$storePass = Read-ConfirmedPassword "Password Keystore (min. 6 caratteri)"
$samePass = Read-Host "Usare la stessa password anche per la chiave? (S/n)"
if ([string]::IsNullOrWhiteSpace($samePass) -or $samePass -in @("s", "S", "y", "Y")) {
    $keyPass = $storePass
} else {
    $keyPass = Read-ConfirmedPassword "Password Chiave"
}

Write-Host ""
Write-Host "Generazione keystore in corso..." -ForegroundColor Cyan

& $keytool -genkeypair -v `
    -keystore $KeystorePath `
    -storetype PKCS12 `
    -alias $alias `
    -keyalg RSA `
    -keysize 2048 `
    -validity 10000 `
    -storepass $storePass `
    -keypass $keyPass `
    -dname $dname

if ($LASTEXITCODE -ne 0) {
    throw "Errore durante l'esecuzione di keytool (exit code $LASTEXITCODE)."
}

$propsContent = @(
    "storeFile=$(Escape-PropValue $KeystoreFileName)",
    "storePassword=$(Escape-PropValue $storePass)",
    "keyAlias=$(Escape-PropValue $alias)",
    "keyPassword=$(Escape-PropValue $keyPass)"
) -join "`n"

[IO.File]::WriteAllText($PropsPath, $propsContent + "`n", [Text.UTF8Encoding]::new($false))

Write-Host ""
Write-Host "Keystore generato con successo!" -ForegroundColor Green
Write-Host " - Keystore:   $KeystorePath"
Write-Host " - Properties: $PropsPath (protetto da .gitignore)"
Write-Host ""
Write-Host "IMPORTANTE: fai un backup sicuro di '$KeystoreFileName' e delle password." -ForegroundColor Yellow
Write-Host "Per compilare l'APK release firmato esegui:"
Write-Host "  .\gradlew.bat assembleRelease" -ForegroundColor Cyan
