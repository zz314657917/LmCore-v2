[CmdletBinding()]
param(
    [string]$Maven = 'mvn',
    [switch]$SkipBuild,
    [switch]$SkipDevStackPreflight,
    [switch]$Json,
    [string]$LmCoreRepoPath = 'F:/mcplugins/LmCore-v2',
    [string]$BlackBoxProRoot = 'F:/mcplugins/BlackBoxPro-dev-2.0',
    [string]$BcConfigPath = '',
    [string]$CellConfigPath = '',
    [string]$BotCellId = 'cell-02',
    [string]$SourceBackendId = 'cell-02',
    [string]$TargetBackendId = 'cell-03',
    [string]$BcConnectHost = 'localhost',
    [string]$Owner = '',
    [string]$SharedSecret = 'lmcore-test-cell-secret-32-bytes-minimum',
    [string]$DevStackEnvPath = 'F:/mcplugins/dev-stack/.env',
    [string]$SkinWardrobeRepoPath = 'F:/mcplugins/SkinWardrobe',
    [string]$LMMasterLootRepoPath = 'F:/mcplugins/LMMasterLoot',
    [string]$LmCoreJarPath = '',
    [string]$WaterfallBridgeJarPath = '',
    [string]$SkinWardrobeJarPath = '',
    [string]$LMMasterLootJarPath = ''
)

$ErrorActionPreference = 'Stop'
$OutputEncoding = [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)

$RepoRoot = Split-Path -Parent $PSScriptRoot
if ([string]::IsNullOrWhiteSpace($LmCoreJarPath)) {
    $LmCoreJarPath = Join-Path $LmCoreRepoPath 'target/lm-core-1.1.0-SNAPSHOT.jar'
}
if ([string]::IsNullOrWhiteSpace($WaterfallBridgeJarPath)) {
    $WaterfallBridgeJarPath = Join-Path $LmCoreRepoPath 'waterfall-bridge/target/lm-core-waterfall-bridge-1.1.0-SNAPSHOT.jar'
}
if ([string]::IsNullOrWhiteSpace($SkinWardrobeJarPath)) {
    $SkinWardrobeJarPath = Join-Path $SkinWardrobeRepoPath 'target/LmSkinWardrobe-1.0.0.jar'
}
if ([string]::IsNullOrWhiteSpace($LMMasterLootJarPath)) {
    $LMMasterLootJarPath = Join-Path $LMMasterLootRepoPath 'target/masterloot-1.1.0.jar'
}
if ([string]::IsNullOrWhiteSpace($BcConfigPath)) {
    $BcConfigPath = Join-Path $BlackBoxProRoot 'scripts/test-cells/cells-bc.json'
}
if ([string]::IsNullOrWhiteSpace($CellConfigPath)) {
    $CellConfigPath = Join-Path $BlackBoxProRoot 'scripts/test-cells/cells.json'
}
if ([string]::IsNullOrWhiteSpace($Owner)) {
    $Owner = 'psv2-multihandle-bc-' + (Get-Date -Format 'yyyyMMdd-HHmmss') + "-$PID"
}

$TestCellScriptRoot = Join-Path $BlackBoxProRoot 'scripts/test-cells'
$TestCellCommonPath = Join-Path $TestCellScriptRoot 'TestCellCommon.ps1'
$TestCellBcCommonPath = Join-Path $TestCellScriptRoot 'TestCellBcCommon.ps1'
$PrepareBcBackendsPath = Join-Path $TestCellScriptRoot 'Prepare-TestCellBcBackends.ps1'
$RunBcSmokePath = Join-Path $TestCellScriptRoot 'Run-TestCellBcSmoke.ps1'
$InvokeBcPath = Join-Path $TestCellScriptRoot 'Invoke-TestCellBc.ps1'
$HookScriptPath = Join-Path $PSScriptRoot 'Invoke-PlayerStateV2MultiHandleBcHook.ps1'
$SkinId = 'test_hat_20260101_variant'
$VariantId = 'black'
$CategoryId = 'hat'
$CategoryIdHex = 'E5B8BDE5AD90'
$SkinTablePrefix = 'lmsw_'
$LootBoxId = 'test'
$RewardName = 'BC_LIMITED_REWARD'
$LootPrefix = 'lmloot_bctest_'

if (-not (Test-Path -LiteralPath $TestCellCommonPath)) {
    throw "TestCellCommon.ps1 not found: $TestCellCommonPath"
}
if (-not (Test-Path -LiteralPath $TestCellBcCommonPath)) {
    throw "TestCellBcCommon.ps1 not found: $TestCellBcCommonPath"
}
. $TestCellCommonPath
. $TestCellBcCommonPath

$result = [ordered]@{
    ok = $false
    script = 'Invoke-PlayerStateV2MultiHandleBcSmoke.ps1'
    startedAt = (Get-Date).ToString('s')
    owner = $Owner
    playerName = $null
    playerUuid = $null
    sourceBackendId = $SourceBackendId
    targetBackendId = $TargetBackendId
    botCellId = $BotCellId
    bcConnectHost = $BcConnectHost
    skinId = $SkinId
    variantId = $VariantId
    categoryId = $CategoryId
    categoryIdHex = $CategoryIdHex
    lootBoxId = $LootBoxId
    rewardName = $RewardName
    steps = [ordered]@{
        devStack = $null
        bcConfig = $null
        builds = @()
        prepare = $null
        deploy = @()
        databaseResetBefore = $null
        bcSmoke = $null
        databaseEvidence = $null
        databaseResetAfter = $null
        postCleanup = $null
    }
    cleanup = [ordered]@{
        bcStopped = $false
        prepareRestored = $false
        artifactsRestored = $false
        databaseRowsReset = $false
    }
    errors = New-Object System.Collections.Generic.List[string]
}

$script:CellConfig = $null
$script:BcConfig = $null
$script:BotCell = $null
$script:SourceCell = $null
$script:TargetCell = $null
$script:PlayerName = $null
$script:PlayerUuid = $null
$script:Prepared = $false
$script:BackendBackups = New-Object System.Collections.Generic.List[object]
$script:BcBackup = $null
$script:TempBcConfigPath = $null

function Write-SmokeHost {
    param([string]$Message)
    if (-not $Json) {
        Write-Host $Message
    }
}

function Add-Error {
    param([string]$Message)
    $result.errors.Add($Message) | Out-Null
}

function Invoke-ExternalJsonScript {
    param(
        [string]$ScriptPath,
        [string[]]$Arguments = @(),
        [int]$TimeoutSec = 900
    )

    $job = Start-Job -ScriptBlock {
        param(
            [string]$Path,
            [string[]]$ArgsForScript
        )
        $output = & powershell -NoProfile -ExecutionPolicy Bypass -File $Path @ArgsForScript 2>&1
        [pscustomobject]@{
            ExitCode = $LASTEXITCODE
            Output = @($output)
        }
    } -ArgumentList $ScriptPath, $Arguments

    if (-not (Wait-Job -Job $job -Timeout $TimeoutSec)) {
        Stop-Job -Job $job -ErrorAction SilentlyContinue
        Remove-Job -Job $job -Force -ErrorAction SilentlyContinue
        throw "Script timed out after ${TimeoutSec}s: $ScriptPath $($Arguments -join ' ')"
    }

    $payload = Receive-Job -Job $job
    Remove-Job -Job $job -Force -ErrorAction SilentlyContinue
    $text = ($payload.Output | Out-String).Trim()
    $jsonValue = $null
    if (-not [string]::IsNullOrWhiteSpace($text)) {
        $jsonValue = $text | ConvertFrom-Json
    }

    return [pscustomobject]@{
        exitCode = [int]$payload.ExitCode
        text = $text
        json = $jsonValue
    }
}

