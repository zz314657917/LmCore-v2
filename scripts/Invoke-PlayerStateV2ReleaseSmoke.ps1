[CmdletBinding()]
param(
    [string]$Maven = "mvn",
    [switch]$SkipBuild,
    [switch]$Json,
    [string]$PlayerName = "Bot",
    [string]$TargetServer = "cell-03",
    [string]$CellId = "cell-02",
    [string]$BlackBoxProRoot = "F:/mcplugins/BlackBoxPro-dev-2.0",
    [string]$CellConfigPath = "",
    [string]$MySqlClientConfigPath = "F:/services/MariaDB/client-root.ini",
    [string]$SharedSecret = "lmcore-test-cell-secret",
    [string]$SchemaScriptPath = "",
    [string]$BridgeContractScriptPath = "",
    [string]$BridgeSmokeScriptPath = "",
    [string]$DiagnosticsScriptPath = "",
    [int]$StepTimeoutSec = 1200
)

$ErrorActionPreference = "Stop"
$OutputEncoding = [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)

$RepoRoot = Split-Path -Parent $PSScriptRoot
$CorePom = Join-Path $RepoRoot "pom.xml"
$BridgePom = Join-Path $RepoRoot "waterfall-bridge/pom.xml"
if ([string]::IsNullOrWhiteSpace($SchemaScriptPath)) {
    $SchemaScriptPath = Join-Path $PSScriptRoot "Test-PlayerStateMySqlSchema.ps1"
}
if ([string]::IsNullOrWhiteSpace($BridgeContractScriptPath)) {
    $BridgeContractScriptPath = Join-Path $PSScriptRoot "Test-WaterfallBridgeSmoke.ps1"
}
if ([string]::IsNullOrWhiteSpace($BridgeSmokeScriptPath)) {
    $BridgeSmokeScriptPath = Join-Path $PSScriptRoot "Invoke-WaterfallBridgeSmoke.ps1"
}
if ([string]::IsNullOrWhiteSpace($DiagnosticsScriptPath)) {
    $DiagnosticsScriptPath = Join-Path $PSScriptRoot "Invoke-TestCellLmCoreDiagnostics.ps1"
}

$Result = [ordered]@{
    ok = $false
    failedStep = $null
    startedAt = (Get-Date).ToString("s")
    steps = [ordered]@{}
    cleanup = [ordered]@{
        deploymentRestored = $null
        databaseDropped = $null
        diagnosticDatabaseDropped = $null
        leaseReleased = $null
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
    $Result.errors = @($Result.errors) + @($Message)
}

function Complete-Result {
    $Result.finishedAt = (Get-Date).ToString("s")
    if ($Json) {
        $Result | ConvertTo-Json -Depth 20
    }
}

function Convert-CommandOutputToText {
    param([object[]]$Output)

    return ([string]::Join([Environment]::NewLine, @($Output | ForEach-Object { [string]$_ }))).Trim()
}

function Invoke-MavenPackage {
    param([string]$PomPath)

    Write-SmokeHost "[LmCore] Running Maven package: $PomPath"
    $previousErrorActionPreference = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $output = & $Maven -f $PomPath package 2>&1
    } finally {
        $ErrorActionPreference = $previousErrorActionPreference
    }
    $text = Convert-CommandOutputToText -Output $output
    if ($LASTEXITCODE -ne 0) {
        if ([string]::IsNullOrWhiteSpace($text)) {
            throw "Maven package failed: $PomPath"
        }
        throw "Maven package failed: ${PomPath}: $text"
    }
}

