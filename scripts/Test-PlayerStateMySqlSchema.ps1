[CmdletBinding()]
param(
    [string]$ClientConfigPath = "F:/services/MariaDB/client-root.ini",
    [string]$MySqlExe = "",
    [string]$JdbcDriverJar = "",
    [string]$Maven = "mvn",
    [string]$JavaExe = "java",
    [string]$JavacExe = "javac",
    [string]$DatabaseName = "",
    [switch]$SkipCompile,
    [switch]$KeepDatabase,
    [switch]$Json
)

$ErrorActionPreference = "Stop"
$OutputEncoding = [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)

$RepoRoot = Split-Path -Parent $PSScriptRoot
$TargetClasses = Join-Path $RepoRoot "target/classes"
$Result = [ordered]@{
    ok = $false
    database = $null
    migratedPrimaryKey = $null
    duplicateTransferIdAcrossStates = $null
    cleanup = [ordered]@{
        databaseDropped = $null
        tempRemoved = $null
    }
    details = [ordered]@{}
    errors = @()
}

function Write-SmokeHost {
    param([string]$Message)
    if (-not $Json) {
        Write-Host $Message
    }
}

function Add-ErrorMessage {
    param([string]$Message)
    $Result.errors = @($Result.errors) + @($Message)
}

function Complete-Result {
    if ($Json) {
        $Result | ConvertTo-Json -Depth 10
    }
}

function Resolve-MySqlExe {
    if (-not [string]::IsNullOrWhiteSpace($MySqlExe)) {
        return [System.IO.Path]::GetFullPath($MySqlExe)
    }
    $repoCandidate = "F:/services/MariaDB/server/mariadb-10.11.16-winx64/bin/mysql.exe"
    if (Test-Path -LiteralPath $repoCandidate) {
        return $repoCandidate
    }
    $command = Get-Command mysql -ErrorAction SilentlyContinue
    if ($command) {
        return $command.Source
    }
    throw "mysql.exe not found. Pass -MySqlExe explicitly."
}

function Resolve-JdbcDriverJar {
    if (-not [string]::IsNullOrWhiteSpace($JdbcDriverJar)) {
        return [System.IO.Path]::GetFullPath($JdbcDriverJar)
    }
    $candidates = @(
        "$env:USERPROFILE/.m2/repository/com/mysql/mysql-connector-j/8.0.33/mysql-connector-j-8.0.33.jar",
        "$env:USERPROFILE/.m2/repository/mysql/mysql-connector-java/5.1.49/mysql-connector-java-5.1.49.jar",
        "$env:USERPROFILE/.m2/repository/mysql/mysql-connector-java/5.1.45/mysql-connector-java-5.1.45.jar"
    )
    foreach ($candidate in $candidates) {
        if (Test-Path -LiteralPath $candidate) {
            return [System.IO.Path]::GetFullPath($candidate)
        }
    }
    throw "MySQL JDBC driver jar not found. Pass -JdbcDriverJar explicitly."
}

function Read-ClientConfig {
    if (-not (Test-Path -LiteralPath $ClientConfigPath)) {
        throw "MariaDB client config not found: $ClientConfigPath"
    }
    $values = @{
        host = "127.0.0.1"
        port = "3306"
        user = "root"
        password = ""
    }
    foreach ($line in [System.IO.File]::ReadAllLines($ClientConfigPath, [System.Text.UTF8Encoding]::new($false))) {
        $trimmed = $line.Trim()
        if ($trimmed.Length -eq 0 -or $trimmed.StartsWith("#") -or $trimmed.StartsWith(";") -or $trimmed.StartsWith("[")) {
            continue
        }
        if ($trimmed -match '^(host|port|user|password)\s*=\s*(.*)$') {
            $values[$matches[1]] = $matches[2].Trim().Trim('"').Trim("'")
        }
    }
    return $values
}

function Quote-MySqlIdentifier {
    param([string]$Name)
    return '`' + $Name.Replace('`', '``') + '`'
}

function Invoke-MySql {
    param([string]$Sql)
    $output = & $script:ResolvedMySqlExe "--defaults-extra-file=$ClientConfigPath" "--batch" "--raw" "--skip-column-names" "-e" $Sql 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "mysql command failed: $($output | Out-String)"
    }
    return ($output | Out-String).Trim()
}

