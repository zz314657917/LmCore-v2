[CmdletBinding()]
param(
    [string]$ScriptPath = ""
)

$ErrorActionPreference = "Stop"
$OutputEncoding = [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)

if ([string]::IsNullOrWhiteSpace($ScriptPath)) {
    $ScriptPath = Join-Path $PSScriptRoot "Invoke-WaterfallBridgeSmoke.ps1"
}

function Invoke-SmokeScenario {
    param(
        [string]$Scenario,
        [string[]]$ExtraArgs = @(),
        [switch]$NoDryRun,
        [switch]$NoSkipBuild
    )

    $scriptArgs = @(
        "-NoProfile",
        "-ExecutionPolicy", "Bypass",
        "-File", $ScriptPath,
        "-Json",
        "-Scenario", $Scenario,
        "-PlayerName", "Bot",
        "-TargetServer", "cell-03"
    )
    if (-not $NoSkipBuild) {
        $scriptArgs += "-SkipBuild"
    }
    if (-not $NoDryRun) {
        $scriptArgs += "-DryRun"
    }
    $scriptArgs += $ExtraArgs

    $output = & powershell @scriptArgs
    if ($LASTEXITCODE -ne 0) {
        throw "Smoke script failed for scenario ${Scenario}: $($output | Out-String)"
    }
    $text = ($output | Out-String).Trim()
    if ([string]::IsNullOrWhiteSpace($text)) {
        throw "Smoke script returned empty output for scenario $Scenario"
    }
    return $text | ConvertFrom-Json
}

function Assert-Equals {
    param(
        [object]$Actual,
        [object]$Expected,
        [string]$Message
    )
    if ($Actual -ne $Expected) {
        throw "$Message Expected=[$Expected] Actual=[$Actual]"
    }
}

