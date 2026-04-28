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
    [string]$SkinId = 'test_hat_20260101_variant',
    [string]$VariantId = 'black',
    [string]$LootBoxId = 'test',
    [string]$RewardName = 'BC_LIMITED_REWARD'
)

$ErrorActionPreference = 'Stop'
$OutputEncoding = [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)

$result = [ordered]@{
    ok = $false
    phase = $Phase
    playerName = $PlayerName
    sourceCellId = $SourceCellId
    targetCellId = $TargetCellId
    skinId = $SkinId
    variantId = $VariantId
    lootBoxId = $LootBoxId
    rewardName = $RewardName
    steps = New-Object System.Collections.Generic.List[object]
    errors = New-Object System.Collections.Generic.List[string]
}

$TextEquippedCount = -join @([char]0x5DF2, [char]0x7A7F, [char]0x6234)
$TextEquippedPrefix = -join @([char]0x5DF2, [char]0x88C5, [char]0x5907)
$SkinNameMarker = '20260101'

function Add-Error {
    param([string]$Message)
    $safe = [regex]::Replace([string]$Message, '[^\x09\x0A\x0D\x20-\x7E]', '?')
    if ($safe.Length -gt 1000) {
        $safe = $safe.Substring(0, 1000) + '...'
    }
    $result.errors.Add($safe) | Out-Null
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
        $Id = "psv2-multihandle-$Phase-$Action-$([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds())"
    }

    return Invoke-JsonRequest -Uri "http://127.0.0.1:$PluginHttpPort/execute" -Method POST -TimeoutSec $TimeoutSec -Body @{
        id = $Id
        action = $Action
        params = $Params
        target = $Target
    }
}

function Invoke-ModAction {
    param(
        [int]$ModHttpPort,
        [string]$Action,
        [hashtable]$Params = @{},
        [int]$TimeoutSec = 30,
        [string]$Id = ''
    )

    if ([string]::IsNullOrWhiteSpace($Id)) {
        $Id = "psv2-multihandle-$Phase-mod-$Action-$([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds())"
    }

    return Invoke-JsonRequest -Uri "http://127.0.0.1:$ModHttpPort/execute" -Method POST -TimeoutSec $TimeoutSec -Body @{
        id = $Id
        action = $Action
        params = $Params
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
            count = 200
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
        Start-Sleep -Milliseconds 700
    }

    $safeMissing = @($lastMissing | ForEach-Object { [regex]::Replace([string]$_, '[^\x20-\x7E]', '?') })
    $safeExcerpt = [regex]::Replace($lastJoined, '[^\x09\x0A\x0D\x20-\x7E]', '?')
    if ($safeExcerpt.Length -gt 700) {
        $safeExcerpt = $safeExcerpt.Substring(0, 700) + '...'
    }
    throw "Chat output missing required text: $($safeMissing -join ', '); lastMessageLength=$($lastJoined.Length); excerpt=$safeExcerpt"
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
        } -TimeoutSec 20 -Id "psv2-multihandle-command-$($Command -replace '[^A-Za-z0-9]+', '-')-$([DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds())"

        if ($sent.status -ne 'success') {
            $lastError = "Command failed: /$Command - $($sent.message)"
            Start-Sleep -Milliseconds 700
            continue
        }

        try {
            $remaining = [Math]::Max(2, [int][Math]::Ceiling(($deadline - (Get-Date)).TotalSeconds))
            $chat = Wait-ChatContains -PluginHttpPort $PluginHttpPort -Since $since -RequiredContains $RequiredContains -TimeoutSec ([Math]::Min(10, $remaining))
            Add-Step -Name "command:$Command" -Data @{
                matched = $true
                messageCount = @($chat.messages).Count
            }
            return $chat
        } catch {
            $lastError = $_.Exception.Message
            Start-Sleep -Milliseconds 700
        }
    } while ((Get-Date) -lt $deadline)

    throw "Command output did not satisfy assertions before timeout: /$Command; $lastError"
}

function Wait-ModCondition {
    param(
        [scriptblock]$Condition,
        [int]$TimeoutSec = 20,
        [int]$IntervalMs = 700
    )

    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    $lastValue = $null
    while ((Get-Date) -lt $deadline) {
        $lastValue = & $Condition
        if ($lastValue) {
            return $lastValue
        }
        Start-Sleep -Milliseconds $IntervalMs
    }
    return $null
}

function Get-ContainerState {
    param([int]$ModHttpPort)
    $state = Invoke-ModAction -ModHttpPort $ModHttpPort -Action 'query_container_state' -Params @{} -TimeoutSec 20
    Assert-True ($state.status -eq 'success') "query_container_state failed: $($state.message)"
    return $state.data
}

function Wait-AnyContainerOpen {
    param(
        [int]$ModHttpPort,
        [int]$TimeoutSec = 20
    )

    $state = Wait-ModCondition -TimeoutSec $TimeoutSec -Condition {
        $current = Get-ContainerState -ModHttpPort $ModHttpPort
        if ($current.open) {
            return $current
        }
        return $null
    }
    if ($null -eq $state) {
        $last = Get-ContainerState -ModHttpPort $ModHttpPort
        throw "Expected an open container; last=$($last | ConvertTo-Json -Compress -Depth 8)"
    }
    return $state
}

