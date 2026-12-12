# 一键启动本地开发环境（Windows PowerShell）
# 用法：powershell -ExecutionPolicy Bypass -File scripts/start-dev.ps1
param([switch]$Nacos, [switch]$SecondData, [switch]$Restart)
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
$LogDir = Join-Path $Root '.work\tmp\runlogs'
New-Item -ItemType Directory -Force $LogDir | Out-Null

function Test-Port([int]$Port) {
    $found = Get-NetTCPConnection -State Listen | Where-Object { $_.LocalPort -eq $Port }
    return [bool]$found
}

function Wait-Http([string]$Url, [int]$Seconds = 60) {
    for ($i = 0; $i -lt $Seconds; $i++) {
        try { $resp = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 3 } catch { $resp = $null }
        if ($resp -and $resp.StatusCode -ge 200 -and $resp.StatusCode -lt 500) { return $true }
        Start-Sleep -Seconds 1
    }
    return $false
}

Write-Host '== 检查 MySQL / Redis ==' -ForegroundColor Cyan
if (-not (Test-Port 3306)) {
    Start-Service MySQL80 -ErrorAction SilentlyContinue
    if (Test-Port 3306) {
        Write-Host 'MySQL80 已启动'
    } else {
        Write-Warning 'MySQL80 未启动：请以管理员权限运行 Start-Service MySQL80'
    }
}

if (-not (Test-Port 6379)) {
    Start-Service Redis -ErrorAction SilentlyContinue
    Start-Sleep -Seconds 2
    if (-not (Test-Port 6379)) {
        $redisHome = $env:REDIS_HOME
        if (-not $redisHome) { $redisHome = 'D:\Dev\Database\Redis' }
        $redisExe = Join-Path $redisHome 'redis-server.exe'
        if (Test-Path $redisExe) {
            Start-Process -FilePath $redisExe -ArgumentList 'redis.windows-service.conf' -WorkingDirectory $redisHome -WindowStyle Hidden -RedirectStandardOutput (Join-Path $LogDir 'redis.out.log') -RedirectStandardError (Join-Path $LogDir 'redis.err.log') | Out-Null
            Write-Host "Redis 服务未启动，已回退为手动进程：$redisExe"
        } else {
            Write-Warning 'Redis 未启动：请安装或启动 Redis 后重试'
        }
    }
}

Write-Host '== 启动后端 ==' -ForegroundColor Cyan
$envFile = Join-Path $Root 'fyp-server\.env'
if (Test-Path $envFile) {
    Get-Content $envFile | ForEach-Object {
        if ($_ -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$') {
            if ($null -eq [Environment]::GetEnvironmentVariable($matches[1], 'Process')) {
                [Environment]::SetEnvironmentVariable($matches[1], $matches[2].Trim().Trim('"').Trim("'"), 'Process')
            }
        }
    }
}
$profiles = @($env:SPRING_PROFILES_ACTIVE -split ',' | ForEach-Object { $_.Trim() } | Where-Object { $_ })
if ($Nacos -and 'nacos' -notin $profiles) {
    $profiles += 'nacos'
    $env:SPRING_PROFILES_ACTIVE = $profiles -join ','
}
$discovery = 'nacos' -in $profiles
if ($SecondData -and !$discovery) { throw '第二个数据实例需要同时使用 -Nacos' }
$services = @(
    @{ Module = 'user-service'; Port = 8081; Health = '/api/user/ping' },
    @{ Module = 'data-service'; Port = 8082; Health = '/api/data/ping' },
    @{ Module = 'recommend-service'; Port = 8083; Health = '/api/recommend/ping' },
    @{ Module = 'analysis-service'; Port = 8084; Health = '/api/analysis/ping' },
    @{ Module = 'gaokao-gateway'; Port = 8080; Health = '/actuator/health' }
)
$restartScript = Join-Path $Root 'fyp-server\restart-service.ps1'
if ($SecondData) {
    $services += @{ Module = 'data-service'; Port = 8182; Health = '/api/data/ping' }
}
if (!$Restart -and ($discovery -or $Nacos)) {
    foreach ($svc in $services) {
        if (Test-Port $svc.Port) {
            throw "端口 $($svc.Port) 已占用。切换注册模式时加 -Restart 重启本项目实例，防止沿用旧路由。"
        }
    }
}
if ($discovery -and !$env:NACOS_ADDR) {
    & (Join-Path $PSScriptRoot 'start-nacos.ps1')
}
$pending = @($services | Where-Object { $Restart -or !(Test-Port $_.Port) })
if ($pending.Count -gt 0) {
    & mvn -B -ntp -f "$Root\fyp-server\pom.xml" '-Dfyp.output=target/cloud' -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw '后端构建失败，原服务保持运行' }
    foreach ($svc in $pending) {
        Write-Host "启动 $($svc.Module) 端口 $($svc.Port)"
        & $restartScript -Module $svc.Module -Port $svc.Port -HealthPath $svc.Health -SkipBuild
    }
}

Write-Host '== 启动前端 ==' -ForegroundColor Cyan
if (-not (Test-Port 5173)) {
    $web = Join-Path $Root 'fyp-web'
    Start-Process -FilePath 'cmd.exe' -ArgumentList '/c', 'npm run dev -- --host 127.0.0.1 --port 5173' -WorkingDirectory $web -WindowStyle Hidden -RedirectStandardOutput (Join-Path $LogDir 'frontend.out.log') -RedirectStandardError (Join-Path $LogDir 'frontend.err.log') | Out-Null
    Write-Host '前端启动中（Vite 5173）'
} else {
    Write-Host '前端已在 5173 运行，跳过'
}

Write-Host '== 等待服务就绪 ==' -ForegroundColor Cyan
$checks = @(
    @{ Name = 'gateway'; Url = 'http://127.0.0.1:8080/actuator/health' },
    @{ Name = 'user'; Url = 'http://127.0.0.1:8081/api/user/ping' },
    @{ Name = 'data'; Url = 'http://127.0.0.1:8082/api/data/ping' },
    @{ Name = 'recommend'; Url = 'http://127.0.0.1:8083/api/recommend/ping' },
    @{ Name = 'analysis'; Url = 'http://127.0.0.1:8084/api/analysis/ping' },
    @{ Name = 'frontend'; Url = 'http://127.0.0.1:5173/' }
)
if ($SecondData) { $checks += @{ Name = 'data-2'; Url = 'http://127.0.0.1:8182/api/data/ping' } }
$ok = $true
foreach ($c in $checks) {
    if (Wait-Http $c.Url 60) {
        Write-Host "  [OK] $($c.Name): $($c.Url)" -ForegroundColor Green
    } else {
        Write-Host "  [FAIL] $($c.Name): $($c.Url)" -ForegroundColor Red
        $ok = $false
    }
}
if ($ok) {
    Write-Host "`n项目已就绪：http://127.0.0.1:5173/" -ForegroundColor Green
} else {
    Write-Host "`n部分服务未就绪，请查看 .work/tmp/runlogs 或服务日志。" -ForegroundColor Yellow
    exit 1
}
