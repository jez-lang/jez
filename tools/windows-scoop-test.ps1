# Installs the package for Windows with Scoop. The files come from this folder, because there is no release yet.
param([string]$Version)
$ErrorActionPreference = "Stop"
$name = "jez-$Version-windows-x64.zip"
$server = Start-Process python -ArgumentList "-m", "http.server", "8123", "--bind", "127.0.0.1", "--directory", "bundles" -PassThru
try {
  $sha256 = (Get-FileHash "bundles/$name" -Algorithm SHA256).Hash.ToLower()
  $file = "$env:RUNNER_TEMP\jez.json"
  (Get-Content tools/scoop.json -Raw).Replace("https://github.com/jez-lang/jez/releases/download/v@version@", "http://127.0.0.1:8123").Replace("@version@", $Version).Replace("@sha256@", $sha256) | Set-Content $file
  Invoke-RestMethod https://get.scoop.sh -OutFile "$env:RUNNER_TEMP\install.ps1"
  & "$env:RUNNER_TEMP\install.ps1" -RunAsAdmin
  $env:PATH = "$HOME\scoop\shims;$env:PATH"
  scoop install $file
  # A new terminal has what Scoop wrote into the variables of the user, and neither Java nor clang.
  $env:PATH = [Environment]::GetEnvironmentVariable("Path", "User") + ";C:\Windows\System32"
  $env:JAVA_HOME = $null
  Set-Location $env:RUNNER_TEMP
  'fn main(): Unit = print("Hello, ${1 + 1}")' | Set-Content hello.jez
  $found = jez run hello.jez
  if ($found -ne "Hello, 2") { throw "failed: found '$found'" }
  Write-Output "Scoop works"
}
finally { Stop-Process $server }
