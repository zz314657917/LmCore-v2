[CmdletBinding()]
param(
    [string]$CellId = "cell-08",
    [string]$BlackBoxProRoot = "F:/mcplugins/BlackBoxPro-dev-2.0",
    [string]$BaseCellConfigPath = "",
    [string]$PaperJar = "F:/minecraft/test-cells/artifacts/paper-1.20.1-196.jar",
    [string]$PlaceholderApiJar = "",
    [string]$NeigeItemsJar = "",
    [string]$NeigeItemsProbeExpression = "ni-ExampleItem::{}*1",
    [string]$NeigeItemsExpectedItemId = "ExampleItem",
    [string]$TempServerRoot = "F:/minecraft/test-cells/tmp-paper-1201-neigeitems",
    [string]$DevStackEnvPath = "F:/mcplugins/dev-stack/.env",
    [string]$MySqlClientConfigPath = "",
    [string]$Owner = "",
    [switch]$SkipBuild,
    [switch]$KeepServerDir,
    [switch]$Json
)

$ErrorActionPreference = "Stop"
$OutputEncoding = [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)

$RepoRoot = Split-Path -Parent $PSScriptRoot
$DiagnosticsScript = Join-Path $PSScriptRoot "Invoke-TestCellLmCoreDiagnostics.ps1"
if ([string]::IsNullOrWhiteSpace($BaseCellConfigPath)) {
    $BaseCellConfigPath = Join-Path $BlackBoxProRoot "scripts/test-cells/cells-1201.json"
}
if ([string]::IsNullOrWhiteSpace($Owner)) {
    $Owner = "lmcore-paper-ni-" + [DateTime]::UtcNow.ToString("yyyyMMdd-HHmmss") + "-" + $PID
}

$Result = [ordered]@{
    ok = $false
    cellId = $CellId
    owner = $Owner
    startedAt = (Get-Date).ToString("s")
    tempConfigPath = $null
    tempServerDir = $null
    tempMySqlClientConfigPath = $null
    diagnostics = $null
    cleanup = [ordered]@{
        tempConfigRemoved = $null
        tempServerRemoved = $null
        tempMySqlClientConfigRemoved = $null
    }
    errors = @()
}

function Add-SmokeError {
    param([string]$Message)
    $Result.errors = @($Result.errors) + @($Message)
}

function Complete-SmokeResult {
    $Result.finishedAt = (Get-Date).ToString("s")
    if ($Json) {
        [pscustomobject]$Result | ConvertTo-Json -Depth 30
    } else {
        [pscustomobject]$Result
    }
}

function Assert-FileExists {
    param(
        [string]$Path,
        [string]$Label
    )
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) {
        throw "$Label not found: $Path"
    }
}

function Resolve-DownloadArtifact {
    param([string]$FileName)

    $candidates = New-Object System.Collections.Generic.List[string]
    $candidates.Add((Join-Path "F:/" $FileName)) | Out-Null
    foreach ($directory in @(Get-ChildItem -LiteralPath "F:/" -Directory -Filter "360*" -ErrorAction SilentlyContinue)) {
        $candidates.Add((Join-Path $directory.FullName $FileName)) | Out-Null
    }
    foreach ($candidate in @($candidates)) {
        if (Test-Path -LiteralPath $candidate -PathType Leaf) {
            return (Resolve-Path -LiteralPath $candidate).ProviderPath
        }
    }
    throw "Download artifact not found: $FileName"
}

function Read-EnvValue {
    param(
        [string]$Path,
        [string]$Name,
        [string]$DefaultValue = $null
    )

    if (-not (Test-Path -LiteralPath $Path)) {
        throw "Dev-stack env file not found: $Path"
    }
    $line = Get-Content -LiteralPath $Path -Encoding UTF8 | Where-Object { $_ -match "^$([Regex]::Escape($Name))=" } | Select-Object -First 1
    if ([string]::IsNullOrWhiteSpace($line)) {
        if ($null -ne $DefaultValue) {
            return $DefaultValue
        }
        throw "Dev-stack env value missing: $Name"
    }
    return ($line -replace "^$([Regex]::Escape($Name))=", '').Trim().Trim('"')
}

