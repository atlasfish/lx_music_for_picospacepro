#Requires -Version 7.0
# Use an isolated PICO-OS6.cmd start --ui-control instance in right-hand eye_hand mode.
# Start at the ordinary Lab's expanded player, in its default position, in Simplified
# Chinese at the default font size. Set a manual theme, pause 海岸慢车 from 试听唱片
# and enable desktop lyrics. ThemePairs exercises both themes and restores the initial one.
# Leave the pointer, hand, and gaze idle throughout the run.
[CmdletBinding()]
param(
    [ValidatePattern('^[A-Za-z0-9_-]{1,40}\z')][string]$Run = "compact-$(Get-Date -Format yyyyMMdd-HHmmss)",
    [ValidateRange(0,5)][int]$ThemePairs = 0
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
. "$PSScriptRoot/Emulator.ps1"

$labPid = [string](adb @adbArgs shell pidof $lab)
if ($LASTEXITCODE -or $labPid -cnotmatch '^[1-9][0-9]*$') { throw 'Open the ordinary Lab first' }

$expanded = 'room bounds compact=false target=1320x800 dp measured=2640x1600 px'
$compact = 'room bounds compact=true target=856x180 dp measured=1712x360 px'
$paused = '^player id=local__lx_xr_coast playing=false at=(?<seconds>\d+(?:\.\d+)?) length=100\.0 line=\d+ art=true$'
$component = [regex]::Escape("$lab/$activity")

function Assert-CompactLab {
    $current = adb @adbArgs shell pidof $lab
    if ($LASTEXITCODE -or $current -cne $labPid) { throw 'The Lab process changed' }
    $activities = adb @adbArgs shell dumpsys activity activities
    if ($LASTEXITCODE) { throw 'Cannot read foreground activity' }
    $foreground = @($activities -cmatch '^\s+ResumedActivity:')
    if ($foreground.Count -ne 1 -or $foreground[0] -cnotmatch "\s$component\s") {
        throw 'Keep the ordinary Lab main activity in the foreground'
    }
}

function Assert-CompactInputIdle {
    Assert-CompactLab
    $raw = python -I -X utf8 $client --port 20182 state
    if ($LASTEXITCODE) { throw 'Cannot read the local Test Server state' }
    $reply = $raw | ConvertFrom-Json
    $state = $reply.data
    if ($reply.ok -ne $true -or $state.uiControlEnabled -ne $true) {
        throw 'The local Test Server must have UI control enabled'
    }
    if ($state.state.interaction.mode -cne 'eye_hand' -or $state.state.interaction.onlineHand -ne 1 -or
        $state.handInput.active -ne $false -or $state.gazeInput.active -ne $false -or
        $state.state.inputAction.active -ne $false) {
        throw 'Set right-hand eye_hand mode and leave the hand, gaze, and pointer inputs idle'
    }
    Assert-CompactLab
}

function Get-CompactStamp {
    $stamp = adb @adbArgs shell date '+%m-%d_%H:%M:%S.000'
    if ($LASTEXITCODE -or $stamp -cnotmatch '^\d{2}-\d{2}_\d{2}:\d{2}:\d{2}\.000$') {
        throw 'Cannot read the device log time'
    }
    return $stamp.Replace('_', ' ')
}

function Read-CompactLog([string]$Since) {
    Assert-CompactLab
    $timeArgs = if ($Since) { @('-T', $Since) }
    $rows = adb @adbArgs logcat -d @timeArgs --pid=$labPid -v brief LXRoom:I '*:S'
    if ($LASTEXITCODE) { throw 'Cannot read the LXRoom log' }
    $rows -cmatch '^I/LXRoom\s*\(' -creplace '^I/LXRoom\s*\(\s*\d+\):\s*', ''
}

function Get-CompactState([string[]]$Rows, [string]$Bounds, [string]$Lyrics) {
    $lastBounds = $Rows -cmatch '^room bounds ' | Select-Object -Last 1
    $lastLyrics = $Rows -cmatch '^compact lyrics=' | Select-Object -Last 1
    $lastPlayer = $Rows -cmatch '^player id=' | Select-Object -Last 1
    $ready = $Rows -cmatch '^ready=' | Select-Object -Last 1
    $sheet = $Rows -cmatch '^sheet open=' | Select-Object -Last 1
    if ($lastBounds -cne $Bounds -or $lastLyrics -cne "compact lyrics=$Lyrics" -or
        ($ready -and $ready -cne 'ready=true overlay=false') -or $sheet -ceq 'sheet open=true' -or
        $lastPlayer -cnotmatch $paused) {
        throw "Expected the player bounds '$Bounds', desktop lyrics $Lyrics, and 海岸慢车 paused"
    }
    return [ordered]@{
        bounds = $lastBounds
        lyrics = $lastLyrics
        player = $lastPlayer
        seconds = [double]::Parse($Matches.seconds, [Globalization.CultureInfo]::InvariantCulture)
        theme = $Rows -cmatch '^theme ' | Select-Object -Last 1
    }
}

function Save-CompactPreview([string]$Name) {
    Assert-CompactLab
    Save-LxFrame "$Run-$Name"
    Assert-CompactLab
    return "lx-$Run-$Name-view.png"
}

function Compare-CompactFrames([string]$First, [string]$Second, [int]$Top) {
    # Measure actual pixels on the paused player. Exclude the toggle itself
    # and spatial hover effects at the right end of the bar.
    $a = [Drawing.Bitmap]::new((Join-Path $logdir $report.steps[$First].preview))
    $b = [Drawing.Bitmap]::new((Join-Path $logdir $report.steps[$Second].preview))
    try {
        $diff = [ordered]@{}
        foreach ($region in @(
            @{key='caption';left=496;right=608;top=171;bottom=202},
            @{key='controls';left=298;right=665;top=216;bottom=278},
            @{key='backing';left=525;right=680;top=-17;bottom=17}
        )) {
            $delta = $count = 0
            for ($y = $Top + $region.top; $y -le $Top + $region.bottom; $y += 3) {
                for ($x = $region.left; $x -le $region.right; $x += 3) {
                    $p = $a.GetPixel($x,$y)
                    $q = $b.GetPixel($x,$y)
                    $delta += [Math]::Abs($p.R-$q.R) + [Math]::Abs($p.G-$q.G) + [Math]::Abs($p.B-$q.B)
                    $count += 3
                }
            }
            $diff[$region.key] = [Math]::Round($delta / $count, 2)
        }
        return $diff
    } finally {
        $a.Dispose()
        $b.Dispose()
    }
}

function Measure-CompactTheme([string]$Name, [int[]]$Columns, [int[]]$Rows) {
    $bitmap = [Drawing.Bitmap]::new((Join-Path $logdir $report.steps[$Name].preview))
    try {
        $sum = 0
        foreach ($row in $Rows) {
            foreach ($column in $Columns) {
                $pixel = $bitmap.GetPixel($column, $row)
                $sum += [int]$pixel.R + [int]$pixel.G + [int]$pixel.B
            }
        }
        return [math]::Round($sum / (3 * $Rows.Count * $Columns.Count), 2)
    } finally {
        $bitmap.Dispose()
    }
}

function Invoke-CompactStep([string]$Name, [int]$X, [int]$Y, [string]$Bounds,
    [string]$Lyrics, [string]$Event, [double]$Seconds, [double]$Tolerance = 0.01, [switch]$Resize) {
    # Start the log window at a new device second to exclude earlier toggles.
    $previous = Get-CompactStamp
    $timer = [Diagnostics.Stopwatch]::StartNew()
    do {
        Start-Sleep -Milliseconds 100
        $since = Get-CompactStamp
        if ($timer.Elapsed.TotalSeconds -gt 3) { throw 'Device log clock did not advance' }
    } while ($since -eq $previous)
    Assert-CompactInputIdle
    Touch-Lx $X $Y 1300
    Assert-CompactInputIdle

    $events = @(Read-CompactLog $since)
    $fresh = @($events -cmatch $Event)
    $state = Get-CompactState @(Read-CompactLog) $Bounds $Lyrics
    $state.tap = @($X, $Y)
    $state.events = $fresh
    $state.preview = Save-CompactPreview $Name
    $report.steps[$Name] = $state
    if (!$fresh -or ($events -cmatch '^player id=' -cnotmatch $paused) -or
        [math]::Abs($state.seconds - $Seconds) -gt $Tolerance) {
        throw "Unexpected log or playback position at $Name (expected $Seconds s within $Tolerance s)"
    }
    if ($Resize) {
        $state.surface = $events -cmatch '^room surface ' | Select-Object -Last 1
        $expectedSurface = if ($Bounds -ceq $compact) {
            'room surface compact=true matched=true root=1712x360'
        } else {
            'room surface compact=false matched=true root=2640x1600'
        }
        if ($state.surface -cne $expectedSurface -or
            [array]::LastIndexOf($events, $state.surface) -le [array]::IndexOf($events, $Bounds)) {
            throw "Expected '$expectedSurface' after the measured bounds at $Name"
        }
    }
}

$reportPath = "$logdir/lx-$Run.json"
if ((Test-Path -LiteralPath $reportPath) -or (Get-ChildItem -LiteralPath $logdir -Filter "lx-$Run-*.png" -File)) {
    throw 'Choose a new run name to preserve the previous evidence'
}
$report = [ordered]@{run=$Run; pid=[int]$labPid; themePairs=$ThemePairs; passed=$false; steps=[ordered]@{}}
try {
    Assert-CompactInputIdle
    $history = @(Read-CompactLog)
    $initial = Get-CompactState $history $expanded 'true'
    $album = $history -cmatch '^archive list=' | Select-Object -Last 1
    if ($initial.theme -cnotmatch '^theme dark=(true|false) auto=false .* locale=zh_cn fontScale=1\.0$' -or
        $album -cnotmatch '^archive list=xr_audition ') {
        throw 'Select 试听唱片 and use a manual theme, Simplified Chinese, and the default font size'
    }
    $initialDark = $initial.theme.StartsWith('theme dark=true ', [StringComparison]::Ordinal)
    $y = Show-LxLab
    Assert-CompactLab
    # The desktop has two verified vertical placements after a cold boot.
    if ([math]::Min([math]::Abs($y - 100), [math]::Abs($y - 78)) -gt 3) {
        throw "Check the window position (header at y=$y, expected near 78 or 100)"
    }
    $report.headerY = $y
    $initial.preview = Save-CompactPreview '01-expanded'
    $report.steps['01-expanded'] = $initial
    $barY = $y + 247

    Invoke-CompactStep '02-compact' 915 ($y + 463) $compact 'true' ('^' + $compact + '$') $initial.seconds -Resize
    Invoke-CompactStep '03-lyrics-off' 728 $barY $compact 'false' '^compact lyrics=false$' $initial.seconds
    Invoke-CompactStep '04-lyrics-on' 728 $barY $compact 'true' '^compact lyrics=true$' $initial.seconds
    Invoke-CompactStep '05-seek' 465 ($y + 257) $compact 'true' $paused 68.62 0.5
    $seekSeconds = $report.steps['05-seek'].seconds
    Invoke-CompactStep '06-restored' 797 $barY $expanded 'true' ('^' + $expanded + '$') $seekSeconds -Resize
    $restoredY = Show-LxLab
    Assert-CompactLab
    if ($restoredY -ne $y) { throw "The restored header moved from y=$y to y=$restoredY" }
    $report.pixelDiff = [ordered]@{
        hide=Compare-CompactFrames '02-compact' '03-lyrics-off' $y
        show=Compare-CompactFrames '03-lyrics-off' '04-lyrics-on' $y
        repeat=Compare-CompactFrames '02-compact' '04-lyrics-on' $y
        full=Compare-CompactFrames '01-expanded' '06-restored' $y
    }
    $diff = $report.pixelDiff
    if ($diff.hide.caption -lt 10 -or $diff.show.caption -lt 10 -or $diff.repeat.caption -gt 5 -or
        $diff.hide.controls -gt 5 -or $diff.show.controls -gt 5 -or $diff.full.backing -gt 5) {
        throw 'Check the caption, the fixed playback controls, and the restored header background'
    }

    for ($pair = 1; $pair -le $ThemePairs; $pair++) {
        foreach ($dark in @((!$initialDark), $initialDark)) {
            $mode = if ($dark) { 'night' } else { 'day' }
            $name = "pair-$pair-$mode"
            $themeEvent = "^theme dark=$($dark.ToString().ToLowerInvariant()) auto=false .* locale=zh_cn fontScale=1\.0$"
            Invoke-CompactStep "$name-theme" 737 $y $expanded 'true' $themeEvent $seekSeconds
            Invoke-CompactStep "$name-bar" 915 ($y + 463) $compact 'true' ('^' + $compact + '$') $seekSeconds -Resize
            Invoke-CompactStep "$name-full" 797 $barY $expanded 'true' ('^' + $expanded + '$') $seekSeconds -Resize

            $bar = $report.steps["$name-bar"]
            $full = $report.steps["$name-full"]
            $bar.meanRgb = Measure-CompactTheme "$name-bar" @(353,390,482,646,755) @(($y + 214), ($y + 225), ($y + 243))
            $full.meanRgb = Measure-CompactTheme "$name-full" @(438,509,595,638,679) @(($y - 17), $y, ($y + 19))
            if ($bar.theme -cnotmatch $themeEvent -or $full.theme -cnotmatch $themeEvent -or
                ($dark -and [math]::Max($bar.meanRgb, $full.meanRgb) -ge 88) -or
                (!$dark -and [math]::Min($bar.meanRgb, $full.meanRgb) -le 214)) {
                throw "Unexpected $mode theme or screenshot background in pair $pair"
            }
            $full.headerY = Show-LxLab
            Assert-CompactLab
            if ($full.headerY -ne $y) { throw "The $mode header moved from y=$y to y=$($full.headerY)" }
        }
    }
    $report.passed = $true
} catch {
    $report.error = $_.Exception.Message
    throw
} finally {
    $report | ConvertTo-Json -Depth 6 | Set-Content -Encoding utf8 -LiteralPath $reportPath
}
Write-Output "Compact player checks passed. Results: $reportPath"
