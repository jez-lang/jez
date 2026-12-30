# Installs jez with the installer of tools/bundle.sh, uses it as somebody in a new terminal does, and removes it again.
param([string]$Version)
$ErrorActionPreference = "Stop"
$setup = (Resolve-Path "bundles/jez-$Version-windows-x64-setup.exe").Path
$place = "$env:LOCALAPPDATA\Programs\jez"
function UserPath { [Environment]::GetEnvironmentVariable("Path", "User") }
function Run([string]$program) {
  $process = Start-Process $program -ArgumentList "/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART" -PassThru -Wait
  if ($process.ExitCode -ne 0) { throw "failed: $program ended with $($process.ExitCode)" }
}

$before = UserPath
Run $setup
Run $setup # an update
$count = @((UserPath) -split ";" | Where-Object { $_ -eq "$place\bin" }).Count
if ($count -ne 1) { throw "failed: the folder is $count times on the path $(UserPath)" }

$machine = $env:PATH
$env:PATH = (UserPath) + ";C:\Windows\System32"
if ((Get-Command jez).Source -ne "$place\bin\jez.exe") { throw "failed: it found $((Get-Command jez).Source)" }
if ((jez version) -ne "jez $Version") { throw "failed: another version" }
$env:PATH = $machine
& "C:\Program Files\Git\bin\bash.exe" tools/bundle-test.sh ($place -replace "\\", "/" -replace "^C:", "/c") $Version
if ($LASTEXITCODE -ne 0) { throw "failed: the installed jez" }

Run "$place\unins000.exe"
Start-Sleep 3 # it ends in the background
if (Test-Path "$place\bin") { throw "failed: something is still in $place" }
if ((UserPath).TrimEnd(";") -ne "$before".TrimEnd(";")) { throw "failed: the path was '$before' and is '$(UserPath)'" }
Write-Output "the installer works"