function New-TemporaryMySqlClientConfig {
    param(
        [string]$HostName,
        [int]$Port,
        [string]$User,
        [string]$Password
    )

    $path = Join-Path ([System.IO.Path]::GetTempPath()) ("lmcore-paper-ni-mysql-" + [Guid]::NewGuid().ToString("N") + ".ini")
    $content = @"
[client]
host=$HostName
port=$Port
user=$User
password=$Password
"@
    [System.IO.File]::WriteAllText($path, $content, [System.Text.UTF8Encoding]::new($false))
    return $path
}

function Resolve-MySqlClientConfigPath {
    if (-not [string]::IsNullOrWhiteSpace($MySqlClientConfigPath)) {
        return $MySqlClientConfigPath
    }
    $mysqlPort = [int](Read-EnvValue -Path $DevStackEnvPath -Name "LM_DEV_MYSQL_PORT" -DefaultValue "3307")
    $rootPassword = Read-EnvValue -Path $DevStackEnvPath -Name "LM_DEV_MYSQL_ROOT_PASSWORD"
    $path = New-TemporaryMySqlClientConfig -HostName "127.0.0.1" -Port $mysqlPort -User "root" -Password $rootPassword
    $Result.tempMySqlClientConfigPath = $path
    return $path
}

function Read-JsonFile {
    param([string]$Path)
    if (-not (Test-Path -LiteralPath $Path)) {
        throw "JSON file not found: $Path"
    }
    return Get-Content -Raw -Encoding UTF8 -LiteralPath $Path | ConvertFrom-Json
}

function Write-JsonFile {
    param(
        [string]$Path,
        [object]$Value
    )
    $json = $Value | ConvertTo-Json -Depth 20
    [System.IO.File]::WriteAllText($Path, $json, [System.Text.UTF8Encoding]::new($false))
}

function Copy-DirectoryContent {
    param(
        [string]$Source,
        [string]$Destination
    )
    if (-not (Test-Path -LiteralPath $Source -PathType Container)) {
        return
    }
    if (-not (Test-Path -LiteralPath $Destination)) {
        New-Item -ItemType Directory -Path $Destination -Force | Out-Null
    }
    Copy-Item -LiteralPath (Join-Path $Source "*") -Destination $Destination -Recurse -Force
}

