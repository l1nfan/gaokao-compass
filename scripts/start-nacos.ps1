# Managed development registry. Only this PowerShell session inherits connection settings.
param([ValidateRange(1024,64534)][int]$Port=8848)
$ErrorActionPreference='Stop'
$dir = Join-Path (Split-Path -Parent $PSScriptRoot) '.workbuddy\cloud'
$nacos = Join-Path $dir 'nacos'
$jar = Join-Path $nacos 'target\nacos-server.jar'
$secret = Join-Path $dir 'registry.local'
$base = "http://127.0.0.1:$Port/nacos"
New-Item -ItemType Directory -Force -Path $dir | Out-Null

function New-RegistryKey {
    $bytes = New-Object byte[] 48
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    return [Convert]::ToBase64String($bytes)
}
if (!(Test-Path -LiteralPath $jar)) {
    $zip = Join-Path $dir 'verified.zip'
    $expected = '6e62a9436ac3bf2a318e054efc5443696e505f86b64960ae3b1ea2f8e0110794'
    if (!(Test-Path -LiteralPath $zip) -or (Get-FileHash -LiteralPath $zip).Hash -ne $expected) {
        curl.exe -fSL --retry 2 https://download.nacos.io/nacos-server/nacos-server-2.5.2.zip -o $zip
        if ($LASTEXITCODE -ne 0) { throw 'Unable to download Nacos 2.5.2' }
    }
    if ((Get-FileHash -LiteralPath $zip).Hash -ne $expected) { throw 'Nacos SHA-256 mismatch' }
    tar.exe -xf $zip -C $dir
    if ($LASTEXITCODE -ne 0) { throw 'Unable to unpack Nacos' }
}

$running = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
if ($running) {
    $process = Get-CimInstance Win32_Process -Filter "ProcessId=$($running.OwningProcess)"
    if (!$process -or !$process.CommandLine.Contains($jar) -or !(Test-Path $secret)) {
        throw "Port $Port is occupied. Set NACOS_ADDR to use an external registry."
    }
} else {
    if (!(Test-Path -LiteralPath $secret)) {
        $keys = @((New-RegistryKey), (New-RegistryKey), (New-RegistryKey))
        Set-Content -LiteralPath $secret -Value $keys -Encoding ASCII
    }
    $keys = Get-Content -LiteralPath $secret
    $java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' } else { 'java.exe' }
    $argsList = @('--add-opens=java.base/java.io=ALL-UNNAMED','-Xms128m','-Xmx384m','-XX:ActiveProcessorCount=4','-Dnacos.standalone=true',
        '-Dnacos.server.ip=127.0.0.1',"-Dnacos.home=""$nacos""",'-jar',"""$jar""",
        "--spring.config.additional-location=""file:$nacos/conf/""",
        "--logging.config=""$nacos/conf/nacos-logback.xml""","--server.port=$Port",
        '--server.address=127.0.0.1','--nacos.core.auth.enabled=true',
        '--nacos.core.auth.server.identity.key=fypLocalRegistry')
    try {
        $env:NACOS_CORE_AUTH_PLUGIN_NACOS_TOKEN_SECRET_KEY = $keys[1]
        $env:NACOS_CORE_AUTH_SERVER_IDENTITY_VALUE = $keys[2]
        $registry = Start-Process -FilePath $java -ArgumentList $argsList -WorkingDirectory $nacos -WindowStyle Hidden -PassThru -RedirectStandardOutput "$dir\registry.log" -RedirectStandardError "$dir\registry.err.log"
        Set-Content -LiteralPath "$dir\registry.pid" -Value $registry.Id
    } finally {
        $env:NACOS_CORE_AUTH_PLUGIN_NACOS_TOKEN_SECRET_KEY = $null
        $env:NACOS_CORE_AUTH_SERVER_IDENTITY_VALUE = $null
    }
    for ($i=0; $i -lt 90; $i++) {
        if ($registry.HasExited) { throw "Nacos failed, see $dir\registry.log" }
        try {
            $ready = Invoke-WebRequest -UseBasicParsing "$base/v1/console/health/readiness" -TimeoutSec 2
            if ($ready.StatusCode -eq 200) { break }
        } catch { Start-Sleep -Seconds 1 }
    }
    if ($i -eq 90) { throw 'Nacos readiness timed out' }
}
$password = (Get-Content -LiteralPath $secret)[0]
$login = @{username='nacos';password=$password}
try {
    $token = Invoke-RestMethod -Method Post -Uri "$base/v1/auth/login" -Body $login -TimeoutSec 5
} catch {
    if ($running) { throw }
    Invoke-RestMethod -Method Post -Uri "$base/v1/auth/users/admin" -Body @{password=$password} -TimeoutSec 5 | Out-Null
    for ($attempt=0; $attempt -lt 10; $attempt++) {
        Start-Sleep -Seconds 1
        try {
            $token = Invoke-RestMethod -Method Post -Uri "$base/v1/auth/login" -Body $login -TimeoutSec 5
            if ($token.accessToken) { break }
        } catch { if ($attempt -eq 9) { throw } }
    }
}
if (!$token.accessToken) { throw 'Nacos authentication not ready' }
$env:NACOS_ADDR = "127.0.0.1:$Port"
$env:NACOS_USERNAME = 'nacos'
$env:NACOS_PASSWORD = $password
Write-Host "[OK] Local Nacos at $base/ (login: nacos, password: first line of $secret)"
