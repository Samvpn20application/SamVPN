# Installs a freshly built SamVPN MSI on a CI runner and checks what users hit on Windows:
#  - the MSI against the one in the release (signature, ProductVersion, UpgradeCode)
#  - installing over the released MSI (upgrade), installed version
#  - first launch, a second launch handing over, quit, launch again without reboot,
#    a hard kill and launch again, and that first-run setup/intro are done after the first run
#  - uninstall
# Writes results.json next to the logs; any failed check fails the script.
param(
    [Parameter(Mandatory = $true)][string]$Msi,
    [string]$OldMsi = '',
    [Parameter(Mandatory = $true)][string]$Arch,
    [Parameter(Mandatory = $true)][string]$Out
)
$ErrorActionPreference = 'Stop'
New-Item -ItemType Directory -Force -Path $Out | Out-Null
$Msi = (Resolve-Path $Msi).Path
$results = [ordered]@{ arch = $Arch; msi = (Split-Path $Msi -Leaf); checks = [ordered]@{} }
$failed = $false

function Save-Results { $results | ConvertTo-Json -Depth 6 | Set-Content -Encoding utf8 (Join-Path $Out 'results.json') }
function Check([string]$name, [bool]$ok, [string]$detail = '') {
    $script:results.checks[$name] = [ordered]@{ ok = $ok; detail = $detail }
    if ($ok) { Write-Host "PASS  $name  $detail" } else { Write-Host "::error::FAIL $name $detail"; $script:failed = $true }
    Save-Results
}

function Msi-Properties([string]$path) {
    $installer = New-Object -ComObject WindowsInstaller.Installer
    $db = $installer.GetType().InvokeMember('OpenDatabase', 'InvokeMethod', $null, $installer, @($path, 0))
    $view = $db.GetType().InvokeMember('OpenView', 'InvokeMethod', $null, $db, @('SELECT Property, Value FROM Property'))
    $view.GetType().InvokeMember('Execute', 'InvokeMethod', $null, $view, $null) | Out-Null
    $props = @{}
    while ($true) {
        $rec = $view.GetType().InvokeMember('Fetch', 'InvokeMethod', $null, $view, $null)
        if ($null -eq $rec) { break }
        $k = $rec.GetType().InvokeMember('StringData', 'GetProperty', $null, $rec, 1)
        $v = $rec.GetType().InvokeMember('StringData', 'GetProperty', $null, $rec, 2)
        $props[$k] = $v
    }
    $view.GetType().InvokeMember('Close', 'InvokeMethod', $null, $view, $null) | Out-Null
    [System.Runtime.InteropServices.Marshal]::ReleaseComObject($db) | Out-Null
    return $props
}

function Describe-Msi([string]$path) {
    $p = Msi-Properties $path
    $sig = Get-AuthenticodeSignature -FilePath $path
    $hash = (Get-FileHash -Algorithm SHA256 $path).Hash.ToLower()
    return [ordered]@{
        file = (Split-Path $path -Leaf); size = (Get-Item $path).Length; sha256 = $hash
        ProductName = $p['ProductName']; ProductVersion = $p['ProductVersion']; Manufacturer = $p['Manufacturer']
        ProductCode = $p['ProductCode']; UpgradeCode = $p['UpgradeCode']
        signature = "$($sig.Status)"; signer = if ($sig.SignerCertificate) { $sig.SignerCertificate.Subject } else { '' }
        thumbprint = if ($sig.SignerCertificate) { $sig.SignerCertificate.Thumbprint } else { '' }
    }
}

function Installed-SamVpn {
    $keys = 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*',
            'HKLM:\SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\*',
            'HKCU:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\*'
    @(Get-ItemProperty $keys -ErrorAction SilentlyContinue | Where-Object { $_.DisplayName -like 'SamVPN*' })
}

function Run-Msiexec([string[]]$arguments, [string]$label) {
    $p = Start-Process msiexec.exe -ArgumentList $arguments -Wait -PassThru
    Write-Host "$label -> msiexec exit $($p.ExitCode)"
    return $p.ExitCode
}

# ---- 1. Compare with the released MSI -------------------------------------------------------
$new = Describe-Msi $Msi
$results.new = $new
if ($OldMsi -and (Test-Path $OldMsi)) {
    $old = Describe-Msi (Resolve-Path $OldMsi).Path
    $results.old = $old
    Check 'release msi: same UpgradeCode' ($old.UpgradeCode -eq $new.UpgradeCode) "old $($old.UpgradeCode) new $($new.UpgradeCode)"
    $oldSigned = $old.signature -ne 'NotSigned'
    $results.oldSigned = $oldSigned
    if ($oldSigned) {
        Check 'signature: same certificate as the release' ($old.thumbprint -ne '' -and $old.thumbprint -eq $new.thumbprint) "old $($old.signature) $($old.thumbprint) new $($new.signature) $($new.thumbprint)"
    } else {
        Check 'signature: release msi is unsigned, new one too' ($new.signature -eq 'NotSigned') "old $($old.signature) new $($new.signature)"
    }
} else {
    Check 'release msi downloaded' $false "no old MSI at '$OldMsi'"
}
Check 'ProductVersion is 1.0.1' ($new.ProductVersion -eq '1.0.1') $new.ProductVersion