function New-PaperServerDirectory {
    param(
        [object]$BaseCell,
        [string]$ServerDir
    )

    if (Test-Path -LiteralPath $ServerDir) {
        Remove-Item -LiteralPath $ServerDir -Recurse -Force
    }
    foreach ($requiredProperty in @("serverDir", "serverJava", "serverMinMemoryMb", "serverMaxMemoryMb", "serverPort", "pluginHttpPort", "modHttpPort")) {
        $propertyValue = $BaseCell.PSObject.Properties[$requiredProperty].Value
        if ([string]::IsNullOrWhiteSpace([string]$propertyValue)) {
            throw "Base cell property is required for Paper smoke: $requiredProperty"
        }
    }
    New-Item -ItemType Directory -Path $ServerDir -Force | Out-Null
    New-Item -ItemType Directory -Path (Join-Path $ServerDir "plugins") -Force | Out-Null
    New-Item -ItemType Directory -Path (Join-Path $ServerDir "plugins/BlackBoxPro") -Force | Out-Null

    Copy-Item -LiteralPath $PaperJar -Destination (Join-Path $ServerDir "paper.jar") -Force

    $blackBoxJar = Get-ChildItem -LiteralPath (Join-Path $BaseCell.serverDir "plugins") -Filter "BlackBoxPro*.jar" -File -ErrorAction Stop |
        Select-Object -First 1
    if (-not $blackBoxJar) {
        throw "BlackBoxPro plugin jar not found in base cell: $($BaseCell.serverDir)"
    }
    Copy-Item -LiteralPath $blackBoxJar.FullName -Destination (Join-Path $ServerDir ("plugins/" + $blackBoxJar.Name)) -Force

    foreach ($name in @("bukkit.yml", "spigot.yml", "commands.yml", "permissions.yml")) {
        $source = Join-Path $BaseCell.serverDir $name
        if (Test-Path -LiteralPath $source) {
            Copy-Item -LiteralPath $source -Destination (Join-Path $ServerDir $name) -Force
        }
    }
    Copy-DirectoryContent -Source (Join-Path $BaseCell.serverDir "plugins/BlackBoxPro") -Destination (Join-Path $ServerDir "plugins/BlackBoxPro")

    [System.IO.File]::WriteAllText((Join-Path $ServerDir "eula.txt"), "eula=true`r`n", [System.Text.UTF8Encoding]::new($false))
    [System.IO.File]::WriteAllText((Join-Path $ServerDir "ops.json"), "[]`r`n", [System.Text.UTF8Encoding]::new($false))

    $serverProperties = @(
        "server-port=$($BaseCell.serverPort)",
        "online-mode=false",
        "enforce-secure-profile=false",
        "difficulty=peaceful",
        "gamemode=survival",
        "spawn-protection=0",
        "view-distance=4",
        "simulation-distance=4",
        "enable-command-block=false",
        "motd=LmCore Paper 1.20.1 NI smoke"
    ) -join "`r`n"
    [System.IO.File]::WriteAllText((Join-Path $ServerDir "server.properties"), $serverProperties + "`r`n", [System.Text.UTF8Encoding]::new($false))

    $blackBoxConfig = @(
        "# BlackBoxPro plugin config",
        "debug: false",
        "response-timeout-ms: 10000",
        "http-port: $($BaseCell.pluginHttpPort)",
        "test-mode: dual",
        "mod-http-address: `"http://localhost:$($BaseCell.modHttpPort)`"",
        ""
    ) -join "`r`n"
    [System.IO.File]::WriteAllText((Join-Path $ServerDir "plugins/BlackBoxPro/config.yml"), $blackBoxConfig, [System.Text.UTF8Encoding]::new($false))

    $runBat = @"
@echo off
setlocal
cd /d "%~dp0"
"$($BaseCell.serverJava)" -Xms$($BaseCell.serverMinMemoryMb)M -Xmx$($BaseCell.serverMaxMemoryMb)M -jar paper.jar nogui
"@
    [System.IO.File]::WriteAllText((Join-Path $ServerDir "run.bat"), $runBat, [System.Text.UTF8Encoding]::new($false))
}

function New-PaperCellConfig {
    param(
        [string]$ConfigPath,
        [string]$ServerDir
    )

    $base = Read-JsonFile -Path $BaseCellConfigPath
    $baseCell = $base.cells | Where-Object { $_.id -eq $CellId } | Select-Object -First 1
    if (-not $baseCell) {
        throw "Base 1.20.1 cell not found: $CellId"
    }

    $merged = [ordered]@{}
    foreach ($property in $base.defaults.PSObject.Properties) {
        $merged[$property.Name] = $property.Value
    }
    foreach ($property in $baseCell.PSObject.Properties) {
        $merged[$property.Name] = $property.Value
    }
    foreach ($requiredProperty in @("serverJava", "serverMinMemoryMb", "serverMaxMemoryMb", "botJava", "botMinMemoryMb", "botMaxMemoryMb", "botPlayer", "botVersionName", "botWorkspaceRoot", "botVersionDir", "assetsDir", "librariesDir", "serverPort", "pluginHttpPort", "modHttpPort")) {
        if ([string]::IsNullOrWhiteSpace([string]$merged[$requiredProperty])) {
            throw "Base cell property is required for Paper cell config: $requiredProperty"
        }
    }
    $merged.serverDir = $ServerDir
    $merged.playerDataDir = (Join-Path $ServerDir "plugins/BlackBoxPro/playerdata")
    $merged.serverJar = "paper.jar"

    $paperConfig = [ordered]@{
        version = 1
        defaultCellId = $CellId
        defaults = [ordered]@{
            enabled = $true
            serverJava = $merged.serverJava
            serverMinMemoryMb = $merged.serverMinMemoryMb
            serverMaxMemoryMb = $merged.serverMaxMemoryMb
            botJava = $merged.botJava
            botMinMemoryMb = $merged.botMinMemoryMb
            botMaxMemoryMb = $merged.botMaxMemoryMb
            botPlayer = $merged.botPlayer
            botVersionName = $merged.botVersionName
            visitorName = $merged.visitorName
            visitorUuid = $merged.visitorUuid
            ownerName = $merged.ownerName
            ownerUuid = $merged.ownerUuid
        }
        cells = @([ordered]@{
            id = $CellId
            label = "paper1201-neigeitems-$CellId"
            enabled = $true
            serverDir = $merged.serverDir
            playerDataDir = $merged.playerDataDir
            botWorkspaceRoot = $merged.botWorkspaceRoot
            botVersionDir = $merged.botVersionDir
            assetsDir = $merged.assetsDir
            librariesDir = $merged.librariesDir
            serverPort = $merged.serverPort
            pluginHttpPort = $merged.pluginHttpPort
            modHttpPort = $merged.modHttpPort
        })
    }
    Write-JsonFile -Path $ConfigPath -Value $paperConfig
    return [pscustomobject]$merged
}