function Ensure-CompiledClasses {
    $requiredClass = Join-Path $TargetClasses "cc/mcstory/lmcore/internal/playerstate/PlayerStateTransferIntentStore.class"
    if ($SkipCompile -and -not (Test-Path -LiteralPath $requiredClass)) {
        throw "target classes missing and -SkipCompile was set: $requiredClass"
    }
    if (-not (Test-Path -LiteralPath $requiredClass)) {
        Write-SmokeHost "[LmCore] Compiling main classes..."
        & $Maven -q -DskipTests compile
        if ($LASTEXITCODE -ne 0) {
            throw "mvn compile failed"
        }
    }
}

function New-HarnessSource {
    param([string]$Path)
    $source = @'
package cc.mcstory.lmcore.internal.playerstate;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

public final class PlayerStateMySqlSchemaHarness {
    public static void main(String[] args) throws Exception {
        String driver = args[0];
        String jdbcUrl = args[1];
        String user = args[2];
        String password = args[3];
        Class.forName(driver);
        try (Connection connection = DriverManager.getConnection(jdbcUrl, user, password);
             Statement statement = connection.createStatement()) {
            PlayerStateTransferIntentStore.ensureTable(statement);
            String primaryKey = primaryKey(connection);
            if (!"PLUGIN_KEY,STATE_KEY,TRANSFER_ID".equals(primaryKey)) {
                throw new IllegalStateException("Unexpected primary key: " + primaryKey);
            }
            String transferId = "00000000-0000-0000-0000-00000000ee01";
            UUID playerId = UUID.fromString("00000000-0000-0000-0000-000000000783");
            PlayerStateTransferIntentStore.create(connection, new PlayerStateTransferIntent(
                    "LmSkillView",
                    "skill-upgrade-levels",
                    transferId,
                    playerId,
                    "server-a",
                    "server-b",
                    PlayerStateTransferIntentStore.STATE_REQUESTED,
                    "token-a",
                    100L,
                    500L,
                    null,
                    null,
                    null
            ));
            PlayerStateTransferIntentStore.create(connection, new PlayerStateTransferIntent(
                    "LmSkillView",
                    "skill-title-levels",
                    transferId,
                    playerId,
                    "server-a",
                    "server-b",
                    PlayerStateTransferIntentStore.STATE_REQUESTED,
                    "token-b",
                    100L,
                    500L,
                    null,
                    null,
                    null
            ));
            System.out.println("primaryKey=" + primaryKey);
            System.out.println("rowsWithSameTransferId=" + countRows(statement, transferId));
        }
    }

    private static String primaryKey(Connection connection) throws Exception {
        Map<Short, String> columns = new TreeMap<Short, String>();
        try (ResultSet resultSet = connection.getMetaData().getPrimaryKeys(connection.getCatalog(), null, "lmcore_player_state_transfer")) {
            while (resultSet.next()) {
                columns.put(resultSet.getShort("KEY_SEQ"), resultSet.getString("COLUMN_NAME").toUpperCase());
            }
        }
        if (columns.isEmpty()) {
            try (ResultSet resultSet = connection.getMetaData().getPrimaryKeys(connection.getCatalog(), null, "LMCORE_PLAYER_STATE_TRANSFER")) {
                while (resultSet.next()) {
                    columns.put(resultSet.getShort("KEY_SEQ"), resultSet.getString("COLUMN_NAME").toUpperCase());
                }
            }
        }
        return String.join(",", columns.values());
    }

    private static int countRows(Statement statement, String transferId) throws Exception {
        try (ResultSet resultSet = statement.executeQuery("SELECT COUNT(*) FROM lmcore_player_state_transfer WHERE transfer_id = '" + transferId + "'")) {
            return resultSet.next() ? resultSet.getInt(1) : 0;
        }
    }
}
'@
    $dir = Split-Path -Parent $Path
    if (-not (Test-Path -LiteralPath $dir)) {
        New-Item -ItemType Directory -Path $dir -Force | Out-Null
    }
    [System.IO.File]::WriteAllText($Path, $source, [System.Text.UTF8Encoding]::new($false))
}

