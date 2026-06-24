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
        [string]$ObservedState = "ok",
        [switch]$PrefixNoise
    )

    $exitCode = if ($Ok) { 0 } else { 1 }
    $okText = if ($Ok) { '$true' } else { '$false' }
    $noiseLine = if ($PrefixNoise) { 'Write-Output "powershell.exe prefix noise"' } else { '' }
    $script = @"
param(
    [Parameter(ValueFromRemainingArguments=`$true)]
    [string[]]`$Remaining
)
`$ErrorActionPreference = "Stop"
$noiseLine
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

function New-SleepStepScript {
    param([string]$Path)

    $script = @"
`$ErrorActionPreference = "Stop"
Start-Sleep -Seconds 5
@{ ok = `$true } | ConvertTo-Json -Depth 3
"@
    [System.IO.File]::WriteAllText($Path, $script, [System.Text.UTF8Encoding]::new($false))
}

function New-LongDiagnosticsStepScript {
    param([string]$Path)

    $script = @'
$ErrorActionPreference = "Stop"
$detailText = ([char]0x4E2D).ToString() + ([char]0x6587).ToString() + " diagnostic detail keeps raw keys for config comparison and troubleshooting."
$rawMessage = [ordered]@{
    extra = @(
        [ordered]@{
            color = "dark_gray"
            text = $detailText
        }
    )
    text = ""
} | ConvertTo-Json -Compress -Depth 8
$messages = @()
for ($i = 0; $i -lt 60; $i++) {
    $messages += [ordered]@{
        timestamp = 1777290825514 + $i
        raw = $rawMessage
        plain = $detailText
        type = "SYSTEM"
    }
}
$chatContent = [ordered]@{
    id = "nested-chat-history"
    status = "success"
    message = "Chat history queried"
    data = [ordered]@{
        messages = $messages
        total = $messages.Count
    }
} | ConvertTo-Json -Compress -Depth 12
$result = [ordered]@{
    ok = $true
    cellId = "cell-02"
    cleanup = [ordered]@{
        deploymentRestored = $true
        diagnosticDatabaseDropped = $true
        leaseReleased = $true
    }
    steps = [ordered]@{
        schemaSmoke = [ordered]@{
            ok = $true
            cleanup = [ordered]@{
                databaseDropped = $true
            }
        }
        commands = @(
            [ordered]@{
                command = "lmcore status"
                ok = $true
                commandResult = [ordered]@{
                    content = '{"status":"success"}'
                }
                chatResult = [ordered]@{
                    content = $chatContent
                }
                messages = @("none")
                missing = @()
                forbidden = @()
            }
        )
    }
    errors = @()
}
$result | ConvertTo-Json -Depth 20
'@
    [System.IO.File]::WriteAllText($Path, $script, [System.Text.UTF8Encoding]::new($false))
}

function Invoke-ReleaseSmoke {
    param(
        [string]$SchemaScript,
        [string]$BridgeContractScript,
        [string]$BridgeSmokeScript,
        [string]$DiagnosticsScript,
        [string[]]$ExtraArgs = @()
    )

    $scriptArgs = @(
        "-NoProfile",
        "-ExecutionPolicy", "Bypass",
        "-File", $ScriptPath,
        "-Json",
        "-SkipBuild",
        "-SchemaScriptPath", $SchemaScript,
        "-BridgeContractScriptPath", $BridgeContractScript,
        "-BridgeSmokeScriptPath", $BridgeSmokeScript,
        "-DiagnosticsScriptPath", $DiagnosticsScript,
        "-PlayerName", "Bot",
        "-TargetServer", "cell-03",
        "-CellId", "cell-02"
    ) + @($ExtraArgs)
    $output = & powershell @scriptArgs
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

    New-LongDiagnosticsStepScript -Path $diagnostics
    $longDiagnostics = Invoke-ReleaseSmoke -SchemaScript $schema -BridgeContractScript $contract -BridgeSmokeScript $bridge -DiagnosticsScript $diagnostics
    Assert-Equals $longDiagnostics.exitCode 0 "release smoke should preserve and parse long JSON lines from child scripts."
    Assert-Equals $longDiagnostics.json.ok $true "release smoke JSON should be ok for long diagnostics output."
    Assert-Equals $longDiagnostics.json.steps.diagnostics.ok $true "diagnostics step should be ok for long diagnostics output."

    New-FakeStepScript -Path $diagnostics -StepName "diagnostics" -ObservedState "diagnostics-ok" -PrefixNoise
    $prefixedDiagnostics = Invoke-ReleaseSmoke -SchemaScript $schema -BridgeContractScript $contract -BridgeSmokeScript $bridge -DiagnosticsScript $diagnostics
    Assert-Equals $prefixedDiagnostics.exitCode 0 "release smoke should ignore non-JSON output before a child JSON object."
    Assert-Equals $prefixedDiagnostics.json.steps.diagnostics.ok $true "diagnostics step should parse when prefixed by non-JSON output."

    New-FakeStepScript -Path $bridge -StepName "bridge-runtime" -Ok $false -ObservedState "failed"
    if (Test-Path -LiteralPath ($diagnostics + ".count")) {
        Remove-Item -LiteralPath ($diagnostics + ".count") -Force
    }
    $failed = Invoke-ReleaseSmoke -SchemaScript $schema -BridgeContractScript $contract -BridgeSmokeScript $bridge -DiagnosticsScript $diagnostics
    Assert-Equals $failed.exitCode 1 "release smoke should exit 1 when a child step fails."
    Assert-Equals $failed.json.ok $false "failed release smoke JSON should not be ok."
    Assert-Equals $failed.json.failedStep "bcSuccess" "release smoke should report the failed step."
    Assert-True (-not (Test-Path -LiteralPath ($diagnostics + ".count"))) "diagnostics should not run after BC success fails."

    New-SleepStepScript -Path $schema
    $timedOut = Invoke-ReleaseSmoke -SchemaScript $schema -BridgeContractScript $contract -BridgeSmokeScript $bridge -DiagnosticsScript $diagnostics -ExtraArgs @("-StepTimeoutSec", "1")
    Assert-Equals $timedOut.exitCode 1 "release smoke should exit 1 when a child step times out."
    Assert-Equals $timedOut.json.ok $false "timed out release smoke JSON should not be ok."
    Assert-Equals $timedOut.json.failedStep "schema" "release smoke should report the timed out step."
    Assert-True ($timedOut.json.errors[0] -like "*timed out*") "release smoke should include timeout details."
} finally {
    if (Test-Path -LiteralPath $tempDir) {
        Remove-Item -LiteralPath $tempDir -Recurse -Force
    }
}

Write-Host "Player-state V2 release smoke script tests passed."
