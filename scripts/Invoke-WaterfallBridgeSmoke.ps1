[CmdletBinding()]
param(
    [string]$PlayerName = "",
    [string]$TargetServer = "",
    [string]$Maven = "mvn",
    [switch]$SkipBuild,
    [switch]$Package,
    [switch]$UseTestCellBc,
    [switch]$DryRun,
    [switch]$KeepDeployment,
    [string]$BlackBoxProRoot = "F:/mcplugins/BlackBoxPro-dev-2.0",
    [string]$BcConfigPath = "",
    [string]$CellConfigPath = "",
    [string]$BotCellId = "cell-02",
    [string]$DefaultBackendId = "cell-02",
    [string]$TargetBackendId = "cell-03",
    [string[]]$BackendCellIds = @(),
    [string]$BcConnectHost = "localhost",
    [string]$Owner = "",
    [string]$SharedSecret = "lmcore-test-cell-secret"
)

$ErrorActionPreference = "Stop"
$OutputEncoding = [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)

$RepoRoot = Split-Path -Parent $PSScriptRoot
$CorePom = Join-Path $RepoRoot "pom.xml"
$BridgePom = Join-Path $RepoRoot "waterfall-bridge/pom.xml"
$CoreJar = Join-Path $RepoRoot "target/lm-core-1.1.0-SNAPSHOT.jar"
$BridgeJar = Join-Path $RepoRoot "waterfall-bridge/target/lm-core-waterfall-bridge-1.1.0-SNAPSHOT.jar"
$DeploymentSnapshots = New-Object System.Collections.Generic.List[object]

function Invoke-MavenGoal {
    param(
        [string]$PomPath,
        [string]$Goal
    )

    Write-Host "[LmCore] Running Maven goal: $Goal ($PomPath)"
    & $Maven -f $PomPath $Goal
    if ($LASTEXITCODE -ne 0) {
        throw "Maven goal failed: $Goal ($PomPath)"
    }
}

function Read-JsonFile {
    param([string]$Path)

    if (-not (Test-Path -LiteralPath $Path)) {
        throw "JSON file not found: $Path"
    }
    return Get-Content -Raw -Encoding UTF8 -LiteralPath $Path | ConvertFrom-Json
}

function Resolve-RelativePath {
    param(
        [string]$BaseDir,
        [string]$Path
    )

    if ([string]::IsNullOrWhiteSpace($Path)) {
        return $null
    }
    if ([System.IO.Path]::IsPathRooted($Path)) {
        return [System.IO.Path]::GetFullPath($Path)
    }
    return [System.IO.Path]::GetFullPath((Join-Path $BaseDir $Path))
}

function Get-NormalizedBackendIds {
    $ids = @($BackendCellIds)
    if ($ids.Count -eq 1 -and $ids[0] -match ',') {
        $ids = @($ids[0].Split(',') | ForEach-Object { $_.Trim() } | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
    }
    if ($ids.Count -eq 0) {
        $ids = @($DefaultBackendId, $TargetBackendId)
    }

    $seen = New-Object 'System.Collections.Generic.HashSet[string]' ([System.StringComparer]::OrdinalIgnoreCase)
    $ordered = New-Object System.Collections.Generic.List[string]
    foreach ($id in @($ids | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })) {
        if ($seen.Add([string]$id)) {
            $ordered.Add([string]$id) | Out-Null
        }
    }
    if (-not $seen.Contains($DefaultBackendId)) {
        $ordered.Insert(0, $DefaultBackendId)
    }
    return @($ordered.ToArray())
}

function Get-TestCellById {
    param(
        [object]$Config,
        [string]$CellId
    )

    $matches = @($Config.cells | Where-Object { $_.id -eq $CellId } | Select-Object -First 1)
    if ($matches.Count -eq 0) {
        throw "test-cell not found: $CellId"
    }
    return $matches[0]
}

function Save-FileSnapshot {
    param([string]$Path)

    $resolved = [System.IO.Path]::GetFullPath($Path)
    $exists = Test-Path -LiteralPath $resolved
    $content = if ($exists) { [System.IO.File]::ReadAllText($resolved, [System.Text.UTF8Encoding]::new($false)) } else { $null }
    $DeploymentSnapshots.Add([pscustomobject]@{
        path = $resolved
        exists = $exists
        content = $content
    }) | Out-Null
}

