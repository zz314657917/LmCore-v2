[CmdletBinding()]
param(
    [ValidateSet('before-transfer', 'after-transfer')]
    [string]$Phase,
    [string]$PlayerName,
    [string]$SourceCellId,
    [int]$SourcePluginHttpPort,
    [int]$SourceModHttpPort,
    [string]$TargetCellId,
    [int]$TargetPluginHttpPort,
    [int]$TargetModHttpPort,
    [string]$EntryId = 'diamond_sword'
)

$ErrorActionPreference = 'Stop'
$OutputEncoding = [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)

$result = [ordered]@{
    ok = $false
    phase = $Phase
    playerName = $PlayerName
    sourceCellId = $SourceCellId
    targetCellId = $TargetCellId
    steps = New-Object System.Collections.Generic.List[object]
    errors = New-Object System.Collections.Generic.List[string]
}

function Add-Error {
    param([string]$Message)
    $result.errors.Add($Message) | Out-Null
}

function Add-Step {
    param(
        [string]$Name,
        [object]$Data = $null
    )

    $result.steps.Add([pscustomobject]@{
        name = $Name
        data = $Data
    }) | Out-Null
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

function Invoke-JsonRequest {
    param(
        [string]$Uri,
        [string]$Method = 'GET',
        [object]$Body = $null,
        [int]$TimeoutSec = 30
    )

    if ($null -eq $Body) {
        return Invoke-RestMethod -Uri $Uri -Method $Method -UseBasicParsing -TimeoutSec $TimeoutSec
    }

    $jsonBody = if ($Body -is [string]) { $Body } else { $Body | ConvertTo-Json -Compress -Depth 20 }
    return Invoke-RestMethod -Uri $Uri -Method $Method -UseBasicParsing -TimeoutSec $TimeoutSec -ContentType 'application/json; charset=utf-8' -Body $jsonBody
}

function Invoke-PluginAction {
    param(
        [int]$PluginHttpPort,
        [string]$Action,
        [hashtable]$Params = @{},
        [string]$Target = $PlayerName,
        [int]$TimeoutSec = 30,
        [string]$Id = ''
    )

    if ([string]::IsNullOrWhiteSpace($Id)) {
        $Id = "psv2-lmwiki-$Phase-$Action-$([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds())"
    }

    return Invoke-JsonRequest -Uri "http://127.0.0.1:$PluginHttpPort/execute" -Method POST -TimeoutSec $TimeoutSec -Body @{
        id = $Id
        action = $Action
        params = $Params
        target = $Target
    }
}

function Get-PlainMessages {
    param([object]$ChatResponse)

    $messages = New-Object System.Collections.Generic.List[string]
    if ($null -eq $ChatResponse -or $null -eq $ChatResponse.data -or $null -eq $ChatResponse.data.messages) {
        return @()
    }

    foreach ($message in @($ChatResponse.data.messages)) {
        if ($null -eq $message) {
            continue
        }
        if ($message -is [string]) {
            $messages.Add([string]$message) | Out-Null
            continue
        }
        if ($message.PSObject.Properties['plain']) {
            $messages.Add([string]$message.plain) | Out-Null
            continue
        }
        if ($message.PSObject.Properties['text']) {
            $messages.Add([string]$message.text) | Out-Null
            continue
        }
        $messages.Add(($message | ConvertTo-Json -Compress -Depth 12)) | Out-Null
    }

    return @($messages)
}

function Test-ContainsAll {
    param(
        [string]$Text,
        [string[]]$RequiredContains
    )

    $missing = @($RequiredContains | Where-Object {
        $Text.IndexOf($_, [System.StringComparison]::OrdinalIgnoreCase) -lt 0
    })
    return [pscustomobject]@{
        ok = $missing.Count -eq 0
        missing = $missing
    }
}

function Wait-ChatContains {
    param(
        [int]$PluginHttpPort,
        [long]$Since,
        [string[]]$RequiredContains,
        [int]$TimeoutSec = 20
    )

    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    $lastJoined = ''
    $lastMissing = @($RequiredContains)
    while ((Get-Date) -lt $deadline) {
        $chat = Invoke-PluginAction -PluginHttpPort $PluginHttpPort -Action 'query_chat_history' -Params @{
            count = 160
            since = $Since
        } -TimeoutSec 20

        Assert-True ($chat.status -eq 'success') "query_chat_history failed: $($chat.message)"
        $messages = @(Get-PlainMessages -ChatResponse $chat)
        $lastJoined = [string]::Join("`n", $messages)
        $contains = Test-ContainsAll -Text $lastJoined -RequiredContains $RequiredContains
        $lastMissing = @($contains.missing)
        if ($contains.ok) {
            return [pscustomobject]@{
                messages = $messages
                joined = $lastJoined
                requiredContains = $RequiredContains
            }
        }
        Start-Sleep -Seconds 1
    }

    throw "Chat output missing required text: $($lastMissing -join ', '); messages=$lastJoined"
}

function Invoke-CommandAndWait {
    param(
        [int]$PluginHttpPort,
        [string]$Command,
        [string[]]$RequiredContains,
        [int]$TimeoutSec = 20
    )

    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    $lastError = $null
    do {
        $since = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        $sent = Invoke-PluginAction -PluginHttpPort $PluginHttpPort -Action 'chat_command' -Params @{
            command = $Command
        } -TimeoutSec 20 -Id "psv2-lmwiki-command-$($Command -replace '[^A-Za-z0-9]+', '-')-$([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds())"

        if ($sent.status -ne 'success') {
            $lastError = "Command failed: /$Command - $($sent.message)"
            Start-Sleep -Seconds 1
            continue
        }

        try {
            $remaining = [Math]::Max(2, [int][Math]::Ceiling(($deadline - (Get-Date)).TotalSeconds))
            $chat = Wait-ChatContains -PluginHttpPort $PluginHttpPort -Since $since -RequiredContains $RequiredContains -TimeoutSec ([Math]::Min(8, $remaining))
            Add-Step -Name "command:$Command" -Data @{
                requiredContains = $RequiredContains
                matched = $true
                messageCount = @($chat.messages).Count
            }
            return $chat
        } catch {
            $lastError = $_.Exception.Message
            Start-Sleep -Seconds 1
        }
    } while ((Get-Date) -lt $deadline)

    throw "Command output did not satisfy assertions before timeout: /$Command; $lastError"
}

function Verify-LmCoreDiagnostics {
    param(
        [int]$PluginHttpPort,
        [string]$CellId
    )

    $status = Invoke-CommandAndWait -PluginHttpPort $PluginHttpPort -Command 'lmcore status' -RequiredContains @(
        'registered-handles=1',
        'ready=1'
    ) -TimeoutSec 25

    $playerState = Invoke-CommandAndWait -PluginHttpPort $PluginHttpPort -Command "lmcore playerstate status $PlayerName" -RequiredContains @(
        'LmWiki/lmwiki-player-state',
        'local=READY',
        'dirty=false'
    ) -TimeoutSec 25

    Add-Step -Name "lmcore-diagnostics:$CellId" -Data @{
        statusMatched = $true
        statusMessageCount = @($status.messages).Count
        playerStateMatched = $true
        playerStateMessageCount = @($playerState.messages).Count
    }
}

function Verify-LmWikiProgress {
    param(
        [int]$PluginHttpPort,
        [string]$CellId,
        [string[]]$RequiredContains
    )

    $progress = Invoke-CommandAndWait -PluginHttpPort $PluginHttpPort -Command "lmwiki progress $PlayerName $EntryId" -RequiredContains $RequiredContains -TimeoutSec 25
    Add-Step -Name "lmwiki-progress:$CellId" -Data @{
        matched = $true
        messageCount = @($progress.messages).Count
    }
}

function Trigger-LmWikiPickupUnlock {
    param([int]$PluginHttpPort)

    Invoke-PluginAction -PluginHttpPort $PluginHttpPort -Action 'close_screen' -Params @{} -TimeoutSec 20 | Out-Null
    Invoke-PluginAction -PluginHttpPort $PluginHttpPort -Action 'chat_command' -Params @{
        command = 'kill @e[type=Item,r=4]'
    } -TimeoutSec 20 | Out-Null
    Invoke-PluginAction -PluginHttpPort $PluginHttpPort -Action 'chat_command' -Params @{
        command = "clear $PlayerName minecraft:diamond_sword 0 64"
    } -TimeoutSec 20 | Out-Null
    Start-Sleep -Seconds 1

    $summon = Invoke-PluginAction -PluginHttpPort $PluginHttpPort -Action 'chat_command' -Params @{
        command = 'summon Item ~ ~1 ~ {Item:{id:"minecraft:diamond_sword",Count:1b},PickupDelay:0s,Age:0s}'
    } -TimeoutSec 20
    Assert-True ($summon.status -eq 'success') "Failed to summon diamond_sword item: $($summon.message)"
    Start-Sleep -Seconds 3

    Add-Step -Name 'lmwiki-pickup-unlock' -Data @{
        entryId = $EntryId
    }
}

function Verify-TransferCommitted {
    param([int]$PluginHttpPort)

    $transfer = Invoke-CommandAndWait -PluginHttpPort $PluginHttpPort -Command "lmcore playerstate transfers $PlayerName 5" -RequiredContains @(
        'LmWiki',
        'lmwiki-player-state',
        "source=$SourceCellId",
        "target=$TargetCellId",
        'state=COMMITTED'
    ) -TimeoutSec 25

    Add-Step -Name 'lmcore-transfer-committed' -Data @{
        matched = $true
        messageCount = @($transfer.messages).Count
    }
}

try {
    Assert-True (-not [string]::IsNullOrWhiteSpace($PlayerName)) 'PlayerName is required.'

    if ($Phase -eq 'before-transfer') {
        Verify-LmCoreDiagnostics -PluginHttpPort $SourcePluginHttpPort -CellId $SourceCellId
        Verify-LmWikiProgress -PluginHttpPort $SourcePluginHttpPort -CellId $SourceCellId -RequiredContains @($EntryId, '0/1')
        Trigger-LmWikiPickupUnlock -PluginHttpPort $SourcePluginHttpPort
        Verify-LmWikiProgress -PluginHttpPort $SourcePluginHttpPort -CellId $SourceCellId -RequiredContains @($EntryId, '1/1')
        Verify-LmCoreDiagnostics -PluginHttpPort $SourcePluginHttpPort -CellId $SourceCellId
    } elseif ($Phase -eq 'after-transfer') {
        Verify-LmWikiProgress -PluginHttpPort $TargetPluginHttpPort -CellId $TargetCellId -RequiredContains @($EntryId, '1/1')
        Verify-LmCoreDiagnostics -PluginHttpPort $TargetPluginHttpPort -CellId $TargetCellId
        Verify-TransferCommitted -PluginHttpPort $TargetPluginHttpPort
    } else {
        throw "Unsupported phase: $Phase"
    }

    $result.ok = $true
} catch {
    Add-Error $_.Exception.Message
    $result.ok = $false
}

$result | ConvertTo-Json -Depth 16
if (-not $result.ok) {
    exit 1
}