function Invoke-StepScript {
    param(
        [string]$Name,
        [string]$ScriptPath,
        [string[]]$Arguments = @(),
        [switch]$JsonOptional,
        [int]$TimeoutSec = $StepTimeoutSec
    )

    if (-not (Test-Path -LiteralPath $ScriptPath)) {
        $Result.failedStep = $Name
        throw "Step script not found: $ScriptPath"
    }
    Write-SmokeHost "[LmCore] Running release smoke step: $Name"
    try {
        $run = Invoke-PowerShellScriptWithTimeout -ScriptPath $ScriptPath -Arguments $Arguments -TimeoutSec $TimeoutSec
    } catch {
        $Result.failedStep = $Name
        throw
    }
    $exitCode = $run.exitCode
    $text = $run.text
    if ([string]::IsNullOrWhiteSpace($text) -and -not [string]::IsNullOrWhiteSpace($run.stderr)) {
        $text = $run.stderr
    }
    $jsonResult = $null
    if (-not [string]::IsNullOrWhiteSpace($text)) {
        try {
            $jsonResult = $text | ConvertFrom-Json
        } catch {
            if (-not $JsonOptional) {
                $Result.failedStep = $Name
                throw "Step ${Name} returned non-JSON output: $($_.Exception.Message)"
            }
        }
    }
    $ok = $exitCode -eq 0
    if ($jsonResult -and $null -ne $jsonResult.ok) {
        $ok = $ok -and [bool]$jsonResult.ok
    }
    $step = [ordered]@{
        ok = $ok
        exitCode = $exitCode
        json = Select-StepJsonSummary -Name $Name -JsonResult $jsonResult
        outputTail = if ($ok) { $null } elseif ($text.Length -gt 4000) { $text.Substring($text.Length - 4000) } else { $text }
    }
    $Result.steps[$Name] = $step
    if (-not $ok) {
        $Result.failedStep = $Name
        throw "Release smoke step failed: $Name"
    }
    return $step
}

function Invoke-PowerShellScriptWithTimeout {
    param(
        [string]$ScriptPath,
        [string[]]$Arguments = @(),
        [int]$TimeoutSec = 1200
    )

    $argumentsJson = @($Arguments) | ConvertTo-Json -Compress -Depth 5
    $outputPath = [System.IO.Path]::GetTempFileName()
    $job = Start-Job -ScriptBlock {
        param(
            [string]$ChildScriptPath,
            [string]$ChildArgumentsJson,
            [string]$ChildOutputPath
        )

        $ChildArguments = @()
        if (-not [string]::IsNullOrWhiteSpace($ChildArgumentsJson)) {
            $ChildArguments = @($ChildArgumentsJson | ConvertFrom-Json)
        }
        & powershell -NoProfile -ExecutionPolicy Bypass -File $ChildScriptPath @ChildArguments *> $ChildOutputPath
        [pscustomobject]@{
            exitCode = $LASTEXITCODE
            outputPath = $ChildOutputPath
            stderr = ""
        }
    } -ArgumentList $ScriptPath, $argumentsJson, $outputPath
    try {
        if (-not (Wait-Job -Job $job -Timeout ([Math]::Max(1, $TimeoutSec)))) {
            Stop-Job -Job $job -ErrorAction SilentlyContinue
            throw "Step script timed out after ${TimeoutSec}s: $ScriptPath"
        }
        if ($job.State -eq "Failed") {
            throw "Step script job failed: $($job.ChildJobs[0].JobStateInfo.Reason.Message)"
        }
        $received = @(Receive-Job -Job $job)
        $payload = @($received | Where-Object { $_.PSObject.Properties["exitCode"] } | Select-Object -Last 1)
        if ($payload.Count -eq 0) {
            return [pscustomobject]@{
                exitCode = 0
                text = if (Test-Path -LiteralPath $outputPath) { (Get-Content -Raw -Encoding UTF8 -LiteralPath $outputPath).Trim() } else { Convert-CommandOutputToText -Output $received }
                stderr = ""
            }
        }
        $text = if (Test-Path -LiteralPath $payload[0].outputPath) {
            (Get-Content -Raw -Encoding UTF8 -LiteralPath $payload[0].outputPath).Trim()
        } else {
            ""
        }
        if ([string]::IsNullOrWhiteSpace($text) -and (Test-Path -LiteralPath $outputPath)) {
            $text = (Get-Content -Raw -Encoding UTF8 -LiteralPath $outputPath).Trim()
        }
        return [pscustomobject]@{
            exitCode = $payload[0].exitCode
            text = $text
            stderr = $payload[0].stderr
        }
    } finally {
        Remove-Job -Job $job -Force -ErrorAction SilentlyContinue
        Remove-Item -LiteralPath $outputPath -Force -ErrorAction SilentlyContinue
    }
}