function Restore-DeploymentSnapshots {
    for ($i = $DeploymentSnapshots.Count - 1; $i -ge 0; $i--) {
        $snapshot = $DeploymentSnapshots[$i]
        if ($snapshot.exists) {
            $dir = Split-Path -Parent $snapshot.path
            if (-not (Test-Path -LiteralPath $dir)) {
                New-Item -ItemType Directory -Path $dir -Force | Out-Null
            }
            [System.IO.File]::WriteAllText($snapshot.path, [string]$snapshot.content, [System.Text.UTF8Encoding]::new($false))
        } elseif (Test-Path -LiteralPath $snapshot.path) {
            Remove-Item -LiteralPath $snapshot.path -Force
        }
    }
}

function Set-BackendLmCoreConfig {
    param(
        [string]$ConfigPath,
        [string]$ServerId
    )

    $templatePath = Join-Path $RepoRoot "src/main/resources/config.yml"
    $content = if (Test-Path -LiteralPath $ConfigPath) {
        [System.IO.File]::ReadAllText($ConfigPath, [System.Text.UTF8Encoding]::new($false))
    } else {
        [System.IO.File]::ReadAllText($templatePath, [System.Text.UTF8Encoding]::new($false))
    }
    $serverIdRegex = [regex]::new('(?m)^(  id:\s*).+$')
    $sharedSecretRegex = [regex]::new('(?m)^(    shared-secret:\s*).+$')
    $content = $serverIdRegex.Replace($content, ('$1' + $ServerId), 1)
    $content = $sharedSecretRegex.Replace($content, ('$1"' + $SharedSecret + '"'), 1)
    $dir = Split-Path -Parent $ConfigPath
    if (-not (Test-Path -LiteralPath $dir)) {
        New-Item -ItemType Directory -Path $dir -Force | Out-Null
    }
    [System.IO.File]::WriteAllText($ConfigPath, $content, [System.Text.UTF8Encoding]::new($false))
}

function Set-BridgeConfig {
    param([string]$ConfigPath)

    $templatePath = Join-Path $RepoRoot "waterfall-bridge/src/main/resources/config.yml"
    $content = [System.IO.File]::ReadAllText($templatePath, [System.Text.UTF8Encoding]::new($false))
    $sharedSecretRegex = [regex]::new('(?m)^(  shared-secret:\s*).+$')
    $content = $sharedSecretRegex.Replace($content, ('$1"' + $SharedSecret + '"'), 1)
    $dir = Split-Path -Parent $ConfigPath
    if (-not (Test-Path -LiteralPath $dir)) {
        New-Item -ItemType Directory -Path $dir -Force | Out-Null
    }
    [System.IO.File]::WriteAllText($ConfigPath, $content, [System.Text.UTF8Encoding]::new($false))
}

function Deploy-LmCoreToTestCells {
    if (-not (Test-Path -LiteralPath $CoreJar)) {
        throw "LmCore jar not found: $CoreJar"
    }
    if (-not (Test-Path -LiteralPath $BridgeJar)) {
        throw "Waterfall bridge jar not found: $BridgeJar"
    }

    if ([string]::IsNullOrWhiteSpace($CellConfigPath)) {
        $CellConfigPath = Join-Path $BlackBoxProRoot "scripts/test-cells/cells.json"
    }
    if ([string]::IsNullOrWhiteSpace($BcConfigPath)) {
        $BcConfigPath = Join-Path $BlackBoxProRoot "scripts/test-cells/cells-bc.json"
    }

    $cellConfig = Read-JsonFile -Path $CellConfigPath
    $bcConfig = Read-JsonFile -Path $BcConfigPath
    $bcBaseDir = Split-Path -Parent ([System.IO.Path]::GetFullPath($BcConfigPath))
    $bcServerDir = Resolve-RelativePath -BaseDir $bcBaseDir -Path $bcConfig.serverDir
    $backendIds = Get-NormalizedBackendIds

    foreach ($cellId in $backendIds) {
        $cell = Get-TestCellById -Config $cellConfig -CellId $cellId
        $pluginDir = Join-Path $cell.serverDir "plugins"
        $lmCoreJarTarget = Join-Path $pluginDir "LmCore.jar"
        $lmCoreConfigTarget = Join-Path $pluginDir "LmCore/config.yml"
        Save-FileSnapshot -Path $lmCoreJarTarget
        Save-FileSnapshot -Path $lmCoreConfigTarget
        if (-not $DryRun) {
            if (-not (Test-Path -LiteralPath $pluginDir)) {
                New-Item -ItemType Directory -Path $pluginDir -Force | Out-Null
            }
            Copy-Item -LiteralPath $CoreJar -Destination $lmCoreJarTarget -Force
            Set-BackendLmCoreConfig -ConfigPath $lmCoreConfigTarget -ServerId $cellId
        }
        Write-Host "[LmCore] Prepared backend $cellId -> $lmCoreJarTarget"
    }

    $bcPluginDir = Join-Path $bcServerDir "plugins"
    $bridgeJarTarget = Join-Path $bcPluginDir (Split-Path -Leaf $BridgeJar)
    $bridgeConfigTarget = Join-Path $bcPluginDir "LmCoreWaterfallBridge/config.yml"
    Save-FileSnapshot -Path $bridgeJarTarget
    Save-FileSnapshot -Path $bridgeConfigTarget
    if (-not $DryRun) {
        if (-not (Test-Path -LiteralPath $bcPluginDir)) {
            New-Item -ItemType Directory -Path $bcPluginDir -Force | Out-Null
        }
        Copy-Item -LiteralPath $BridgeJar -Destination $bridgeJarTarget -Force
        Set-BridgeConfig -ConfigPath $bridgeConfigTarget
    }
    Write-Host "[LmCore] Prepared BC bridge -> $bridgeJarTarget"
}

