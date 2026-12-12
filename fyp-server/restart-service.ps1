# Rebuild and restart a microservice.
# Usage:
#   .\restart-service.ps1 -Module data-service -Port 8082 -HealthPath /api/data/ping
#   .\restart-service.ps1 -Module recommend-service -Port 8083 -HealthPath /api/recommend/ping
#   .\restart-service.ps1 -Module user-service -Port 8081 -HealthPath /api/user/ping
#   .\restart-service.ps1 -Module gaokao-gateway -Port 8080 -HealthPath /actuator/health
param(
    [Parameter(Mandatory = $true)][ValidateSet("user-service","data-service","recommend-service","analysis-service","gaokao-gateway")][string]$Module,
    [Parameter(Mandatory = $true)][ValidateRange(1024,65535)][int]$Port,
    [string]$HealthPath = "",
    [switch]$SkipBuild
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$jarDir = Join-Path $root "$Module\target\cloud"
$runDir = Join-Path (Split-Path -Parent $root) ".workbuddy\tmp\services\$Module-$Port"
New-Item -ItemType Directory -Force -Path $runDir | Out-Null
$jarPath = Join-Path $runDir "$Module.jar"

if (-not $SkipBuild) {
    & mvn -B -ntp -f "$root\pom.xml" '-Dfyp.output=target/cloud' -DskipTests -pl $Module -am package
    if ($LASTEXITCODE -ne 0) { throw "Maven build failed: $Module" }
}
$jar = Get-ChildItem $jarDir -Filter "$Module-*.jar" | Where-Object { $_.Name -notmatch '-(sources|javadoc)\.jar$' } |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $jar) { throw "Executable jar not found for module: $Module" }

# Only restart the requested port in this checkout. Leave other replicas and other projects running.
$listener = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
if ($listener) {
    $old = Get-CimInstance Win32_Process -Filter "ProcessId=$($listener.OwningProcess)"
    $legacy = Join-Path $root "$Module\target\$($jar.Name)"
    if ($old.Name -ne 'java.exe' -or !$old.CommandLine -or
        (!$old.CommandLine.Contains($jarPath) -and !$old.CommandLine.Replace('/', '\').Contains($legacy))) {
        throw "Port $Port belongs to an unmanaged process. No process was stopped."
    }
    Stop-Process -Id $old.ProcessId -Force
    Wait-Process -Id $old.ProcessId -Timeout 15 -ErrorAction SilentlyContinue
}
Copy-Item -LiteralPath $jar.FullName -Destination $jarPath -Force

# Load fyp-server/.env into the current process environment.
$envFile = Join-Path $root '.env'
if (Test-Path $envFile) {
    Get-Content $envFile | ForEach-Object {
        if ($_ -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$') {
            if ($null -eq [Environment]::GetEnvironmentVariable($matches[1], 'Process')) {
                [Environment]::SetEnvironmentVariable($matches[1], $matches[2].Trim().Trim('"').Trim("'"), 'Process')
            }
        }
    }
}

$java = 'java'
if ($env:JAVA_HOME) { $java = Join-Path $env:JAVA_HOME 'bin\java.exe' }
if (-not (Test-Path $java)) { $java = 'java' }
$log = Join-Path $runDir ($Module + '.log')
$err = Join-Path $runDir ($Module + '.err.log')


# Inherit process variables directly so secrets and profile settings do not pass through cmd.exe.
$proc = Start-Process -FilePath $java -ArgumentList @('-Xms64m','-Xmx768m','-XX:ActiveProcessorCount=4','-jar', ('"' + $jarPath + '"'), ('--server.port=' + $Port)) -WorkingDirectory $root -WindowStyle Hidden -RedirectStandardOutput $log -RedirectStandardError $err -PassThru
Write-Host "[start] $Module PID=$($proc.Id) port=$Port log=$log"

$health = if ($HealthPath) {
    'http://127.0.0.1:' + $Port + $HealthPath
} else {
    'http://127.0.0.1:' + $Port + '/actuator/health'
}
for ($i = 1; $i -le 90; $i++) {
    Start-Sleep -Milliseconds 1000
    if ($proc.HasExited) { throw "$Module stopped before health check. See $log and $err" }
    $code = & curl.exe --noproxy '*' -s -o NUL -w '%{http_code}' --max-time 2 $health 2>$null
    if ($code -eq '200') {
        Write-Host "[ok] $health after ${i}s"
        return
    }
}
throw "$Module not ready within 90s. See $log and $err"
