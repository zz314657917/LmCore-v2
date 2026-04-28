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

$timeout = Invoke-SmokeScenario -Scenario "source-timeout"
Assert-Equals $timeout.ok $true "source-timeout dry-run should be ok."
Assert-Equals $timeout.scenario "source-timeout" "source-timeout scenario name mismatch."
Assert-Equals $timeout.expectedOutcome "transfer-cancelled" "source-timeout expected outcome mismatch."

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
