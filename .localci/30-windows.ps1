# localci.timeout: 20m
# The whole run on Windows 11, from the files people download.
$ErrorActionPreference = 'Stop'
$release = Join-Path $env:LOCALCI_ARTIFACTS 'release'
$classes = Join-Path $env:LOCALCI_ARTIFACTS 'classes'
"Testing on $((Get-CimInstance Win32_OperatingSystem).Caption), PowerShell $($PSVersionTable.PSVersion)"

$problems = $null
[void][Management.Automation.Language.Parser]::ParseFile((Resolve-Path minecraftai.ps1), [ref]$null, [ref]$problems)
if ($problems) { $problems; throw 'minecraftai.ps1 has errors' }

'== the one-line command, from the downloads alone'
$env:MINECRAFT_AI_HOME = Join-Path $env:TEMP ('mcai-' + [guid]::NewGuid())
$env:MINECRAFT_AI_ASSETS = $release
$script = Get-Content -Raw minecraftai.ps1
$out = & ([scriptblock]::Create($script)) version | Out-String
$out
if ($out -notmatch 'minecraft-ai \d') { throw 'the piped script did not run' }
$ErrorActionPreference = 'Continue'
$out = Invoke-Expression $script 2>&1 | Out-String
$ErrorActionPreference = 'Stop'
if ($out -notmatch 'Prism Launcher was not found') { $out; throw 'no explanation without Prism' }

'== the whole run'
$java = (Get-ChildItem "$env:MINECRAFT_AI_HOME\java-*\bin\java.exe").FullName
$app = (Get-ChildItem "$env:MINECRAFT_AI_HOME" -Directory -Filter 'app-*').FullName
& $java '-Dfile.encoding=UTF-8' '-Dstdout.encoding=UTF-8' -cp $classes mcai.EndToEnd $app $release $classes
if ($LASTEXITCODE -ne 0) { throw "the test failed ($LASTEXITCODE)" }
Remove-Item -Recurse -Force $env:MINECRAFT_AI_HOME