function Invoke-ExternalCommand {
    param(
        [string]$FilePath,
        [string[]]$Arguments,
        [string]$WorkingDirectory,
        [int]$TimeoutSec = 900
    )

    $job = Start-Job -ScriptBlock {
        param(
            [string]$CommandPath,
            [string[]]$CommandArguments,
            [string]$Cwd
        )
        Push-Location $Cwd
        try {
            $output = & $CommandPath @CommandArguments 2>&1
            [pscustomobject]@{
                ExitCode = $LASTEXITCODE
                Output = @($output)
            }
        } finally {
            Pop-Location
        }
    } -ArgumentList $FilePath, $Arguments, $WorkingDirectory

    if (-not (Wait-Job -Job $job -Timeout $TimeoutSec)) {
        Stop-Job -Job $job -ErrorAction SilentlyContinue
        Remove-Job -Job $job -Force -ErrorAction SilentlyContinue
        throw "Command timed out after ${TimeoutSec}s: $FilePath $($Arguments -join ' ')"
    }

    $payload = Receive-Job -Job $job
    Remove-Job -Job $job -Force -ErrorAction SilentlyContinue
    return [pscustomobject]@{
        exitCode = [int]$payload.ExitCode
        text = ($payload.Output | Out-String).Trim()
    }
}

function Invoke-MavenPackage {
    param(
        [string]$PomPath,
        [string]$WorkingDirectory,
        [string]$Name
    )

    Write-SmokeHost "[PlayerStateV2] mvn package: $Name"
    $build = Invoke-ExternalCommand -FilePath $Maven -Arguments @('-f', $PomPath, 'package') -WorkingDirectory $WorkingDirectory -TimeoutSec 1200
    $result.steps.builds += [ordered]@{
        name = $Name
        pom = $PomPath
        exitCode = $build.exitCode
    }
    if ($build.exitCode -ne 0) {
        throw "mvn package failed for ${Name}: $($build.text)"
    }
}

function Invoke-DevStackPreflight {
    if ($SkipDevStackPreflight) {
        $result.steps.devStack = [ordered]@{
            skipped = $true
        }
        return
    }

    $startScript = 'F:/mcplugins/dev-stack/scripts/Start-LmDevStack.ps1'
    $testScript = 'F:/mcplugins/dev-stack/scripts/Test-LmDevStack.ps1'
    Write-SmokeHost '[PlayerStateV2] Checking local MySQL/Redis dev-stack.'
    $start = Invoke-ExternalCommand -FilePath 'powershell' -Arguments @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $startScript) -WorkingDirectory $RepoRoot -TimeoutSec 300
    if ($start.exitCode -ne 0) {
        throw "Dev-stack start failed: $($start.text)"
    }
    $test = Invoke-ExternalCommand -FilePath 'powershell' -Arguments @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $testScript) -WorkingDirectory $RepoRoot -TimeoutSec 300
    $result.steps.devStack = [ordered]@{
        startExitCode = $start.exitCode
        testExitCode = $test.exitCode
        testOutput = $test.text
    }
    if ($test.exitCode -ne 0) {
        throw "Dev-stack preflight failed: $($test.text)"
    }
}

function Read-EnvValue {
    param(
        [string]$Path,
        [string]$Name
    )

    if (-not (Test-Path -LiteralPath $Path)) {
        throw "Dev-stack env file not found: $Path"
    }

    $line = Get-Content -LiteralPath $Path -Encoding UTF8 | Where-Object { $_ -match "^$([Regex]::Escape($Name))=" } | Select-Object -First 1
    if ([string]::IsNullOrWhiteSpace($line)) {
        throw "Dev-stack env value missing: $Name"
    }
    return ($line -replace "^$([Regex]::Escape($Name))=", '').Trim().Trim('"')
}

function Get-UniqueIds {
    param([string[]]$Ids)

    $seen = New-Object 'System.Collections.Generic.HashSet[string]' ([System.StringComparer]::OrdinalIgnoreCase)
    $ordered = New-Object System.Collections.Generic.List[string]
    foreach ($id in @($Ids | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })) {
        if ($seen.Add([string]$id)) {
            $ordered.Add([string]$id) | Out-Null
        }
    }
    return @($ordered.ToArray())
}

function New-TemporaryBcConfig {
    param(
        [string]$SourceConfigPath,
        [string]$DefaultBackendId
    )

    $source = Load-TestCellBcConfig -ConfigPath $SourceConfigPath
    $tempDir = Join-Path $RepoRoot 'target/playerstate-v2-bc-smoke'
    New-Item -ItemType Directory -Path $tempDir -Force | Out-Null

    $safeOwner = $Owner -replace '[^A-Za-z0-9._-]', '_'
    $tempPath = Join-Path $tempDir "cells-bc-$safeOwner.json"
    $config = [ordered]@{
        version = $source.version
        serverDir = $source.serverDir
        serverJar = $source.serverJar
        javaPath = $source.javaPath
        minMemoryMb = $source.minMemoryMb
        maxMemoryMb = $source.maxMemoryMb
        listenHost = $source.listenHost
        listenPort = $source.listenPort
        onlineMode = $source.onlineMode
        ipForward = $source.ipForward
        forgeSupport = $source.forgeSupport
        motd = $source.motd
        maxPlayers = $source.maxPlayers
        defaultBackend = $DefaultBackendId
        sourceConfigs = @($source.sourceConfigs)
    }

    [System.IO.File]::WriteAllText($tempPath, ($config | ConvertTo-Json -Depth 8), [System.Text.UTF8Encoding]::new($false))
    $script:TempBcConfigPath = $tempPath
    $result.steps.bcConfig = [ordered]@{
        sourcePath = $source.path
        tempPath = $tempPath
        defaultBackend = $DefaultBackendId
        sourceConfigs = @($source.sourceConfigs)
    }
    return $tempPath
}

function Initialize-Cells {
    $script:BcConfigPath = New-TemporaryBcConfig -SourceConfigPath $BcConfigPath -DefaultBackendId $SourceBackendId
    $script:CellConfig = Load-TestCellConfig -ConfigPath $CellConfigPath
    $script:BcConfig = Load-TestCellBcConfig -ConfigPath $BcConfigPath
    $script:BotCell = Get-TestCell -Config $CellConfig -CellId $BotCellId
    $script:SourceCell = Get-TestCell -Config $CellConfig -CellId $SourceBackendId
    $script:TargetCell = Get-TestCell -Config $CellConfig -CellId $TargetBackendId
    $script:PlayerName = if ($BotCell.PSObject.Properties['visitorName'] -and -not [string]::IsNullOrWhiteSpace($BotCell.visitorName)) { [string]$BotCell.visitorName } else { [string]$BotCell.botPlayer }
    $script:PlayerUuid = [string]$BotCell.visitorUuid
    $result.playerName = $PlayerName
    $result.playerUuid = $PlayerUuid
}