try {
    $script:ResolvedMySqlExe = Resolve-MySqlExe
    $resolvedDriver = Resolve-JdbcDriverJar
    $client = Read-ClientConfig
    if ([string]::IsNullOrWhiteSpace($DatabaseName)) {
        $DatabaseName = "lmcore_v2_schema_smoke_" + [DateTime]::UtcNow.ToString("yyyyMMddHHmmssfff")
    }
    if ($DatabaseName -notmatch '^lmcore_v2_schema_smoke_[A-Za-z0-9_]+$') {
        throw "Unsafe database name: $DatabaseName"
    }
    $Result.database = $DatabaseName
    $Result.details.mysqlExe = $script:ResolvedMySqlExe
    $Result.details.jdbcDriverJar = $resolvedDriver

    Ensure-CompiledClasses
    $quotedDb = Quote-MySqlIdentifier $DatabaseName
    Invoke-MySql "CREATE DATABASE $quotedDb CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci" | Out-Null
    Invoke-MySql @"
CREATE TABLE $quotedDb.lmcore_player_state_transfer (
  transfer_id VARCHAR(36) NOT NULL,
  player_uuid VARCHAR(36) NOT NULL,
  source_server_id VARCHAR(64) NOT NULL,
  target_server_id VARCHAR(64) NOT NULL,
  state VARCHAR(24) NOT NULL,
  fencing_token VARCHAR(64) NOT NULL,
  requested_at BIGINT NOT NULL,
  deadline_at BIGINT NOT NULL,
  prepared_at BIGINT,
  committed_at BIGINT,
  error_code VARCHAR(64),
  PRIMARY KEY (transfer_id)
) ENGINE=InnoDB
"@ | Out-Null

    $tempDir = Join-Path ([System.IO.Path]::GetTempPath()) ("lmcore-playerstate-mysql-schema-" + [Guid]::NewGuid().ToString("N"))
    $javaFile = Join-Path $tempDir "cc/mcstory/lmcore/internal/playerstate/PlayerStateMySqlSchemaHarness.java"
    New-HarnessSource -Path $javaFile
    $classpath = $TargetClasses + [System.IO.Path]::PathSeparator + $resolvedDriver
    & $JavacExe "-cp" $classpath "-d" $tempDir $javaFile
    if ($LASTEXITCODE -ne 0) {
        throw "javac harness compile failed"
    }

    $jdbcUrl = "jdbc:mysql://$($client.host):$($client.port)/${DatabaseName}?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC"
    $harnessOutput = & $JavaExe "-cp" ($tempDir + [System.IO.Path]::PathSeparator + $classpath) `
        "cc.mcstory.lmcore.internal.playerstate.PlayerStateMySqlSchemaHarness" `
        "com.mysql.cj.jdbc.Driver" $jdbcUrl $client.user $client.password 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "java harness failed: $($harnessOutput | Out-String)"
    }
    $text = ($harnessOutput | Out-String).Trim()
    $Result.details.harnessOutput = $text
    $Result.migratedPrimaryKey = $text.Contains("primaryKey=PLUGIN_KEY,STATE_KEY,TRANSFER_ID")
    $Result.duplicateTransferIdAcrossStates = $text.Contains("rowsWithSameTransferId=2")
    if (-not $Result.migratedPrimaryKey -or -not $Result.duplicateTransferIdAcrossStates) {
        throw "MySQL schema smoke did not observe expected migrated primary key and duplicate transfer rows: $text"
    }
    $Result.ok = $true
    Write-SmokeHost "Player-state MySQL schema smoke passed for $DatabaseName."
} catch {
    Add-ErrorMessage $_.Exception.Message
    $Result.ok = $false
    if (-not $Json) {
        Write-Error $_.Exception.Message
    }
} finally {
    if ($Result.database -and -not $KeepDatabase) {
        try {
            Invoke-MySql ("DROP DATABASE IF EXISTS " + (Quote-MySqlIdentifier $Result.database)) | Out-Null
            $Result.cleanup.databaseDropped = $true
        } catch {
            Add-ErrorMessage ("cleanup drop database failed: " + $_.Exception.Message)
            $Result.cleanup.databaseDropped = $false
        }
    } elseif ($Result.database) {
        $Result.cleanup.databaseDropped = $false
    }
    if ($tempDir -and (Test-Path -LiteralPath $tempDir)) {
        try {
            Remove-Item -LiteralPath $tempDir -Recurse -Force
            $Result.cleanup.tempRemoved = $true
        } catch {
            Add-ErrorMessage ("cleanup temp failed: " + $_.Exception.Message)
            $Result.cleanup.tempRemoved = $false
        }
    }
}

Complete-Result
if (-not $Result.ok) {
    exit 1
}
