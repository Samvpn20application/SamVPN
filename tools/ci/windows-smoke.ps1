# Smoke test of the packaged Windows app: it must open, open again after quitting and after being
# killed, all without a reboot, and a second launch must hand over to the running one.
$ErrorActionPreference = 'Stop'

$exe = Get-ChildItem -Path desktop/build/compose/binaries/main/app -Recurse -Filter SamVPN.exe | Select-Object -First 1
if (-not $exe) { throw 'SamVPN.exe was not built' }
$exe = $exe.FullName
$log = Join-Path $env:APPDATA 'SamVPN\logs\lifecycle.log'
Write-Host "app: $exe"
Write-Host "log: $log"

function LogText { if (Test-Path $log) { Get-Content $log -Raw } else { '' } }

function Wait-Line([int]$procId, [string]$text, [int]$seconds) {
    $deadline = (Get-Date).AddSeconds($seconds)
    while ((Get-Date) -lt $deadline) {
        if ((LogText) -match [regex]::Escape("[$procId] $text")) { return $true }
        Start-Sleep -Milliseconds 500
    }
    return $false
}

function Start-App([string]$label) {
    $p = Start-Process -FilePath $exe -PassThru
    Write-Host "$label started, pid $($p.Id)"
    if (-not (Wait-Line $p.Id 'ui ready' 120)) {
        Write-Host (LogText)
        throw "$label did not reach 'ui ready' (pid $($p.Id), alive=$(-not $p.HasExited))"
    }
    Start-Sleep -Seconds 8
    if ($p.HasExited) { throw "$label exited on its own with code $($p.ExitCode)" }
    Write-Host "$label is up and stays up"
    return $p
}

function SamVpn-Processes { @(Get-Process -Name SamVPN -ErrorAction SilentlyContinue) }

Remove-Item $log -ErrorAction SilentlyContinue

# 1. First start.
$first = Start-App 'first launch'

# 2. A second launch while it runs must hand over and exit, leaving the first running.
$second = Start-Process -FilePath $exe -PassThru
if (-not $second.WaitForExit(30000)) { throw 'the second launch did not hand over to the running SamVPN' }
if ($first.HasExited) { throw 'the second launch ended the first one' }
Write-Host "second launch handed over (exit $($second.ExitCode)), first still running"

# 3. Quit the way tray Quit does, and check it really ends.
$quit = Start-Process -FilePath $exe -ArgumentList '--quit' -PassThru
$quit.WaitForExit(30000) | Out-Null
if (-not $first.WaitForExit(30000)) { throw 'SamVPN did not end after --quit' }
if (-not (Wait-Line $first.Id 'exit (0)' 10)) { throw "no clean exit line for pid $($first.Id)" }
Write-Host 'quit: process ended cleanly'

# 4. Start again, no reboot.
$again = Start-App 'launch after quit'

# 5. Kill it hard (a crash, Task Manager) and start again: stale lock, port and pid files are left.
Stop-Process -Id $again.Id -Force
$again.WaitForExit(15000) | Out-Null
Write-Host 'killed the running SamVPN'
$afterCrash = Start-App 'launch after a crash'

# 6. Quit and make sure nothing is left running.
Start-Process -FilePath $exe -ArgumentList '--quit' -Wait
if (-not $afterCrash.WaitForExit(30000)) { throw 'SamVPN did not end after the last --quit' }
Start-Sleep -Seconds 2
$left = SamVpn-Processes
if ($left.Count -gt 0) { throw "SamVPN processes left running: $($left.Id -join ', ')" }

Write-Host '--- lifecycle.log ---'
Write-Host (LogText)
Write-Host 'smoke test passed'