function Backup-BackendArtifacts {
    param([object]$Cell)

    $pluginsDir = Join-Path $Cell.serverDir 'plugins'
    $backupDir = Join-Path $Cell.serverDir ".codex-smoke-backup/playerstate-v2-multihandle-bc-$Owner"
    $backupPluginsDir = Join-Path $backupDir 'plugins'
    New-Item -ItemType Directory -Path $backupPluginsDir -Force | Out-Null

    $lootJarBackupDir = Join-Path $backupPluginsDir 'LMMasterLootJars'
    New-Item -ItemType Directory -Path $lootJarBackupDir -Force | Out-Null
    $lootJars = @(Get-ChildItem -LiteralPath $pluginsDir -File -ErrorAction SilentlyContinue | Where-Object {
        $_.Name -like 'LMMasterLoot*.jar' -or $_.Name -like 'masterloot*.jar'
    })
    foreach ($jar in $lootJars) {
        Copy-Item -LiteralPath $jar.FullName -Destination (Join-Path $lootJarBackupDir $jar.Name) -Force
    }

    $skinJarBackupDir = Join-Path $backupPluginsDir 'LmSkinWardrobeJars'
    New-Item -ItemType Directory -Path $skinJarBackupDir -Force | Out-Null
    $skinJars = @(Get-ChildItem -LiteralPath $pluginsDir -File -ErrorAction SilentlyContinue | Where-Object {
        $_.Name -like 'LmSkinWardrobe*.jar' -or $_.Name -like 'SkinWardrobe*.jar' -or $_.Name -like 'skinwardrobe*.jar'
    })
    foreach ($jar in $skinJars) {
        Copy-Item -LiteralPath $jar.FullName -Destination (Join-Path $skinJarBackupDir $jar.Name) -Force
    }

    $coreJarBackupDir = Join-Path $backupPluginsDir 'LmCoreJars'
    New-Item -ItemType Directory -Path $coreJarBackupDir -Force | Out-Null
    $coreJars = @(Get-ChildItem -LiteralPath $pluginsDir -File -ErrorAction SilentlyContinue | Where-Object {
        $_.Name -like 'LmCore*.jar' -or $_.Name -like 'lm-core*.jar'
    })
    foreach ($jar in $coreJars) {
        Copy-Item -LiteralPath $jar.FullName -Destination (Join-Path $coreJarBackupDir $jar.Name) -Force
    }

    $lmCoreConfig = Join-Path $pluginsDir 'LmCore/config.yml'
    $lmCoreConfigBackup = Join-Path $backupDir 'LmCore-config.yml'
    $hadLmCoreConfig = Test-Path -LiteralPath $lmCoreConfig
    if ($hadLmCoreConfig) {
        Copy-Item -LiteralPath $lmCoreConfig -Destination $lmCoreConfigBackup -Force
    }

    $lootDataDir = Join-Path $pluginsDir 'LMMasterLoot'
    $lootDataBackup = Join-Path $backupPluginsDir 'LMMasterLoot'
    $hadLootDataDir = Test-Path -LiteralPath $lootDataDir
    if ($hadLootDataDir) {
        Copy-Item -LiteralPath $lootDataDir -Destination $lootDataBackup -Recurse -Force
    }

    $skinDataDir = Join-Path $pluginsDir 'LmSkinWardrobe'
    $skinDataBackup = Join-Path $backupPluginsDir 'LmSkinWardrobe'
    $hadSkinDataDir = Test-Path -LiteralPath $skinDataDir
    if ($hadSkinDataDir) {
        Copy-Item -LiteralPath $skinDataDir -Destination $skinDataBackup -Recurse -Force
    }

    $backup = [pscustomobject]@{
        cellId = $Cell.id
        serverDir = $Cell.serverDir
        pluginsDir = $pluginsDir
        backupDir = $backupDir
        lootJarBackupDir = $lootJarBackupDir
        skinJarBackupDir = $skinJarBackupDir
        coreJarBackupDir = $coreJarBackupDir
        lmCoreConfig = $lmCoreConfig
        lmCoreConfigBackup = $lmCoreConfigBackup
        hadLmCoreConfig = $hadLmCoreConfig
        lootDataDir = $lootDataDir
        lootDataBackup = $lootDataBackup
        hadLootDataDir = $hadLootDataDir
        skinDataDir = $skinDataDir
        skinDataBackup = $skinDataBackup
        hadSkinDataDir = $hadSkinDataDir
    }
    $BackendBackups.Add($backup) | Out-Null
    return $backup
}

function Restore-BackendArtifacts {
    foreach ($backup in @($BackendBackups.ToArray())) {
        if (-not (Test-Path -LiteralPath $backup.pluginsDir)) {
            New-Item -ItemType Directory -Path $backup.pluginsDir -Force | Out-Null
        }

        Get-ChildItem -LiteralPath $backup.pluginsDir -File -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -like 'LMMasterLoot*.jar' -or $_.Name -like 'masterloot*.jar' } |
            Remove-Item -Force
        if (Test-Path -LiteralPath $backup.lootJarBackupDir) {
            Get-ChildItem -LiteralPath $backup.lootJarBackupDir -File -ErrorAction SilentlyContinue | ForEach-Object {
                Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $backup.pluginsDir $_.Name) -Force
            }
        }

        Get-ChildItem -LiteralPath $backup.pluginsDir -File -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -like 'LmSkinWardrobe*.jar' -or $_.Name -like 'SkinWardrobe*.jar' -or $_.Name -like 'skinwardrobe*.jar' } |
            Remove-Item -Force
        if (Test-Path -LiteralPath $backup.skinJarBackupDir) {
            Get-ChildItem -LiteralPath $backup.skinJarBackupDir -File -ErrorAction SilentlyContinue | ForEach-Object {
                Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $backup.pluginsDir $_.Name) -Force
            }
        }

        Get-ChildItem -LiteralPath $backup.pluginsDir -File -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -like 'LmCore*.jar' -or $_.Name -like 'lm-core*.jar' } |
            Remove-Item -Force
        if (Test-Path -LiteralPath $backup.coreJarBackupDir) {
            Get-ChildItem -LiteralPath $backup.coreJarBackupDir -File -ErrorAction SilentlyContinue | ForEach-Object {
                Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $backup.pluginsDir $_.Name) -Force
            }
        }

        if ($backup.hadLmCoreConfig -and (Test-Path -LiteralPath $backup.lmCoreConfigBackup)) {
            New-Item -ItemType Directory -Path (Split-Path -Parent $backup.lmCoreConfig) -Force | Out-Null
            Copy-Item -LiteralPath $backup.lmCoreConfigBackup -Destination $backup.lmCoreConfig -Force
        } elseif ((-not $backup.hadLmCoreConfig) -and (Test-Path -LiteralPath $backup.lmCoreConfig)) {
            Remove-Item -LiteralPath $backup.lmCoreConfig -Force
        }

        if (Test-Path -LiteralPath $backup.lootDataDir) {
            Remove-Item -LiteralPath $backup.lootDataDir -Recurse -Force
        }
        if ($backup.hadLootDataDir -and (Test-Path -LiteralPath $backup.lootDataBackup)) {
            Copy-Item -LiteralPath $backup.lootDataBackup -Destination $backup.lootDataDir -Recurse -Force
        }

        if (Test-Path -LiteralPath $backup.skinDataDir) {
            Remove-Item -LiteralPath $backup.skinDataDir -Recurse -Force
        }
        if ($backup.hadSkinDataDir -and (Test-Path -LiteralPath $backup.skinDataBackup)) {
            Copy-Item -LiteralPath $backup.skinDataBackup -Destination $backup.skinDataDir -Recurse -Force
        }

        if (Test-Path -LiteralPath $backup.backupDir) {
            Remove-Item -LiteralPath $backup.backupDir -Recurse -Force
            $backupRoot = Split-Path -Parent $backup.backupDir
            if ((Test-Path -LiteralPath $backupRoot) -and $null -eq (Get-ChildItem -LiteralPath $backupRoot -Force -ErrorAction SilentlyContinue | Select-Object -First 1)) {
                Remove-Item -LiteralPath $backupRoot -Force
            }
        }
    }
}

