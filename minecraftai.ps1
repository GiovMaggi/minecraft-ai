# Plays Minecraft with an AI friend, on Windows 10 and 11.
#   .\minecraftai.ps1          open the world (the bot joins, then your own Minecraft)
#   .\minecraftai.ps1 stop     save the world and close everything
#   .\minecraftai.ps1 help     all commands
# Everything it needs comes from this project, apart from Minecraft itself (from Mojang).
& {
    param([string[]] $Commands, [string] $Here)
    $ErrorActionPreference = 'Stop'
    $ProgressPreference = 'SilentlyContinue'

    $Version = '1.1.0'
    $Repo = 'https://github.com/GiovMaggi/minecraft-ai'
    $JavaFile = 'OpenJDK25U-jre_x64_windows_hotspot_25.0.5.1_2.zip'
    $JavaSha256 = '3260a1b9899f30ac80d737daafc053042c525249f52d066101fbf81d78d73f25'

    function Get-File([string] $Url, [string] $File) {
        [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
        for ($try = 1; ; $try++) {
            try {
                if (Test-Path -LiteralPath $Url) { Copy-Item -LiteralPath $Url -Destination "$File.part" -Force }
                else { Invoke-WebRequest -UseBasicParsing -Uri $Url -OutFile "$File.part" }
                break
            } catch {
                if ($try -ge 3) { throw "The download failed: $Url`n$($_.Exception.Message)`nCheck your internet connection and try again." }
                Start-Sleep -Seconds (2 * $try)
            }
        }
        Move-Item -LiteralPath "$File.part" -Destination $File -Force
    }

    # Unpacks a zip whose files sit in one top folder, and moves that folder into place.
    function Expand-Into([string] $Zip, [string] $Folder) {
        $new = "$Folder.new"
        if (Test-Path -LiteralPath $new) { Remove-Item -LiteralPath $new -Recurse -Force }
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        [IO.Compression.ZipFile]::ExtractToDirectory($Zip, $new)
        $top = @(Get-ChildItem -LiteralPath $new)
        if ($top.Count -ne 1) { throw 'The download is damaged. Try again.' }
        if (Test-Path -LiteralPath $Folder) { Remove-Item -LiteralPath $Folder -Recurse -Force }
        Move-Item -LiteralPath $top[0].FullName -Destination $Folder
        Remove-Item -LiteralPath $new -Recurse -Force
        Remove-Item -LiteralPath $Zip -Force
    }

    function Install-Commands([string] $Data, [string] $Runtime, [string] $App) {
        $bin = Join-Path $Data 'bin'
        New-Item -ItemType Directory -Force -Path $bin | Out-Null
        $names = @{
            minecraftai = ''
            minecraftkill = 'stop'
            minecraftswitchcodex = 'switch-codex'
            minecraftswitchclaude = 'switch-claude'
        }
        foreach ($name in $names.Keys) {
            $wrapper = @"
@echo off
setlocal DisableDelayedExpansion
"%~dp0..\$Runtime\bin\java.exe" -Xmx256m -Dfile.encoding=UTF-8 "-Dmcai.home=%~dp0.." "-Dmcai.source=%~dp0..\$App" -jar "%~dp0..\$App\minecraft-ai.jar" $($names[$name]) %*
exit /b %errorlevel%
"@
            Set-Content -LiteralPath (Join-Path $bin "$name.cmd") -Value $wrapper -Encoding ASCII
        }
        $userPath = [Environment]::GetEnvironmentVariable('Path', 'User')
        if (($userPath -split ';') -notcontains $bin) {
            $separator = if ($userPath -and -not $userPath.EndsWith(';')) { ';' } else { '' }
            [Environment]::SetEnvironmentVariable('Path', "$userPath$separator$bin", 'User')
        }
        if (($env:Path -split ';') -notcontains $bin) { $env:Path = "$bin;$env:Path" }
        Write-Host "Installed the Minecraft AI commands in $bin"
    }

    try {
        if (-not [Environment]::Is64BitOperatingSystem) { throw 'This needs 64-bit Windows.' }
        $data = if ($env:MINECRAFT_AI_HOME) { $env:MINECRAFT_AI_HOME } else { Join-Path $env:LOCALAPPDATA 'minecraft-ai' }
        $assets = if ($env:MINECRAFT_AI_ASSETS) { $env:MINECRAFT_AI_ASSETS } else { "$Repo/releases/download/v$Version" }
        $cache = Join-Path $data 'cache'
        New-Item -ItemType Directory -Force -Path $cache | Out-Null

        $install = $Commands -and $Commands[0] -eq 'install'
        # Next to this script when you downloaded the whole project; otherwise fetched once.
        if (-not $install -and $Here -and (Test-Path -LiteralPath (Join-Path $Here 'minecraft-ai.jar')) -and (Test-Path -LiteralPath (Join-Path $Here 'vendor\SHA256SUMS'))) {
            $source = $Here
        } else {
            $source = Join-Path $data "app-$Version"
            if (-not (Test-Path -LiteralPath (Join-Path $source 'minecraft-ai.jar'))) {
                Write-Host "Downloading minecraft-ai $Version..."
                $zip = Join-Path $cache 'app.zip'
                Get-File "$assets/minecraft-ai-$Version.zip" $zip
                Expand-Into $zip $source
            }
        }

        $javaHome = Join-Path $data "java-$($JavaSha256.Substring(0, 16))"
        $java = Join-Path $javaHome 'bin\java.exe'
        if (-not (Test-Path -LiteralPath $java)) {
            Write-Host 'Downloading Java (once)...'
            $zip = Join-Path $cache $JavaFile
            Get-File "$assets/$JavaFile" $zip
            if ((Get-FileHash -LiteralPath $zip -Algorithm SHA256).Hash -ne $JavaSha256) {
                Remove-Item -LiteralPath $zip -Force
                throw 'The Java download is damaged. Try again.'
            }
            Expand-Into $zip $javaHome
        }

        if ($install) {
            Install-Commands $data (Split-Path -Leaf $javaHome) (Split-Path -Leaf $source)
            $global:LASTEXITCODE = 0
            return
        }

        $ErrorActionPreference = 'Continue'
        & $java '-Xmx256m' '-Dfile.encoding=UTF-8' "-Dmcai.home=$data" "-Dmcai.source=$source" '-jar' (Join-Path $source 'minecraft-ai.jar') @Commands
        $global:LASTEXITCODE = $LASTEXITCODE
    } catch {
        Write-Host "`n$($_.Exception.Message)" -ForegroundColor Red
        $global:LASTEXITCODE = 1
    }
} -Commands $args -Here $PSScriptRoot
if ($PSCommandPath) { exit $LASTEXITCODE }
