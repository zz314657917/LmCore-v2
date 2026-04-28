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
    [switch]$Json,
    [ValidateSet("success", "source-timeout", "target-wrong-server", "source-crash-after-ready", "multi-handle")]
    [string]$Scenario = "success",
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
$BcLatestLogPath = $null
$ScenarioBackendNoAckChannel = "LmCoreNoAck"
$ScenarioProxyChannel = "LmCorePS"
$ScenarioProxyTimeoutMs = if ($Scenario -eq "source-timeout") { 1000 } else { 5000 }
$ScenarioExpectedOutcome = switch ($Scenario) {
    "source-timeout" { "transfer-cancelled" }
    "target-wrong-server" { "target-load-failed" }
    "source-crash-after-ready" { "transfer-succeeded-from-ready-intent" }
    "multi-handle" { "all-handles-committed" }
    default { "transfer-succeeded" }
}
$ScenarioUnitTest = switch ($Scenario) {
    "target-wrong-server" { "DefaultPlayerStateSyncServiceTest#wrongTargetCannotConsumePreparedTransferIntent" }
    "source-crash-after-ready" { "DefaultPlayerStateSyncServiceTest#targetConsumesPreparedTransferIntentAndCommitsIt" }
    "multi-handle" { "DefaultPlayerStateSyncServiceTest#targetConsumesPreparedTransferForMultipleStateHandles" }
    default { "" }
}
$ScenarioUnitReason = switch ($Scenario) {
    "target-wrong-server" { "BC connect flow cannot naturally create an intent target that differs from the target server without a production-only fault hook." }
    "source-crash-after-ready" { "BC connect flow cannot pause after source marks TRANSFER_READY and before proxy connects without a production-only fault hook." }
    "multi-handle" { "The test-cell runtime does not register multiple independent player-state handles, so multi-handle transfer correctness is covered at the service layer." }
    default { "" }
}
$SmokeResult = [ordered]@{
    ok = $false
    scenario = $Scenario
    source = $DefaultBackendId
    target = if ([string]::IsNullOrWhiteSpace($TargetServer)) { $TargetBackendId } else { $TargetServer }
    expectedOutcome = $ScenarioExpectedOutcome
    observedState = $null
    cleanup = [ordered]@{
        deploymentRestored = $null
    }
    details = [ordered]@{
        useTestCellBc = [bool]$UseTestCellBc
        dryRun = [bool]$DryRun
        playerName = $PlayerName
        defaultBackendId = $DefaultBackendId
        targetBackendId = $TargetBackendId
        botCellId = $BotCellId
    }
    errors = @()
}

function Write-SmokeHost {
    param([string]$Message = "")

    if (-not $Json) {
        Write-Host $Message
    }
}

function Add-SmokeError {
    param([string]$Message)

    $SmokeResult.errors = @($SmokeResult.errors) + @($Message)
}

function Complete-SmokeResult {
    if ($Json) {
        $SmokeResult | ConvertTo-Json -Depth 16
    }
}

function Invoke-MavenGoal {
    param(
        [string]$PomPath,
        [string]$Goal
    )

    Write-SmokeHost "[LmCore] Running Maven goal: $Goal ($PomPath)"
    if ($Json) {
        $previousErrorActionPreference = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        try {
            $output = & $Maven -f $PomPath $Goal 2>&1
        } finally {
            $ErrorActionPreference = $previousErrorActionPreference
        }
    } else {
        & $Maven -f $PomPath $Goal
        $output = @()
    }
    if ($LASTEXITCODE -ne 0) {
        $detail = ($output | Out-String).Trim()
        if ([string]::IsNullOrWhiteSpace($detail)) {
            throw "Maven goal failed: $Goal ($PomPath)"
        }
        throw "Maven goal failed: $Goal ($PomPath): $detail"
    }
}