function Wait-ContainerTitle {
    param(
        [int]$ModHttpPort,
        [string]$ExpectedTitle,
        [int]$TimeoutSec = 20
    )

    $state = Wait-ModCondition -TimeoutSec $TimeoutSec -Condition {
        $current = Get-ContainerState -ModHttpPort $ModHttpPort
        if ($current.open -and ([string]$current.title).IndexOf($ExpectedTitle, [System.StringComparison]::OrdinalIgnoreCase) -ge 0) {
            return $current
        }
        return $null
    }
    if ($null -eq $state) {
        $last = Get-ContainerState -ModHttpPort $ModHttpPort
        throw "Expected container title '$ExpectedTitle' not reached; last=$($last | ConvertTo-Json -Compress -Depth 8)"
    }
    return $state
}

function Click-CurrentContainerSlot {
    param(
        [int]$ModHttpPort,
        [int]$Slot,
        [int]$Button = 0,
        [int]$Mode = 0
    )

    $state = Get-ContainerState -ModHttpPort $ModHttpPort
    Assert-True ([bool]$state.open) "No container is open before clicking slot $Slot."
    $clicked = Invoke-ModAction -ModHttpPort $ModHttpPort -Action 'click_slot' -Params @{
        windowId = [int]$state.windowId
        slot = $Slot
        button = $Button
        mode = $Mode
    } -TimeoutSec 20
    Assert-True ($clicked.status -eq 'success') "click_slot $Slot failed: $($clicked.message)"
    Add-Step -Name "click-slot:$Slot" -Data @{
        windowId = [int]$state.windowId
        title = [string]$state.title
    }
}

function Verify-LmCoreDiagnostics {
    param(
        [int]$PluginHttpPort,
        [string]$CellId
    )

    $status = Invoke-CommandAndWait -PluginHttpPort $PluginHttpPort -Command 'lmcore status' -RequiredContains @(
        'registered-handles=2'
    ) -TimeoutSec 90

    $playerState = Invoke-CommandAndWait -PluginHttpPort $PluginHttpPort -Command "lmcore playerstate status $PlayerName" -RequiredContains @(
        'LmSkinWardrobe/skin-wardrobe-player-data',
        'LMMasterLoot/masterloot-player-state',
        'local=READY',
        'dirty=false'
    ) -TimeoutSec 90
    $playerStateJoined = [string]::Join("`n", @($playerState.messages))
    foreach ($handle in @('LmSkinWardrobe/skin-wardrobe-player-data', 'LMMasterLoot/masterloot-player-state')) {
        $pattern = [regex]::Escape($handle) + '.*local=READY.*dirty=false'
        if ($playerStateJoined -notmatch $pattern) {
            throw "PlayerState handle not ready/clean: $handle"
        }
    }

    $statusReady = Invoke-CommandAndWait -PluginHttpPort $PluginHttpPort -Command 'lmcore status' -RequiredContains @(
        'registered-handles=2',
        'ready=2'
    ) -TimeoutSec 30

    Add-Step -Name "lmcore-diagnostics:$CellId" -Data @{
        statusMatched = $true
        statusMessageCount = @($statusReady.messages).Count
        playerStateMatched = $true
        playerStateMessageCount = @($playerState.messages).Count
    }
}

function Verify-TransferCommitted {
    param([int]$PluginHttpPort)

    $transfer = Invoke-CommandAndWait -PluginHttpPort $PluginHttpPort -Command "lmcore playerstate transfers $PlayerName 5" -RequiredContains @(
        'LmSkinWardrobe',
        'skin-wardrobe-player-data',
        'LMMasterLoot',
        'masterloot-player-state',
        "source=$SourceCellId",
        "target=$TargetCellId",
        'state=COMMITTED'
    ) -TimeoutSec 60

    Add-Step -Name 'lmcore-transfer-committed' -Data @{
        matched = $true
        messageCount = @($transfer.messages).Count
    }
}

function Verify-WardrobeDebug {
    param(
        [int]$PluginHttpPort,
        [string]$CellId
    )

    $debug = Invoke-CommandAndWait -PluginHttpPort $PluginHttpPort -Command "sw debug $PlayerName" -RequiredContains @(
        $TextEquippedCount,
        $SkinNameMarker,
        $TextEquippedPrefix
    ) -TimeoutSec 90

    Add-Step -Name "wardrobe-debug:$CellId" -Data @{
        matched = $true
        messageCount = @($debug.messages).Count
    }
}

