# Stop only Java instances managed by this checkout's development scripts.
[CmdletBinding(SupportsShouldProcess)]
param(
    [Parameter(ParameterSetName='Replica')][switch]$SecondDataOnly,
    [Parameter(ParameterSetName='Services')][switch]$IncludeNacos
)
$ErrorActionPreference = 'Stop'
$managed = Join-Path (Split-Path -Parent $PSScriptRoot) '.workbuddy'
$services = Join-Path $managed 'tmp\services'
$registry = Join-Path $managed 'cloud\nacos\target\nacos-server.jar'
foreach ($instance in Get-CimInstance Win32_Process -Filter "Name='java.exe'") {
    $line = $instance.CommandLine
    if (!$line -or $line -notmatch '(?:^|\s)-jar\s+(?:"([^"]+)"|(\S+))') { continue }
    $jar = ($matches[1] + $matches[2]).Replace('/', '\')
    $target = $false
    if ($SecondDataOnly) {
        $target = $jar -eq (Join-Path $services 'data-service-8182\data-service.jar')
    } elseif ($IncludeNacos -and $jar -eq $registry) {
        $target = $true
    } elseif ($jar.StartsWith($services + '\', [StringComparison]::OrdinalIgnoreCase)) {
        $target = $jar.Substring($services.Length + 1) -match '^(user-service|data-service|analysis-service|recommend-service|gaokao-gateway)-\d+\\\1\.jar$'
    }
    if ($target -and $PSCmdlet.ShouldProcess("$jar PID=$($instance.ProcessId)", 'Stop managed process')) {
        Stop-Process -Id $instance.ProcessId -Force
        Write-Host "[stop] $jar PID=$($instance.ProcessId)"
    }
}
