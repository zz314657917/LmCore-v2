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
    [string]$SharedSecret = "lmcore-test-cell-secret-32-bytes-minimum",
    [string]$BarrierChannel = "lmcore:ps",
    [switch]$UseDevStackConfig,
    [string]$DevStackEnvPath = "F:/mcplugins/dev-stack/.env",
    [switch]$RunRedisSelftest,
    [switch]$RunPlayerStateSmoke,
    [switch]$RunConfigDefaultsSmoke,
    [switch]$RunItemServiceSmoke,
    [switch]$RunEconomySmoke,
    [switch]$RunChatSmoke,
    [switch]$SkipChatSmoke,
    [switch]$RunRuntimeSmoke,
    [string]$MySqlClientConfigPath = "F:/services/MariaDB/client-root.ini",
    [string[]]$ExtraPluginJars = @(),
    [string[]]$ExtraPluginDataDirs = @(),
    [switch]$RunPlayerChatPresentSmoke,
    [switch]$RunLMMasterLootSmoke,
    [string]$LMMasterLootLootBoxId = "test",
    [int]$LMMasterLootExpectedDrawCount = 1,
    [switch]$ExpectVaultPresent,
    [switch]$ExpectPlayerPointsPresent,
    [ValidateSet("missing", "api-incompatible", "item-not-found", "disabled-or-missing")]
    [string]$ExpectMythicMobsItemState = "missing",
    [string]$MythicMobsProbeExpression = "mm-lmcore_missing_probe*1",
    [ValidateSet("missing", "api-incompatible", "item-not-found", "disabled-or-missing", "success")]
    [string]$ExpectNeigeItemsItemState = "missing",
    [string]$NeigeItemsProbeExpression = "ni-lmcore_missing_probe*1",
    [string]$NeigeItemsExpectedItemId = "",
    [switch]$RunNeigeItemsItemGiveSmoke,
    [switch]$SeedNeigeItemsDefaultData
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
$shouldRunRedisSelftest = [bool]($UseDevStackConfig -or $RunRedisSelftest)
$shouldRunPlayerStateSmoke = [bool]($UseDevStackConfig -or $RunPlayerStateSmoke)
$shouldRunConfigDefaultsSmoke = [bool]($UseDevStackConfig -or $RunConfigDefaultsSmoke)
$shouldRunItemServiceSmoke = [bool]($UseDevStackConfig -or $RunItemServiceSmoke -or $RunNeigeItemsItemGiveSmoke)
$shouldRunEconomySmoke = [bool]($UseDevStackConfig -or $RunEconomySmoke)
$shouldRunChatSmoke = [bool](($UseDevStackConfig -or $RunChatSmoke) -and -not $SkipChatSmoke)
$shouldRunRuntimeSmoke = [bool]($UseDevStackConfig -or $RunRuntimeSmoke)
$shouldRunPlayerChatPresentSmoke = [bool]$RunPlayerChatPresentSmoke
$shouldRunLMMasterLootSmoke = [bool]$RunLMMasterLootSmoke
$shouldExpectVaultPresent = [bool]$ExpectVaultPresent
$shouldExpectPlayerPointsPresent = [bool]$ExpectPlayerPointsPresent
$shouldRunNeigeItemsItemGiveSmoke = [bool]$RunNeigeItemsItemGiveSmoke

if ($shouldRunNeigeItemsItemGiveSmoke -and $ExpectNeigeItemsItemState -ne "success") {
    throw "-RunNeigeItemsItemGiveSmoke requires -ExpectNeigeItemsItemState success."
}
if ($shouldRunNeigeItemsItemGiveSmoke -and [string]::IsNullOrWhiteSpace($NeigeItemsExpectedItemId)) {
    throw "-RunNeigeItemsItemGiveSmoke requires -NeigeItemsExpectedItemId."
}

function Normalize-StringList {
    param([string[]]$Values)

    return @($Values |
        ForEach-Object { [string]$_ } |
        ForEach-Object { $_.Split(',') } |
        ForEach-Object { $_.Trim().Trim('"').Trim("'") } |
        Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
}

$ExtraPluginJars = @(Normalize-StringList -Values $ExtraPluginJars)
$ExtraPluginDataDirs = @(Normalize-StringList -Values $ExtraPluginDataDirs)
if ($SeedNeigeItemsDefaultData -and @($ExtraPluginDataDirs | Where-Object { $_ -ieq "NeigeItems" }).Count -eq 0) {
    $ExtraPluginDataDirs = @($ExtraPluginDataDirs) + @("NeigeItems")
}

$Snapshots = New-Object System.Collections.Generic.List[object]
$DirectorySnapshots = New-Object System.Collections.Generic.List[object]
$leaseAcquired = $false
$diagnosticDatabaseName = $null
$invokeScript = $null
$tempMySqlClientConfigPath = $null
$redisClient = $null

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
        tempMySqlClientConfigRemoved = $null
    }
    steps = [ordered]@{
        build = $null
        lease = $null
        schemaSmoke = $null
        ensure = $null
        configDefaultsSmoke = $null
        lmMasterLootSmoke = $null
        commands = @()
    }
    errors = @()
    details = [ordered]@{
        useDevStackConfig = [bool]$UseDevStackConfig
        runRedisSelftest = $shouldRunRedisSelftest
        runPlayerStateSmoke = $shouldRunPlayerStateSmoke
        runConfigDefaultsSmoke = $shouldRunConfigDefaultsSmoke
        runItemServiceSmoke = $shouldRunItemServiceSmoke
        runEconomySmoke = $shouldRunEconomySmoke
        runChatSmoke = $shouldRunChatSmoke
        skipChatSmoke = [bool]$SkipChatSmoke
        runRuntimeSmoke = $shouldRunRuntimeSmoke
        runPlayerChatPresentSmoke = $shouldRunPlayerChatPresentSmoke
        runLMMasterLootSmoke = $shouldRunLMMasterLootSmoke
        lmMasterLootLootBoxId = $LMMasterLootLootBoxId
        lmMasterLootExpectedDrawCount = $LMMasterLootExpectedDrawCount
        expectVaultPresent = $shouldExpectVaultPresent
        expectPlayerPointsPresent = $shouldExpectPlayerPointsPresent
        expectMythicMobsItemState = $ExpectMythicMobsItemState
        mythicMobsProbeExpression = $MythicMobsProbeExpression
        expectNeigeItemsItemState = $ExpectNeigeItemsItemState
        neigeItemsProbeExpression = $NeigeItemsProbeExpression
        neigeItemsExpectedItemId = $NeigeItemsExpectedItemId
        runNeigeItemsItemGiveSmoke = $shouldRunNeigeItemsItemGiveSmoke
        seedNeigeItemsDefaultData = [bool]$SeedNeigeItemsDefaultData
        neigeItemsDefaultDataSeed = $null
        extraPluginJars = @($ExtraPluginJars)
        extraPluginDataDirs = @($ExtraPluginDataDirs)
    }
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

