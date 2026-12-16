$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$dir = Join-Path $PSScriptRoot '.signing'
New-Item -Type Directory -Force $dir | Out-Null
$vault = Join-Path $dir 'password.dpapi'
$key = Join-Path $dir 'msgbackup.p12'
if (!(Test-Path $vault)) {
    if (Test-Path $key) { throw 'Falta la contraseña protegida de la firma existente.' }
    $bytes = New-Object byte[] 48
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    $rng.GetBytes($bytes)
    $rng.Dispose()
    $secret = ConvertTo-SecureString ([Convert]::ToBase64String($bytes)) -AsPlainText -Force
    ConvertFrom-SecureString $secret | Set-Content -LiteralPath $vault
}
$secure = Get-Content -Raw $vault | ConvertTo-SecureString
$cred = New-Object Management.Automation.PSCredential('msgbackup',$secure)
$env:MSGBACKUP_SIGN = $cred.GetNetworkCredential().Password
try {
    if (!(Test-Path $key)) {
        & "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -alias msgbackup -keystore $key -storetype PKCS12 -storepass:env MSGBACKUP_SIGN -keypass:env MSGBACKUP_SIGN -dname 'CN=MsgBackup Local' -keyalg RSA -keysize 3072 -validity 10000
        if ($LASTEXITCODE) { throw 'Fallo al generar la clave.' }
    }
    & .\gradlew.bat --offline --no-daemon :app:assembleRelease
    if ($LASTEXITCODE) { throw 'Fallo de compilación.' }
} finally { Remove-Item Env:MSGBACKUP_SIGN -ErrorAction SilentlyContinue }