function Import-SmokeFunction {
    param(
        [string]$Name
    )

    $content = [System.IO.File]::ReadAllText($ScriptPath, [System.Text.UTF8Encoding]::new($false))
    $tokens = $null
    $errors = $null
    $ast = [System.Management.Automation.Language.Parser]::ParseInput($content, [ref]$tokens, [ref]$errors)
    if ($errors.Count -gt 0) {
        throw "Failed to parse smoke script: $($errors[0].Message)"
    }
    $functionAst = $ast.Find({
        param($node)
        $node -is [System.Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -eq $Name
    }, $true)
    if (-not $functionAst) {
        throw "Function $Name was not found in $ScriptPath"
    }
    return [scriptblock]::Create($functionAst.Extent.Text)
}

function Assert-BackendBarrierChannelRewrite {
    . (Import-SmokeFunction -Name "Set-BackendBarrierChannel")

    $inputYaml = @"
server:
  redis:
    channel: "do-not-touch"
player-state:
  worker-threads: 2
  proxy-transfer-barrier:
    enabled: false
    timeout-ms: 1
    channel: "old-channel"
  transfer-reaper-interval-seconds: 60
"@

    $updated = Set-BackendBarrierChannel -Content $inputYaml -BarrierChannel "lmcore:noack"
    if ($updated -notmatch 'server:\r?\n  redis:\r?\n    channel: "do-not-touch"') {
        throw "Backend barrier rewrite changed an unrelated four-space channel."
    }
    if ($updated -notmatch 'proxy-transfer-barrier:\r?\n    enabled: true\r?\n    timeout-ms: 5000\r?\n    channel: "lmcore:noack"') {
        throw "Backend barrier rewrite did not replace the proxy-transfer-barrier block."
    }
    if ($updated -notmatch 'transfer-reaper-interval-seconds: 60') {
        throw "Backend barrier rewrite dropped sibling player-state settings."
    }

    $missingBarrier = @"
server:
  redis:
    channel: "do-not-touch"
player-state:
  worker-threads: 2
"@

    $inserted = Set-BackendBarrierChannel -Content $missingBarrier -BarrierChannel "lmcore:ps"
    if ($inserted -notmatch 'server:\r?\n  redis:\r?\n    channel: "do-not-touch"') {
        throw "Backend barrier insertion changed an unrelated four-space channel."
    }
    if ($inserted -notmatch 'proxy-transfer-barrier:\r?\n    enabled: true\r?\n    timeout-ms: 5000\r?\n    channel: "lmcore:ps"') {
        throw "Backend barrier insertion did not append the proxy-transfer-barrier block."
    }
}

function Assert-DeploymentSnapshotPreservesBinaryFiles {
    . (Import-SmokeFunction -Name "Save-FileSnapshot")
    . (Import-SmokeFunction -Name "Restore-DeploymentSnapshots")

    $script:DeploymentSnapshots = New-Object System.Collections.Generic.List[object]
    $tempDir = Join-Path ([System.IO.Path]::GetTempPath()) ("lmcore-snapshot-" + [guid]::NewGuid().ToString("N"))
    $path = Join-Path $tempDir "binary.jar"
    try {
        New-Item -ItemType Directory -Path $tempDir -Force | Out-Null
        $original = [byte[]](0x50, 0x4B, 0x03, 0x04, 0x00, 0xD8, 0xFF, 0x00, 0x41, 0x42)
        [System.IO.File]::WriteAllBytes($path, $original)

        Save-FileSnapshot -Path $path
        [System.IO.File]::WriteAllBytes($path, [byte[]](1, 2, 3, 4))
        Restore-DeploymentSnapshots

        $restored = [System.IO.File]::ReadAllBytes($path)
        if ($restored.Length -ne $original.Length) {
            throw "Binary snapshot length changed. Expected=$($original.Length) Actual=$($restored.Length)"
        }
        for ($i = 0; $i -lt $original.Length; $i++) {
            if ($restored[$i] -ne $original[$i]) {
                throw "Binary snapshot byte mismatch at index $i."
            }
        }
    } finally {
        if (Test-Path -LiteralPath $tempDir) {
            Remove-Item -LiteralPath $tempDir -Recurse -Force
        }
        $script:DeploymentSnapshots = New-Object System.Collections.Generic.List[object]
    }
}

function Assert-DevStackConfigRewrite {
    . (Import-SmokeFunction -Name "Read-EnvValue")
    . (Import-SmokeFunction -Name "Set-YamlTopLevelBlock")
    . (Import-SmokeFunction -Name "Set-BackendDevStackConfig")

    $tempDir = Join-Path ([System.IO.Path]::GetTempPath()) ("lmcore-devstack-" + [guid]::NewGuid().ToString("N"))
    $script:DevStackEnvPath = Join-Path $tempDir ".env"
    try {
        New-Item -ItemType Directory -Path $tempDir -Force | Out-Null
        Set-Content -Encoding UTF8 -LiteralPath $script:DevStackEnvPath -Value @(
            "LM_DEV_MYSQL_PASSWORD=secret-for-test",
            "LM_DEV_MYSQL_USER=lmcore",
            "LM_DEV_MYSQL_DATABASE=minecraft",
            "LM_DEV_MYSQL_PORT=3307"
        )

        $inputYaml = @"
server:
  id: "cell-06"
database:
  default:
    enabled: false
redis:
  enabled: false
player-state:
  proxy-transfer-barrier:
    enabled: true
"@
        $updated = Set-BackendDevStackConfig -Content $inputYaml
        if ($updated -notmatch 'database:\r?\n  default:\r?\n    enabled: true') {
            throw "Dev-stack rewrite did not enable database.default."
        }
        if ($updated -notmatch 'port: 3307') {
            throw "Dev-stack rewrite did not use MySQL port from env."
        }
        if ($updated -notmatch 'redis:\r?\n  enabled: true') {
            throw "Dev-stack rewrite did not enable Redis."
        }
        if ($updated -notmatch 'port: 6380') {
            throw "Dev-stack rewrite did not use Redis test port."
        }
        if ($updated -notmatch 'player-state:\r?\n  proxy-transfer-barrier:') {
            throw "Dev-stack rewrite dropped player-state settings."
        }
    } finally {
        if (Test-Path -LiteralPath $tempDir) {
            Remove-Item -LiteralPath $tempDir -Recurse -Force
        }
        Remove-Variable -Name DevStackEnvPath -Scope Script -ErrorAction SilentlyContinue
    }
}

function Assert-ModernDependencyDeploymentRestoresTarget {
    . (Import-SmokeFunction -Name "Get-TestCellById")
    . (Import-SmokeFunction -Name "Save-FileSnapshot")
    . (Import-SmokeFunction -Name "Restore-DeploymentSnapshots")
    . (Import-SmokeFunction -Name "Copy-RequiredBackendPluginFromSource")
    . (Import-SmokeFunction -Name "Deploy-ModernBackendDependencies")

    $script:DeploymentSnapshots = New-Object System.Collections.Generic.List[object]
    $script:BackendProfile = "modern-1201"
    $script:DefaultBackendId = "cell-06"
    $script:DryRun = $false
    $script:ModernRequiredBackendPluginPatterns = @("PlaceholderAPI*.jar")
    $tempDir = Join-Path ([System.IO.Path]::GetTempPath()) ("lmcore-modern-deps-" + [guid]::NewGuid().ToString("N"))
    try {
        $sourcePlugins = Join-Path $tempDir "cell-06/plugins"
        $targetPlugins = Join-Path $tempDir "cell-07/plugins"
        New-Item -ItemType Directory -Path $sourcePlugins -Force | Out-Null
        New-Item -ItemType Directory -Path $targetPlugins -Force | Out-Null
        $sourceJar = Join-Path $sourcePlugins "PlaceholderAPI-2.11.6.jar"
        [System.IO.File]::WriteAllBytes($sourceJar, [byte[]](0x50, 0x4B, 0x03, 0x04, 0x11, 0x22))

        $cellConfig = [pscustomobject]@{
            cells = @(
                [pscustomobject]@{ id = "cell-06"; serverDir = (Join-Path $tempDir "cell-06") },
                [pscustomobject]@{ id = "cell-07"; serverDir = (Join-Path $tempDir "cell-07") }
            )
        }
        $deploy = @(Deploy-ModernBackendDependencies -CellConfig $cellConfig -BackendIds @("cell-06", "cell-07"))
        Assert-Equals $deploy.Count 1 "Modern dependency deployment should emit one target result."
        Assert-Equals $deploy[0].copied $true "Modern dependency should be copied when missing on target."
        $targetJar = Join-Path $targetPlugins "PlaceholderAPI-2.11.6.jar"
        if (-not (Test-Path -LiteralPath $targetJar)) {
            throw "Modern dependency was not copied to target."
        }

        Restore-DeploymentSnapshots
        if (Test-Path -LiteralPath $targetJar) {
            throw "Modern dependency snapshot restore did not remove temporary target jar."
        }
    } finally {
        if (Test-Path -LiteralPath $tempDir) {
            Remove-Item -LiteralPath $tempDir -Recurse -Force
        }
        $script:DeploymentSnapshots = New-Object System.Collections.Generic.List[object]
        Remove-Variable -Name BackendProfile -Scope Script -ErrorAction SilentlyContinue
        Remove-Variable -Name DefaultBackendId -Scope Script -ErrorAction SilentlyContinue
        Remove-Variable -Name DryRun -Scope Script -ErrorAction SilentlyContinue
        Remove-Variable -Name ModernRequiredBackendPluginPatterns -Scope Script -ErrorAction SilentlyContinue
    }
}

function Assert-ModernConnectTimeoutIsForwarded {
    $content = [System.IO.File]::ReadAllText($ScriptPath, [System.Text.UTF8Encoding]::new($false))
    if ($content -notmatch '"-ConnectToBcTimeoutSec",\s*\[string\]\$ModernConnectToBcTimeoutSec') {
        throw "Modern bridge wrapper does not forward -ConnectToBcTimeoutSec to Run-TestCellBcSmoke.ps1."
    }

    $sharedScriptPath = "F:/mcplugins/BlackBoxPro-dev-2.0/scripts/test-cells/Run-TestCellBcSmoke.ps1"
    if (-not (Test-Path -LiteralPath $sharedScriptPath)) {
        return
    }

    $shared = [System.IO.File]::ReadAllText($sharedScriptPath, [System.Text.UTF8Encoding]::new($false))
    if ($shared -notmatch '\[int\]\$ConnectToBcTimeoutSec\s*=\s*45') {
        throw "Shared BC smoke script does not expose ConnectToBcTimeoutSec with the legacy 45s default."
    }
    if ($shared -notmatch '-TimeoutSec\s+\$ConnectToBcTimeoutSec') {
        throw "Shared BC smoke script does not use ConnectToBcTimeoutSec for connect_to_server."
    }
}

function Assert-BridgeServerAuthenticationConfig {
    . (Import-SmokeFunction -Name 'Set-FirstRegexGroupValue')
    . (Import-SmokeFunction -Name 'Set-YamlTopLevelBlock')
    . (Import-SmokeFunction -Name 'Set-BridgeConfig')
    . (Import-SmokeFunction -Name 'Set-BackendLmCoreConfig')
    . (Import-SmokeFunction -Name 'Set-BackendBarrierChannel')
    function Get-NormalizedBackendIds { return @('cell-02', 'cell-03') }
    $RepoRoot = Split-Path -Parent (Split-Path -Parent $ScriptPath)
    $SharedSecret = 'test-bridge-secret-at-least-32-bytes'
    $ScenarioProxyTimeoutMs = 5000
    $ScenarioProxyChannel = 'lmcore:ps'
    $tempDir = Join-Path ([IO.Path]::GetTempPath()) ('lmcore-auth-' + [guid]::NewGuid().ToString('N'))
    $configPath = Join-Path $tempDir 'config.yml'
    try {
        Set-BridgeConfig -ConfigPath $configPath
        $content = [IO.File]::ReadAllText($configPath)
        foreach ($serverId in @('cell-02', 'cell-03')) {
            if (-not $content.Contains(('    "{0}": "{1}"' -f $serverId, $SharedSecret))) {
                throw "Bridge auth secret is missing for $serverId."
            }
        }
        if ($content -notmatch 'allow-global-secret-fallback: false') {
            throw 'Smoke must retain per-server authentication.'
        }
        if ($content -notmatch 'player-state-transfer-barrier:' -or $content -notmatch 'matcher:') {
            throw 'Bridge auth rewrite removed unrelated config sections.'
        }
        $backendPath = Join-Path $tempDir 'backend.yml'
        Set-BackendLmCoreConfig -ConfigPath $backendPath -ServerId 'cell-02'
        $backend = [IO.File]::ReadAllText($backendPath)
        if ($backend -notmatch 'proxy-bridge:\r?\n[^\r\n]*\r?\n    enabled: true') {
            throw 'Backend bridge must be enabled even when the template contains comments.'
        }
        if ($backend -notmatch '(?m)^  default:\r?\n[^\r\n]*\r?\n    enabled: false') {
            throw 'Enabling the bridge changed database.default.enabled.'
        }
    } finally {
        if ($backendPath -and (Test-Path -LiteralPath $backendPath)) { Remove-Item -LiteralPath $backendPath -Force }
        if (Test-Path -LiteralPath $configPath) { Remove-Item -LiteralPath $configPath -Force }
        if (Test-Path -LiteralPath $tempDir) { Remove-Item -LiteralPath $tempDir }
    }
}

function Assert-UnitBackedScenario {
    param(
        [string]$Scenario,
        [string]$ExpectedOutcome,
        [string]$UnitTest
    )

    $dryRun = Invoke-SmokeScenario -Scenario $Scenario
    Assert-Equals $dryRun.ok $true "$Scenario dry-run should be ok."
    Assert-Equals $dryRun.scenario $Scenario "$Scenario name mismatch."
    Assert-Equals $dryRun.expectedOutcome $ExpectedOutcome "$Scenario expected outcome mismatch."
    Assert-Equals $dryRun.details.synthetic $true "$Scenario should be marked synthetic."
    Assert-Equals $dryRun.details.coverage "unit-test" "$Scenario coverage mismatch."
    Assert-Equals $dryRun.details.unitTest $UnitTest "$Scenario unit test mismatch."

    $unitBacked = Invoke-SmokeScenario -Scenario $Scenario -NoDryRun -NoSkipBuild
    Assert-Equals $unitBacked.ok $true "$Scenario unit-backed scenario should be ok."
    Assert-Equals $unitBacked.observedState "unit-covered" "$Scenario unit-backed observed state mismatch."
    Assert-Equals $unitBacked.details.unitTest $UnitTest "$Scenario unit-backed test mismatch."
}

$success = Invoke-SmokeScenario -Scenario "success"
Assert-Equals $success.ok $true "success scenario should be ok."
Assert-Equals $success.scenario "success" "success scenario name mismatch."
Assert-Equals $success.observedState "dry-run" "success dry-run observed state mismatch."

$modern = Invoke-SmokeScenario -Scenario "success" -ExtraArgs @("-BackendProfile", "modern-1201", "-UseTestCellBc")
Assert-Equals $modern.ok $true "modern-1201 dry-run should be ok."
Assert-Equals $modern.backendProfile "modern-1201" "modern-1201 profile mismatch."
Assert-Equals $modern.details.backendProfile "modern-1201" "modern-1201 details profile mismatch."
Assert-Equals $modern.details.botCellId "cell-06" "modern-1201 bot default mismatch."
Assert-Equals $modern.details.defaultBackendId "cell-06" "modern-1201 source default mismatch."
Assert-Equals $modern.details.targetBackendId "cell-07" "modern-1201 target default mismatch."
Assert-Equals $modern.details.bcConnectHost "127.0.0.1" "modern-1201 proxy host default mismatch."
Assert-Equals ([string]$modern.details.cellConfigPath).EndsWith("cells-1201.json") $true "modern-1201 cell config default mismatch."
Assert-Equals $modern.details.connectToBcTimeoutSec 10 "modern-1201 expected connect-to-BC timeout mismatch."
Assert-Equals $modern.details.connectToBcTimeoutSecPending $false "modern-1201 timeout should be supported by shared script."
Assert-Equals $modern.details.connectToBcTimeoutSecStatus "supported" "modern-1201 timeout support status mismatch."
Assert-Equals $modern.details.deploymentPreview.connectToBcTimeoutSec 10 "modern-1201 dry-run preview timeout mismatch."
Assert-Equals $modern.details.deploymentPreview.connectToBcTimeoutSecPending $false "modern-1201 dry-run preview timeout support mismatch."

$modernExtraMods = Invoke-SmokeScenario -Scenario "success" -ExtraArgs @(
    "-BackendProfile", "modern-1201",
    "-UseTestCellBc",
    "-ModernBotExtraModJars", "X:/mods/one.jar,X:/mods/two.jar"
)
Assert-Equals @($modernExtraMods.details.modernBotExtraModJars).Count 2 "modern extra mod jars should bind as an array."
Assert-Equals $modernExtraMods.details.modernBotExtraModJars[0] "X:/mods/one.jar" "first modern extra mod jar mismatch."
Assert-Equals $modernExtraMods.details.modernBotExtraModJars[1] "X:/mods/two.jar" "second modern extra mod jar mismatch."

$modernOverride = Invoke-SmokeScenario -Scenario "success" -ExtraArgs @(
    "-BackendProfile", "modern-1201",
    "-UseTestCellBc",
    "-CellConfigPath", "X:/custom-cells.json",
    "-BotCellId", "cell-08",
    "-DefaultBackendId", "cell-08",
    "-TargetBackendId", "cell-07"
)
Assert-Equals $modernOverride.details.botCellId "cell-08" "modern-1201 explicit bot should be preserved."
Assert-Equals $modernOverride.details.defaultBackendId "cell-08" "modern-1201 explicit source should be preserved."
Assert-Equals $modernOverride.details.targetBackendId "cell-07" "modern-1201 explicit target should be preserved."
Assert-Equals $modernOverride.details.cellConfigPath "X:/custom-cells.json" "modern-1201 explicit cell config should be preserved."

$timeout = Invoke-SmokeScenario -Scenario "source-timeout"
Assert-Equals $timeout.ok $true "source-timeout dry-run should be ok."
Assert-Equals $timeout.scenario "source-timeout" "source-timeout scenario name mismatch."
Assert-Equals $timeout.expectedOutcome "transfer-cancelled" "source-timeout expected outcome mismatch."

$modernTimeout = Invoke-SmokeScenario -Scenario "source-timeout" -ExtraArgs @("-BackendProfile", "modern-1201", "-UseTestCellBc")
Assert-Equals $modernTimeout.ok $true "modern-1201 source-timeout dry-run should be ok."
Assert-Equals $modernTimeout.backendProfile "modern-1201" "modern-1201 source-timeout profile mismatch."
Assert-Equals $modernTimeout.expectedOutcome "transfer-cancelled" "modern-1201 source-timeout expected outcome mismatch."
Assert-Equals $modernTimeout.observedState "dry-run" "modern-1201 source-timeout dry-run observed state mismatch."
Assert-Equals $modernTimeout.details.faultInjection "source backend channel is temporarily set to lmcore:noack while proxy sends lmcore:ps" "modern-1201 source-timeout fault injection mismatch."
Assert-Equals $modernTimeout.details.proxyTimeoutMs 1000 "modern-1201 source-timeout proxy timeout mismatch."
Assert-Equals $modernTimeout.details.connectToBcTimeoutSec 10 "modern-1201 source-timeout connect-to-BC timeout mismatch."
Assert-Equals $modernTimeout.details.deploymentPreview.connectToBcTimeoutSec 10 "modern-1201 source-timeout dry-run preview timeout mismatch."
Assert-Equals ([string]$modernTimeout.details.deploymentPreview.requiredBackendPluginPatterns) "PlaceholderAPI*.jar" "modern-1201 source-timeout required backend plugin pattern mismatch."
Assert-BackendBarrierChannelRewrite
Assert-DeploymentSnapshotPreservesBinaryFiles
Assert-DevStackConfigRewrite
Assert-ModernDependencyDeploymentRestoresTarget
Assert-ModernConnectTimeoutIsForwarded
Assert-BridgeServerAuthenticationConfig

$fakeMaven = Join-Path ([System.IO.Path]::GetTempPath()) ("lmcore-fake-maven-" + [guid]::NewGuid().ToString("N") + ".cmd")
try {
    Set-Content -Encoding ASCII -LiteralPath $fakeMaven -Value @(
        "@echo off",
        "echo fake maven warning 1>&2",
        "exit /b 0"
    )
    $stderrBuild = Invoke-SmokeScenario -Scenario "success" -ExtraArgs @("-Maven", $fakeMaven) -NoSkipBuild
    Assert-Equals $stderrBuild.ok $true "success scenario should tolerate Maven stderr when exit code is zero."
    Assert-Equals $stderrBuild.observedState "dry-run" "success scenario with fake Maven stderr should remain dry-run."
} finally {
    if (Test-Path -LiteralPath $fakeMaven) {
        Remove-Item -LiteralPath $fakeMaven -Force
    }
}

Assert-UnitBackedScenario `
    -Scenario "target-wrong-server" `
    -ExpectedOutcome "target-load-failed" `
    -UnitTest "DefaultPlayerStateSyncServiceTest#wrongTargetCannotConsumePreparedTransferIntent"
Assert-UnitBackedScenario `
    -Scenario "source-crash-after-ready" `
    -ExpectedOutcome "transfer-succeeded-from-ready-intent" `
    -UnitTest "DefaultPlayerStateSyncServiceTest#targetConsumesPreparedTransferIntentAndCommitsIt"
Assert-UnitBackedScenario `
    -Scenario "multi-handle" `
    -ExpectedOutcome "all-handles-committed" `
    -UnitTest "DefaultPlayerStateSyncServiceTest#targetConsumesPreparedTransferForMultipleStateHandles"

Write-Host "Waterfall bridge smoke script tests passed."