function Backup-BcArtifacts {
    $pluginsDir = Join-Path $BcConfig.serverDir 'plugins'
    $backupDir = Join-Path $BcConfig.serverDir ".codex-smoke-backup/playerstate-v2-multihandle-bc-$Owner"
    $backupPluginsDir = Join-Path $backupDir 'plugins'
    $bridgeJarBackupDir = Join-Path $backupPluginsDir 'bridge-jars'
    New-Item -ItemType Directory -Path $bridgeJarBackupDir -Force | Out-Null

    $bridgeJars = @(Get-ChildItem -LiteralPath $pluginsDir -Filter 'lm-core-waterfall-bridge*.jar' -ErrorAction SilentlyContinue)
    foreach ($jar in $bridgeJars) {
        Copy-Item -LiteralPath $jar.FullName -Destination (Join-Path $bridgeJarBackupDir $jar.Name) -Force
    }

    $bridgeConfig = Join-Path $pluginsDir 'LmCoreWaterfallBridge/config.yml'
    $bridgeConfigBackup = Join-Path $backupDir 'LmCoreWaterfallBridge-config.yml'
    $hadBridgeConfig = Test-Path -LiteralPath $bridgeConfig
    if ($hadBridgeConfig) {
        Copy-Item -LiteralPath $bridgeConfig -Destination $bridgeConfigBackup -Force
    }

    $waterfallConfig = Join-Path $BcConfig.serverDir 'config.yml'
    $waterfallConfigBackup = Join-Path $backupDir 'Waterfall-config.yml'
    $hadWaterfallConfig = Test-Path -LiteralPath $waterfallConfig
    if ($hadWaterfallConfig) {
        Copy-Item -LiteralPath $waterfallConfig -Destination $waterfallConfigBackup -Force
    }

    $script:BcBackup = [pscustomobject]@{
        pluginsDir = $pluginsDir
        backupDir = $backupDir
        bridgeJarBackupDir = $bridgeJarBackupDir
        bridgeConfig = $bridgeConfig
        bridgeConfigBackup = $bridgeConfigBackup
        hadBridgeConfig = $hadBridgeConfig
        waterfallConfig = $waterfallConfig
        waterfallConfigBackup = $waterfallConfigBackup
        hadWaterfallConfig = $hadWaterfallConfig
    }
}

function Restore-BcArtifacts {
    if ($null -eq $BcBackup) {
        return
    }
    if (-not (Test-Path -LiteralPath $BcBackup.pluginsDir)) {
        New-Item -ItemType Directory -Path $BcBackup.pluginsDir -Force | Out-Null
    }

    Get-ChildItem -LiteralPath $BcBackup.pluginsDir -Filter 'lm-core-waterfall-bridge*.jar' -ErrorAction SilentlyContinue | Remove-Item -Force
    if (Test-Path -LiteralPath $BcBackup.bridgeJarBackupDir) {
        Get-ChildItem -LiteralPath $BcBackup.bridgeJarBackupDir -File -ErrorAction SilentlyContinue | ForEach-Object {
            Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $BcBackup.pluginsDir $_.Name) -Force
        }
    }

    if ($BcBackup.hadBridgeConfig -and (Test-Path -LiteralPath $BcBackup.bridgeConfigBackup)) {
        New-Item -ItemType Directory -Path (Split-Path -Parent $BcBackup.bridgeConfig) -Force | Out-Null
        Copy-Item -LiteralPath $BcBackup.bridgeConfigBackup -Destination $BcBackup.bridgeConfig -Force
    } elseif ((-not $BcBackup.hadBridgeConfig) -and (Test-Path -LiteralPath $BcBackup.bridgeConfig)) {
        Remove-Item -LiteralPath $BcBackup.bridgeConfig -Force
    }

    if ($BcBackup.hadWaterfallConfig -and (Test-Path -LiteralPath $BcBackup.waterfallConfigBackup)) {
        Copy-Item -LiteralPath $BcBackup.waterfallConfigBackup -Destination $BcBackup.waterfallConfig -Force
    } elseif ((-not $BcBackup.hadWaterfallConfig) -and (Test-Path -LiteralPath $BcBackup.waterfallConfig)) {
        Remove-Item -LiteralPath $BcBackup.waterfallConfig -Force
    }

    if (Test-Path -LiteralPath $BcBackup.backupDir) {
        Remove-Item -LiteralPath $BcBackup.backupDir -Recurse -Force
        $backupRoot = Split-Path -Parent $BcBackup.backupDir
        if ((Test-Path -LiteralPath $backupRoot) -and $null -eq (Get-ChildItem -LiteralPath $backupRoot -Force -ErrorAction SilentlyContinue | Select-Object -First 1)) {
            Remove-Item -LiteralPath $backupRoot -Force
        }
    }
}

function Write-LmCoreConfig {
    param([object]$Cell)

    $mysqlPassword = Read-EnvValue -Path $DevStackEnvPath -Name 'LM_DEV_MYSQL_PASSWORD'
    $mysqlUser = Read-EnvValue -Path $DevStackEnvPath -Name 'LM_DEV_MYSQL_USER'
    $mysqlDatabase = Read-EnvValue -Path $DevStackEnvPath -Name 'LM_DEV_MYSQL_DATABASE'
    $mysqlPort = Read-EnvValue -Path $DevStackEnvPath -Name 'LM_DEV_MYSQL_PORT'

    $lmCoreDir = Join-Path $Cell.serverDir 'plugins/LmCore'
    New-Item -ItemType Directory -Path $lmCoreDir -Force | Out-Null
    $config = @"
server:
  id: "$($Cell.id)"
  group: "test-cell"
  display-name: "$($Cell.id)"
  proxy-bridge:
    enabled: false
    host: "127.0.0.1"
    port: 19132
    shared-secret: "$SharedSecret"
    connect-timeout-ms: 3000
    read-timeout-ms: 3000
    refresh-interval-seconds: 60
    sync-display-name-with-proxy-id: false

database:
  default:
    enabled: true
    driver: "legacy"
    host: "127.0.0.1"
    port: $mysqlPort
    database: "$mysqlDatabase"
    username: "$mysqlUser"
    password: "$mysqlPassword"
    params: "useSSL=false&useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai"
    pool:
      maximum-pool-size: 10
      minimum-idle: 2
      connection-timeout-ms: 10000
      idle-timeout-ms: 600000
      max-lifetime-ms: 1800000
      leak-detection-threshold-ms: 0

redis:
  enabled: true
  host: "127.0.0.1"
  port: 6380
  database: 0
  username: ""
  password: ""
  ssl: false
  channel: "lmcore:events"
  connect-timeout-ms: 3000
  reconnect-delay-millis: 5000

diagnostics:
  log-on-start: true

player-state:
  schema-auto-migrate: true
  worker-threads: 2
  handoff-wait-ms: 30000
  session-lease-ms: 60000
  disconnect-release-timeout-ms: 5000
  transfer-reaper-interval-seconds: 30
  proxy-transfer-barrier:
    enabled: true
    timeout-ms: 30000
    channel: "lmcore:ps"
    fail-message: "Player data is saving, please retry later."
"@
    [System.IO.File]::WriteAllText((Join-Path $lmCoreDir 'config.yml'), $config, [System.Text.UTF8Encoding]::new($false))
}

