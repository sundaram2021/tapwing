# Run on a test device. Each sample closes the current Tapwing session.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string] $Serial,
    [ValidateRange(1,100)][int] $Runs = 5,
    [string] $Adb = "adb",
    [int] $Port = 5037
)
$ErrorActionPreference = "Stop"
$package = "io.github.sundaram2021.tapwing"

function Invoke-TapwingShell {
    $lines = & $Adb -P $Port -s $Serial shell @args
    if ($LASTEXITCODE -ne 0) { throw "ADB failed for the selected device." }
    return $lines
}

$version = Invoke-TapwingShell dumpsys package $package | Select-String "versionName=" | Select-Object -First 1
if (!$version) { throw "Tapwing is missing from the selected device." }
Write-Output $version.Line.Trim()
Write-Output "Guest load before sampling"
Invoke-TapwingShell cat /proc/loadavg
$times = [System.Collections.Generic.List[int]]::new()
foreach ($run in 1..$Runs) {
    Invoke-TapwingShell am force-stop $package
    Start-Sleep -Milliseconds 900
    $lines = Invoke-TapwingShell am start -W -n "$package/.MainActivity"
    $report = $lines -join "`n"
    if (!($report -match 'Status:\s+ok' -and $report -match 'LaunchState:\s+COLD' -and
        $report -match 'TotalTime:\s+(\d+)')) {
        Write-Output $report
        throw "Android did not report a successful cold launch. No aggregate was calculated."
    }
    $elapsed = [int] $Matches[1]
    $times.Add($elapsed)
    Write-Output "Cold launch $run took $elapsed ms"
    Start-Sleep -Milliseconds 1400
}
$times.Sort()
$mid = [int][math]::Floor($Runs / 2)
$median = if ($Runs % 2) { $times[$mid] } else { ($times[$mid-1] + $times[$mid]) / 2 }
Write-Output "Median cold launch $median ms"
Write-Output "Guest load after sampling"
Invoke-TapwingShell cat /proc/loadavg
Invoke-TapwingShell dumpsys meminfo $package | Select-String "TOTAL PSS" | ForEach-Object { $_.Line.Trim() }