function Verify-DrawCountThroughCommand {
    param(
        [int]$PluginHttpPort,
        [string]$CellId,
        [int]$ExpectedCount
    )

    $expected = "$ExpectedCount -> $ExpectedCount"
    $count = Invoke-CommandAndWait -PluginHttpPort $PluginHttpPort -Command "lmml count $PlayerName $LootBoxId add 0" -RequiredContains @(
        $expected
    ) -TimeoutSec 60
    Add-Step -Name "lmml-count-visible:$CellId" -Data @{
        expected = $expected
        messageCount = @($count.messages).Count
    }
}

function Open-LootBoxGui {
    param(
        [int]$PluginHttpPort,
        [int]$ModHttpPort
    )

    Invoke-PluginAction -PluginHttpPort $PluginHttpPort -Action 'close_screen' -Params @{} -TimeoutSec 20 | Out-Null
    $open = Invoke-PluginAction -PluginHttpPort $PluginHttpPort -Action 'chat_command' -Params @{
        command = 'lmml'
    } -TimeoutSec 20
    Assert-True ($open.status -eq 'success') "Failed to open /lmml: $($open.message)"

    Wait-AnyContainerOpen -ModHttpPort $ModHttpPort -TimeoutSec 20 | Out-Null
    Click-CurrentContainerSlot -ModHttpPort $ModHttpPort -Slot 10
    Wait-ContainerTitle -ModHttpPort $ModHttpPort -ExpectedTitle 'BC Test Lootbox' -TimeoutSec 20 | Out-Null
}

function Trigger-OneRoll {
    param(
        [int]$PluginHttpPort,
        [int]$ModHttpPort,
        [string[]]$RequiredContains,
        [int]$TimeoutSec = 25
    )

    Open-LootBoxGui -PluginHttpPort $PluginHttpPort -ModHttpPort $ModHttpPort
    $since = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    Click-CurrentContainerSlot -ModHttpPort $ModHttpPort -Slot 39
    $chat = Wait-ChatContains -PluginHttpPort $PluginHttpPort -Since $since -RequiredContains $RequiredContains -TimeoutSec $TimeoutSec
    Add-Step -Name 'one-roll' -Data @{
        requiredContains = $RequiredContains
        messageCount = @($chat.messages).Count
    }
    return $chat
}

try {
    Assert-True (-not [string]::IsNullOrWhiteSpace($PlayerName)) 'PlayerName is required.'

    if ($Phase -eq 'before-transfer') {
        Verify-LmCoreDiagnostics -PluginHttpPort $SourcePluginHttpPort -CellId $SourceCellId

        Invoke-CommandAndWait -PluginHttpPort $SourcePluginHttpPort -Command "sw give $PlayerName $SkinId" -RequiredContains @(
            $SkinNameMarker
        ) -TimeoutSec 30 | Out-Null

        Invoke-CommandAndWait -PluginHttpPort $SourcePluginHttpPort -Command "sw selectvariant $PlayerName $SkinId $VariantId" -RequiredContains @(
            "${SkinId}_${VariantId}"
        ) -TimeoutSec 30 | Out-Null

        Verify-WardrobeDebug -PluginHttpPort $SourcePluginHttpPort -CellId $SourceCellId
        Invoke-CommandAndWait -PluginHttpPort $SourcePluginHttpPort -Command 'lmml list' -RequiredContains @('BC Test Lootbox') -TimeoutSec 20 | Out-Null

        Invoke-PluginAction -PluginHttpPort $SourcePluginHttpPort -Action 'chat_command' -Params @{
            command = "clear $PlayerName"
        } -TimeoutSec 20 | Out-Null

        Trigger-OneRoll -PluginHttpPort $SourcePluginHttpPort -ModHttpPort $SourceModHttpPort -RequiredContains @($RewardName) -TimeoutSec 30 | Out-Null
        Verify-DrawCountThroughCommand -PluginHttpPort $SourcePluginHttpPort -CellId $SourceCellId -ExpectedCount 1
        Verify-LmCoreDiagnostics -PluginHttpPort $SourcePluginHttpPort -CellId $SourceCellId
    } elseif ($Phase -eq 'after-transfer') {
        Verify-WardrobeDebug -PluginHttpPort $TargetPluginHttpPort -CellId $TargetCellId
        Verify-DrawCountThroughCommand -PluginHttpPort $TargetPluginHttpPort -CellId $TargetCellId -ExpectedCount 1
        Verify-LmCoreDiagnostics -PluginHttpPort $TargetPluginHttpPort -CellId $TargetCellId
        Verify-TransferCommitted -PluginHttpPort $TargetPluginHttpPort

        try {
            Open-LootBoxGui -PluginHttpPort $TargetPluginHttpPort -ModHttpPort $TargetModHttpPort
            Click-CurrentContainerSlot -ModHttpPort $TargetModHttpPort -Slot 39
            Start-Sleep -Seconds 4
            Add-Step -Name 'target-overclaim-attempt' -Data @{ attempted = $true }
        } catch {
            Add-Step -Name 'target-overclaim-attempt' -Data @{ attempted = $false; note = $_.Exception.Message }
        }
        Verify-LmCoreDiagnostics -PluginHttpPort $TargetPluginHttpPort -CellId $TargetCellId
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