function Invoke-TestCellBcSmoke {
    $scriptPath = Join-Path $BlackBoxProRoot "scripts/test-cells/Run-TestCellBcSmoke.ps1"
    if (-not (Test-Path -LiteralPath $scriptPath)) {
        throw "Run-TestCellBcSmoke.ps1 not found: $scriptPath"
    }

    $backendIds = Get-NormalizedBackendIds
    $args = @(
        "-BotCellId", $BotCellId,
        "-DefaultBackendId", $DefaultBackendId,
        "-TargetBackendId", $TargetBackendId,
        "-BackendCellIds", ($backendIds -join ","),
        "-BcConnectHost", $BcConnectHost,
        "-CrossServerCommandTemplate", "lmcorebridge send {target}"
    )
    if (-not [string]::IsNullOrWhiteSpace($BcConfigPath)) {
        $args += @("-BcConfigPath", $BcConfigPath)
    }
    if (-not [string]::IsNullOrWhiteSpace($CellConfigPath)) {
        $args += @("-CellConfigPath", $CellConfigPath)
    }
    if (-not [string]::IsNullOrWhiteSpace($Owner)) {
        $args += @("-Owner", $Owner)
    }

    Write-Host "[LmCore] Running BC smoke with command template: lmcorebridge send {target}"
    & powershell -ExecutionPolicy Bypass -File $scriptPath @args
    if ($LASTEXITCODE -ne 0) {
        throw "Run-TestCellBcSmoke failed."
    }
}

if (-not (Test-Path -LiteralPath $BridgePom)) {
    throw "waterfall bridge pom not found: $BridgePom"
}
if (-not (Test-Path -LiteralPath $CorePom)) {
    throw "LmCore pom not found: $CorePom"
}

if (-not $SkipBuild) {
    if ($Package -or $UseTestCellBc) {
        Invoke-MavenGoal $CorePom "package"
        Invoke-MavenGoal $BridgePom "package"
    } else {
        Invoke-MavenGoal $BridgePom "test"
    }
}

if ($UseTestCellBc) {
    try {
        Deploy-LmCoreToTestCells
        if ($DryRun) {
            Write-Host "[LmCore] DryRun enabled; skipped starting BC/test-cells."
        } else {
            Invoke-TestCellBcSmoke
        }
    } finally {
        if ($KeepDeployment) {
            Write-Host "[LmCore] KeepDeployment enabled; temporary test-cell files were not restored."
        } else {
            Restore-DeploymentSnapshots
        }
    }
}

Write-Host ""
Write-Host "[LmCore] Waterfall bridge bot smoke checklist"
Write-Host "1. Start the proxy with LmCoreWaterfallBridge loaded."
Write-Host "2. Make sure Bukkit LmCore and Waterfall bridge use the same player-state channel and shared secret."
Write-Host "3. Run on proxy console: lmcorebridge servers"

$HasPlayer = -not [string]::IsNullOrWhiteSpace($PlayerName)
$HasTarget = -not [string]::IsNullOrWhiteSpace($TargetServer)
if ($HasPlayer -and $HasTarget) {
    Write-Host "4. Run on proxy console: lmcorebridge send $PlayerName $TargetServer"
    Write-Host "5. Or run as bot/player: /lmcorebridge send $TargetServer"
} else {
    Write-Host "4. Re-run with -PlayerName <name> -TargetServer <server> to print exact transfer commands."
    Write-Host "5. Manual command format: lmcorebridge send <player> <server>"
    Write-Host "6. Bot/player command format: /lmcorebridge send <server>"
}

Write-Host ""
Write-Host "[LmCore] Expected result: transfer succeeds only after source Bukkit prepares player-state transfer intent."
Write-Host "[LmCore] Failure result: transfer is cancelled and the configured player-state fail message is shown."
if ($UseTestCellBc) {
    Write-Host "[LmCore] Test-cell mode command template: lmcorebridge send {target}"
}