function ConvertTo-DiagnosticJsonSafeString {
    param([AllowNull()][string]$Value)

    if ($null -eq $Value) {
        return $null
    }
    $builder = [System.Text.StringBuilder]::new()
    foreach ($character in $Value.ToCharArray()) {
        $codePoint = [int][char]$character
        if ($codePoint -eq 9 -or $codePoint -eq 10 -or $codePoint -eq 13) {
            [void]$builder.Append(" ")
        } elseif (($codePoint -ge 32 -and $codePoint -le 126)) {
            [void]$builder.Append($character)
        } elseif ([char]::IsControl($character) -or [char]::IsSurrogate($character)) {
            [void]$builder.Append("?")
        } else {
            [void]$builder.Append($character)
        }
    }
    return $builder.ToString()
}

function Select-DiagnosticRecentMessages {
    param([string[]]$Messages)

    return @($Messages | Select-Object -Last 8 | ForEach-Object {
        ConvertTo-DiagnosticJsonSafeString -Value ([string]$_)
    })
}

function Complete-Result {
    $Result.finishedAt = (Get-Date).ToString("s")
    if ($Json) {
        $Result | ConvertTo-Json -Depth 18
    }
}

function Resolve-TestCellInvokeScript {
    param(
        [string]$ConfigPath,
        [string]$Root
    )

    $configFileName = [System.IO.Path]::GetFileName($ConfigPath)
    $scriptName = if ($configFileName -like "*1201*") {
        "Invoke-TestCell1201.ps1"
    } else {
        "Invoke-TestCell.ps1"
    }
    return Join-Path $Root ("scripts/test-cells/" + $scriptName)
}

function Read-EnvValue {
    param(
        [string]$Path,
        [string]$Name,
        [string]$DefaultValue = $null
    )

    if (-not (Test-Path -LiteralPath $Path)) {
        throw "Dev-stack env file not found: $Path"
    }
    $line = Get-Content -LiteralPath $Path -Encoding UTF8 | Where-Object { $_ -match "^$([Regex]::Escape($Name))=" } | Select-Object -First 1
    if ([string]::IsNullOrWhiteSpace($line)) {
        if ($null -ne $DefaultValue) {
            return $DefaultValue
        }
        throw "Dev-stack env value missing: $Name"
    }
    return ($line -replace "^$([Regex]::Escape($Name))=", '').Trim().Trim('"')
}

function New-TemporaryMySqlClientConfig {
    param(
        [string]$HostName,
        [int]$Port,
        [string]$User,
        [string]$Password
    )

    $path = Join-Path ([System.IO.Path]::GetTempPath()) ("lmcore-mysql-client-" + [Guid]::NewGuid().ToString("N") + ".ini")
    $content = @"
[client]
host=$HostName
port=$Port
user=$User
password=$Password
"@
    [System.IO.File]::WriteAllText($path, $content, [System.Text.UTF8Encoding]::new($false))
    return $path
}

function Initialize-DevStackDatabaseConfig {
    $mysqlPort = [int](Read-EnvValue -Path $DevStackEnvPath -Name "LM_DEV_MYSQL_PORT" -DefaultValue "3307")
    $mysqlUser = Read-EnvValue -Path $DevStackEnvPath -Name "LM_DEV_MYSQL_USER" -DefaultValue "lmcore"
    $mysqlPassword = Read-EnvValue -Path $DevStackEnvPath -Name "LM_DEV_MYSQL_PASSWORD"
    $rootPassword = Read-EnvValue -Path $DevStackEnvPath -Name "LM_DEV_MYSQL_ROOT_PASSWORD"

    $script:tempMySqlClientConfigPath = New-TemporaryMySqlClientConfig `
        -HostName "127.0.0.1" `
        -Port $mysqlPort `
        -User "root" `
        -Password $rootPassword
    $script:MySqlClientConfigPath = $script:tempMySqlClientConfigPath

    return [ordered]@{
        host = "127.0.0.1"
        port = $mysqlPort
        user = $mysqlUser
        password = $mysqlPassword
    }
}