function Select-StepJsonSummary {
    param(
        [string]$Name,
        [object]$JsonResult
    )
    if (-not $JsonResult) {
        return $null
    }
    if ($Name -eq "schema") {
        return [ordered]@{
            ok = $JsonResult.ok
            database = $JsonResult.database
            migratedPrimaryKey = $JsonResult.migratedPrimaryKey
            duplicateTransferIdAcrossStates = $JsonResult.duplicateTransferIdAcrossStates
            cleanup = $JsonResult.cleanup
            errors = $JsonResult.errors
        }
    }
    if ($Name -eq "bcSuccess" -or $Name -eq "bcSourceTimeout") {
        return [ordered]@{
            ok = $JsonResult.ok
            scenario = $JsonResult.scenario
            expectedOutcome = $JsonResult.expectedOutcome
            observedState = $JsonResult.observedState
            cleanup = $JsonResult.cleanup
            targetObservation = if ($JsonResult.details) { $JsonResult.details.targetObservation } else { $null }
            timeoutObservation = if ($JsonResult.details) { $JsonResult.details.timeoutObservation } else { $null }
            errors = $JsonResult.errors
        }
    }
    if ($Name -eq "diagnostics") {
        $commands = @()
        if ($JsonResult.steps -and $JsonResult.steps.commands) {
            $commands = @($JsonResult.steps.commands | ForEach-Object {
                    [ordered]@{
                        command = $_.command
                        ok = $_.ok
                        missing = $_.missing
                        forbidden = $_.forbidden
                    }
                })
        }
        return [ordered]@{
            ok = $JsonResult.ok
            cellId = $JsonResult.cellId
            cleanup = $JsonResult.cleanup
            schemaSmoke = if ($JsonResult.steps) { $JsonResult.steps.schemaSmoke } else { $null }
            commands = $commands
            errors = $JsonResult.errors
        }
    }
    return $JsonResult
}

function Merge-StepCleanup {
    param([object]$Step)

    if (-not $Step -or -not $Step.json -or -not $Step.json.cleanup) {
        return
    }
    foreach ($name in @("deploymentRestored", "databaseDropped", "diagnosticDatabaseDropped", "leaseReleased")) {
        if ($null -eq $Step.json.cleanup.$name) {
            continue
        }
        if ($null -eq $Result.cleanup[$name]) {
            $Result.cleanup[$name] = [bool]$Step.json.cleanup.$name
        } else {
            $Result.cleanup[$name] = [bool]$Result.cleanup[$name] -and [bool]$Step.json.cleanup.$name
        }
    }
}

function Add-OptionalArg {
    param(
        [System.Collections.Generic.List[string]]$Arguments,
        [string]$Name,
        [string]$Value
    )
    if (-not [string]::IsNullOrWhiteSpace($Value)) {
        $Arguments.Add($Name) | Out-Null
        $Arguments.Add($Value) | Out-Null
    }
}