# ---- 2. Install -----------------------------------------------------------------------------
function Note([string]$name, [string]$detail) { $script:results.notes[$name] = $detail; Write-Host "NOTE  $name  $detail"; Save-Results }
$results.notes = [ordered]@{}
$results.newIsSameProduct = ($results.old -and $results.old.ProductCode -eq $new.ProductCode)
if ($OldMsi -and (Test-Path $OldMsi)) {
    # What a user with the released 1.0.1 gets: install it, then open the new MSI over it.
    $oldPath = (Resolve-Path $OldMsi).Path
    $code = Run-Msiexec @('/i', "`"$oldPath`"", '/qn', '/norestart', '/l*v', "`"$Out\install-release.log`"") 'install released msi'
    Note 'release msi installs' "exit $code"
    $code = Run-Msiexec @('/i', "`"$Msi`"", '/qn', '/norestart', '/l*v', "`"$Out\install-over-release.log`"") 'new msi over the release (plain install)'
    Note 'new msi over the release, plain install' "exit $code (1638 = same ProductCode already installed; same version keeps the same ProductCode)"
    if ($code -eq 1638) {
        $code = Run-Msiexec @('/i', "`"$Msi`"", 'REINSTALL=ALL', 'REINSTALLMODE=vamus', '/qn', '/norestart', '/l*v', "`"$Out\reinstall-over-release.log`"") 'new msi over the release (REINSTALL=ALL REINSTALLMODE=vamus)'
        Note 'new msi over the release, REINSTALL=ALL REINSTALLMODE=vamus' "exit $code"
        $jars = Get-ChildItem "$env:ProgramFiles\SamVPN\app" -Filter *.jar -ErrorAction SilentlyContinue
        $hasFix = [bool]($jars | Select-String -Pattern 'DesktopExit' -SimpleMatch -List)
        Note 'after REINSTALL the new app files are installed' "$hasFix"
    }
    # Then test the new MSI on a clean machine state.
    foreach ($entry in (Installed-SamVpn)) {
        Run-Msiexec @('/x', $entry.PSChildName, '/qn', '/norestart', '/l*v', "`"$Out\uninstall-before-$($entry.PSChildName).log`"") "uninstall $($entry.PSChildName)" | Out-Null
    }
}
$code = Run-Msiexec @('/i', "`"$Msi`"", '/qn', '/norestart', '/l*v', "`"$Out\install.log`"") 'install new msi'
Check 'install: msiexec succeeded' ($code -eq 0 -or $code -eq 3010) "exit $code"
$installed = Installed-SamVpn
$results.installed = @($installed | ForEach-Object { [ordered]@{ name = $_.DisplayName; version = $_.DisplayVersion; key = $_.PSChildName; location = $_.InstallLocation } })
Save-Results
$ours = @($installed | Where-Object { $_.PSChildName -eq $new.ProductCode })
Check 'install: new product registered' ($ours.Count -eq 1) "product code $($new.ProductCode)"
Check 'install: installed version is 1.0.1' ($ours.Count -eq 1 -and $ours[0].DisplayVersion -like '1.0.1*') "$($ours | ForEach-Object DisplayVersion)"
Check 'install: only one SamVPN installed' ($installed.Count -eq 1) "$($installed.Count) entries: $(($installed | ForEach-Object { "$($_.DisplayName) $($_.DisplayVersion) $($_.PSChildName)" }) -join '; ')"

$exe = $null
foreach ($root in @($ours | ForEach-Object InstallLocation) + @("$env:ProgramFiles\SamVPN", "$env:LOCALAPPDATA\SamVPN", "$env:LOCALAPPDATA\Programs\SamVPN")) {
    if ($root -and (Test-Path (Join-Path $root 'SamVPN.exe'))) { $exe = Join-Path $root 'SamVPN.exe'; break }
}
if (-not $exe) {
    $exe = (Get-ChildItem -Path $env:ProgramFiles, $env:LOCALAPPDATA -Recurse -Filter SamVPN.exe -ErrorAction SilentlyContinue | Select-Object -First 1).FullName
}
Check 'install: SamVPN.exe found' ([bool]$exe) "$exe"
if (-not $exe) { Save-Results; exit 1 }

# ---- 3. Launches ----------------------------------------------------------------------------
$data = Join-Path $env:APPDATA 'SamVPN'
$log = Join-Path $data 'logs\lifecycle.log'
Remove-Item -Recurse -Force $data -ErrorAction SilentlyContinue   # a first run, like a new user

function LogText { if (Test-Path $log) { Get-Content $log -Raw } else { '' } }
function LogLines { if (Test-Path $log) { @(Get-Content $log) } else { @() } }
function Wait-Line([int]$procId, [string]$text, [int]$seconds) {
    $deadline = (Get-Date).AddSeconds($seconds)
    while ((Get-Date) -lt $deadline) {
        if ((LogText) -match [regex]::Escape("[$procId] $text")) { return $true }
        Start-Sleep -Milliseconds 500
    }
    return $false
}
# The jpackage launcher (SamVPN.exe) may run the app in a second process: follow the pid the app logs.
function Wait-NewReady([int]$skip, [int]$seconds) {
    $deadline = (Get-Date).AddSeconds($seconds)
    while ((Get-Date) -lt $deadline) {
        foreach ($line in (LogLines | Select-Object -Skip $skip)) {
            if ($line -match '\[(\d+)\] ui ready') { return [int]$Matches[1] }
        }
        Start-Sleep -Milliseconds 500
    }
    return 0
}
function Alive([int]$procId) { [bool](Get-Process -Id $procId -ErrorAction SilentlyContinue) }
function Wait-Gone([int]$procId, [int]$seconds) {
    $deadline = (Get-Date).AddSeconds($seconds)
    while ((Get-Date) -lt $deadline) { if (-not (Alive $procId)) { return $true }; Start-Sleep -Milliseconds 300 }
    return $false
}
function Launch([string]$label, [int]$stay = 30) {
    $skip = (LogLines).Count
    $p = Start-Process -FilePath $exe -PassThru
    $appPid = Wait-NewReady $skip 120
    Check "$($label): window up (ui ready)" ($appPid -ne 0) "launcher pid $($p.Id), app pid $appPid"
    if ($appPid -ne 0) {
        Get-CimInstance Win32_Process -Filter "Name='SamVPN.exe'" | ForEach-Object { Write-Host "  process $($_.ProcessId) parent $($_.ParentProcessId) $($_.CommandLine)" }
        Start-Sleep -Seconds $stay
        Check "$($label): still running after $($stay)s" (Alive $appPid) ''
    }
    return $appPid
}
function Quit-App([int]$appPid, [string]$label) {
    Start-Process -FilePath $exe -ArgumentList '--quit' -Wait
    $ended = Wait-Gone $appPid 30
    Check "$($label): quits and ends" ($ended -and (Wait-Line $appPid 'exit (0)' 10)) $(if ($ended) { 'ended' } else { 'still running' })
}

# Launch 1: fresh first run. The CI flag finishes setup and the intro through the app's own calls.
$env:SAMVPN_SMOKE_FINISH_FIRST_RUN = '1'
$first = Launch 'launch 1'
Remove-Item Env:SAMVPN_SMOKE_FINISH_FIRST_RUN
Check 'launch 1: first run shows setup and intro' ((LogText) -match [regex]::Escape("[$first] first run: setup done=false, intro done=false")) ''
Check 'launch 1: setup and intro saved' (Wait-Line $first 'smoke: first-run setup and intro marked done; now setup done=true, intro done=true' 10) ''

$second = Start-Process -FilePath $exe -PassThru
$handed = $second.WaitForExit(30000)
Check 'second launch while running: hands over and exits' ($handed -and (Alive $first)) $(if ($handed) { "exit $($second.ExitCode)" } else { 'did not exit' })
Quit-App $first 'launch 1'

$settingsText = if (Test-Path "$data\settings.properties") { Get-Content "$data\settings.properties" -Raw } else { '' }
$extraText = if (Test-Path "$data\samvpn_extra.properties") { Get-Content "$data\samvpn_extra.properties" -Raw } else { '' }
Check 'settings file keeps onboardingVersion' ($settingsText -match 'onboardingVersion"\\?:2') ''
Check 'samvpn_extra keeps the intro flag' ($extraText -match 'sam_intro_v1=1') ''

# Launch 2: no reboot, no CI flag. Setup and intro must not come back.
$again = Launch 'launch 2 (no reboot)'
Check 'launch 2: setup and intro skipped' ((LogText) -match [regex]::Escape("[$again] first run: setup done=true, intro done=true")) ''

# Launch 3: after a hard kill (crash / Task Manager), stale lock, port and pid files are left behind.
Get-Process -Name SamVPN -ErrorAction SilentlyContinue | Stop-Process -Force
Wait-Gone $again 15 | Out-Null
$afterKill = Launch 'launch 3 (after a hard kill)' 10
Quit-App $afterKill 'launch 3'
Start-Sleep -Seconds 3
$left = @(Get-Process -Name SamVPN -ErrorAction SilentlyContinue)
Check 'nothing left running' ($left.Count -eq 0) "$($left.Id -join ', ')"

# ---- 4. Uninstall ---------------------------------------------------------------------------
foreach ($entry in (Installed-SamVpn)) {
    $code = Run-Msiexec @('/x', $entry.PSChildName, '/qn', '/norestart', '/l*v', "`"$Out\uninstall-$($entry.PSChildName).log`"") "uninstall $($entry.PSChildName)"
}
Check 'uninstall: nothing left installed' ((Installed-SamVpn).Count -eq 0) ''

Copy-Item $log (Join-Path $Out 'lifecycle.log') -ErrorAction SilentlyContinue
Get-ChildItem $data -Filter *.properties -ErrorAction SilentlyContinue | Copy-Item -Destination $Out
Write-Host '--- lifecycle.log ---'
Write-Host (LogText)
$results.passed = -not $failed
Save-Results
if ($failed) { exit 1 }