try {
    Assert-FileExists -Path $DiagnosticsScript -Label "Diagnostics script"
    if ([string]::IsNullOrWhiteSpace($PlaceholderApiJar)) {
        $PlaceholderApiJar = Resolve-DownloadArtifact -FileName "PlaceholderAPI-2.11.6.jar"
    }
    if ([string]::IsNullOrWhiteSpace($NeigeItemsJar)) {
        $NeigeItemsJar = Resolve-DownloadArtifact -FileName "NeigeItems-1.21.151.jar"
    }
    Assert-FileExists -Path $PaperJar -Label "Paper 1.20.1 jar"
    Assert-FileExists -Path $PlaceholderApiJar -Label "PlaceholderAPI jar"
    Assert-FileExists -Path $NeigeItemsJar -Label "NeigeItems jar"

    $lockRoot = Join-Path (Split-Path -Parent $BaseCellConfigPath) "locks"
    if (-not (Test-Path -LiteralPath $lockRoot)) {
        New-Item -ItemType Directory -Path $lockRoot -Force | Out-Null
    }
    $tempConfigPath = Join-Path (Split-Path -Parent $BaseCellConfigPath) ("cells-1201-paper-ni-" + [Guid]::NewGuid().ToString("N") + ".json")
    $tempServerDir = Join-Path $TempServerRoot ($CellId + "-" + [DateTime]::UtcNow.ToString("yyyyMMddHHmmssfff"))
    $Result.tempConfigPath = $tempConfigPath
    $Result.tempServerDir = $tempServerDir
    $diagnosticMySqlConfigPath = Resolve-MySqlClientConfigPath

    $base = Read-JsonFile -Path $BaseCellConfigPath
    $baseCell = $base.cells | Where-Object { $_.id -eq $CellId } | Select-Object -First 1
    if (-not $baseCell) {
        throw "Base 1.20.1 cell not found: $CellId"
    }
    $baseMerged = [ordered]@{}
    foreach ($property in $base.defaults.PSObject.Properties) {
        $baseMerged[$property.Name] = $property.Value
    }
    foreach ($property in $baseCell.PSObject.Properties) {
        $baseMerged[$property.Name] = $property.Value
    }
    New-PaperServerDirectory -BaseCell ([pscustomobject]$baseMerged) -ServerDir $tempServerDir
    New-PaperCellConfig -ConfigPath $tempConfigPath -ServerDir $tempServerDir | Out-Null

    $diagnosticArgs = @(
        "-CellId", $CellId,
        "-BlackBoxProRoot", $BlackBoxProRoot,
        "-CellConfigPath", $tempConfigPath,
        "-Owner", $Owner,
        "-MySqlClientConfigPath", $diagnosticMySqlConfigPath,
        "-SkipChatSmoke",
        "-ExtraPluginJars", ($PlaceholderApiJar + "," + $NeigeItemsJar),
        "-ExtraPluginDataDirs", "NeigeItems",
        "-SeedNeigeItemsDefaultData",
        "-ExpectMythicMobsItemState", "missing",
        "-ExpectNeigeItemsItemState", "success",
        "-NeigeItemsProbeExpression", $NeigeItemsProbeExpression,
        "-NeigeItemsExpectedItemId", $NeigeItemsExpectedItemId,
        "-RunNeigeItemsItemGiveSmoke",
        "-Json"
    )
    if ($SkipBuild) {
        $diagnosticArgs = @($diagnosticArgs) + @("-SkipBuild")
    }

    $output = & powershell -NoProfile -ExecutionPolicy Bypass -File $DiagnosticsScript @diagnosticArgs 2>&1
    $exitCode = $LASTEXITCODE
    $text = ([string]::Join([Environment]::NewLine, @($output | ForEach-Object { [string]$_ }))).Trim()
    $jsonText = $text
    $jsonStart = $jsonText.IndexOf("{")
    if ($jsonStart -gt 0) {
        $jsonText = $jsonText.Substring($jsonStart)
    }
    $diagJson = $null
    if (-not [string]::IsNullOrWhiteSpace($jsonText)) {
        $diagJson = $jsonText | ConvertFrom-Json
    }
    $Result.diagnostics = [ordered]@{
        exitCode = $exitCode
        json = $diagJson
        outputTail = if ($text.Length -gt 4000) { $text.Substring($text.Length - 4000) } else { $text }
    }
    if ($exitCode -ne 0 -or -not $diagJson -or -not $diagJson.ok) {
        throw "Paper 1.20.1 NeigeItems diagnostics failed."
    }
    $Result.ok = $true
} catch {
    Add-SmokeError $_.Exception.Message
    if (-not [string]::IsNullOrWhiteSpace([string]$_.ScriptStackTrace)) {
        Add-SmokeError $_.ScriptStackTrace
    }
    $Result.ok = $false
    if (-not $Json) {
        Write-Error $_.Exception.Message
    }
} finally {
    try {
        if ($Result.tempConfigPath -and (Test-Path -LiteralPath $Result.tempConfigPath)) {
            Remove-Item -LiteralPath $Result.tempConfigPath -Force
        }
        $Result.cleanup.tempConfigRemoved = (-not $Result.tempConfigPath -or -not (Test-Path -LiteralPath $Result.tempConfigPath))
    } catch {
        $Result.cleanup.tempConfigRemoved = $false
        Add-SmokeError ("Failed to remove temp config: " + $_.Exception.Message)
    }
    try {
        if (-not $KeepServerDir -and $Result.tempServerDir -and (Test-Path -LiteralPath $Result.tempServerDir)) {
            Remove-Item -LiteralPath $Result.tempServerDir -Recurse -Force
        }
        $Result.cleanup.tempServerRemoved = ($KeepServerDir -or -not $Result.tempServerDir -or -not (Test-Path -LiteralPath $Result.tempServerDir))
    } catch {
        $Result.cleanup.tempServerRemoved = $false
        Add-SmokeError ("Failed to remove temp server dir: " + $_.Exception.Message)
    }
    try {
        if ($Result.tempMySqlClientConfigPath -and (Test-Path -LiteralPath $Result.tempMySqlClientConfigPath)) {
            Remove-Item -LiteralPath $Result.tempMySqlClientConfigPath -Force
        }
        $Result.cleanup.tempMySqlClientConfigRemoved = (-not $Result.tempMySqlClientConfigPath -or -not (Test-Path -LiteralPath $Result.tempMySqlClientConfigPath))
    } catch {
        $Result.cleanup.tempMySqlClientConfigRemoved = $false
        Add-SmokeError ("Failed to remove temporary MySQL client config: " + $_.Exception.Message)
    }
    Complete-SmokeResult
}

if (-not $Result.ok) {
    exit 1
}
