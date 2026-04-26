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

$success = Invoke-SmokeScenario -Scenario "success"
Assert-Equals $success.ok $true "success scenario should be ok."
Assert-Equals $success.scenario "success" "success scenario name mismatch."
Assert-Equals $success.observedState "dry-run" "success dry-run observed state mismatch."

$timeout = Invoke-SmokeScenario -Scenario "source-timeout"
Assert-Equals $timeout.ok $true "source-timeout dry-run should be ok."
Assert-Equals $timeout.scenario "source-timeout" "source-timeout scenario name mismatch."
Assert-Equals $timeout.expectedOutcome "transfer-cancelled" "source-timeout expected outcome mismatch."

$wrongTarget = Invoke-SmokeScenario -Scenario "target-wrong-server"
Assert-Equals $wrongTarget.ok $true "target-wrong-server dry-run should be ok."
Assert-Equals $wrongTarget.scenario "target-wrong-server" "target-wrong-server scenario name mismatch."
Assert-Equals $wrongTarget.expectedOutcome "target-load-failed" "target-wrong-server expected outcome mismatch."
Assert-Equals $wrongTarget.details.synthetic $true "target-wrong-server should be marked synthetic."
Assert-Equals $wrongTarget.details.coverage "unit-test" "target-wrong-server coverage mismatch."
Assert-Equals $wrongTarget.details.unitTest "DefaultPlayerStateSyncServiceTest#wrongTargetCannotConsumePreparedTransferIntent" "target-wrong-server unit test mismatch."

$wrongTargetUnit = Invoke-SmokeScenario -Scenario "target-wrong-server" -NoDryRun -NoSkipBuild
Assert-Equals $wrongTargetUnit.ok $true "target-wrong-server unit-backed scenario should be ok."
Assert-Equals $wrongTargetUnit.observedState "unit-covered" "target-wrong-server unit-backed observed state mismatch."
Assert-Equals $wrongTargetUnit.details.unitTest "DefaultPlayerStateSyncServiceTest#wrongTargetCannotConsumePreparedTransferIntent" "target-wrong-server unit-backed test mismatch."

Write-Host "Waterfall bridge smoke script tests passed."