function Write-SkinWardrobeConfig {
    param([object]$Cell)

    $pluginDir = Join-Path $Cell.serverDir 'plugins/LmSkinWardrobe'
    New-Item -ItemType Directory -Path $pluginDir -Force | Out-Null
    $config = @"
prefix: "&8[&6Wardrobe&8]"

database:
  type: "mysql"
  mysql:
    table-prefix: "$SkinTablePrefix"

keySetting:
  enable: false
  key: "KEY_P"

actionWheelSetting:
  enable: false
  key: "KEY_F"
"@
    [System.IO.File]::WriteAllText((Join-Path $pluginDir 'config.yml'), $config, [System.Text.UTF8Encoding]::new($false))
}

function Write-LMMasterLootConfig {
    param([object]$Cell)

    $mysqlPassword = Read-EnvValue -Path $DevStackEnvPath -Name 'LM_DEV_MYSQL_PASSWORD'
    $mysqlUser = Read-EnvValue -Path $DevStackEnvPath -Name 'LM_DEV_MYSQL_USER'
    $mysqlDatabase = Read-EnvValue -Path $DevStackEnvPath -Name 'LM_DEV_MYSQL_DATABASE'
    $mysqlPort = Read-EnvValue -Path $DevStackEnvPath -Name 'LM_DEV_MYSQL_PORT'

    $pluginDir = Join-Path $Cell.serverDir 'plugins/LMMasterLoot'
    $lootBoxesDir = Join-Path $pluginDir 'lootboxes'
    New-Item -ItemType Directory -Path $lootBoxesDir -Force | Out-Null

    $config = @"
database:
  enabled: true
  mysql:
    host: "127.0.0.1"
    port: $mysqlPort
    database: "$mysqlDatabase"
    username: "$mysqlUser"
    password: "$mysqlPassword"
    prefix: "$LootPrefix"
    pool:
      maximum-pool-size: 10
      minimum-idle: 2
      connection-timeout: 30000

language: "zh_CN"

lmcore:
  player-currency-type: ""

save-interval: 120
broadcast-all: false
broadcast-color: "&6"

log:
  enabled: true
  file: "logs/loot.log"

win-record:
  global-format: "&7[{time}] &6{player} &fwon &e{reward}{guaranteed}"
  player-format: "&f[{time}] &e{reward}{guaranteed}"
  guaranteed-symbol: " guaranteed"
  global-display-limit: 10
  player-display-limit: 10
  time-format: "MM-dd HH:mm"
"@
    [System.IO.File]::WriteAllText((Join-Path $pluginDir 'config.yml'), $config, [System.Text.UTF8Encoding]::new($false))

    $lootBox = @"
title: "BC Test Lootbox"
size: 54
enabled: true

reward-preview-slots:
  - "19"

pay-type: PLAYER_POINTS
currency-name: "points"

price:
  one: 0
  five: 0

multi-currency:
  enabled: true
  points:
    one: 0
    five: 0
    ten: 0
  vault:
    one: 0
    five: 0
    ten: 0
  pc:
    one: 0
    five: 0
    ten: 0

coupon:
  enabled: false
  material: TRIPWIRE_HOOK
  amount: 1
  name: "disabled"
  lore: []

luck:
  enabled: true
  trigger-count: 1000
  per-draw: 1
  final-reward: "BC_LIMITED_REWARD"
  reset-on-final: true

rewards:
  - "limited//0//1.0"

reward-pack:
  limited:
    limited_reward:
      name: "BC_LIMITED_REWARD"
      material: DIAMOND
      amount: 1
      probability: 1.0
      luck-bonus: 0.0
      global-limit: 1

items:
  one:
    type: DIAMOND
    amount: 1
    data: 0
    name: "&bOne Roll"
    lore:
      - "&7free"
    slot: 39
    action: ONE
  five:
    type: EMERALD
    amount: 1
    data: 0
    name: "&aFive Rolls"
    lore:
      - "&7free"
    slot: 41
    action: FIVE
  ten:
    type: NETHER_STAR
    amount: 1
    data: 0
    name: "&cTen Rolls"
    lore:
      - "&7free"
    slot: 43
    action: TEN
  info:
    type: BOOK
    amount: 1
    data: 0
    name: "&aInfo"
    lore:
      - "&7state"
    slot: 40
    action: INFO
  back:
    type: ARROW
    amount: 1
    data: 0
    name: "&cBack"
    lore:
      - "&7back"
    slot: 45
    action: BACK
  filler:
    type: STAINED_GLASS_PANE
    data: 15
    name: " "
    slots:
      - 0
      - 1
      - 2
      - 3
      - 4
      - 5
      - 6
      - 7
      - 8
      - 9
      - 10
      - 11
      - 12
      - 13
      - 14
      - 15
      - 16
      - 17
      - 18
      - 20
      - 21
      - 22
      - 23
      - 24
      - 25
      - 26
      - 27
      - 28
      - 29
      - 30
      - 31
      - 32
      - 33
      - 34
      - 35
      - 36
      - 37
      - 38
      - 42
      - 44
      - 46
      - 47
      - 48
      - 49
      - 50
      - 51
      - 52
      - 53
"@
    [System.IO.File]::WriteAllText((Join-Path $lootBoxesDir "$LootBoxId.yml"), $lootBox, [System.Text.UTF8Encoding]::new($false))
}

function Write-WaterfallBridgeConfig {
    $bridgeDir = Join-Path $BcConfig.serverDir 'plugins/LmCoreWaterfallBridge'
    New-Item -ItemType Directory -Path $bridgeDir -Force | Out-Null
    $config = @"
listener:
  host: "127.0.0.1"
  port: 19132
  shared-secret: "$SharedSecret"
  socket-timeout-ms: 3000

matcher:
  allow-unique-port-fallback: true
  resolve-hostnames: true

server-groups:
  default: ""
  groups: {}

player-state-transfer-barrier:
  enabled: true
  timeout-ms: 30000
  channel: "lmcore:ps"
  fail-message: "Player data is saving, please retry later."
"@
    [System.IO.File]::WriteAllText((Join-Path $bridgeDir 'config.yml'), $config, [System.Text.UTF8Encoding]::new($false))
}

