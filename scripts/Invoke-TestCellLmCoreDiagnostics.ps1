[CmdletBinding()]
param(
    [string]$CellId = "cell-02",
    [string]$BlackBoxProRoot = "F:/mcplugins/BlackBoxPro-dev-2.0",
    [string]$CellConfigPath = "",
    [string]$Maven = "mvn",
    [switch]$SkipBuild,
    [switch]$KeepDeployment,
    [switch]$Json,
    [string]$Owner = "",
    [string]$SharedSecret = "lmcore-test-cell-secret",
    [string]$BarrierChannel = "LmCorePS",
    [string]$MySqlClientConfigPath = "F:/services/MariaDB/client-root.ini"
)

$ErrorActionPreference = "Stop"
$OutputEncoding = [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)

$RepoRoot = Split-Path -Parent $PSScriptRoot
$CorePom = Join-Path $RepoRoot "pom.xml"
$CoreJar = Join-Path $RepoRoot "target/lm-core-1.1.0-SNAPSHOT.jar"
if ([string]::IsNullOrWhiteSpace($CellConfigPath)) {
    $CellConfigPath = Join-Path $BlackBoxProRoot "scripts/test-cells/cells.json"
}
if ([string]::IsNullOrWhiteSpace($Owner)) {
    $Owner = "lmcore-diagnostics-" + [DateTime]::UtcNow.ToString("yyyyMMdd-HHmmss") + "-" + $PID
}

$Snapshots = New-Object System.Collections.Generic.List[object]
$leaseAcquired = $false
$diagnosticDatabaseName = $null

$Result = [ordered]@{
    ok = $false
    cellId = $CellId
    owner = $Owner
    startedAt = (Get-Date).ToString("s")
    cleanup = [ordered]@{
        deploymentRestored = $null
        cellStopped = $null
        leaseReleased = $null
        diagnosticDatabaseDropped = $null
    }
    steps = [ordered]@{
        build = $null
        lease = $null
        schemaSmoke = $null
        ensure = $null
        commands = @()
    }
    errors = @()
}

function Write-DiagHost {
    param([string]$Message = "")
    if (-not $Json) {
        Write-Host $Message
    }
}

function Add-DiagError {
    param([string]$Message)
    $Result.errors = @($Result.errors) + @($Message)
}

function Complete-Result {
    $Result.finishedAt = (Get-Date).ToString("s")
    if ($Json) {
        $Result | ConvertTo-Json -Depth 18
    }
}

function Convert-CommandOutputToText {
    param([object[]]$Output)

    return ([string]::Join([Environment]::NewLine, @($Output | ForEach-Object { [string]$_ }))).Trim()
}

function Invoke-ExternalJson {
    param(
        [string]$ScriptPath,
        [string[]]$Arguments = @(),
        [int]$TimeoutSec = 300
    )

    $outputPath = [System.IO.Path]::GetTempFileName()
    $job = Start-ExternalJsonJob -ScriptPath $ScriptPath -Arguments $Arguments -OutputPath $outputPath
    try {
        if (-not (Wait-Job -Job $job -Timeout ([Math]::Max(1, $TimeoutSec)))) {
            Stop-Job -Job $job -ErrorAction SilentlyContinue
            throw "External script timed out after ${TimeoutSec}s: $ScriptPath"
        }
        return Receive-ExternalJsonJob -Job $job
    } finally {
        Remove-Job -Job $job -Force -ErrorAction SilentlyContinue
        Remove-Item -LiteralPath $outputPath -Force -ErrorAction SilentlyContinue
    }
}

function Start-ExternalJsonJob {
    param(
        [string]$ScriptPath,
        [string[]]$Arguments = @(),
        [string]$OutputPath = ""
    )

    $argumentsJson = @($Arguments) | ConvertTo-Json -Compress -Depth 5
    if ([string]::IsNullOrWhiteSpace($OutputPath)) {
        $OutputPath = [System.IO.Path]::GetTempFileName()
    }
    return Start-Job -ScriptBlock {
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
    } -ArgumentList $ScriptPath, $argumentsJson, $OutputPath
}