function Initialize-DevStackRedisConfig {
    $redisPort = [int](Read-EnvValue -Path $DevStackEnvPath -Name "LM_DEV_REDIS_PORT" -DefaultValue "6380")
    return [ordered]@{
        host = "127.0.0.1"
        port = $redisPort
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

function Invoke-MySqlQueryLines {
    param([string]$Statement)
    $mysql = Resolve-MySqlExe
    $output = & $mysql "--defaults-extra-file=$MySqlClientConfigPath" "-N" "-B" "-e" $Statement 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "mysql.exe query failed: $($output | Out-String)"
    }
    return @($output | ForEach-Object { [string]$_ } | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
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

function Grant-DiagnosticDatabaseAccess {
    param(
        [string]$DatabaseName,
        [object]$Client
    )

    if ([string]::IsNullOrWhiteSpace($DatabaseName) -or $null -eq $Client) {
        return
    }
    $quoted = Quote-MySqlIdentifier $DatabaseName
    $user = [string]$Client.user
    if ($user -notmatch '^[A-Za-z0-9_@.-]+$') {
        throw "Unsafe MySQL user for grant: $user"
    }
    $statement = "GRANT ALL PRIVILEGES ON $quoted.* TO '" + $user.Replace("'", "''") + "'@'%'"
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

function Save-DirectorySnapshot {
    param([string]$Path)

    $resolved = [System.IO.Path]::GetFullPath($Path)
    $exists = Test-Path -LiteralPath $resolved -PathType Container
    $backup = if ($exists) {
        $destination = Join-Path ([System.IO.Path]::GetTempPath()) ("lmcore-dir-snapshot-" + [Guid]::NewGuid().ToString("N"))
        Copy-Item -LiteralPath $resolved -Destination $destination -Recurse -Force
        $destination
    } else {
        $null
    }
    $DirectorySnapshots.Add([pscustomobject]@{
        path = $resolved
        exists = $exists
        backup = $backup
    }) | Out-Null
}

function Restore-Snapshots {
    for ($i = $DirectorySnapshots.Count - 1; $i -ge 0; $i--) {
        $snapshot = $DirectorySnapshots[$i]
        if (Test-Path -LiteralPath $snapshot.path) {
            Remove-Item -LiteralPath $snapshot.path -Recurse -Force
        }
        if ($snapshot.exists -and -not [string]::IsNullOrWhiteSpace([string]$snapshot.backup) -and (Test-Path -LiteralPath $snapshot.backup)) {
            $parent = Split-Path -Parent $snapshot.path
            if (-not (Test-Path -LiteralPath $parent)) {
                New-Item -ItemType Directory -Path $parent -Force | Out-Null
            }
            Copy-Item -LiteralPath $snapshot.backup -Destination $snapshot.path -Recurse -Force
            Remove-Item -LiteralPath $snapshot.backup -Recurse -Force -ErrorAction SilentlyContinue
        }
    }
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

function Test-DirectorySnapshotExists {
    param([string]$Path)

    $resolved = [System.IO.Path]::GetFullPath($Path)
    return [bool](@($DirectorySnapshots | Where-Object {
        [string]::Equals([string]$_.path, $resolved, [System.StringComparison]::OrdinalIgnoreCase)
    }).Count -gt 0)
}

function Test-FileSnapshotExists {
    param([string]$Path)

    $resolved = [System.IO.Path]::GetFullPath($Path)
    return [bool](@($Snapshots | Where-Object {
        [string]::Equals([string]$_.path, $resolved, [System.StringComparison]::OrdinalIgnoreCase)
    }).Count -gt 0)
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
            if (-not (Test-FileSnapshotExists -Path $file.FullName)) {
                Save-FileSnapshot -Path $file.FullName
            }
            Remove-Item -LiteralPath $file.FullName -Force
        }
    }
}

function Install-ExtraPluginJars {
    param([string]$PluginDir)

    $installed = New-Object System.Collections.Generic.List[object]
    foreach ($jar in @($ExtraPluginJars)) {
        $source = [System.IO.Path]::GetFullPath($jar)
        if (-not (Test-Path -LiteralPath $source)) {
            throw "Extra plugin jar not found: $source"
        }
        $target = Join-Path $PluginDir ([System.IO.Path]::GetFileName($source))
        if (-not (Test-FileSnapshotExists -Path $target)) {
            Save-FileSnapshot -Path $target
        }
        Copy-Item -LiteralPath $source -Destination $target -Force
        $installed.Add([ordered]@{
            source = $source
            target = $target
        }) | Out-Null
    }
    return @($installed.ToArray())
}

function Save-ExtraPluginDataDirs {
    param([string]$PluginDir)

    $saved = New-Object System.Collections.Generic.List[object]
    foreach ($dirName in @($ExtraPluginDataDirs)) {
        if ([IO.Path]::IsPathRooted($dirName)) {
            throw "Extra plugin data dir must be relative to plugin dir: $dirName"
        }
        $target = Join-Path $PluginDir $dirName
        if (-not (Test-DirectorySnapshotExists -Path $target)) {
            Save-DirectorySnapshot -Path $target
        }
        $saved.Add([ordered]@{
            name = $dirName
            target = [System.IO.Path]::GetFullPath($target)
            existed = (Test-Path -LiteralPath $target -PathType Container)
        }) | Out-Null
    }
    return @($saved.ToArray())
}

function Seed-NeigeItemsDefaultData {
    param([string]$PluginDir)

    $neigeJar = @($ExtraPluginJars | Where-Object {
        [System.IO.Path]::GetFileName([string]$_) -match '^NeigeItems.*\.jar$'
    } | Select-Object -First 1)
    if ($neigeJar.Count -eq 0) {
        throw "-SeedNeigeItemsDefaultData requires a NeigeItems jar in -ExtraPluginJars."
    }
    $jarPath = [System.IO.Path]::GetFullPath([string]$neigeJar[0])
    if (-not (Test-Path -LiteralPath $jarPath)) {
        throw "NeigeItems jar not found: $jarPath"
    }

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $targetRoot = Join-Path $PluginDir "NeigeItems"
    if (-not (Test-Path -LiteralPath $targetRoot)) {
        New-Item -ItemType Directory -Path $targetRoot -Force | Out-Null
    }

    $prefixes = @(
        "Items/",
        "ItemPacks/",
        "ItemActions/",
        "GlobalSections/",
        "Scripts/",
        "Expansions/",
        "Functions/",
        "Languages/"
    )
    $singleFiles = @("config.yml")
    $extracted = New-Object System.Collections.Generic.List[string]
    $zip = [System.IO.Compression.ZipFile]::OpenRead($jarPath)
    try {
        foreach ($entry in $zip.Entries) {
            if ([string]::IsNullOrWhiteSpace($entry.Name)) {
                continue
            }
            $entryName = [string]$entry.FullName
            $shouldExtract = $singleFiles -contains $entryName
            if (-not $shouldExtract) {
                foreach ($prefix in $prefixes) {
                    if ($entryName.StartsWith($prefix, [System.StringComparison]::OrdinalIgnoreCase)) {
                        $shouldExtract = $true
                        break
                    }
                }
            }
            if (-not $shouldExtract) {
                continue
            }
            $relative = $entryName.Replace("/", [System.IO.Path]::DirectorySeparatorChar)
            $target = Join-Path $targetRoot $relative
            $targetDir = Split-Path -Parent $target
            if (-not (Test-Path -LiteralPath $targetDir)) {
                New-Item -ItemType Directory -Path $targetDir -Force | Out-Null
            }
            [System.IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $target, $true)
            $extracted.Add($entryName) | Out-Null
        }
    } finally {
        $zip.Dispose()
    }

    return [ordered]@{
        source = $jarPath
        target = [System.IO.Path]::GetFullPath($targetRoot)
        extractedCount = $extracted.Count
        sample = @($extracted | Select-Object -First 20)
    }
}

function Get-ExpectedItemResolveContains {
    param(
        [string]$ProviderName,
        [string]$ProviderKey,
        [string]$State,
        [string]$Expression,
        [string]$ExpectedItemId = ""
    )

    $metadata = @("provider=$ProviderKey")
    if ($ProviderName -eq "MythicMobs") {
        switch ($State) {
            "missing" { return @("MythicMobs plugin is missing or disabled") + $metadata + @("expression=$Expression") }
            "disabled-or-missing" { return @("MythicMobs plugin is missing or disabled") + $metadata + @("expression=$Expression") }
            "api-incompatible" { return @("MythicMobs item API incompatible") + $metadata + @("expression=$Expression") }
            "item-not-found" { return @("MythicMobs item not found") + $metadata + @("expression=$Expression") }
        }
    }
    if ($ProviderName -eq "NeigeItems") {
        switch ($State) {
            "missing" { return @("NeigeItems plugin is missing or disabled") + $metadata + @("expression=$Expression") }
            "disabled-or-missing" { return @("NeigeItems plugin is missing or disabled") + $metadata + @("expression=$Expression") }
            "api-incompatible" { return @("NeigeItems item API incompatible") + $metadata + @("expression=$Expression") }
            "item-not-found" { return @("NeigeItems item not found") + $metadata + @("expression=$Expression") }
            "success" {
                $required = @("provider=$ProviderKey", "stacks=")
                if (-not [string]::IsNullOrWhiteSpace($ExpectedItemId)) {
                    $required = @($required) + @("id=$ExpectedItemId")
                }
                return $required
            }
        }
    }
    throw "Unsupported item provider expectation: $ProviderName / $State"
}

function Get-ExpectedItemGiveContains {
    param(
        [string]$ProviderKey,
        [string]$ExpectedItemId,
        [string]$PlayerName,
        [string]$Expression
    )

    return @(
        "Item give selftest PASS",
        "provider=$ProviderKey",
        "id=$ExpectedItemId",
        "requested=1",
        "given=1",
        "dropped=0",
        "cleanup=1",
        "player=$PlayerName",
        "expression=$Expression"
    )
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

function Quote-YamlString {
    param([string]$Value)
    return "'" + $Value.Replace("'", "''") + "'"
}

function Get-OfflinePlayerUuid {
    param([string]$PlayerName)

    if ([string]::IsNullOrWhiteSpace($PlayerName)) {
        throw "Player name is required to calculate offline UUID."
    }
    $bytes = [System.Text.Encoding]::UTF8.GetBytes("OfflinePlayer:" + $PlayerName)
    $md5 = [System.Security.Cryptography.MD5]::Create()
    try {
        $hash = $md5.ComputeHash($bytes)
    } finally {
        $md5.Dispose()
    }
    $hash[6] = ($hash[6] -band 0x0f) -bor 0x30
    $hash[8] = ($hash[8] -band 0x3f) -bor 0x80
    $hex = ($hash | ForEach-Object { $_.ToString("x2") }) -join ""
    return $hex.Substring(0, 8) + "-" +
        $hex.Substring(8, 4) + "-" +
        $hex.Substring(12, 4) + "-" +
        $hex.Substring(16, 4) + "-" +
        $hex.Substring(20, 12)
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

function Set-RedisBlock {
    param(
        [string]$Content,
        [object]$Client
    )

    if ($null -eq $Client) {
        return $Content
    }
    $block = "redis:" + [Environment]::NewLine +
        "  enabled: true" + [Environment]::NewLine +
        "  host: " + (Quote-YamlString ([string]$Client.host)) + [Environment]::NewLine +
        "  port: " + [string]$Client.port + [Environment]::NewLine +
        "  database: 0" + [Environment]::NewLine +
        "  username: `"`"" + [Environment]::NewLine +
        "  password: `"`"" + [Environment]::NewLine +
        "  ssl: false" + [Environment]::NewLine +
        "  channel: `"lmcore:events`"" + [Environment]::NewLine +
        "  connect-timeout-ms: 3000" + [Environment]::NewLine +
        "  reconnect-delay-millis: 5000"

    $redisRegex = [regex]::new('(?m)^redis:\s*\r?\n(?:^  [^\r\n]*(?:\r?\n|$))*')
    if ($redisRegex.IsMatch($Content)) {
        return $redisRegex.Replace($Content, $block + [Environment]::NewLine, 1)
    }
    $separator = if ($Content.EndsWith([Environment]::NewLine)) { "" } else { [Environment]::NewLine }
    return $Content + $separator + [Environment]::NewLine + $block + [Environment]::NewLine
}

function Get-YamlRootBlock {
    param(
        [string]$Content,
        [string]$RootName
    )

    $escapedRoot = [Regex]::Escape($RootName)
    $regex = [regex]::new("(?m)^${escapedRoot}:\s*\r?\n(?:^  [^\r\n]*(?:\r?\n|$))*")
    $match = $regex.Match($Content)
    if ($match.Success) {
        return $match.Value
    }
    return ""
}

function Unquote-YamlScalar {
    param([string]$Value)

    if ($null -eq $Value) {
        return $null
    }
    $trimmed = $Value.Trim()
    if ($trimmed.Length -ge 2 -and $trimmed.StartsWith("'") -and $trimmed.EndsWith("'")) {
        return $trimmed.Substring(1, $trimmed.Length - 2).Replace("''", "'")
    }
    if ($trimmed.Length -ge 2 -and $trimmed.StartsWith('"') -and $trimmed.EndsWith('"')) {
        return $trimmed.Substring(1, $trimmed.Length - 2)
    }
    return $trimmed
}

function Get-YamlRootScalar {
    param(
        [string]$Content,
        [string]$RootName,
        [string]$Key
    )

    $block = Get-YamlRootBlock -Content $Content -RootName $RootName
    if ([string]::IsNullOrWhiteSpace($block)) {
        return $null
    }
    $escapedKey = [Regex]::Escape($Key)
    $regex = [regex]::new("(?m)^  ${escapedKey}:\s*(.*?)\s*$")
    $match = $regex.Match($block)
    if (-not $match.Success) {
        return $null
    }
    return Unquote-YamlScalar -Value $match.Groups[1].Value
}

function Set-ConfigDefaultsSmokeFixture {
    param([string]$ConfigPath)

    $expectedUserAgent = "codex-config-defaults-smoke"
    $content = [System.IO.File]::ReadAllText($ConfigPath, [System.Text.UTF8Encoding]::new($false))

    $userAgentRegex = [regex]::new('(?m)^(  user-agent:\s*).+$')
    if ($userAgentRegex.IsMatch($content)) {
        $content = $userAgentRegex.Replace($content, ('${1}"' + $expectedUserAgent + '"'), 1)
    } else {
        $aiHeaderRegex = [regex]::new('(?m)^ai:\s*\r?\n')
        $aiHeader = $aiHeaderRegex.Match($content)
        if (-not $aiHeader.Success) {
            throw "Config defaults smoke fixture cannot find ai section."
        }
        $insert = $aiHeader.Value + "  user-agent: `"$expectedUserAgent`"" + [Environment]::NewLine
        $content = $content.Substring(0, $aiHeader.Index) +
            $insert +
            $content.Substring($aiHeader.Index + $aiHeader.Length)
    }

    $logCleanupRegex = [regex]::new('(?m)^log-cleanup:\s*\r?\n(?:^  [^\r\n]*(?:\r?\n|$))*')
    $hadLogCleanupBlock = $logCleanupRegex.IsMatch($content)
    $content = $logCleanupRegex.Replace($content, '', 1)
    [System.IO.File]::WriteAllText($ConfigPath, $content, [System.Text.UTF8Encoding]::new($false))

    return [ordered]@{
        expectedUserAgent = $expectedUserAgent
        removedLogCleanupBlock = $hadLogCleanupBlock
    }
}

function Test-ConfigDefaultsSmokeConfig {
    param(
        [string]$ConfigPath,
        [string]$ExpectedUserAgent
    )

    $content = [System.IO.File]::ReadAllText($ConfigPath, [System.Text.UTF8Encoding]::new($false))
    $userAgent = Get-YamlRootScalar -Content $content -RootName "ai" -Key "user-agent"
    $logCleanupEnabled = Get-YamlRootScalar -Content $content -RootName "log-cleanup" -Key "enabled"
    $retentionDays = Get-YamlRootScalar -Content $content -RootName "log-cleanup" -Key "retention-days"
    $intervalHours = Get-YamlRootScalar -Content $content -RootName "log-cleanup" -Key "interval-hours"

    $existingValuePreserved = [string]::Equals($userAgent, $ExpectedUserAgent, [System.StringComparison]::Ordinal)
    $defaultsAdded = $logCleanupEnabled -ieq "true" -and $retentionDays -eq "15" -and $intervalHours -eq "24"
    $missing = @()
    if (-not $existingValuePreserved) {
        $missing = @($missing) + @("ai.user-agent=$ExpectedUserAgent")
    }
    if ($logCleanupEnabled -ine "true") {
        $missing = @($missing) + @("log-cleanup.enabled=true")
    }
    if ($retentionDays -ne "15") {
        $missing = @($missing) + @("log-cleanup.retention-days=15")
    }
    if ($intervalHours -ne "24") {
        $missing = @($missing) + @("log-cleanup.interval-hours=24")
    }

    return [ordered]@{
        ok = ($missing.Count -eq 0)
        existingValuePreserved = $existingValuePreserved
        defaultsAdded = $defaultsAdded
        values = [ordered]@{
            aiUserAgent = $userAgent
            logCleanupEnabled = $logCleanupEnabled
            logCleanupRetentionDays = $retentionDays
            logCleanupIntervalHours = $intervalHours
        }
        missing = $missing
    }
}

function Set-LmCoreConfig {
    param(
        [string]$ConfigPath,
        [string]$ServerId,
        [string]$DatabaseName,
        [object]$Client,
        [object]$RedisClient = $null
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
    $content = Set-RedisBlock -Content $content -Client $RedisClient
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

    $playerName = [string]$Cell.botPlayer
    $playerUuid = if ($Cell.PSObject.Properties["botUuid"] -and -not [string]::IsNullOrWhiteSpace([string]$Cell.botUuid)) {
        [string]$Cell.botUuid
    } else {
        Get-OfflinePlayerUuid -PlayerName $playerName
    }
    $entries = @($entries | Where-Object {
        ([string]$_.uuid) -ine $playerUuid -and ([string]$_.name) -ine $playerName
    }) + @([ordered]@{
        uuid = $playerUuid
        name = $playerName
        level = 4
        bypassesPlayerLimit = $false
    })

    $dir = Split-Path -Parent $OpsPath
    if (-not (Test-Path -LiteralPath $dir)) {
        New-Item -ItemType Directory -Path $dir -Force | Out-Null
    }
    $jsonEntries = ConvertTo-Json -InputObject @($entries) -Depth 5
    [System.IO.File]::WriteAllText($OpsPath, $jsonEntries, [System.Text.UTF8Encoding]::new($false))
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
        recentMessages = @(Select-DiagnosticRecentMessages -Messages $messages)
        missing = $missing
        forbidden = $forbidden
    }
}

function Get-LMMasterLootEvidence {
    param(
        [string]$DatabaseName,
        [string]$PlayerUuid,
        [string]$LootBoxId
    )

    $database = Quote-MySqlIdentifier $DatabaseName
    $uuid = $PlayerUuid.Replace("'", "''")
    $lootBox = $LootBoxId.Replace("'", "''")
    $sql = @"
SELECT player_uuid, lootbox_id, luck_value, draw_count
FROM $database.lmml_player_state
WHERE player_uuid = '$uuid' AND lootbox_id = '$lootBox';
"@
    $lines = @(Invoke-MySqlQueryLines -Statement $sql)
    $records = @($lines | ForEach-Object {
        $parts = @([string]$_ -split "`t")
        [ordered]@{
            playerUuid = if ($parts.Count -gt 0) { $parts[0] } else { "" }
            lootBoxId = if ($parts.Count -gt 1) { $parts[1] } else { "" }
            luckValue = if ($parts.Count -gt 2 -and $parts[2] -match '^-?\d+$') { [int]$parts[2] } else { $null }
            drawCount = if ($parts.Count -gt 3 -and $parts[3] -match '^-?\d+$') { [int]$parts[3] } else { $null }
            raw = [string]$_
        }
    })
    return [ordered]@{
        lines = $lines
        records = $records
    }
}

function Wait-LMMasterLootDrawCount {
    param(
        [string]$DatabaseName,
        [string]$PlayerUuid,
        [string]$LootBoxId,
        [int]$ExpectedDrawCount,
        [int]$TimeoutSec = 20
    )

    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    $last = $null
    while ((Get-Date) -lt $deadline) {
        $last = Get-LMMasterLootEvidence -DatabaseName $DatabaseName -PlayerUuid $PlayerUuid -LootBoxId $LootBoxId
        foreach ($record in @($last.records)) {
            if ($record.drawCount -eq $ExpectedDrawCount) {
                return [ordered]@{
                    ok = $true
                    expectedDrawCount = $ExpectedDrawCount
                    evidence = $last
                }
            }
        }
        Start-Sleep -Seconds 2
    }
    return [ordered]@{
        ok = $false
        expectedDrawCount = $ExpectedDrawCount
        evidence = $last
    }
}

function Invoke-LMMasterLootSmoke {
    param(
        [object]$Cell,
        [string]$DatabaseName
    )

    if ([string]::IsNullOrWhiteSpace($DatabaseName)) {
        throw "LMMasterLoot smoke requires a diagnostic database."
    }
    if ([string]::IsNullOrWhiteSpace($LMMasterLootLootBoxId)) {
        throw "LMMasterLoot loot box id is required."
    }
    if ($LMMasterLootExpectedDrawCount -lt 1) {
        throw "LMMasterLoot expected draw count must be positive."
    }

    $player = [string]$Cell.botPlayer
    $playerUuid = Get-OfflinePlayerUuid -PlayerName $player
    $lootBox = [string]$LMMasterLootLootBoxId
    $expected = [int]$LMMasterLootExpectedDrawCount

    $list = Invoke-DiagnosticCommand -Cell $Cell -Command "lmml list" `
        -RequiredContains @() `
        -ForbiddenContains @("Unknown command", "An internal error")
    $statusBefore = Invoke-DiagnosticCommand -Cell $Cell -Command "lmcore playerstate status $player" `
        -RequiredContains @("LMMasterLoot/masterloot-player-state") `
        -ForbiddenContains @("local=FAILED")
    $reset = Invoke-DiagnosticCommand -Cell $Cell -Command "lmml count $player $lootBox reset" `
        -RequiredContains @("-> 0") `
        -ForbiddenContains @("failed", "not ready")
    $add = Invoke-DiagnosticCommand -Cell $Cell -Command "lmml count $player $lootBox add $expected" `
        -RequiredContains @("-> $expected") `
        -ForbiddenContains @("failed", "not ready")
    $readback = Invoke-DiagnosticCommand -Cell $Cell -Command "lmml count $player $lootBox add 0" `
        -RequiredContains @("-> $expected") `
        -ForbiddenContains @("failed", "not ready")
    $statusAfter = Invoke-DiagnosticCommand -Cell $Cell -Command "lmcore playerstate status $player" `
        -RequiredContains @("LMMasterLoot/masterloot-player-state", "local=READY") `
        -ForbiddenContains @("local=FAILED")

    $evidence = Wait-LMMasterLootDrawCount `
        -DatabaseName $DatabaseName `
        -PlayerUuid $playerUuid `
        -LootBoxId $lootBox `
        -ExpectedDrawCount $expected

    return [ordered]@{
        ok = ($list.ok -and $statusBefore.ok -and $reset.ok -and $add.ok -and $readback.ok -and $statusAfter.ok -and $evidence.ok)
        player = $player
        playerUuid = $playerUuid
        lootBoxId = $lootBox
        expectedDrawCount = $expected
        commands = @($list, $statusBefore, $reset, $add, $readback, $statusAfter)
        databaseEvidence = $evidence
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
    $invokeScript = Resolve-TestCellInvokeScript -ConfigPath $CellConfigPath -Root $BlackBoxProRoot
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
    $mysqlClient = if ($UseDevStackConfig) {
        Initialize-DevStackDatabaseConfig
    } else {
        Read-MySqlClientConfig -Path $MySqlClientConfigPath
    }
    if ($UseDevStackConfig) {
        $redisClient = Initialize-DevStackRedisConfig
    }
    $diagnosticDatabaseName = "lmcore_v2_schema_smoke_" + [DateTime]::UtcNow.ToString("yyyyMMddHHmmssfff")
    Invoke-SchemaSmokeDatabase -DatabaseName $diagnosticDatabaseName | Out-Null
    Ensure-DiagnosticCoordinatorTables -DatabaseName $diagnosticDatabaseName
    Grant-DiagnosticDatabaseAccess -DatabaseName $diagnosticDatabaseName -Client $mysqlClient

    $stopBefore = Invoke-ExternalJson -ScriptPath $invokeScript -Arguments @("-Mode", "stop", "-CellId", $CellId, "-ConfigPath", $CellConfigPath) -TimeoutSec 120
    $Result.steps.stopBefore = $stopBefore.json

    $pluginDir = Join-Path $cell.serverDir "plugins"
    $jarTarget = Join-Path $pluginDir "LmCore.jar"
    $configTarget = Join-Path $pluginDir "LmCore/config.yml"
    $opsTarget = Join-Path $cell.serverDir "ops.json"
    Save-AndRemovePluginVariants -PluginDir $pluginDir -Patterns @("LmCore*.jar", "lm-core*.jar")
    if (-not (Test-FileSnapshotExists -Path $jarTarget)) {
        Save-FileSnapshot -Path $jarTarget
    }
    Save-FileSnapshot -Path $configTarget
    Save-FileSnapshot -Path $opsTarget
    if (-not (Test-Path -LiteralPath $pluginDir)) {
        New-Item -ItemType Directory -Path $pluginDir -Force | Out-Null
    }
    $Result.details.extraPluginDataDirSnapshots = @(Save-ExtraPluginDataDirs -PluginDir $pluginDir)
    $Result.details.extraPluginDeployment = @(Install-ExtraPluginJars -PluginDir $pluginDir)
    if ($SeedNeigeItemsDefaultData) {
        $Result.details.neigeItemsDefaultDataSeed = Seed-NeigeItemsDefaultData -PluginDir $pluginDir
    }
    Copy-Item -LiteralPath $CoreJar -Destination $jarTarget -Force
    Set-LmCoreConfig -ConfigPath $configTarget -ServerId $CellId -DatabaseName $diagnosticDatabaseName -Client $mysqlClient -RedisClient $redisClient
    $configDefaultsFixture = $null
    if ($shouldRunConfigDefaultsSmoke) {
        $configDefaultsFixture = Set-ConfigDefaultsSmokeFixture -ConfigPath $configTarget
        $Result.steps.configDefaultsSmoke = [ordered]@{
            fixture = $configDefaultsFixture
            startup = $null
            reloadCommand = $null
            afterReload = $null
        }
    }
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

    if ($shouldRunConfigDefaultsSmoke) {
        $startupConfigSmoke = Test-ConfigDefaultsSmokeConfig -ConfigPath $configTarget -ExpectedUserAgent $configDefaultsFixture.expectedUserAgent
        $Result.steps.configDefaultsSmoke.startup = $startupConfigSmoke
        if (-not $startupConfigSmoke.ok) {
            throw "LmCore config defaults startup smoke failed."
        }
    }

    $status = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore status" `
        -RequiredContains @("enabled, channel=$BarrierChannel", "shared-secret=configured", "none") `
        -ForbiddenContains @("PROXY_BARRIER_DISABLED", "PROXY_BARRIER_SECRET_INVALID", "PROXY_BARRIER_NOT_ACTIVE", "SQL_TIMEOUT_DISABLED", "WORKER_QUEUE_NEAR_FULL", "OPEN_TRANSFER_OLDEST_MS")
    $schema = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore playerstate schema" `
        -RequiredContains @("result=OK", "lmcore_player_state_session", "lmcore_player_state_revision", "lmcore_player_state_transfer") `
        -ForbiddenContains @("result=INVALID", "missing")
    $playerStateSelftest = $null
    if ($shouldRunPlayerStateSmoke) {
        $playerStateSelftest = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore playerstate selftest $($cell.botPlayer)" `
            -RequiredContains @("PlayerState selftest PASS", "state-key=lmcore-selftest", "ensure=READY", "save=SUCCESS", "flush=true", "release=true", "persisted=true", "cleanup=true") `
            -ForbiddenContains @("PlayerState selftest FAIL")
    }
    $runtime = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore runtime eval $($cell.botPlayer) {formula:100+20}" `
        -RequiredContains @("original={formula:100+20}", "value=120")
    $runtimeSelftest = $null
    if ($shouldRunRuntimeSmoke) {
        $runtimeSelftest = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore runtime selftest $($cell.botPlayer)" `
            -RequiredContains @("Runtime selftest PASS", "expression=true", "value=120", "rule=true", "action.validate=true", "cost.validate=true", "reward.validate=true", "execution.validate=true", "execution.execute=true", "unsupported-blocked=true", "side-effects=message-only") `
            -ForbiddenContains @("Runtime selftest FAIL")
    }
    $placeholder = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore runtime eval $($cell.botPlayer) {papi:%lmcore_server_id%}" `
        -RequiredContains @("original={papi:%lmcore_server_id%}", "value=$CellId")
    $redis = $null
    if ($shouldRunRedisSelftest) {
        $redis = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore redis selftest lmcore.selftest.diagnostics" `
            -RequiredContains @("Redis selftest PASS", "topic=lmcore.selftest.diagnostics", "received=true") `
            -ForbiddenContains @("Redis selftest FAIL")
    }
    $economy = $null
    if ($shouldRunEconomySmoke) {
        $economyRequired = @("Economy selftest PASS", "currency=vault", "currency=player_points", "currency=player_currency:money, provider=player_currency, type=money, available=true")
        if ($shouldExpectVaultPresent) {
            $economyRequired = @($economyRequired) + @("currency=vault, provider=vault, type=, available=true")
        }
        if ($shouldExpectPlayerPointsPresent) {
            $economyRequired = @($economyRequired) + @("currency=player_points, provider=player_points, type=, available=true")
        }
        $economy = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore economy selftest $($cell.botPlayer) vault player_points player_currency:money" `
            -RequiredContains $economyRequired `
            -ForbiddenContains @("Economy selftest FAIL")
    }
    $chat = $null
    if ($shouldRunChatSmoke) {
        $chat = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore chat selftest $($cell.botPlayer) lmcore-chat-fallback-diagnostics" `
            -RequiredContains @("Chat selftest PASS", "bukkit-fallback=true", "captured=true", "type=PUBLIC", "message=lmcore-chat-fallback-diagnostics") `
            -ForbiddenContains @("Chat selftest FAIL")
    }
    $playerChat = $null
    if ($shouldRunPlayerChatPresentSmoke) {
        $playerChat = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore chat playerchat-selftest $($cell.botPlayer) lmcore-playerchat-present-diagnostics" `
            -RequiredContains @("PlayerChat selftest PASS", "PlayerChat=available", "player-chat-enabled=true", "channel=true", "type=CHANNEL", "tell=true", "type=TELL", "message=lmcore-playerchat-present-diagnostics") `
            -ForbiddenContains @("PlayerChat selftest FAIL")
    }
    $itemSelftest = $null
    $itemMythicMobs = $null
    $itemNeigeItems = $null
    $itemNeigeItemsGive = $null
    if ($shouldRunItemServiceSmoke) {
        $itemSelftest = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore item selftest $($cell.botPlayer) DIAMOND" `
            -RequiredContains @("Item selftest PASS", "material=", "emptySlot=", "head=", "player=$($cell.botPlayer)") `
            -ForbiddenContains @("Item selftest FAIL")
        $mythicRequired = @(Get-ExpectedItemResolveContains -ProviderName "MythicMobs" -ProviderKey "mm" -State $ExpectMythicMobsItemState -Expression $MythicMobsProbeExpression)
        $itemMythicMobs = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore item resolve $($cell.botPlayer) $MythicMobsProbeExpression" `
            -RequiredContains $mythicRequired `
            -ForbiddenContains @("Item selftest FAIL")
        $neigeRequired = @(Get-ExpectedItemResolveContains -ProviderName "NeigeItems" -ProviderKey "ni" -State $ExpectNeigeItemsItemState -Expression $NeigeItemsProbeExpression -ExpectedItemId $NeigeItemsExpectedItemId)
        $itemNeigeItems = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore item resolve $($cell.botPlayer) $NeigeItemsProbeExpression" `
            -RequiredContains $neigeRequired `
            -ForbiddenContains @("Item selftest FAIL")
        if ($shouldRunNeigeItemsItemGiveSmoke) {
            $neigeGiveRequired = @(Get-ExpectedItemGiveContains -ProviderKey "ni" -ExpectedItemId $NeigeItemsExpectedItemId -PlayerName $cell.botPlayer -Expression $NeigeItemsProbeExpression)
            $itemNeigeItemsGive = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore item give-selftest $($cell.botPlayer) $NeigeItemsProbeExpression" `
                -RequiredContains $neigeGiveRequired `
                -ForbiddenContains @(
                    "Item give selftest FAIL",
                    "物品发放失败",
                    "NeigeItems plugin is missing or disabled",
                    "NeigeItems item API incompatible",
                    "NeigeItems item not found",
                    "Unknown command",
                    "An internal error"
                )
        }
    }
    $reload = $null
    if ($shouldRunConfigDefaultsSmoke) {
        $reload = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore reload" `
            -RequiredContains @("log-cleanup: enabled, retention-days=15, interval-hours=24")
        $Result.steps.configDefaultsSmoke.reloadCommand = $reload

        $afterReloadConfigSmoke = Test-ConfigDefaultsSmokeConfig -ConfigPath $configTarget -ExpectedUserAgent $configDefaultsFixture.expectedUserAgent
        $Result.steps.configDefaultsSmoke.afterReload = $afterReloadConfigSmoke
        if (-not $afterReloadConfigSmoke.ok) {
            throw "LmCore config defaults reload smoke failed."
        }
    }
    $lmMasterLoot = $null
    if ($shouldRunLMMasterLootSmoke) {
        $lmMasterLoot = Invoke-LMMasterLootSmoke -Cell $cell -DatabaseName $diagnosticDatabaseName
        $Result.steps.lmMasterLootSmoke = $lmMasterLoot
    }
    $deps = Invoke-DiagnosticCommand -Cell $cell -Command "lmcore deps" `
        -RequiredContains @("Runtime compatibility", "bytecode-target=Java 8", "strategy=single-jar dual-version")
    $commandResults = @($status, $schema, $runtime, $placeholder)
    if ($shouldRunPlayerStateSmoke) {
        $commandResults = @($commandResults) + @($playerStateSelftest)
    }
    if ($shouldRunRedisSelftest) {
        $commandResults = @($commandResults) + @($redis)
    }
    if ($shouldRunRuntimeSmoke) {
        $commandResults = @($commandResults) + @($runtimeSelftest)
    }
    if ($shouldRunEconomySmoke) {
        $commandResults = @($commandResults) + @($economy)
    }
    if ($shouldRunChatSmoke) {
        $commandResults = @($commandResults) + @($chat)
    }
    if ($shouldRunPlayerChatPresentSmoke) {
        $commandResults = @($commandResults) + @($playerChat)
    }
    if ($shouldRunItemServiceSmoke) {
        $commandResults = @($commandResults) + @($itemSelftest, $itemMythicMobs, $itemNeigeItems)
        if ($shouldRunNeigeItemsItemGiveSmoke) {
            $commandResults = @($commandResults) + @($itemNeigeItemsGive)
        }
    }
    if ($shouldRunConfigDefaultsSmoke) {
        $commandResults = @($commandResults) + @($reload)
    }
    if ($shouldRunLMMasterLootSmoke -and $lmMasterLoot) {
        $commandResults = @($commandResults) + @($lmMasterLoot.commands)
    }
    $Result.steps.commands = @($commandResults) + @($deps)
    if (-not $status.ok) {
        throw "lmcore status diagnostics failed."
    }
    if (-not $schema.ok) {
        throw "lmcore playerstate schema diagnostics failed."
    }
    if ($shouldRunPlayerStateSmoke -and -not $playerStateSelftest.ok) {
        throw "lmcore PlayerState selftest diagnostics failed."
    }
    if (-not $runtime.ok) {
        throw "lmcore runtime eval diagnostics failed."
    }
    if ($shouldRunRuntimeSmoke -and -not $runtimeSelftest.ok) {
        throw "lmcore runtime selftest diagnostics failed."
    }
    if (-not $placeholder.ok) {
        throw "lmcore PlaceholderAPI diagnostics failed."
    }
    if ($shouldRunRedisSelftest -and -not $redis.ok) {
        throw "lmcore Redis selftest diagnostics failed."
    }
    if ($shouldRunEconomySmoke -and -not $economy.ok) {
        throw "lmcore economy diagnostics failed."
    }
    if ($shouldRunChatSmoke -and -not $chat.ok) {
        throw "lmcore chat diagnostics failed."
    }
    if ($shouldRunPlayerChatPresentSmoke -and -not $playerChat.ok) {
        throw "lmcore PlayerChat present diagnostics failed."
    }
    if ($shouldRunItemServiceSmoke -and (-not $itemSelftest.ok -or -not $itemMythicMobs.ok -or -not $itemNeigeItems.ok)) {
        throw "lmcore ItemService diagnostics failed."
    }
    if ($shouldRunNeigeItemsItemGiveSmoke -and (-not $itemNeigeItemsGive -or -not $itemNeigeItemsGive.ok)) {
        throw "lmcore NeigeItems item give diagnostics failed."
    }
    if ($shouldRunConfigDefaultsSmoke -and -not $reload.ok) {
        throw "lmcore config defaults reload diagnostics failed."
    }
    if ($shouldRunLMMasterLootSmoke -and (-not $lmMasterLoot -or -not $lmMasterLoot.ok)) {
        throw "LMMasterLoot PlayerState diagnostics failed."
    }
    if (-not $deps.ok) {
        throw "lmcore deps diagnostics failed."
    }
    $Result.ok = $true
} catch {
    Add-DiagError $_.Exception.Message
    $Result.ok = $false
    if (-not $Json) {
        Write-Error $_.Exception.Message
    }
} finally {
    if ([string]::IsNullOrWhiteSpace($invokeScript)) {
        $invokeScript = Resolve-TestCellInvokeScript -ConfigPath $CellConfigPath -Root $BlackBoxProRoot
    }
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
        if (-not [string]::IsNullOrWhiteSpace($tempMySqlClientConfigPath) -and (Test-Path -LiteralPath $tempMySqlClientConfigPath)) {
            Remove-Item -LiteralPath $tempMySqlClientConfigPath -Force
            $Result.cleanup.tempMySqlClientConfigRemoved = $true
        } elseif (-not [string]::IsNullOrWhiteSpace($tempMySqlClientConfigPath)) {
            $Result.cleanup.tempMySqlClientConfigRemoved = $true
        }
    } catch {
        $Result.cleanup.tempMySqlClientConfigRemoved = $false
        Add-DiagError ("Failed to remove temporary MySQL client config: " + $_.Exception.Message)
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
