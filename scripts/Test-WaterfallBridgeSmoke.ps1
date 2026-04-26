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
        [string[]]$ExtraArgs = @()
    )

    $output = & powershell -NoProfile -ExecutionPolicy Bypass -File $ScriptPath `
        -SkipBuild `
        -DryRun `
        -Json `
        -Scenario $Scenario `
        -PlayerName "Bot" `
        -TargetServer "cell-03" `
        @ExtraArgs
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

Write-Host "Waterfall bridge smoke script tests passed."