function Receive-ExternalJsonJob {
    param([object]$Job)

    if ($Job.State -eq "Failed") {
        throw "External script job failed: $($Job.ChildJobs[0].JobStateInfo.Reason.Message)"
    }
    $received = @(Receive-Job -Job $Job)
    $payload = @($received | Where-Object { $_.PSObject.Properties["exitCode"] } | Select-Object -Last 1)
    if ($payload.Count -eq 0) {
        return [pscustomobject]@{
            exitCode = 0
            text = Convert-CommandOutputToText -Output $received
            stderr = ""
            json = $null
        }
    }
    $jsonResult = $null
    $text = if (Test-Path -LiteralPath $payload[0].outputPath) {
        (Get-Content -Raw -Encoding UTF8 -LiteralPath $payload[0].outputPath).Trim()
    } else {
        ""
    }
    $stderrText = $payload[0].stderr
    if (-not [string]::IsNullOrWhiteSpace($text)) {
        $jsonResult = $text | ConvertFrom-Json
    }
    return [pscustomobject]@{
        exitCode = $payload[0].exitCode
        text = $text
        stderr = $stderrText
        json = $jsonResult
    }
}

function Invoke-MavenPackage {
    Write-DiagHost "[LmCore] Running Maven package ($CorePom)"
    $previousErrorActionPreference = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $output = & $Maven -f $CorePom package 2>&1
    } finally {
        $ErrorActionPreference = $previousErrorActionPreference
    }
    $text = Convert-CommandOutputToText -Output $output
    $Result.steps.build = [ordered]@{
        exitCode = $LASTEXITCODE
        outputTail = if ($text.Length -gt 4000) { $text.Substring($text.Length - 4000) } else { $text }
    }
    if ($LASTEXITCODE -ne 0) {
        throw "Maven package failed."
    }
}

function Invoke-SchemaSmokeDatabase {
    param([string]$DatabaseName)

    $schemaScript = Join-Path $PSScriptRoot "Test-PlayerStateMySqlSchema.ps1"
    if (-not (Test-Path -LiteralPath $schemaScript)) {
        throw "Schema smoke script not found: $schemaScript"
    }
    $arguments = @(
        "-ClientConfigPath", $MySqlClientConfigPath,
        "-DatabaseName", $DatabaseName,
        "-KeepDatabase",
        "-Json"
    )
    $schemaSmoke = Invoke-ExternalJson -ScriptPath $schemaScript -Arguments $arguments -TimeoutSec 180
    $Result.steps.schemaSmoke = $schemaSmoke.json
    if ($schemaSmoke.exitCode -ne 0 -or -not $schemaSmoke.json -or -not $schemaSmoke.json.ok) {
        throw "Failed to prepare diagnostic player-state schema database."
    }
    return $schemaSmoke.json
}

function Read-JsonFile {
    param([string]$Path)
    if (-not (Test-Path -LiteralPath $Path)) {
        throw "JSON file not found: $Path"
    }
    return Get-Content -Raw -Encoding UTF8 -LiteralPath $Path | ConvertFrom-Json
}

function ConvertTo-FlatHashtable {
    param([object]$InputObject)

    $table = @{}
    if ($null -eq $InputObject) {
        return $table
    }
    foreach ($property in $InputObject.PSObject.Properties) {
        $table[$property.Name] = $property.Value
    }
    return $table
}

function New-MergedCellObject {
    param(
        [hashtable]$Defaults,
        [object]$Cell
    )

    $merged = @{}
    foreach ($entry in $Defaults.GetEnumerator()) {
        $merged[$entry.Key] = $entry.Value
    }
    foreach ($entry in (ConvertTo-FlatHashtable -InputObject $Cell).GetEnumerator()) {
        $merged[$entry.Key] = $entry.Value
    }
    return [pscustomobject]$merged
}