try {
    if (-not $SkipBuild) {
        Invoke-MavenPackage -PomPath $CorePom
        Invoke-MavenPackage -PomPath $BridgePom
    }

    $schemaArgs = New-Object System.Collections.Generic.List[string]
    $schemaArgs.Add("-Json") | Out-Null
    $schemaArgs.Add("-SkipCompile") | Out-Null
    $schemaArgs.Add("-ClientConfigPath") | Out-Null
    $schemaArgs.Add($MySqlClientConfigPath) | Out-Null
    $schema = Invoke-StepScript -Name "schema" -ScriptPath $SchemaScriptPath -Arguments $schemaArgs.ToArray()
    Merge-StepCleanup -Step $schema

    $contractArgs = New-Object System.Collections.Generic.List[string]
    $contractArgs.Add("-ScriptPath") | Out-Null
    $contractArgs.Add($BridgeSmokeScriptPath) | Out-Null
    $contract = Invoke-StepScript -Name "bridgeContract" -ScriptPath $BridgeContractScriptPath -Arguments $contractArgs.ToArray() -JsonOptional
    Merge-StepCleanup -Step $contract

    foreach ($scenario in @("success", "source-timeout")) {
        $bcArgs = New-Object System.Collections.Generic.List[string]
        $bcArgs.Add("-SkipBuild") | Out-Null
        $bcArgs.Add("-UseTestCellBc") | Out-Null
        $bcArgs.Add("-Json") | Out-Null
        $bcArgs.Add("-Scenario") | Out-Null
        $bcArgs.Add($scenario) | Out-Null
        $bcArgs.Add("-PlayerName") | Out-Null
        $bcArgs.Add($PlayerName) | Out-Null
        $bcArgs.Add("-TargetServer") | Out-Null
        $bcArgs.Add($TargetServer) | Out-Null
        $bcArgs.Add("-BlackBoxProRoot") | Out-Null
        $bcArgs.Add($BlackBoxProRoot) | Out-Null
        $bcArgs.Add("-SharedSecret") | Out-Null
        $bcArgs.Add($SharedSecret) | Out-Null
        Add-OptionalArg -Arguments $bcArgs -Name "-CellConfigPath" -Value $CellConfigPath
        $stepName = if ($scenario -eq "success") { "bcSuccess" } else { "bcSourceTimeout" }
        $bcStep = Invoke-StepScript -Name $stepName -ScriptPath $BridgeSmokeScriptPath -Arguments $bcArgs.ToArray()
        Merge-StepCleanup -Step $bcStep
    }

    $diagArgs = New-Object System.Collections.Generic.List[string]
    $diagArgs.Add("-SkipBuild") | Out-Null
    $diagArgs.Add("-Json") | Out-Null
    $diagArgs.Add("-CellId") | Out-Null
    $diagArgs.Add($CellId) | Out-Null
    $diagArgs.Add("-BlackBoxProRoot") | Out-Null
    $diagArgs.Add($BlackBoxProRoot) | Out-Null
    $diagArgs.Add("-Maven") | Out-Null
    $diagArgs.Add($Maven) | Out-Null
    $diagArgs.Add("-SharedSecret") | Out-Null
    $diagArgs.Add($SharedSecret) | Out-Null
    $diagArgs.Add("-MySqlClientConfigPath") | Out-Null
    $diagArgs.Add($MySqlClientConfigPath) | Out-Null
    Add-OptionalArg -Arguments $diagArgs -Name "-CellConfigPath" -Value $CellConfigPath
    $diagnostics = Invoke-StepScript -Name "diagnostics" -ScriptPath $DiagnosticsScriptPath -Arguments $diagArgs.ToArray()
    Merge-StepCleanup -Step $diagnostics

    if ($null -eq $Result.cleanup.deploymentRestored) {
        $Result.cleanup.deploymentRestored = $true
    }
    $Result.ok = $true
} catch {
    $errorDetail = $_.Exception.Message
    if ($_.ScriptStackTrace) {
        $errorDetail = $errorDetail + " " + ($_.ScriptStackTrace -replace "\s+", " ")
    }
    Add-SmokeError $errorDetail
    $Result.ok = $false
    if (-not $Result.failedStep) {
        $Result.failedStep = "build"
    }
    if (-not $Json) {
        Write-Error $_.Exception.Message
    }
}

Complete-Result
if (-not $Result.ok) {
    exit 1
}
