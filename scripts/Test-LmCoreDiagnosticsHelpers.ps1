[CmdletBinding()]
param(
    [string]$ScriptPath = "",
    [string]$PaperSmokeScriptPath = "",
    [string]$NeigeItemsJar = ""
)

$ErrorActionPreference = "Stop"
$OutputEncoding = [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)

if ([string]::IsNullOrWhiteSpace($ScriptPath)) {
    $ScriptPath = Join-Path $PSScriptRoot "Invoke-TestCellLmCoreDiagnostics.ps1"
}
if ([string]::IsNullOrWhiteSpace($PaperSmokeScriptPath)) {
    $PaperSmokeScriptPath = Join-Path $PSScriptRoot "Invoke-Paper1201NeigeItemsSmoke.ps1"
}
if ([string]::IsNullOrWhiteSpace($NeigeItemsJar)) {
    $downloadDirs = @(Get-ChildItem -LiteralPath "F:/" -Directory -Filter "360*" -ErrorAction SilentlyContinue)
    foreach ($dir in $downloadDirs) {
        $candidate = Join-Path $dir.FullName "NeigeItems-1.21.151.jar"
        if (Test-Path -LiteralPath $candidate -PathType Leaf) {
            $NeigeItemsJar = (Resolve-Path -LiteralPath $candidate).ProviderPath
            break
        }
    }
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

$errors = $null
$tokens = $null
[System.Management.Automation.Language.Parser]::ParseFile($ScriptPath, [ref]$tokens, [ref]$errors) | Out-Null
Assert-True (@($errors).Count -eq 0) "Diagnostics script should parse without PowerShell syntax errors."

$scriptText = [System.IO.File]::ReadAllText($ScriptPath, [System.Text.UTF8Encoding]::new($false))
Assert-True ($scriptText.Contains("ConvertTo-Json -InputObject @(`$entries) -Depth 5")) "ops.json should be written as a JSON array even with one OP entry."
Assert-True ($scriptText.Contains("function Seed-NeigeItemsDefaultData")) "Diagnostics script should expose the NeigeItems default-data seeding helper."
Assert-True ($scriptText.Contains("[switch]`$SeedNeigeItemsDefaultData")) "Diagnostics script should expose -SeedNeigeItemsDefaultData."
Assert-True ($scriptText.Contains('$configFileName -like "*1201*"')) "Diagnostics script should route temporary 1.20.1 configs to Invoke-TestCell1201.ps1."

$paperErrors = $null
$paperTokens = $null
[System.Management.Automation.Language.Parser]::ParseFile($PaperSmokeScriptPath, [ref]$paperTokens, [ref]$paperErrors) | Out-Null
Assert-True (@($paperErrors).Count -eq 0) "Paper NeigeItems smoke script should parse without PowerShell syntax errors."
$paperScriptText = [System.IO.File]::ReadAllText($PaperSmokeScriptPath, [System.Text.UTF8Encoding]::new($false))
Assert-True ($paperScriptText.Contains("cells-1201-paper-ni-")) "Paper NeigeItems smoke should name temporary cell configs as 1.20.1 configs."
Assert-True ($paperScriptText.Contains("-SeedNeigeItemsDefaultData")) "Paper NeigeItems smoke should seed default NI data from the latest jar."
Assert-True ($paperScriptText.Contains("-RunNeigeItemsItemGiveSmoke")) "Paper NeigeItems smoke should execute the real NI give selftest."
Assert-True ($paperScriptText.Contains('ni-ExampleItem::{}*1')) "Paper NeigeItems smoke should use the raw params fixture expression."
Assert-True (-not $paperScriptText.Contains("-UseDevStackConfig")) "Paper NeigeItems smoke should not enable the full Arclight diagnostics matrix."

if (Test-Path -LiteralPath $NeigeItemsJar) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [System.IO.Compression.ZipFile]::OpenRead($NeigeItemsJar)
    try {
        foreach ($requiredEntry in @(
            "config.yml",
            "Items/ExampleItem.yml",
            "ItemActions/ExampleAction.yml",
            "ItemPacks/ExampleItemPack.yml"
        )) {
            Assert-True ($null -ne $zip.GetEntry($requiredEntry)) "NeigeItems fixture jar should contain $requiredEntry."
        }
    } finally {
        $zip.Dispose()
    }
}

Write-Host "LmCore diagnostics helper script tests passed."