function Read-TestCellConfig {
    param([string]$Path)

    $json = Read-JsonFile -Path $Path
    $defaults = ConvertTo-FlatHashtable -InputObject $json.defaults
    $cells = @($json.cells | ForEach-Object { New-MergedCellObject -Defaults $defaults -Cell $_ })
    return [pscustomobject]@{
        defaultCellId = $json.defaultCellId
        defaults = [pscustomobject]$defaults
        cells = $cells
        version = $json.version
    }
}

function Read-MySqlClientConfig {
    param([string]$Path)
    if (-not (Test-Path -LiteralPath $Path)) {
        throw "MySQL client config not found: $Path"
    }
    $settings = @{}
    foreach ($line in Get-Content -Encoding UTF8 -LiteralPath $Path) {
        $trimmed = $line.Trim()
        if ([string]::IsNullOrWhiteSpace($trimmed) -or $trimmed.StartsWith("#") -or $trimmed.StartsWith("[")) {
            continue
        }
        $equals = $trimmed.IndexOf("=")
        if ($equals -lt 1) {
            continue
        }
        $key = $trimmed.Substring(0, $equals).Trim()
        $value = $trimmed.Substring($equals + 1).Trim()
        $settings[$key] = $value
    }
    return [ordered]@{
        host = if ($settings.ContainsKey("host")) { $settings["host"] } else { "127.0.0.1" }
        port = if ($settings.ContainsKey("port")) { [int]$settings["port"] } else { 3306 }
        user = if ($settings.ContainsKey("user")) { $settings["user"] } else { "root" }
        password = if ($settings.ContainsKey("password")) { $settings["password"] } else { "" }
    }
}

function Resolve-MySqlExe {
    $candidate = "F:/services/MariaDB/server/mariadb-10.11.16-winx64/bin/mysql.exe"
    if (Test-Path -LiteralPath $candidate) {
        return $candidate
    }
    $command = Get-Command mysql -ErrorAction SilentlyContinue
    if ($command) {
        return $command.Source
    }
    throw "mysql.exe not found."
}

function Quote-MySqlIdentifier {
    param([string]$Name)
    if ($Name -notmatch '^[A-Za-z0-9_]+$') {
        throw "Unsafe MySQL identifier: $Name"
    }
    return "``" + $Name + "``"
}

function Invoke-MySqlStatement {
    param([string]$Statement)
    $mysql = Resolve-MySqlExe
    & $mysql "--defaults-extra-file=$MySqlClientConfigPath" "-e" $Statement | Out-Null
    if ($LASTEXITCODE -ne 0) {
        throw "mysql.exe statement failed."
    }
}

function Drop-DiagnosticDatabase {
    param([string]$DatabaseName)
    if ([string]::IsNullOrWhiteSpace($DatabaseName)) {
        return
    }
    $statement = "DROP DATABASE IF EXISTS " + (Quote-MySqlIdentifier $DatabaseName)
    Invoke-MySqlStatement -Statement $statement
}

