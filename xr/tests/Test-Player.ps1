#Requires -Version 7.0

[CmdletBinding()]
param(
    [string]$Output = 'xr/build/qa'
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path

function Invoke-Check {
    param(
        [string]$LogName,
        [string]$Command,
        [string[]]$Arguments
    )

    $logPath = Join-Path $outputDirectory $LogName
    & $Command @Arguments *> $logPath
    $exitCode = $LASTEXITCODE
    if ($exitCode -eq 0 -and (Get-Item -LiteralPath $logPath).Length -eq 0) {
        $status=if ($LogName -eq "ESLint.log") { "ESLint --quiet passed for $($lintFiles.Count) changed source files" } else { "TypeScript --noEmit passed" }
        Set-Content -LiteralPath $logPath -Encoding utf8 -Value $status
    }
    Write-Host "$LogName (exit $exitCode) $logPath"
    return $exitCode
}

$savedNodeOptions = $env:NODE_OPTIONS
Push-Location -LiteralPath $root
try {
    $outputDirectory = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Output)
    [void][System.IO.Directory]::CreateDirectory($outputDirectory)
    $env:NODE_OPTIONS = '--max-old-space-size=1536'

    $node = (Get-Command node -CommandType Application -TotalCount 1).Source
    $python = (Get-Command python -CommandType Application -TotalCount 1).Source
    $checks = @(Get-ChildItem -LiteralPath 'xr/tests' -Filter '*-check.cjs' -File |
        Sort-Object Name |
        ForEach-Object { "xr/tests/$($_.Name)" })
    if ($checks.Count -eq 0) {
        throw 'No player test files found in xr/tests.'
    }

    $exitCodes = @(
        Invoke-Check -LogName 'PlayerTests.tap' -Command $node -Arguments (@('--test', '--test-concurrency=1', '--test-reporter=tap') + $checks)
        Invoke-Check -LogName 'ThemeTests.txt' -Command $node -Arguments @('xr/tests/roomAppearance.cjs')
        Invoke-Check -LogName 'ProbeTests.txt' -Command $python -Arguments @('-B', '-m', 'unittest', 'discover', '-s', 'xr/tests', '-p', 'test_*.py', '-v')
        Invoke-Check -LogName 'TypeScript.log' -Command $node -Arguments @('node_modules/typescript/bin/tsc', '--noEmit', '--pretty', 'false')
    )

    $workingFiles = @(git -c core.quotepath=false ls-files -m -o --exclude-standard -- src)
    if ($LASTEXITCODE -ne 0) { throw 'Could not list modified and untracked src files.' }
    $stagedFiles = @(git -c core.quotepath=false diff --cached --name-only --diff-filter=ACMRT -- src)
    if ($LASTEXITCODE -ne 0) { throw 'Could not list staged src files.' }

    $lintFiles = @(($workingFiles + $stagedFiles) |
        Where-Object { $_ -match '\.(js|jsx|ts|tsx)$' -and (Test-Path -LiteralPath $_ -PathType Leaf) } |
        Sort-Object -Unique)
    if ($lintFiles.Count -gt 0) {
        $exitCodes += Invoke-Check -LogName 'ESLint.log' -Command $node -Arguments (@('node_modules/eslint/bin/eslint.js', '--quiet', '--') + $lintFiles)
    } else {
        $eslintLog = Join-Path $outputDirectory 'ESLint.log'
        Set-Content -LiteralPath $eslintLog -Value 'No changed source files match the repository lint extensions.'
        Write-Host "ESLint.log (skipped) $eslintLog"
    }

    if ($exitCodes | Where-Object { $_ -ne 0 }) {
        exit 1
    }
} finally {
    $env:NODE_OPTIONS = $savedNodeOptions
    Pop-Location
}