function Invoke-MavenTest {
    param(
        [string]$PomPath,
        [string]$TestName
    )

    Write-SmokeHost "[LmCore] Running Maven test: $TestName ($PomPath)"
    if ($Json) {
        $previousErrorActionPreference = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        try {
            $output = & $Maven -f $PomPath "-Dtest=$TestName" test 2>&1
        } finally {
            $ErrorActionPreference = $previousErrorActionPreference
        }
    } else {
        & $Maven -f $PomPath "-Dtest=$TestName" test
        $output = @()
    }
    if ($LASTEXITCODE -ne 0) {
        $detail = ($output | Out-String).Trim()
        if ([string]::IsNullOrWhiteSpace($detail)) {
            throw "Maven test failed: $TestName ($PomPath)"
        }
        throw "Maven test failed: $TestName ($PomPath): $detail"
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

function Set-FirstRegexGroupValue {
    param(
        [string]$Content,
        [regex]$Regex,
        [string]$Value
    )

    return $Regex.Replace($Content, ('${1}' + $Value), 1)
}

function Set-BackendBarrierChannel {
    param(
        [string]$Content,
        [string]$BarrierChannel
    )

    $barrierChannelRegex = [regex]::new('(?m)^(    channel:\s*).+$')
    if ($barrierChannelRegex.IsMatch($Content)) {
        return Set-FirstRegexGroupValue -Content $Content -Regex $barrierChannelRegex -Value ('"' + $BarrierChannel + '"')
    }

    $block = "  proxy-transfer-barrier:" + [Environment]::NewLine +
        "    enabled: true" + [Environment]::NewLine +
        "    timeout-ms: 5000" + [Environment]::NewLine +
        "    channel: `"$BarrierChannel`""
    $playerStateRootRegex = [regex]::new('(?m)^player-state:\s*$')
    if ($playerStateRootRegex.IsMatch($Content)) {
        return $playerStateRootRegex.Replace($Content, ("player-state:" + [Environment]::NewLine + $block), 1)
    }

    $separator = if ($Content.EndsWith([Environment]::NewLine)) { "" } else { [Environment]::NewLine }
    return $Content + $separator + [Environment]::NewLine + "player-state:" + [Environment]::NewLine + $block + [Environment]::NewLine
}

function Get-SourceTimeoutObservation {
    $blocked = $false
    $targetConnectedAfterBlock = $false
    $blockedLine = -1
    $targetLine = -1
    if ([string]::IsNullOrWhiteSpace($BcLatestLogPath) -or -not (Test-Path -LiteralPath $BcLatestLogPath)) {
        return [ordered]@{
            blocked = $false
            targetConnectedAfterBlock = $false
            source = "bc-log-missing"
            logPath = $BcLatestLogPath
        }
    }

    $lines = [System.IO.File]::ReadAllLines($BcLatestLogPath, [System.Text.UTF8Encoding]::new($false))
    for ($i = 0; $i -lt $lines.Length; $i++) {
        $line = [string]$lines[$i]
        if ($line.IndexOf("blocked transfer", [System.StringComparison]::OrdinalIgnoreCase) -ge 0 -and
            $line.IndexOf("source server did not acknowledge", [System.StringComparison]::OrdinalIgnoreCase) -ge 0) {
            $blocked = $true
            $blockedLine = $i
        }
    }
    if ($blockedLine -ge 0) {
        for ($i = $blockedLine + 1; $i -lt $lines.Length; $i++) {
            $line = [string]$lines[$i]
            if ($line.IndexOf("ServerConnector [$TargetBackendId] has connected", [System.StringComparison]::OrdinalIgnoreCase) -ge 0) {
                $targetConnectedAfterBlock = $true
                $targetLine = $i
                break
            }
        }
    }

    return [ordered]@{
        blocked = $blocked
        targetConnectedAfterBlock = $targetConnectedAfterBlock
        blockedLine = $blockedLine
        targetLine = $targetLine
        logPath = $BcLatestLogPath
    }
}

function Get-TargetConnectObservation {
    $targetConnected = $false
    $targetLine = -1
    if ([string]::IsNullOrWhiteSpace($BcLatestLogPath) -or -not (Test-Path -LiteralPath $BcLatestLogPath)) {
        return [ordered]@{
            targetConnected = $false
            source = "bc-log-missing"
            logPath = $BcLatestLogPath
        }
    }

    $lines = [System.IO.File]::ReadAllLines($BcLatestLogPath, [System.Text.UTF8Encoding]::new($false))
    for ($i = 0; $i -lt $lines.Length; $i++) {
        $line = [string]$lines[$i]
        if ($line.IndexOf("ServerConnector [$TargetBackendId] has connected", [System.StringComparison]::OrdinalIgnoreCase) -ge 0) {
            $targetConnected = $true
            $targetLine = $i
        }
    }

    return [ordered]@{
        targetConnected = $targetConnected
        targetLine = $targetLine
        logPath = $BcLatestLogPath
    }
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
    $content = Set-FirstRegexGroupValue -Content $content -Regex $serverIdRegex -Value $ServerId
    $content = Set-FirstRegexGroupValue -Content $content -Regex $sharedSecretRegex -Value ('"' + $SharedSecret + '"')
    $barrierChannel = if ($Scenario -eq "source-timeout" -and $ServerId -eq $DefaultBackendId) {
        $ScenarioBackendNoAckChannel
    } else {
        $ScenarioProxyChannel
    }
    $content = Set-BackendBarrierChannel -Content $content -BarrierChannel $barrierChannel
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
    $barrierTimeoutRegex = [regex]::new('(?m)^(  timeout-ms:\s*).+$')
    $barrierChannelRegex = [regex]::new('(?m)^(  channel:\s*).+$')
    $content = Set-FirstRegexGroupValue -Content $content -Regex $sharedSecretRegex -Value ('"' + $SharedSecret + '"')
    $content = Set-FirstRegexGroupValue -Content $content -Regex $barrierTimeoutRegex -Value ([string]$ScenarioProxyTimeoutMs)
    $content = Set-FirstRegexGroupValue -Content $content -Regex $barrierChannelRegex -Value ('"' + $ScenarioProxyChannel + '"')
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
    $script:BcLatestLogPath = Join-Path $bcServerDir "logs/latest.log"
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
        Write-SmokeHost "[LmCore] Prepared backend $cellId -> $lmCoreJarTarget"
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
    Write-SmokeHost "[LmCore] Prepared BC bridge -> $bridgeJarTarget"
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

    Write-SmokeHost "[LmCore] Running BC smoke with command template: lmcorebridge send {target}"
    $output = & powershell -ExecutionPolicy Bypass -File $scriptPath @args
    $exitCode = $LASTEXITCODE
    $text = ($output | Out-String).Trim()
    $jsonResult = $null
    if (-not [string]::IsNullOrWhiteSpace($text)) {
        try {
            $jsonResult = $text | ConvertFrom-Json
        } catch {
            Add-SmokeError "Run-TestCellBcSmoke returned non-JSON output: $($_.Exception.Message)"
        }
    }

    $result = [pscustomobject]@{
        exitCode = $exitCode
        text = $text
        json = $jsonResult
    }

    if ($Scenario -eq "source-timeout") {
        if (-not $jsonResult) {
            throw "Run-TestCellBcSmoke did not return JSON for source-timeout scenario."
        }
        $scenarioErrors = @($jsonResult.errors | ForEach-Object { [string]$_ })
        $crossAttempted = $false
        if ($jsonResult.steps) {
            if ($null -ne $jsonResult.steps.crossServerCommand) {
                $crossAttempted = $true
            }
            if ($jsonResult.steps.crossServerCommands -and @($jsonResult.steps.crossServerCommands).Count -gt 0) {
                $crossAttempted = $true
            }
        }
        $targetCancelled = @($scenarioErrors | Where-Object { $_ -like "Bot did not reach target backend*" }).Count -gt 0
        if (-not $crossAttempted -or -not $targetCancelled) {
            if (-not ($jsonResult.ok -and $crossAttempted)) {
                throw "Run-TestCellBcSmoke failed before expected source-timeout barrier path: $($scenarioErrors -join '; ')"
            }
        }
        return $result
    }

    if ($exitCode -ne 0 -or -not $jsonResult -or -not $jsonResult.ok) {
        throw "Run-TestCellBcSmoke failed."
    }
    return $result
}

try {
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
        } elseif (-not [string]::IsNullOrWhiteSpace($ScenarioUnitTest)) {
            Invoke-MavenTest $CorePom $ScenarioUnitTest
        } else {
            Invoke-MavenGoal $BridgePom "test"
        }
    }

    if (-not [string]::IsNullOrWhiteSpace($ScenarioUnitTest)) {
        $SmokeResult.details.synthetic = $true
        $SmokeResult.details.coverage = "unit-test"
        $SmokeResult.details.unitTest = $ScenarioUnitTest
        $SmokeResult.details.reason = $ScenarioUnitReason
        if ($UseTestCellBc) {
            $SmokeResult.details.useTestCellBcSkipped = $true
        }
        $SmokeResult.observedState = if ($DryRun) { "dry-run" } else { "unit-covered" }
        $SmokeResult.ok = $true
    } elseif ($UseTestCellBc) {
        try {
            Deploy-LmCoreToTestCells
            if ($Scenario -eq "source-timeout") {
                $SmokeResult.details.faultInjection = "source backend channel is temporarily set to $ScenarioBackendNoAckChannel while proxy sends $ScenarioProxyChannel"
                $SmokeResult.details.proxyTimeoutMs = $ScenarioProxyTimeoutMs
            }
            if ($DryRun) {
                Write-SmokeHost "[LmCore] DryRun enabled; skipped starting BC/test-cells."
                $SmokeResult.observedState = "dry-run"
                $SmokeResult.ok = $true
            } else {
                $testCellResult = Invoke-TestCellBcSmoke
                $SmokeResult.details.testCell = $testCellResult.json
                if ($Scenario -eq "source-timeout") {
                    $timeoutObservation = Get-SourceTimeoutObservation
                    $SmokeResult.details.timeoutObservation = $timeoutObservation
                    if ($timeoutObservation.blocked -and -not $timeoutObservation.targetConnectedAfterBlock) {
                        $SmokeResult.observedState = "transfer-cancelled"
                        $SmokeResult.ok = $true
                    } else {
                        throw "source-timeout was not observed in BC log."
                    }
                } else {
                    $targetObservation = Get-TargetConnectObservation
                    $SmokeResult.details.targetObservation = $targetObservation
                    if ($targetObservation.targetConnected) {
                        $SmokeResult.observedState = "transfer-succeeded"
                        $SmokeResult.ok = $true
                    } else {
                        throw "success transfer was not observed in BC log."
                    }
                }
            }
        } finally {
            if ($KeepDeployment) {
                Write-SmokeHost "[LmCore] KeepDeployment enabled; temporary test-cell files were not restored."
                $SmokeResult.cleanup.deploymentRestored = $false
            } else {
                Restore-DeploymentSnapshots
                $SmokeResult.cleanup.deploymentRestored = $true
            }
        }
    } else {
        $SmokeResult.observedState = if ($DryRun) { "dry-run" } else { "manual-checklist" }
        $SmokeResult.ok = $true
    }

    Write-SmokeHost ""
    Write-SmokeHost "[LmCore] Waterfall bridge bot smoke checklist"
    Write-SmokeHost "1. Start the proxy with LmCoreWaterfallBridge loaded."
    Write-SmokeHost "2. Make sure Bukkit LmCore and Waterfall bridge use the same player-state channel and shared secret."
    Write-SmokeHost "3. Run on proxy console: lmcorebridge servers"

    $HasPlayer = -not [string]::IsNullOrWhiteSpace($PlayerName)
    $HasTarget = -not [string]::IsNullOrWhiteSpace($TargetServer)
    if ($HasPlayer -and $HasTarget) {
        Write-SmokeHost "4. Run on proxy console: lmcorebridge send $PlayerName $TargetServer"
        Write-SmokeHost "5. Or run as bot/player: /lmcorebridge send $TargetServer"
    } else {
        Write-SmokeHost "4. Re-run with -PlayerName <name> -TargetServer <server> to print exact transfer commands."
        Write-SmokeHost "5. Manual command format: lmcorebridge send <player> <server>"
        Write-SmokeHost "6. Bot/player command format: /lmcorebridge send <server>"
    }

    Write-SmokeHost ""
    if ($Scenario -eq "source-timeout") {
        Write-SmokeHost "[LmCore] Scenario source-timeout: source backend deliberately does not receive the prepare message; proxy should cancel transfer."
    } elseif ($Scenario -eq "target-wrong-server") {
        Write-SmokeHost "[LmCore] Scenario target-wrong-server: covered by unit test because real BC routing cannot naturally mismatch intent target and connect target."
    } elseif ($Scenario -eq "source-crash-after-ready") {
        Write-SmokeHost "[LmCore] Scenario source-crash-after-ready: covered by unit test because real BC routing cannot safely pause after TRANSFER_READY without a fault hook."
    } elseif ($Scenario -eq "multi-handle") {
        Write-SmokeHost "[LmCore] Scenario multi-handle: covered by unit test because test-cell runtime does not register multiple independent player-state handles."
    } else {
        Write-SmokeHost "[LmCore] Expected result: transfer succeeds only after source Bukkit prepares player-state transfer intent."
    }
    Write-SmokeHost "[LmCore] Failure result: transfer is cancelled and the configured player-state fail message is shown."
    if ($UseTestCellBc) {
        Write-SmokeHost "[LmCore] Test-cell mode command template: lmcorebridge send {target}"
    }
} catch {
    Add-SmokeError $_.Exception.Message
    $SmokeResult.observedState = "failed"
    $SmokeResult.ok = $false
    if (-not $Json) {
        Write-Error $_.Exception.Message
    }
}

Complete-SmokeResult
if (-not $SmokeResult.ok) {
    exit 1
}