function Write-WaterfallDefaultBackend {
    $waterfallConfig = Join-Path $BcConfig.serverDir 'config.yml'
    if (-not (Test-Path -LiteralPath $waterfallConfig)) {
        return
    }

    $content = [System.IO.File]::ReadAllText($waterfallConfig, [System.Text.UTF8Encoding]::new($false))
    $match = [regex]::Match($content, "priorities:\r?\n(?<items>(?:\s+-\s+[^\r\n]+\r?\n)+)")
    if (-not $match.Success) {
        throw "Waterfall priorities block not found: $waterfallConfig"
    }

    $existing = @($match.Groups['items'].Value -split "\r?\n" | ForEach-Object {
        if ($_ -match "^\s+-\s+(.+?)\s*$") { $matches[1] }
    } | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
    $ordered = Get-UniqueIds -Ids (@($SourceCell.id, $TargetCell.id) + @($existing))
    $newBlock = "priorities:`r`n" + (($ordered | ForEach-Object { "  - $_" }) -join "`r`n") + "`r`n"
    $newContent = [regex]::Replace($content, "priorities:\r?\n(?:\s+-\s+[^\r\n]+\r?\n)+", [System.Text.RegularExpressions.MatchEvaluator]{ param($m) $newBlock }, 1)
    [System.IO.File]::WriteAllText($waterfallConfig, $newContent, [System.Text.UTF8Encoding]::new($false))
}

function Deploy-Artifacts {
    foreach ($cell in @($SourceCell, $TargetCell)) {
        Backup-BackendArtifacts -Cell $cell | Out-Null
        $pluginsDir = Join-Path $cell.serverDir 'plugins'
        if (-not (Test-Path -LiteralPath $pluginsDir)) {
            throw "Plugins directory not found: $pluginsDir"
        }
        Get-ChildItem -LiteralPath $pluginsDir -File -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -like 'LMMasterLoot*.jar' -or $_.Name -like 'masterloot*.jar' } |
            Remove-Item -Force
        Get-ChildItem -LiteralPath $pluginsDir -File -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -like 'LmSkinWardrobe*.jar' -or $_.Name -like 'SkinWardrobe*.jar' -or $_.Name -like 'skinwardrobe*.jar' } |
            Remove-Item -Force
        Get-ChildItem -LiteralPath $pluginsDir -File -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -like 'LmCore*.jar' -or $_.Name -like 'lm-core*.jar' } |
            Remove-Item -Force
        foreach ($dataDir in @((Join-Path $pluginsDir 'LMMasterLoot'), (Join-Path $pluginsDir 'LmSkinWardrobe'))) {
            if (Test-Path -LiteralPath $dataDir) {
                Remove-Item -LiteralPath $dataDir -Recurse -Force
            }
        }
        Copy-Item -LiteralPath $SkinWardrobeJarPath -Destination (Join-Path $pluginsDir 'LmSkinWardrobe.jar') -Force
        Copy-Item -LiteralPath $LMMasterLootJarPath -Destination (Join-Path $pluginsDir 'LMMasterLoot.jar') -Force
        Copy-Item -LiteralPath $LmCoreJarPath -Destination (Join-Path $pluginsDir 'LmCore.jar') -Force
        Write-LmCoreConfig -Cell $cell
        Write-SkinWardrobeConfig -Cell $cell
        Write-LMMasterLootConfig -Cell $cell
        $result.steps.deploy += [ordered]@{
            cellId = $cell.id
            lmCoreJar = Join-Path $pluginsDir 'LmCore.jar'
            lmSkinWardrobeJar = Join-Path $pluginsDir 'LmSkinWardrobe.jar'
            lmMasterLootJar = Join-Path $pluginsDir 'LMMasterLoot.jar'
        }
    }

    Backup-BcArtifacts
    if (-not (Test-Path -LiteralPath $BcBackup.pluginsDir)) {
        New-Item -ItemType Directory -Path $BcBackup.pluginsDir -Force | Out-Null
    }
    Get-ChildItem -LiteralPath $BcBackup.pluginsDir -Filter 'lm-core-waterfall-bridge*.jar' -ErrorAction SilentlyContinue | Remove-Item -Force
    $bridgeTarget = Join-Path $BcBackup.pluginsDir (Split-Path -Leaf $WaterfallBridgeJarPath)
    Copy-Item -LiteralPath $WaterfallBridgeJarPath -Destination $bridgeTarget -Force
    Write-WaterfallBridgeConfig
    Write-WaterfallDefaultBackend
    $result.steps.deploy += [ordered]@{
        cellId = 'bc'
        bridgeJar = $bridgeTarget
        defaultBackend = $SourceCell.id
    }
}

function Invoke-MySql {
    param([string]$Sql)

    $mysqlPassword = Read-EnvValue -Path $DevStackEnvPath -Name 'LM_DEV_MYSQL_PASSWORD'
    $mysqlUser = Read-EnvValue -Path $DevStackEnvPath -Name 'LM_DEV_MYSQL_USER'
    $mysqlDatabase = Read-EnvValue -Path $DevStackEnvPath -Name 'LM_DEV_MYSQL_DATABASE'
    $docker = (Get-Command docker -ErrorAction Stop).Source
    $Sql | & $docker exec -i -e "MYSQL_PWD=$mysqlPassword" lm-dev-mysql mysql "-u$mysqlUser" $mysqlDatabase 2>$null
    if ($LASTEXITCODE -ne 0) {
        throw 'MySQL command failed.'
    }
}

