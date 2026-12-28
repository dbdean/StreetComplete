<#
.SYNOPSIS
Copies the test cases shared with the OsmOpeningHours browser tool at a given commit.

.DESCRIPTION
The browser tool is the leading source of the rules, test cases and codes for interpreting opening
hours signs. The copies here must not be edited by hand: a test verifies the checksums in
manifest.json. OCR cases that are not part of the browser tool yet are kept in ocr-cases.json.

.EXAMPLE
.\scripts\Sync-OpeningHoursTestdata.ps1 -Source ..\OsmOpeningHours -Commit b83cd28
#>
param(
    [Parameter(Mandatory = $true)][string]$Source,
    [Parameter(Mandatory = $true)][string]$Commit
)

$ErrorActionPreference = "Stop"
$target = Join-Path $PSScriptRoot "..\app\src\commonTest\resources\opening_hours_shared"
$utf8 = New-Object System.Text.UTF8Encoding($false)
[Console]::OutputEncoding = $utf8

$sha = (& git -C $Source rev-parse --verify "$Commit^{commit}").Trim()
if ($LASTEXITCODE -ne 0) { throw "Commit $Commit not found in $Source" }

$files = [ordered]@{
    "cases.json"      = "tests/audit/cases.json"
    "supplement.json" = "tests/audit/supplement.json"
    "LICENSE"         = "LICENSE"
}
foreach ($name in $files.Keys) {
    $lines = & git -C $Source show "${sha}:$($files[$name])"
    if ($LASTEXITCODE -ne 0) { throw "$($files[$name]) does not exist in $sha" }
    [IO.File]::WriteAllText((Join-Path $target $name), (($lines -join "`n").TrimEnd() + "`n"), $utf8)
}

$checksums = [ordered]@{}
foreach ($name in @($files.Keys) + "ocr-cases.json") {
    $text = [IO.File]::ReadAllText((Join-Path $target $name), $utf8).Replace("`r`n", "`n")
    $hash = [Security.Cryptography.SHA256]::Create().ComputeHash($utf8.GetBytes($text))
    $checksums[$name] = -join ($hash | ForEach-Object { $_.ToString("x2") })
}
$entries = ($checksums.Keys | ForEach-Object { "    `"$_`": `"$($checksums[$_])`"" }) -join ",`n"
$manifest = "{`n  `"version`": `"0.1.0`",`n  `"source`": `"OsmOpeningHours`",`n  `"commit`": `"$sha`",`n  `"sha256`": {`n$entries`n  }`n}`n"
[IO.File]::WriteAllText((Join-Path $target "manifest.json"), $manifest, $utf8)
Write-Output "Copied shared test cases of $sha"
