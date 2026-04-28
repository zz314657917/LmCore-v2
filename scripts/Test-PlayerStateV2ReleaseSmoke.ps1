[CmdletBinding()]
param(
    [string]$ScriptPath = ""
)

$ErrorActionPreference = "Stop"
$OutputEncoding = [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)

if ([string]::IsNullOrWhiteSpace($ScriptPath)) {
    $ScriptPath = Join-Path $PSScriptRoot "Invoke-PlayerStateV2ReleaseSmoke.ps1"
}

function Assert-True {
    param(
        [bool]$Condition,
        [string]$Message
    )
    if (-not $Condition) {
        throw $Message
    }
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

function New-FakeStepScript {
    param(
        [string]$Path,
        [string]$StepName,
        [bool]$Ok = $true,
        [string]$ObservedState = "ok"
    )

    $exitCode = if ($Ok) { 0 } else { 1 }
    $okText = if ($Ok) { '$true' } else { '$false' }
    $script = @"
param(
    [Parameter(ValueFromRemainingArguments=`$true)]
    [string[]]`$Remaining
)
`$ErrorActionPreference = "Stop"
`$countPath = "$Path.count"
`$count = 0
if (Test-Path -LiteralPath `$countPath) {
    `$count = [int]([System.IO.File]::ReadAllText(`$countPath))
}
`$count++
[System.IO.File]::WriteAllText(`$countPath, [string]`$count)
`$result = [ordered]@{
    ok = $okText
    step = "$StepName"
    observedState = "$ObservedState"
    cleanup = [ordered]@{
        deploymentRestored = $okText
        databaseDropped = $okText
        leaseReleased = $okText
    }
    args = `$Remaining
}
`$result | ConvertTo-Json -Depth 10
exit $exitCode
"@
    [System.IO.File]::WriteAllText($Path, $script, [System.Text.UTF8Encoding]::new($false))
}

function Invoke-ReleaseSmoke {
    param(
        [string]$SchemaScript,
        [string]$BridgeContractScript,
        [string]$BridgeSmokeScript,
        [string]$DiagnosticsScript
    )

    $output = & powershell -NoProfile -ExecutionPolicy Bypass -File $ScriptPath `
        -Json `
        -SkipBuild `
        -SchemaScriptPath $SchemaScript `
        -BridgeContractScriptPath $BridgeContractScript `
        -BridgeSmokeScriptPath $BridgeSmokeScript `
        -DiagnosticsScriptPath $DiagnosticsScript `
        -PlayerName Bot `
        -TargetServer cell-03 `
        -CellId cell-02
    $exitCode = $LASTEXITCODE
    $text = ($output | Out-String).Trim()
    if ([string]::IsNullOrWhiteSpace($text)) {
        throw "release smoke returned empty output"
    }
    return [pscustomobject]@{
        exitCode = $exitCode
        json = $text | ConvertFrom-Json
        text = $text
    }
}

$tempDir = Join-Path ([System.IO.Path]::GetTempPath()) ("lmcore-release-smoke-test-" + [guid]::NewGuid().ToString("N"))
try {
    New-Item -ItemType Directory -Path $tempDir -Force | Out-Null
    $schema = Join-Path $tempDir "schema.ps1"
    $contract = Join-Path $tempDir "contract.ps1"
    $bridge = Join-Path $tempDir "bridge.ps1"
    $diagnostics = Join-Path $tempDir "diagnostics.ps1"

    New-FakeStepScript -Path $schema -StepName "schema" -ObservedState "schema-ok"
    New-FakeStepScript -Path $contract -StepName "bridge-contract" -ObservedState "contract-ok"
    New-FakeStepScript -Path $bridge -StepName "bridge-runtime" -ObservedState "transfer-succeeded"
    New-FakeStepScript -Path $diagnostics -StepName "diagnostics" -ObservedState "diagnostics-ok"

    $success = Invoke-ReleaseSmoke -SchemaScript $schema -BridgeContractScript $contract -BridgeSmokeScript $bridge -DiagnosticsScript $diagnostics
    Assert-Equals $success.exitCode 0 "release smoke should exit 0 when all child steps pass."
    Assert-Equals $success.json.ok $true "release smoke JSON should be ok."
    Assert-Equals $success.json.steps.schema.ok $true "schema step should be ok."
    Assert-Equals $success.json.steps.bridgeContract.ok $true "bridge contract step should be ok."
    Assert-Equals $success.json.steps.bcSuccess.ok $true "BC success step should be ok."
    Assert-Equals $success.json.steps.bcSourceTimeout.ok $true "BC source-timeout step should be ok."
    Assert-Equals $success.json.steps.diagnostics.ok $true "diagnostics step should be ok."
    Assert-Equals $success.json.cleanup.deploymentRestored $true "cleanup should aggregate deployment restore status."

    $capturedBridgeArgs = (Get-Content -Raw -Encoding UTF8 ($bridge + ".count"))
    Assert-Equals ([int]$capturedBridgeArgs) 2 "bridge runtime script should run success and source-timeout scenarios."

    New-FakeStepScript -Path $bridge -StepName "bridge-runtime" -Ok $false -ObservedState "failed"
    if (Test-Path -LiteralPath ($diagnostics + ".count")) {
        Remove-Item -LiteralPath ($diagnostics + ".count") -Force
    }
    $failed = Invoke-ReleaseSmoke -SchemaScript $schema -BridgeContractScript $contract -BridgeSmokeScript $bridge -DiagnosticsScript $diagnostics
    Assert-Equals $failed.exitCode 1 "release smoke should exit 1 when a child step fails."
    Assert-Equals $failed.json.ok $false "failed release smoke JSON should not be ok."
    Assert-Equals $failed.json.failedStep "bcSuccess" "release smoke should report the failed step."
    Assert-True (-not (Test-Path -LiteralPath ($diagnostics + ".count"))) "diagnostics should not run after BC success fails."
} finally {
    if (Test-Path -LiteralPath $tempDir) {
        Remove-Item -LiteralPath $tempDir -Recurse -Force
    }
}

Write-Host "Player-state V2 release smoke script tests passed."
