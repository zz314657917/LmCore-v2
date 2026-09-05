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
    [ValidateSet("legacy-1122", "modern-1201")]
    [string]$BackendProfile = "legacy-1122",
    [string]$BcConfigPath = "",
    [string]$CellConfigPath = "",
    [string]$BotCellId = "cell-02",
    [string]$DefaultBackendId = "cell-02",
    [string]$TargetBackendId = "cell-03",
    [string[]]$BackendCellIds = @(),
    [string]$BcConnectHost = "localhost",
    [string]$Owner = "",
    [string]$SharedSecret = "lmcore-test-cell-secret-32-bytes-minimum",
    [string]$CrossServerCommandTemplate = "lmcorebridge send {target}",
    [string]$BeforeTransferHookScript = "",
    [string]$AfterTransferHookScript = "",
    [string]$ProxyTransferProbeJar = "",
    [switch]$UseDevStackConfig,
    [string]$DevStackEnvPath = "F:/mcplugins/dev-stack/.env",
    [string[]]$ModernBotExtraModJars = @()
)

$ErrorActionPreference = "Stop"
$OutputEncoding = [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
$InitialBoundParameters = @{} + $PSBoundParameters

$RepoRoot = Split-Path -Parent $PSScriptRoot
$CorePom = Join-Path $RepoRoot "pom.xml"
$BridgePom = Join-Path $RepoRoot "waterfall-bridge/pom.xml"
$CoreJar = Join-Path $RepoRoot "target/lm-core-1.1.0-SNAPSHOT.jar"
$BridgeJar = Join-Path $RepoRoot "waterfall-bridge/target/lm-core-waterfall-bridge-1.1.0-SNAPSHOT.jar"
$DeploymentSnapshots = New-Object System.Collections.Generic.List[object]
$BcLatestLogPath = $null
$TestCellsPrepared = $false
$ScenarioBackendNoAckChannel = "lmcore:noack"
$ScenarioProxyChannel = "lmcore:ps"
$ModernRequiredBackendPluginPatterns = @("PlaceholderAPI*.jar")
$ModernConnectToBcTimeoutSec = 10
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

function Normalize-StringList {
    param([string[]]$Values)

    return @($Values |
        ForEach-Object { [string]$_ } |
        ForEach-Object { $_.Split(',') } |
        ForEach-Object { $_.Trim().Trim('"').Trim("'") } |
        Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
}

$ModernBotExtraModJars = @(Normalize-StringList -Values $ModernBotExtraModJars)

$SmokeResult = [ordered]@{
    ok = $false
    scenario = $Scenario
    backendProfile = $BackendProfile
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
        backendProfile = $BackendProfile
        playerName = $PlayerName
        defaultBackendId = $DefaultBackendId
        targetBackendId = $TargetBackendId
        botCellId = $BotCellId
        useDevStackConfig = [bool]$UseDevStackConfig
        crossServerCommandTemplate = $CrossServerCommandTemplate
        modernBotExtraModJars = @($ModernBotExtraModJars)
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

function Set-ModernConnectTimeoutDetails {
    if ($BackendProfile -ne "modern-1201") {
        return
    }

    $SmokeResult.details.connectToBcTimeoutSec = $ModernConnectToBcTimeoutSec
    $SmokeResult.details.connectToBcTimeoutSecPending = $false
    $SmokeResult.details.connectToBcTimeoutSecStatus = "supported"
    $SmokeResult.details.connectToBcTimeoutSecNote = "Run-TestCellBcSmoke.ps1 receives this value through -ConnectToBcTimeoutSec for modern backend smokes."
}

function Set-TestCellCleanupSummary {
    param([object]$TestCellResult)

    $cleanup = $null
    if ($null -ne $TestCellResult -and $null -ne $TestCellResult.steps) {
        $cleanup = $TestCellResult.steps.cleanup
    }
    if ($null -eq $cleanup) {
        return
    }

    $SmokeResult.cleanup.testCell = [ordered]@{
        present = $true
        bcStopOk = if ($null -ne $cleanup.bcStop) { $cleanup.bcStop.ok } else { $null }
        botStopped = if ($null -ne $cleanup.botStop) { $cleanup.botStop.stopped } else { $null }
        botProcessExited = if ($null -ne $cleanup.botProcessExited) { $cleanup.botProcessExited.exited } else { $null }
        restored = if ($null -ne $cleanup.restore) { $cleanup.restore.ok } else { $null }
        botExtraModsRestored = $cleanup.botExtraModsRestored
        backendProcessesExited = if ($null -ne $cleanup.backendProcessesExited) { $cleanup.backendProcessesExited.exited } else { $null }
        launcherRemovedCount = @($cleanup.launcherRemoved).Count
        helperRemovedCount = @($cleanup.helperRemoved).Count
        helperRemoveError = $cleanup.helperRemoveError
    }
}

function Get-EffectiveCellConfigPath {
    if ([string]::IsNullOrWhiteSpace($CellConfigPath)) {
        return (Join-Path $BlackBoxProRoot "scripts/test-cells/cells.json")
    }
    return $CellConfigPath
}

function Get-EffectiveBcConfigPath {
    if ([string]::IsNullOrWhiteSpace($BcConfigPath)) {
        return (Join-Path $BlackBoxProRoot "scripts/test-cells/cells-bc.json")
    }
    return $BcConfigPath
}

function Apply-BackendProfileDefaults {
    if ($BackendProfile -eq "modern-1201") {
        if (-not $InitialBoundParameters.ContainsKey("CellConfigPath")) {
            $script:CellConfigPath = Join-Path $BlackBoxProRoot "scripts/test-cells/cells-1201.json"
        }
        if (-not $InitialBoundParameters.ContainsKey("BotCellId")) {
            $script:BotCellId = "cell-06"
        }
        if (-not $InitialBoundParameters.ContainsKey("DefaultBackendId")) {
            $script:DefaultBackendId = "cell-06"
        }
        if (-not $InitialBoundParameters.ContainsKey("TargetBackendId")) {
            $script:TargetBackendId = "cell-07"
        }
        if (-not $InitialBoundParameters.ContainsKey("BcConnectHost")) {
            $script:BcConnectHost = "127.0.0.1"
        }
    }

    $SmokeResult.source = $DefaultBackendId
    $SmokeResult.target = if ([string]::IsNullOrWhiteSpace($TargetServer)) { $TargetBackendId } else { $TargetServer }
    $SmokeResult.details.backendProfile = $BackendProfile
    $SmokeResult.details.defaultBackendId = $DefaultBackendId
    $SmokeResult.details.targetBackendId = $TargetBackendId
    $SmokeResult.details.botCellId = $BotCellId
    $SmokeResult.details.bcConnectHost = $BcConnectHost
    $SmokeResult.details.cellConfigPath = Get-EffectiveCellConfigPath
    $SmokeResult.details.bcConfigPath = Get-EffectiveBcConfigPath
    Set-ModernConnectTimeoutDetails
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
    $content = if ($exists) { [System.IO.File]::ReadAllBytes($resolved) } else { $null }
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

function Set-YamlTopLevelBlock {
    param(
        [string]$Content,
        [string]$Key,
        [string]$Block
    )

    $regex = [regex]::new("(?m)^$([regex]::Escape($Key)):\s*\r?\n(?:(?!^[A-Za-z0-9_-]+:).*(?:\r?\n|$))*")
    $replacement = $Block.TrimEnd() + [Environment]::NewLine
    if ($regex.IsMatch($Content)) {
        return $regex.Replace($Content, $replacement, 1)
    }

    $separator = if ($Content.EndsWith([Environment]::NewLine)) { "" } else { [Environment]::NewLine }
    return $Content + $separator + [Environment]::NewLine + $replacement
}

function Set-BackendDevStackConfig {
    param([string]$Content)

    $mysqlPassword = Read-EnvValue -Path $DevStackEnvPath -Name "LM_DEV_MYSQL_PASSWORD"
    $mysqlUser = Read-EnvValue -Path $DevStackEnvPath -Name "LM_DEV_MYSQL_USER"
    $mysqlDatabase = Read-EnvValue -Path $DevStackEnvPath -Name "LM_DEV_MYSQL_DATABASE"
    $mysqlPort = Read-EnvValue -Path $DevStackEnvPath -Name "LM_DEV_MYSQL_PORT"

    $databaseBlock = @"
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
"@
    $redisBlock = @"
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
"@

    $Content = Set-YamlTopLevelBlock -Content $Content -Key "database" -Block $databaseBlock
    return Set-YamlTopLevelBlock -Content $Content -Key "redis" -Block $redisBlock
}

function Set-BackendBarrierChannel {
    param(
        [string]$Content,
        [string]$BarrierChannel
    )

    $block = "  proxy-transfer-barrier:" + [Environment]::NewLine +
        "    enabled: true" + [Environment]::NewLine +
        "    timeout-ms: 5000" + [Environment]::NewLine +
        "    channel: `"$BarrierChannel`""
    $playerStateRegex = [regex]::new('(?m)^player-state:\s*\r?\n(?:^  [^\r\n]*(?:\r?\n|$))*')
    if ($playerStateRegex.IsMatch($Content)) {
        $existing = $playerStateRegex.Match($Content).Value
        $withoutBarrier = [regex]::Replace($existing, '(?m)^  proxy-transfer-barrier:\s*\r?\n(?:^    [^\r\n]*(?:\r?\n|$))*', '')
        $replacement = $withoutBarrier.TrimEnd() + [Environment]::NewLine + $block + [Environment]::NewLine
        return $playerStateRegex.Replace($Content, $replacement, 1)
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
            [System.IO.File]::WriteAllBytes($snapshot.path, [byte[]]$snapshot.content)
        } elseif (Test-Path -LiteralPath $snapshot.path) {
            Remove-Item -LiteralPath $snapshot.path -Force
        }
    }
}

function Save-AndRemovePluginVariants {
    param(
        [string]$PluginDir,
        [string[]]$Patterns
    )

    if (-not (Test-Path -LiteralPath $PluginDir)) {
        return
    }

    foreach ($pattern in $Patterns) {
        foreach ($file in @(Get-ChildItem -LiteralPath $PluginDir -File -Filter $pattern -ErrorAction SilentlyContinue)) {
            Save-FileSnapshot -Path $file.FullName
            if (-not $DryRun) {
                Remove-Item -LiteralPath $file.FullName -Force
            }
        }
    }
}

function Copy-RequiredBackendPluginFromSource {
    param(
        [string]$SourcePluginDir,
        [string]$TargetPluginDir,
        [string]$Pattern,
        [string]$TargetCellId
    )

    $targetExisting = @(Get-ChildItem -LiteralPath $TargetPluginDir -File -Filter $Pattern -ErrorAction SilentlyContinue)
    if ($targetExisting.Count -gt 0) {
        return [ordered]@{
            cellId = $TargetCellId
            pattern = $Pattern
            copied = $false
            reason = "already-present"
            target = @($targetExisting | ForEach-Object { $_.FullName })
        }
    }

    $source = @(Get-ChildItem -LiteralPath $SourcePluginDir -File -Filter $Pattern -ErrorAction SilentlyContinue | Sort-Object Name | Select-Object -First 1)
    if ($source.Count -eq 0) {
        throw "Required modern backend dependency not found in source backend plugins: $Pattern ($SourcePluginDir)"
    }

    $targetPath = Join-Path $TargetPluginDir $source[0].Name
    if (-not ($DeploymentSnapshots | Where-Object { $_.path -eq [System.IO.Path]::GetFullPath($targetPath) })) {
        Save-FileSnapshot -Path $targetPath
    }
    if (-not $DryRun) {
        if (-not (Test-Path -LiteralPath $TargetPluginDir)) {
            New-Item -ItemType Directory -Path $TargetPluginDir -Force | Out-Null
        }
        Copy-Item -LiteralPath $source[0].FullName -Destination $targetPath -Force
    }

    return [ordered]@{
        cellId = $TargetCellId
        pattern = $Pattern
        copied = $true
        source = $source[0].FullName
        target = $targetPath
    }
}

function Deploy-ModernBackendDependencies {
    param(
        [object]$CellConfig,
        [string[]]$BackendIds
    )

    if ($BackendProfile -ne "modern-1201") {
        return @()
    }

    $sourceCell = Get-TestCellById -Config $CellConfig -CellId $DefaultBackendId
    $sourcePluginDir = Join-Path $sourceCell.serverDir "plugins"
    $results = New-Object System.Collections.Generic.List[object]
    foreach ($cellId in @($BackendIds | Where-Object { $_ -ne $DefaultBackendId })) {
        $targetCell = Get-TestCellById -Config $CellConfig -CellId $cellId
        $targetPluginDir = Join-Path $targetCell.serverDir "plugins"
        foreach ($pattern in $ModernRequiredBackendPluginPatterns) {
            $results.Add((Copy-RequiredBackendPluginFromSource -SourcePluginDir $sourcePluginDir -TargetPluginDir $targetPluginDir -Pattern $pattern -TargetCellId $cellId)) | Out-Null
        }
    }
    return @($results.ToArray())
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
    $proxyBridgeEnabledRegex = [regex]::new('(?m)^(  proxy-bridge:[^\r\n]*\r?\n(?:(?:[ \t]*#[^\r\n]*|[ \t]*)\r?\n)*    enabled:[ \t]*).+$')
    if (-not $proxyBridgeEnabledRegex.IsMatch($content)) {
        throw 'Cannot locate server.proxy-bridge.enabled in backend config.'
    }
    $sharedSecretRegex = [regex]::new('(?m)^(    shared-secret:\s*).+$')
    $content = Set-FirstRegexGroupValue -Content $content -Regex $serverIdRegex -Value $ServerId
    $content = Set-FirstRegexGroupValue -Content $content -Regex $proxyBridgeEnabledRegex -Value 'true'
    $content = Set-FirstRegexGroupValue -Content $content -Regex $sharedSecretRegex -Value ('"' + $SharedSecret + '"')
    if ($UseDevStackConfig) {
        $content = Set-BackendDevStackConfig -Content $content
    }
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
    $serverSecrets = @('server-auth:', '  allow-global-secret-fallback: false', '  secrets:')
    foreach ($serverId in (Get-NormalizedBackendIds)) {
        $quotedId = ConvertTo-Json -InputObject ([string]$serverId) -Compress
        $quotedSecret = ConvertTo-Json -InputObject $SharedSecret -Compress
        $serverSecrets += "    ${quotedId}: $quotedSecret"
    }
    $content = Set-YamlTopLevelBlock -Content $content -Key 'server-auth' -Block ($serverSecrets -join "`n")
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
    $SmokeResult.details.backendDependencyDeployment = @(Deploy-ModernBackendDependencies -CellConfig $cellConfig -BackendIds $backendIds)

    foreach ($cellId in $backendIds) {
        $cell = Get-TestCellById -Config $cellConfig -CellId $cellId
        $pluginDir = Join-Path $cell.serverDir "plugins"
        $lmCoreJarTarget = Join-Path $pluginDir "LmCore.jar"
        $lmCoreConfigTarget = Join-Path $pluginDir "LmCore/config.yml"
        Save-AndRemovePluginVariants -PluginDir $pluginDir -Patterns @("LmCore*.jar", "lm-core*.jar")
        if (-not ($DeploymentSnapshots | Where-Object { $_.path -eq [System.IO.Path]::GetFullPath($lmCoreJarTarget) })) {
            Save-FileSnapshot -Path $lmCoreJarTarget
        }
        Save-FileSnapshot -Path $lmCoreConfigTarget
        if (-not $DryRun) {
            if (-not (Test-Path -LiteralPath $pluginDir)) {
                New-Item -ItemType Directory -Path $pluginDir -Force | Out-Null
            }
            Copy-Item -LiteralPath $CoreJar -Destination $lmCoreJarTarget -Force
            Set-BackendLmCoreConfig -ConfigPath $lmCoreConfigTarget -ServerId $cellId
            if (-not [string]::IsNullOrWhiteSpace($ProxyTransferProbeJar)) {
                $probeTarget = Join-Path $pluginDir 'ProxyTransferRuntimeProbe.jar'
                Save-FileSnapshot -Path $probeTarget
                Copy-Item -LiteralPath $ProxyTransferProbeJar -Destination $probeTarget -Force
            }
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
        "-CrossServerCommandTemplate", $CrossServerCommandTemplate
    )
    if ($TestCellsPrepared) {
        $args += @('-SkipPrepare', '-SkipRestore')
    }
    if ($BackendProfile -eq "modern-1201") {
        $args += @("-ConnectToBcTimeoutSec", [string]$ModernConnectToBcTimeoutSec)
    }
    if (-not [string]::IsNullOrWhiteSpace($BcConfigPath)) {
        $args += @("-BcConfigPath", $BcConfigPath)
    }
    if (-not [string]::IsNullOrWhiteSpace($CellConfigPath)) {
        $args += @("-CellConfigPath", $CellConfigPath)
    }
    if (-not [string]::IsNullOrWhiteSpace($Owner)) {
        $args += @("-Owner", $Owner)
    }
    if (-not [string]::IsNullOrWhiteSpace($BeforeTransferHookScript)) {
        $args += @("-BeforeTransferHookScript", $BeforeTransferHookScript)
    }
    if (-not [string]::IsNullOrWhiteSpace($AfterTransferHookScript)) {
        $args += @("-AfterTransferHookScript", $AfterTransferHookScript)
    }
    $modernExtraMods = @($ModernBotExtraModJars | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
    if ($modernExtraMods.Count -gt 0) {
        $args += @("-ModernBotExtraModJars", ($modernExtraMods -join ","))
    }

    Write-SmokeHost "[LmCore] Running BC smoke with command template: $CrossServerCommandTemplate"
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
        if ($jsonResult) {
            $SmokeResult.details.testCell = $jsonResult
            Set-TestCellCleanupSummary -TestCellResult $jsonResult
        } elseif (-not [string]::IsNullOrWhiteSpace($text)) {
            $SmokeResult.details.testCellText = $text
        }
        throw "Run-TestCellBcSmoke failed."
    }
    return $result
}

try {
    Apply-BackendProfileDefaults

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
            if ($Scenario -eq "source-timeout") {
                $SmokeResult.details.faultInjection = "source backend channel is temporarily set to $ScenarioBackendNoAckChannel while proxy sends $ScenarioProxyChannel"
                $SmokeResult.details.proxyTimeoutMs = $ScenarioProxyTimeoutMs
            }
            if ($DryRun) {
                if (-not [string]::IsNullOrWhiteSpace($ScenarioUnitTest)) {
                    throw "unexpected unit-backed dry-run branch"
                }
                $SmokeResult.details.deploymentPreview = [ordered]@{
                    cellConfigPath = Get-EffectiveCellConfigPath
                    bcConfigPath = Get-EffectiveBcConfigPath
                    backendCellIds = @(Get-NormalizedBackendIds)
                    bridgeJar = $BridgeJar
                    coreJar = $CoreJar
                    requiredBackendPluginPatterns = if ($BackendProfile -eq "modern-1201") { $ModernRequiredBackendPluginPatterns } else { @() }
                    connectToBcTimeoutSec = if ($BackendProfile -eq "modern-1201") { $ModernConnectToBcTimeoutSec } else { $null }
                    connectToBcTimeoutSecPending = if ($BackendProfile -eq "modern-1201") { $false } else { $null }
                }
                Write-SmokeHost "[LmCore] DryRun enabled; skipped starting BC/test-cells."
                $SmokeResult.observedState = "dry-run"
                $SmokeResult.ok = $true
            } else {
                if ($BackendProfile -eq 'legacy-1122') {
                    if ([string]::IsNullOrWhiteSpace($Owner)) {
                        $Owner = 'lmcore-bridge-' + [guid]::NewGuid().ToString('N')
                    }
                    $prepareScript = Join-Path $BlackBoxProRoot 'scripts/test-cells/Prepare-TestCellBcBackends.ps1'
                    $prepareOutput = & powershell -NoProfile -ExecutionPolicy Bypass -File $prepareScript `
                        -Mode prepare -CellConfigPath (Get-EffectiveCellConfigPath) -BotCellId $BotCellId `
                        -BackendCellIds ((Get-NormalizedBackendIds) -join ',') -Owner $Owner
                    $prepareExitCode = $LASTEXITCODE
                    $SmokeResult.details.prepare = ($prepareOutput | Out-String) | ConvertFrom-Json
                    if ($prepareExitCode -ne 0 -or -not $SmokeResult.details.prepare.ok) {
                        throw 'Failed to acquire and prepare test cells before deployment.'
                    }
                    $TestCellsPrepared = $true
                }
                Deploy-LmCoreToTestCells
                $testCellResult = Invoke-TestCellBcSmoke
                $SmokeResult.details.testCell = $testCellResult.json
                Set-TestCellCleanupSummary -TestCellResult $testCellResult.json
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
            try {
                if ($KeepDeployment) {
                    Write-SmokeHost "[LmCore] KeepDeployment enabled; temporary test-cell files were not restored."
                    $SmokeResult.cleanup.deploymentRestored = $false
                } else {
                    Restore-DeploymentSnapshots
                    $SmokeResult.cleanup.deploymentRestored = $true
                }
            } finally {
                # Stop and restore the leased cells even if deployment fails before the runner starts.
                if ($TestCellsPrepared) {
                    $restoreOutput = & powershell -NoProfile -ExecutionPolicy Bypass -File $prepareScript `
                        -Mode restore -CellConfigPath (Get-EffectiveCellConfigPath) -BotCellId $BotCellId `
                        -BackendCellIds ((Get-NormalizedBackendIds) -join ',') -Owner $Owner
                    $restoreExitCode = $LASTEXITCODE
                    $SmokeResult.cleanup.backendRestore = ($restoreOutput | Out-String) | ConvertFrom-Json
                    if ($restoreExitCode -ne 0 -or -not $SmokeResult.cleanup.backendRestore.ok) {
                        Add-SmokeError 'Failed to restore prepared test cells.'
                        $SmokeResult.ok = $false
                    }
                }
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
    Write-SmokeHost "3. Run on proxy console: lmcorebridge status"
    Write-SmokeHost "4. Run on proxy console: lmcorebridge servers"

    $HasPlayer = -not [string]::IsNullOrWhiteSpace($PlayerName)
    $HasTarget = -not [string]::IsNullOrWhiteSpace($TargetServer)
    if ($HasPlayer -and $HasTarget) {
        Write-SmokeHost "5. Run on proxy console: lmcorebridge send $PlayerName $TargetServer"
        Write-SmokeHost "6. Or run as bot/player: /lmcorebridge send $TargetServer"
    } else {
        Write-SmokeHost "5. Re-run with -PlayerName <name> -TargetServer <server> to print exact transfer commands."
        Write-SmokeHost "6. Manual command format: lmcorebridge send <player> <server>"
        Write-SmokeHost "7. Bot/player command format: /lmcorebridge send <server>"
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
        Write-SmokeHost "[LmCore] Test-cell mode command template: $CrossServerCommandTemplate"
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