function Reset-LMMasterLootState {
    foreach ($cell in @($SourceCell, $TargetCell)) {
        $pluginDir = Join-Path $cell.serverDir 'plugins/LMMasterLoot'
        if (Test-Path -LiteralPath $pluginDir) {
            $dataFile = Join-Path $pluginDir 'data.yml'
            if (Test-Path -LiteralPath $dataFile) {
                Remove-Item -LiteralPath $dataFile -Force
            }
        }
    }

    $uuid = $PlayerUuid.Replace("'", "''")
    $sql = @"
CREATE TABLE IF NOT EXISTS lmml_player_state (player_uuid VARCHAR(36) NOT NULL, lootbox_id VARCHAR(64) NOT NULL, luck_value INT NOT NULL DEFAULT 0, draw_count INT NOT NULL DEFAULT 0, updated_at BIGINT NOT NULL, PRIMARY KEY (player_uuid, lootbox_id));
DROP TABLE IF EXISTS ${LootPrefix}claimed_records;
DROP TABLE IF EXISTS ${LootPrefix}win_records;
DELETE FROM lmml_player_state WHERE player_uuid = '$uuid';
SET @session_exists = (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'lmcore_player_state_session');
SET @sql = IF(@session_exists > 0, 'DELETE FROM lmcore_player_state_session WHERE player_uuid = ''$uuid''', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @revision_exists = (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'lmcore_player_state_revision');
SET @sql = IF(@revision_exists > 0, 'DELETE FROM lmcore_player_state_revision WHERE player_uuid = ''$uuid''', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @transfer_exists = (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'lmcore_player_state_transfer');
SET @sql = IF(@transfer_exists > 0, 'DELETE FROM lmcore_player_state_transfer WHERE player_uuid = ''$uuid''', 'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
"@
    Invoke-MySql -Sql $sql | Out-Null
}

function Reset-SkinWardrobeState {
    foreach ($cell in @($SourceCell, $TargetCell)) {
        $pluginDir = Join-Path $cell.serverDir 'plugins/LmSkinWardrobe'
        if (Test-Path -LiteralPath $pluginDir) {
            $dataFile = Join-Path $pluginDir 'data.yml'
            if (Test-Path -LiteralPath $dataFile) {
                Remove-Item -LiteralPath $dataFile -Force
            }
        }
    }

    $uuid = $PlayerUuid.Replace("'", "''")
    $prefix = $SkinTablePrefix.Replace("'", "''")
    $sql = @"
CREATE TABLE IF NOT EXISTS ${prefix}player_info (player_uuid VARCHAR(36) NOT NULL PRIMARY KEY, player_name VARCHAR(16) NOT NULL, updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS ${prefix}player_skins (player_uuid VARCHAR(36) NOT NULL, skin_id VARCHAR(64) NOT NULL, unlocked_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY (player_uuid, skin_id), INDEX idx_player_uuid (player_uuid)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS ${prefix}player_equipped (player_uuid VARCHAR(36) NOT NULL, category_id VARCHAR(32) NOT NULL, skin_id VARCHAR(64), variant_id VARCHAR(32), PRIMARY KEY (player_uuid, category_id), INDEX idx_player_equipped (player_uuid)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS ${prefix}player_variants (player_uuid VARCHAR(36) NOT NULL, variant_identity VARCHAR(96) NOT NULL, unlocked_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY (player_uuid, variant_identity), INDEX idx_player_variants (player_uuid)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
DELETE FROM ${prefix}player_info WHERE player_uuid = '$uuid';
DELETE FROM ${prefix}player_skins WHERE player_uuid = '$uuid';
DELETE FROM ${prefix}player_equipped WHERE player_uuid = '$uuid';
DELETE FROM ${prefix}player_variants WHERE player_uuid = '$uuid';
"@
    Invoke-MySql -Sql $sql | Out-Null
}

function Reset-MultiHandleState {
    Reset-SkinWardrobeState
    Reset-LMMasterLootState
}

function Get-SkinWardrobeEvidence {
    $uuid = $PlayerUuid.Replace("'", "''")
    $prefix = $SkinTablePrefix.Replace("'", "''")
    $sql = @"
SELECT '${prefix}player_equipped' AS table_name, HEX(category_id) AS category_hex, skin_id, variant_id
FROM ${prefix}player_equipped WHERE player_uuid = '$uuid';
SELECT '${prefix}player_info' AS table_name, player_name
FROM ${prefix}player_info WHERE player_uuid = '$uuid';
"@
    $output = Invoke-MySql -Sql $sql
    return @($output | Where-Object { $_ -match '\S' })
}

function Assert-SkinWardrobeDatabaseEvidence {
    $lines = @(Get-SkinWardrobeEvidence)
    $joined = [string]::Join("`n", $lines)
    $expected = "$($SkinTablePrefix)player_equipped`t$CategoryIdHex`t$SkinId`t$VariantId"
    if ($joined.IndexOf($expected, [System.StringComparison]::OrdinalIgnoreCase) -lt 0) {
        throw "Expected equipped skin row '$expected' for $PlayerUuid; output=$joined"
    }
    return $lines
}

function Get-LMMasterLootEvidence {
    $uuid = $PlayerUuid.Replace("'", "''")
    $reward = $RewardName.Replace("'", "''")
    $sql = @"
SELECT 'lmml_player_state' AS table_name, lootbox_id, luck_value, draw_count
FROM lmml_player_state WHERE player_uuid = '$uuid' AND lootbox_id = '$LootBoxId';
SELECT '${LootPrefix}claimed_records' AS table_name, lootbox_id, reward_name, claimed_count
FROM ${LootPrefix}claimed_records WHERE lootbox_id = '$LootBoxId' AND reward_name = '$reward';
SELECT '${LootPrefix}win_records' AS table_name, COUNT(*) AS row_count
FROM ${LootPrefix}win_records WHERE player_uuid = '$uuid';
"@
    $output = Invoke-MySql -Sql $sql
    return @($output | Where-Object { $_ -match '\S' })
}

function Assert-LMMasterLootDatabaseEvidence {
    $lines = @(Get-LMMasterLootEvidence)
    $joined = [string]::Join("`n", $lines)
    if ($joined -notmatch "(?m)^lmml_player_state\t$([regex]::Escape($LootBoxId))\t\d+\t1$") {
        throw "Expected lmml_player_state draw_count=1 for $PlayerUuid/$LootBoxId; output=$joined"
    }
    if ($joined.IndexOf("`t$LootBoxId`t$RewardName`t1", [System.StringComparison]::OrdinalIgnoreCase) -lt 0) {
        throw "Expected claimed_count=1 for $LootBoxId/$RewardName; output=$joined"
    }
    $result.steps.databaseEvidence = [ordered]@{
        ok = $true
        lines = $lines
    }
    return $lines
}

function Assert-MultiHandleDatabaseEvidence {
    $skinLines = @(Assert-SkinWardrobeDatabaseEvidence)
    $lootLines = @(Assert-LMMasterLootDatabaseEvidence)
    $result.steps.databaseEvidence = [ordered]@{
        ok = $true
        skinWardrobe = $skinLines
        lmMasterLoot = $lootLines
    }
}

function Get-ListeningPort {
    param([int]$Port)

    Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue |
        Where-Object { $_.LocalPort -eq $Port } |
        Select-Object -First 1
}

function Test-NoPortsListening {
    param([int[]]$Ports)

    $items = @()
    foreach ($port in $Ports) {
        $listener = Get-ListeningPort -Port $port
        $items += [ordered]@{
            port = $port
            listening = ($null -ne $listener)
            owningProcess = if ($null -ne $listener) { [int]$listener.OwningProcess } else { $null }
        }
    }
    return @($items)
}

function Test-PostCleanup {
    $leasedIds = Get-UniqueIds -Ids @($BotCell.id, $SourceCell.id, $TargetCell.id)
    $leaseStatus = @($leasedIds | ForEach-Object {
        $lease = Read-TestCellLease -CellId $_ -ConfigPath $CellConfig.path
        [ordered]@{
            cellId = $_
            locked = ($null -ne $lease)
            owner = if ($null -ne $lease) { $lease.owner } else { $null }
        }
    })

    $ports = Test-NoPortsListening -Ports @(
        [int]$BcConfig.listenPort,
        [int]$SourceCell.serverPort,
        [int]$SourceCell.pluginHttpPort,
        [int]$SourceCell.modHttpPort,
        [int]$TargetCell.serverPort,
        [int]$TargetCell.pluginHttpPort,
        [int]$TargetCell.modHttpPort
    )

    $backupDirs = @()
    foreach ($backup in @($BackendBackups.ToArray())) {
        $backupDirs += [ordered]@{
            path = $backup.backupDir
            exists = Test-Path -LiteralPath $backup.backupDir
        }
    }
    if ($null -ne $BcBackup) {
        $backupDirs += [ordered]@{
            path = $BcBackup.backupDir
            exists = Test-Path -LiteralPath $BcBackup.backupDir
        }
    }

    $helperStatus = @(@($SourceCell, $TargetCell) | ForEach-Object {
        $helper = Join-Path (Join-Path $_.serverDir 'plugins') 'TestCellBcBridgeHelper.jar'
        $launcher = Join-Path $_.serverDir "start-bc-backend-$($_.id).cmd"
        [ordered]@{
            cellId = $_.id
            helperExists = Test-Path -LiteralPath $helper
            launcherExists = Test-Path -LiteralPath $launcher
        }
    })

    return [ordered]@{
        leases = $leaseStatus
        ports = $ports
        backupDirs = $backupDirs
        helpers = $helperStatus
    }
}

try {
    if (-not (Test-Path -LiteralPath $RunBcSmokePath)) {
        throw "Run-TestCellBcSmoke.ps1 not found: $RunBcSmokePath"
    }
    if (-not (Test-Path -LiteralPath $HookScriptPath)) {
        throw "Hook script not found: $HookScriptPath"
    }

    Initialize-Cells

    if (-not $SkipBuild) {
        Invoke-MavenPackage -PomPath (Join-Path $LmCoreRepoPath 'pom.xml') -WorkingDirectory $LmCoreRepoPath -Name 'LmCore-v2'
        Invoke-MavenPackage -PomPath (Join-Path $LmCoreRepoPath 'waterfall-bridge/pom.xml') -WorkingDirectory (Join-Path $LmCoreRepoPath 'waterfall-bridge') -Name 'LmCore-v2 Waterfall bridge'
        Invoke-MavenPackage -PomPath (Join-Path $SkinWardrobeRepoPath 'pom.xml') -WorkingDirectory $SkinWardrobeRepoPath -Name 'SkinWardrobe'
        Invoke-MavenPackage -PomPath (Join-Path $LMMasterLootRepoPath 'pom.xml') -WorkingDirectory $LMMasterLootRepoPath -Name 'LMMasterLoot'
    }
    foreach ($jar in @($LmCoreJarPath, $WaterfallBridgeJarPath, $SkinWardrobeJarPath, $LMMasterLootJarPath)) {
        if (-not (Test-Path -LiteralPath $jar)) {
            throw "Required jar not found: $jar"
        }
    }

    Invoke-DevStackPreflight

    $backendIdsArg = (Get-UniqueIds -Ids @($SourceBackendId, $TargetBackendId)) -join ','
    Write-SmokeHost "[PlayerStateV2] Preparing BC backends: $backendIdsArg"
    $prepare = Invoke-ExternalJsonScript -ScriptPath $PrepareBcBackendsPath -Arguments @(
        '-Mode', 'prepare',
        '-CellConfigPath', $CellConfig.path,
        '-BotCellId', $BotCell.id,
        '-BackendCellIds', $backendIdsArg,
        '-Owner', $Owner
    ) -TimeoutSec 300
    $result.steps.prepare = $prepare.json
    if ($prepare.exitCode -ne 0 -or -not $prepare.json.ok) {
        throw "Prepare-TestCellBcBackends prepare failed: $($prepare.text)"
    }
    $script:Prepared = $true

    $bcStopBefore = Invoke-ExternalJsonScript -ScriptPath $InvokeBcPath -Arguments @('-Mode', 'stop', '-ConfigPath', $BcConfig.path) -TimeoutSec 120
    $result.cleanup.bcStopped = ($bcStopBefore.json -and $bcStopBefore.json.ok)

    Deploy-Artifacts
    Reset-MultiHandleState
    $result.steps.databaseResetBefore = [ordered]@{
        ok = $true
    }

    Write-SmokeHost "[PlayerStateV2] Running multi-handle business BC smoke through ${BcConnectHost}:$($BcConfig.listenPort)."
    $bcSmoke = Invoke-ExternalJsonScript -ScriptPath $RunBcSmokePath -Arguments @(
        '-BcConfigPath', $BcConfig.path,
        '-CellConfigPath', $CellConfig.path,
        '-BotCellId', $BotCell.id,
        '-DefaultBackendId', $SourceCell.id,
        '-TargetBackendId', $TargetCell.id,
        '-BackendCellIds', $backendIdsArg,
        '-BcConnectHost', $BcConnectHost,
        '-Owner', $Owner,
        '-CrossServerCommandTemplate', 'lmcorebridge send {target}',
        '-BeforeTransferHookScript', $HookScriptPath,
        '-AfterTransferHookScript', $HookScriptPath,
        '-SkipPrepare',
        '-SkipRestore'
    ) -TimeoutSec 1800
    $result.steps.bcSmoke = $bcSmoke.json
    if ($bcSmoke.exitCode -ne 0 -or -not $bcSmoke.json.ok) {
        throw "Multi-handle PlayerState V2 BC smoke failed: $($bcSmoke.text)"
    }

    Assert-MultiHandleDatabaseEvidence
    $result.ok = $true
} catch {
    Add-Error $_.Exception.Message
    $result.ok = $false
} finally {
    try {
        if ($null -ne $BcConfig) {
            $bcStop = Invoke-ExternalJsonScript -ScriptPath $InvokeBcPath -Arguments @('-Mode', 'stop', '-ConfigPath', $BcConfig.path) -TimeoutSec 120
            $result.cleanup.bcStopped = ($bcStop.json -and $bcStop.json.ok)
        }
    } catch {
        Add-Error "BC stop cleanup failed: $($_.Exception.Message)"
    }

    try {
        if ($Prepared -and $null -ne $CellConfig) {
            $restore = Invoke-ExternalJsonScript -ScriptPath $PrepareBcBackendsPath -Arguments @(
                '-Mode', 'restore',
                '-CellConfigPath', $CellConfig.path,
                '-Owner', $Owner
            ) -TimeoutSec 300
            $result.cleanup.prepareRestored = ($restore.json -and $restore.json.ok)
            if (-not $result.cleanup.prepareRestored) {
                Add-Error "Prepare restore cleanup failed: $($restore.text)"
            }
        }
    } catch {
        Add-Error "Prepare restore cleanup failed: $($_.Exception.Message)"
    }

    try {
        if ($null -ne $SourceCell -and $null -ne $TargetCell -and -not [string]::IsNullOrWhiteSpace($PlayerUuid)) {
            Reset-MultiHandleState
            $result.cleanup.databaseRowsReset = $true
            $result.steps.databaseResetAfter = [ordered]@{
                ok = $true
            }
        }
    } catch {
        Add-Error "Database reset cleanup failed: $($_.Exception.Message)"
    }

    try {
        Restore-BackendArtifacts
        Restore-BcArtifacts
        $result.cleanup.artifactsRestored = $true
    } catch {
        Add-Error "Artifact restore cleanup failed: $($_.Exception.Message)"
    }

    try {
        if (-not [string]::IsNullOrWhiteSpace($TempBcConfigPath) -and (Test-Path -LiteralPath $TempBcConfigPath)) {
            Remove-Item -LiteralPath $TempBcConfigPath -Force
        }
    } catch {
        Add-Error "Temporary BC config cleanup failed: $($_.Exception.Message)"
    }

    try {
        if ($null -ne $SourceCell -and $null -ne $TargetCell -and $null -ne $BcConfig) {
            $result.steps.postCleanup = Test-PostCleanup
        }
    } catch {
        Add-Error "Post-cleanup verification failed: $($_.Exception.Message)"
    }

    $result.finishedAt = (Get-Date).ToString('s')
}

if ($result.errors.Count -gt 0) {
    $result.ok = $false
}

if ($Json) {
    $result | ConvertTo-Json -Depth 24
} else {
    $result | ConvertTo-Json -Depth 24
}
if (-not $result.ok) {
    exit 1
}