function Ensure-DiagnosticCoordinatorTables {
    param([string]$DatabaseName)
    $quoted = Quote-MySqlIdentifier $DatabaseName
    $statement = @"
CREATE TABLE IF NOT EXISTS $quoted.lmcore_player_state_session (
  plugin_key VARCHAR(64) NOT NULL,
  state_key VARCHAR(64) NOT NULL,
  player_uuid VARCHAR(36) NOT NULL,
  session_id VARCHAR(36) NOT NULL,
  owner_server_id VARCHAR(64) NOT NULL,
  load_state VARCHAR(16) NOT NULL,
  acquired_at BIGINT NOT NULL,
  touched_at BIGINT NOT NULL,
  lease_epoch BIGINT NOT NULL DEFAULT 0,
  transfer_id VARCHAR(36),
  PRIMARY KEY (plugin_key, state_key, player_uuid)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS $quoted.lmcore_player_state_revision (
  plugin_key VARCHAR(64) NOT NULL,
  state_key VARCHAR(64) NOT NULL,
  player_uuid VARCHAR(36) NOT NULL,
  revision BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  updated_by_server VARCHAR(64) NOT NULL,
  updated_by_session VARCHAR(36) NOT NULL,
  PRIMARY KEY (plugin_key, state_key, player_uuid)
) ENGINE=InnoDB;
"@
    Invoke-MySqlStatement -Statement $statement
}

function Get-TestCellById {
    param(
        [object]$Config,
        [string]$Id
    )
    $match = @($Config.cells | Where-Object { $_.id -eq $Id } | Select-Object -First 1)
    if ($match.Count -eq 0) {
        throw "test-cell not found: $Id"
    }
    return $match[0]
}

function Save-FileSnapshot {
    param([string]$Path)

    $resolved = [System.IO.Path]::GetFullPath($Path)
    $exists = Test-Path -LiteralPath $resolved
    $content = if ($exists) { [System.IO.File]::ReadAllBytes($resolved) } else { $null }
    $Snapshots.Add([pscustomobject]@{
        path = $resolved
        exists = $exists
        content = $content
    }) | Out-Null
}

function Restore-Snapshots {
    for ($i = $Snapshots.Count - 1; $i -ge 0; $i--) {
        $snapshot = $Snapshots[$i]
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

function Set-FirstRegexGroupValue {
    param(
        [string]$Content,
        [regex]$Regex,
        [string]$Value
    )
    return $Regex.Replace($Content, ('${1}' + $Value), 1)
}

function Set-PlayerStateBarrierBlock {
    param([string]$Content)

    $block = "  proxy-transfer-barrier:" + [Environment]::NewLine +
        "    enabled: true" + [Environment]::NewLine +
        "    timeout-ms: 5000" + [Environment]::NewLine +
        "    channel: `"$BarrierChannel`""
    $playerStateRegex = [regex]::new('(?ms)^player-state:\s*\r?\n(?:^(?:  .*)\r?\n?)*')
    if ($playerStateRegex.IsMatch($Content)) {
        $existing = $playerStateRegex.Match($Content).Value
        $withoutBarrier = [regex]::Replace($existing, '(?ms)^  proxy-transfer-barrier:\s*\r?\n(?:^    .*\r?\n?)*', '')
        $replacement = $withoutBarrier.TrimEnd() + [Environment]::NewLine + $block + [Environment]::NewLine
        return $playerStateRegex.Replace($Content, $replacement, 1)
    }
    $separator = if ($Content.EndsWith([Environment]::NewLine)) { "" } else { [Environment]::NewLine }
    return $Content + $separator + [Environment]::NewLine + "player-state:" + [Environment]::NewLine + $block + [Environment]::NewLine
}

function Quote-YamlString {
    param([string]$Value)
    return "'" + $Value.Replace("'", "''") + "'"
}

function Set-DatabaseDefaultBlock {
    param(
        [string]$Content,
        [string]$DatabaseName,
        [object]$Client
    )

    $lines = $Content -split "\r?\n", -1
    $inDefault = $false
    for ($i = 0; $i -lt $lines.Length; $i++) {
        $line = $lines[$i]
        if ($line -match '^  default:\s*$') {
            $inDefault = $true
            continue
        }
        if ($inDefault -and $line -match '^  [^ ].*:\s*$') {
            $inDefault = $false
        }
        if (-not $inDefault) {
            continue
        }
        if ($line -match '^    enabled:\s*') {
            $lines[$i] = "    enabled: true"
        } elseif ($line -match '^    host:\s*') {
            $lines[$i] = "    host: " + (Quote-YamlString ([string]$Client.host))
        } elseif ($line -match '^    port:\s*') {
            $lines[$i] = "    port: " + [string]$Client.port
        } elseif ($line -match '^    database:\s*') {
            $lines[$i] = "    database: " + (Quote-YamlString $DatabaseName)
        } elseif ($line -match '^    username:\s*') {
            $lines[$i] = "    username: " + (Quote-YamlString ([string]$Client.user))
        } elseif ($line -match '^    password:\s*') {
            $lines[$i] = "    password: " + (Quote-YamlString ([string]$Client.password))
        }
    }
    return [string]::Join([Environment]::NewLine, $lines)
}

function Set-LmCoreConfig {
    param(
        [string]$ConfigPath,
        [string]$ServerId,
        [string]$DatabaseName,
        [object]$Client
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
    if (-not [string]::IsNullOrWhiteSpace($DatabaseName) -and $Client) {
        $content = Set-DatabaseDefaultBlock -Content $content -DatabaseName $DatabaseName -Client $Client
    }
    $content = Set-PlayerStateBarrierBlock -Content $content
    $dir = Split-Path -Parent $ConfigPath
    if (-not (Test-Path -LiteralPath $dir)) {
        New-Item -ItemType Directory -Path $dir -Force | Out-Null
    }
    [System.IO.File]::WriteAllText($ConfigPath, $content, [System.Text.UTF8Encoding]::new($false))
}

function Set-TestCellOperator {
    param(
        [object]$Cell,
        [string]$OpsPath
    )

    $entries = @()
    if (Test-Path -LiteralPath $OpsPath) {
        $raw = [System.IO.File]::ReadAllText($OpsPath, [System.Text.UTF8Encoding]::new($false)).Trim()
        if (-not [string]::IsNullOrWhiteSpace($raw)) {
            $entries = @($raw | ConvertFrom-Json)
        }
    }

    $playerUuid = [string]$Cell.visitorUuid
    $playerName = [string]$Cell.botPlayer
    $alreadyPresent = @($entries | Where-Object {
        ([string]$_.uuid) -eq $playerUuid -or ([string]$_.name) -eq $playerName
    }).Count -gt 0
    if (-not $alreadyPresent) {
        $entries = @($entries) + @([ordered]@{
            uuid = $playerUuid
            name = $playerName
            level = 4
            bypassesPlayerLimit = $false
        })
    }

    $dir = Split-Path -Parent $OpsPath
    if (-not (Test-Path -LiteralPath $dir)) {
        New-Item -ItemType Directory -Path $dir -Force | Out-Null
    }
    [System.IO.File]::WriteAllText($OpsPath, ($entries | ConvertTo-Json -Depth 5), [System.Text.UTF8Encoding]::new($false))
}

function Invoke-JsonRequest {
    param(
        [string]$Uri,
        [object]$Body,
        [int]$TimeoutSec = 30
    )

    try {
        if ($null -eq $Body) {
            $content = Invoke-WebRequest -Uri $Uri -UseBasicParsing -TimeoutSec $TimeoutSec |
                Select-Object -ExpandProperty Content
        } else {
            $jsonBody = $Body | ConvertTo-Json -Compress -Depth 20
            $content = Invoke-WebRequest -Uri $Uri -Method POST -UseBasicParsing -TimeoutSec $TimeoutSec -ContentType 'application/json; charset=utf-8' -Body $jsonBody |
                Select-Object -ExpandProperty Content
        }
        return [ordered]@{
            ok = $true
            content = $content
            json = if ($content) { $content | ConvertFrom-Json } else { $null }
        }
    } catch {
        return [ordered]@{
            ok = $false
            error = $_.Exception.Message
            content = $null
            json = $null
        }
    }
}

function Invoke-PluginAction {
    param(
        [object]$Cell,
        [string]$Action,
        [hashtable]$Params = @{},
        [int]$TimeoutSec = 30
    )

    $uri = "http://127.0.0.1:$($Cell.pluginHttpPort)/execute"
    return Invoke-JsonRequest -Uri $uri -TimeoutSec $TimeoutSec -Body @{
        id = "lmcore-diag-$Action-$([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds())"
        action = $Action
        params = $Params
        target = $Cell.botPlayer
    }
}

function Invoke-ModStatus {
    param(
        [object]$Cell,
        [int]$TimeoutSec = 10
    )

    $uri = "http://127.0.0.1:$($Cell.modHttpPort)/status"
    return Invoke-JsonRequest -Uri $uri -TimeoutSec $TimeoutSec -Body $null
}

function Wait-TestCellRelayReady {
    param(
        [object]$Cell,
        [int]$TimeoutSec = 90
    )

    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    $last = [ordered]@{}
    while ((Get-Date) -lt $deadline) {
        $pluginStatus = Invoke-JsonRequest -Uri "http://127.0.0.1:$($Cell.pluginHttpPort)/status" -TimeoutSec 5 -Body $null
        $modStatus = Invoke-ModStatus -Cell $Cell -TimeoutSec 5
        $relay = $null
        if ($pluginStatus.ok -and $pluginStatus.json -and $pluginStatus.json.ready -and
            $modStatus.ok -and $modStatus.json -and $modStatus.json.ready) {
            $relay = Invoke-PluginAction -Cell $Cell -Action "query_player_state" -Params @{} -TimeoutSec 10
            if ($relay.ok -and $relay.json -and $relay.json.status -eq "success") {
                return [ordered]@{
                    ok = $true
                    pluginStatus = $pluginStatus
                    modStatus = $modStatus
                    relay = $relay
                }
            }
        }
        $last = [ordered]@{
            pluginStatus = $pluginStatus
            modStatus = $modStatus
            relay = $relay
        }
        Start-Sleep -Seconds 5
    }
    return [ordered]@{
        ok = $false
        pluginStatus = $last.pluginStatus
        modStatus = $last.modStatus
        relay = $last.relay
    }
}

function Get-PlainMessages {
    param([object]$ChatResult)

    $messages = @()
    if ($ChatResult -and $ChatResult.json -and $ChatResult.json.data -and $ChatResult.json.data.messages) {
        $messages = @($ChatResult.json.data.messages | ForEach-Object { [string]$_.plain })
    }
    return @($messages)
}

function Select-JsonRequestSummary {
    param([object]$Result)

    $json = if ($Result) { $Result.json } else { $null }
    $data = if ($json) { $json.data } else { $null }
    return [ordered]@{
        ok = if ($Result) { $Result.ok } else { $false }
        status = if ($json) { $json.status } else { $null }
        message = if ($json) { $json.message } else { $null }
        total = if ($data -and $null -ne $data.total) { $data.total } else { $null }
        error = if ($Result -and $Result.error) { $Result.error } else { $null }
    }
}

function Invoke-DiagnosticCommand {
    param(
        [object]$Cell,
        [string]$Command,
        [string[]]$RequiredContains,
        [string[]]$ForbiddenContains = @()
    )

    $since = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    $commandResult = Invoke-PluginAction -Cell $Cell -Action "chat_command" -Params @{ command = $Command } -TimeoutSec 20
    Start-Sleep -Seconds 2
    $chatResult = Invoke-PluginAction -Cell $Cell -Action "query_chat_history" -Params @{ count = 100; since = $since } -TimeoutSec 20
    $messages = Get-PlainMessages -ChatResult $chatResult
    $joined = [string]::Join("`n", $messages)

    $missing = @($RequiredContains | Where-Object { $joined.IndexOf($_, [System.StringComparison]::OrdinalIgnoreCase) -lt 0 })
    $forbidden = @($ForbiddenContains | Where-Object { $joined.IndexOf($_, [System.StringComparison]::OrdinalIgnoreCase) -ge 0 })
    $ok = $commandResult.ok -and $commandResult.json -and $commandResult.json.status -eq "success" -and
        $chatResult.ok -and $chatResult.json -and $chatResult.json.status -eq "success" -and
        $missing.Count -eq 0 -and $forbidden.Count -eq 0

    return [ordered]@{
        command = $Command
        ok = $ok
        commandResult = Select-JsonRequestSummary -Result $commandResult
        chatResult = Select-JsonRequestSummary -Result $chatResult
        messageCount = $messages.Count
        missing = $missing
        forbidden = $forbidden
    }
}

try {
    if (-not $SkipBuild) {
        Invoke-MavenPackage
    }
    if (-not (Test-Path -LiteralPath $CoreJar)) {
        throw "LmCore jar not found: $CoreJar"
    }

    $acquireScript = Join-Path $BlackBoxProRoot "scripts/test-cells/Acquire-TestCell.ps1"
    $releaseScript = Join-Path $BlackBoxProRoot "scripts/test-cells/Release-TestCell.ps1"
    $invokeScript = Join-Path $BlackBoxProRoot "scripts/test-cells/Invoke-TestCell.ps1"
    $cellConfig = Read-TestCellConfig -Path $CellConfigPath
    $cell = Get-TestCellById -Config $cellConfig -Id $CellId

    $lease = Invoke-ExternalJson -ScriptPath $acquireScript -Arguments @("-CellId", $CellId, "-Owner", $Owner, "-ConfigPath", $CellConfigPath, "-ReadyOnly") -TimeoutSec 60
    $Result.steps.lease = $lease.json
    $leaseOk = $lease.exitCode -eq 0 -and $lease.json -and
        $lease.json.cell -and $lease.json.cell.id -eq $CellId -and
        $lease.json.lease -and $lease.json.lease.owner -eq $Owner
    if (-not $leaseOk) {
        throw "Failed to acquire test-cell $CellId."
    }
    $leaseAcquired = $true
    $mysqlClient = Read-MySqlClientConfig -Path $MySqlClientConfigPath
    $diagnosticDatabaseName = "lmcore_v2_schema_smoke_" + [DateTime]::UtcNow.ToString("yyyyMMddHHmmssfff")
    Invoke-SchemaSmokeDatabase -DatabaseName $diagnosticDatabaseName | Out-Null
    Ensure-DiagnosticCoordinatorTables -DatabaseName $diagnosticDatabaseName

    $stopBefore = Invoke-ExternalJson -ScriptPath $invokeScript -Arguments @("-Mode", "stop", "-CellId", $CellId, "-ConfigPath", $CellConfigPath) -TimeoutSec 120
    $Result.steps.stopBefore = $stopBefore.json

    $pluginDir = Join-Path $cell.serverDir "plugins"
    $jarTarget = Join-Path $pluginDir "LmCore.jar"
    $configTarget = Join-Path $pluginDir "LmCore/config.yml"
    $opsTarget = Join-Path $cell.serverDir "ops.json"
    Save-FileSnapshot -Path $jarTarget
    Save-FileSnapshot -Path $configTarget
    Save-FileSnapshot -Path $opsTarget
    if (-not (Test-Path -LiteralPath $pluginDir)) {
        New-Item -ItemType Directory -Path $pluginDir -Force | Out-Null
    }
    Copy-Item -LiteralPath $CoreJar -Destination $jarTarget -Force
    Set-LmCoreConfig -ConfigPath $configTarget -ServerId $CellId -DatabaseName $diagnosticDatabaseName -Client $mysqlClient
    Set-TestCellOperator -Cell $cell -OpsPath $opsTarget

    $ensureOutputPath = [System.IO.Path]::GetTempFileName()
    $ensureJob = Start-ExternalJsonJob -ScriptPath $invokeScript -Arguments @("-Mode", "ensure", "-CellId", $CellId, "-ConfigPath", $CellConfigPath) -OutputPath $ensureOutputPath
    try {
        if (Wait-Job -Job $ensureJob -Timeout 180) {
            $ensure = Receive-ExternalJsonJob -Job $ensureJob
            $Result.steps.ensure = $ensure.json
            if ($ensure.exitCode -ne 0 -or -not $ensure.json -or -not $ensure.json.ok) {
                throw "Failed to ensure test-cell $CellId."
            }
        } else {
            $ensureError = "External script timed out after 180s: $invokeScript"
            $probe = Wait-TestCellRelayReady -Cell $cell -TimeoutSec 120
            Stop-Job -Job $ensureJob -ErrorAction SilentlyContinue
            $Result.steps.ensure = [ordered]@{
                ok = [bool]$probe.ok
                fallbackProbe = $probe
                timeoutError = $ensureError
            }
            if (-not $probe.ok) {
                throw $ensureError
            }
        }
    } finally {
        Remove-Job -Job $ensureJob -Force -ErrorAction SilentlyContinue
        Remove-Item -LiteralPath $ensureOutputPath -Force -ErrorAction SilentlyContinue
    }

    $status = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore status" `
        -RequiredContains @("enabled, channel=$BarrierChannel", "shared-secret=configured", "none") `
        -ForbiddenContains @("PROXY_BARRIER_DISABLED", "PROXY_BARRIER_SECRET_EMPTY", "PROXY_BARRIER_NOT_ACTIVE", "SQL_TIMEOUT_DISABLED", "WORKER_QUEUE_NEAR_FULL", "OPEN_TRANSFER_OLDEST_MS")
    $schema = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore playerstate schema" `
        -RequiredContains @("result=OK", "lmcore_player_state_session", "lmcore_player_state_revision", "lmcore_player_state_transfer") `
        -ForbiddenContains @("result=INVALID", "missing")
    $runtime = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore runtime eval $($cell.botPlayer) {formula:100+20}" `
        -RequiredContains @("original={formula:100+20}", "value=120")
    $Result.steps.commands = @($status, $schema, $runtime)
    if (-not $status.ok) {
        throw "lmcore status diagnostics failed."
    }
    if (-not $schema.ok) {
        throw "lmcore playerstate schema diagnostics failed."
    }
    if (-not $runtime.ok) {
        throw "lmcore runtime eval diagnostics failed."
    }
    $Result.ok = $true
} catch {
    Add-DiagError $_.Exception.Message
    $Result.ok = $false
    if (-not $Json) {
        Write-Error $_.Exception.Message
    }
} finally {
    $invokeScript = Join-Path $BlackBoxProRoot "scripts/test-cells/Invoke-TestCell.ps1"
    $releaseScript = Join-Path $BlackBoxProRoot "scripts/test-cells/Release-TestCell.ps1"
    try {
        if ($leaseAcquired -and (Test-Path -LiteralPath $invokeScript)) {
            $stopAfter = Invoke-ExternalJson -ScriptPath $invokeScript -Arguments @("-Mode", "stop", "-CellId", $CellId, "-ConfigPath", $CellConfigPath) -TimeoutSec 120
            $Result.cleanup.cellStopped = ($stopAfter.exitCode -eq 0)
            $Result.steps.stopAfter = $stopAfter.json
        }
    } catch {
        $Result.cleanup.cellStopped = $false
        Add-DiagError ("Failed to stop test-cell: " + $_.Exception.Message)
    }
    try {
        if ($KeepDeployment) {
            $Result.cleanup.deploymentRestored = $false
        } elseif ($Snapshots.Count -gt 0) {
            Restore-Snapshots
            $Result.cleanup.deploymentRestored = $true
        } else {
            $Result.cleanup.deploymentRestored = $null
        }
    } catch {
        $Result.cleanup.deploymentRestored = $false
        Add-DiagError ("Failed to restore deployment: " + $_.Exception.Message)
    }
    try {
        if (-not [string]::IsNullOrWhiteSpace($diagnosticDatabaseName) -and -not $KeepDeployment) {
            Drop-DiagnosticDatabase -DatabaseName $diagnosticDatabaseName
            $Result.cleanup.diagnosticDatabaseDropped = $true
        } elseif (-not [string]::IsNullOrWhiteSpace($diagnosticDatabaseName)) {
            $Result.cleanup.diagnosticDatabaseDropped = $false
        }
    } catch {
        $Result.cleanup.diagnosticDatabaseDropped = $false
        Add-DiagError ("Failed to drop diagnostic database: " + $_.Exception.Message)
    }
    try {
        if ($leaseAcquired -and (Test-Path -LiteralPath $releaseScript)) {
            $release = Invoke-ExternalJson -ScriptPath $releaseScript -Arguments @("-CellId", $CellId, "-Owner", $Owner, "-ConfigPath", $CellConfigPath) -TimeoutSec 60
            $Result.cleanup.leaseReleased = ($release.exitCode -eq 0)
            $Result.steps.release = $release.json
        }
    } catch {
        $Result.cleanup.leaseReleased = $false
        Add-DiagError ("Failed to release test-cell: " + $_.Exception.Message)
    }
    Complete-Result
    if (-not $Result.ok) {
        exit 1
    }
}
