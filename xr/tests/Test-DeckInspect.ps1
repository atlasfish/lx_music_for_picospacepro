# PowerShell 7. Use an isolated PICO-OS6.cmd start --ui-control session in right-hand eye_hand mode.
# Open the ordinary Lab's two-sleeve turntable, pause playback, reset its position,
# and return any inspected sleeve. Wait for animations to settle and leave input alone.
# The current Lab process must log deck loaded covers=2 and player ... playing=false.
# Begin with no unfinished drag. The log cannot prove that the initial inspection is closed.
param([ValidatePattern('^[A-Za-z0-9_-]{1,40}\z')][string]$Run='deck-inspect')

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
. "$PSScriptRoot/Emulator.ps1"

$labPid = [string](adb @adbArgs shell pidof $lab)
if ($LASTEXITCODE -or $labPid -notmatch '^[1-9][0-9]*$') { throw 'Open the ordinary Lab first' }

function Assert-DeckLab {
    $current = adb @adbArgs shell pidof $lab
    if ($LASTEXITCODE -or $current -cne $labPid) { throw 'The Lab process changed' }
    $activities = adb @adbArgs shell dumpsys activity activities
    if ($LASTEXITCODE) { throw 'Cannot read foreground activity' }
    $foreground = @($activities -cmatch '^\s+ResumedActivity:')
    $component = [regex]::Escape("$lab/$activity")
    # A separate volumetric window is hosted by the PICO stub in this Lab's process.
    $volume = [regex]::Escape("$lab/com.pico.spatial.ui.platform.stub.SpatialStubActivity")
    if ($foreground.Count -ne 1 -or $foreground[0] -cnotmatch "\s(?:$component|$volume)\s") {
        throw 'Keep the ordinary Lab in the foreground'
    }
}

function Assert-DeckInputIdle {
    Assert-DeckLab
    $reply = python -I -X utf8 $client --port 20182 state | ConvertFrom-Json
    $state = $reply.data
    if ($LASTEXITCODE -or $reply.ok -ne $true -or $state.uiControlEnabled -ne $true) {
        throw 'The local Test Server must have UI control enabled'
    }
    foreach ($name in 'spatial_hand_input_v1','gaze_input_v1') {
        if ($state.capabilities.$name.supported -ne $true -or $state.capabilities.$name.version -ne 1) {
            throw "Requires $name version 1"
        }
    }
    if ($state.state.interaction.mode -cne 'eye_hand' -or $state.state.interaction.onlineHand -ne 1 -or
        $state.handInput.active -ne $false -or $state.gazeInput.active -ne $false -or
        $state.state.inputAction.active -ne $false) {
        throw 'Set right-hand eye_hand mode and leave the hand, gaze, and pointer inputs idle'
    }
    Assert-DeckLab
}

function Get-DeckStamp {
    $stamp = adb @adbArgs shell date '+%m-%d_%H:%M:%S.000'
    if ($LASTEXITCODE -or $stamp -notmatch '^\d{2}-\d{2}_\d{2}:\d{2}:\d{2}\.000$') {
        throw 'Cannot read device log time'
    }
    return $stamp.Replace('_',' ')
}

function Read-DeckLog([string]$Since) {
    $timeArgs = @()
    if ($Since) { $timeArgs = @('-T', $Since) }
    $rows = adb @adbArgs logcat -d @timeArgs --pid=$labPid -v threadtime LXRoom:I '*:S'
    if ($LASTEXITCODE) { throw 'Cannot read LXRoom log' }
    $rows -cmatch ('^\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d+\s+' + $labPid + '\s+\d+\s+I\s+LXRoom\s*:')
}

function Invoke-DeckTap([int]$X,[int]$Y,[string]$Ending,[System.Collections.IDictionary]$Result) {
    Assert-DeckInputIdle
    $frames = @(@{atMs=0;gesture='open'}, @{atMs=350;gesture='pinch'})
    if ($Ending -eq 'open') { $frames += @{atMs=530;gesture='open'} }
    $releaseMs = if ($Ending -eq 'open') { 720 } else { 530 }
    $frames += @{atMs=$releaseMs;gesture='release'}
    foreach ($frame in $frames) {
        $frame.x = 0.58
        $frame.y = 0.72
        $frame.depthMeters = 0.48
    }
    $track = ConvertTo-Json -InputObject @(@{hand='right';keyframes=$frames}) -Depth 5 -Compress
    $gaze = @{keyframes=@(@{atMs=0;x=$X/1080;y=($Y+236)/1080;depthMeters=1.25})} | ConvertTo-Json -Depth 4 -Compress
    # Isolate each action from the previous log window at a device second boundary.
    $previousSecond = Get-DeckStamp
    $timer = [Diagnostics.Stopwatch]::StartNew()
    do {
        Start-Sleep -Milliseconds 100
        $Result.since = Get-DeckStamp
        if ($timer.Elapsed.TotalSeconds -gt 3) { throw 'Device log clock did not advance' }
    } while ($Result.since -eq $previousSecond)
    Assert-DeckLab
    $raw = python -I -X utf8 $client --port 20182 hand-sequence --tracks $track --gaze $gaze --wait
    $exitCode = $LASTEXITCODE
    $reply = $raw | ConvertFrom-Json
    $Result.requestId = $reply.requestId
    $Result.actionId = $reply.data.actionId
    $Result.state = $reply.data.state
    if ($exitCode -or $reply.ok -ne $true -or !$Result.requestId -or $Result.actionId -lt 1 -or
        $Result.state -cne 'completed') {
        $Result.response = $reply
        throw 'The hand action did not return a completed result'
    }
    Start-Sleep -Milliseconds 700
    Assert-DeckInputIdle
}

function Save-DeckPreview([string]$Name) {
    Assert-DeckLab
    Save-LxFrame $Name 825
    Remove-Item -LiteralPath "$logdir/lx-$Name.png"
    Assert-DeckLab
    return "$logdir/lx-$Name-view.png"
}

function Measure-DeckDifference([string]$Path) {
    $image = [Drawing.Bitmap]::new($Path)
    try {
        $sum = 0
        $samples = 0
        for ($y = 163; $y -le 270; $y += 4) {
            for ($x = 354; $x -le 490; $x += 4) {
                $a = $baseline.GetPixel($x,$y)
                $b = $image.GetPixel($x,$y)
                $sum += [math]::Abs($a.R-$b.R) + [math]::Abs($a.G-$b.G) + [math]::Abs($a.B-$b.B)
                $samples += 3
            }
        }
        return $sum / $samples
    } finally { $image.Dispose() }
}

$unexpected = '\b(?:grab sleeve=|drag step |release \w+ sleeve=|release input kind=|placed deck |gesture cancelled|player id=.*\bplaying=true\b)'
Assert-DeckInputIdle
$history = @(Read-DeckLog)
$loaded = @($history -cmatch '\bdeck loaded covers=')
$player = @($history -cmatch '\bplayer id=')
$drag = @($history -cmatch '\b(?:deck loaded covers=|grab sleeve=|release \w+ sleeve=|gesture cancelled|reset deck )')
if (!$loaded -or $loaded[-1] -cnotmatch '\bdeck loaded covers=2\b' -or
    !$player -or $player[-1] -cnotmatch '\bplaying=false\b' -or $drag[-1] -cmatch '\bgrab sleeve=') {
    throw 'Open the two-sleeve Lab turntable, pause, reset, and return the sleeve before testing'
}

$logdir = (New-Item -ItemType Directory -Path (Join-Path $logdir "lx-$Run")).FullName
Start-Sleep -Milliseconds 700
$baselinePath = Save-DeckPreview 'baseline'
$baseline = [Drawing.Bitmap]::new($baselinePath)
$round = 0
try {
    foreach ($ending in 'open','release','release','open','release','open','open','release','open','release','release','open') {
        $round++
        $name = '{0:00}-{1}' -f $round,$ending
        $result = [ordered]@{round=$round; ending=$ending; pid=$labPid; inspect=[ordered]@{}; cancel=[ordered]@{}}
        try {
            Invoke-DeckTap 510 272 $ending $result.inspect
            $result.inspect.preview = Save-DeckPreview "$name-inspect"
            $result.inspect.events = @(Read-DeckLog $result.inspect.since)
            $taps = @($result.inspect.events -cmatch '\btap sleeve=')
            if ($taps.Count -ne 1 -or $taps[0] -cnotmatch '\btap sleeve=0 inspect=0\s*$' -or
                $result.inspect.events -cmatch $unexpected) { throw 'Expected one left-sleeve inspection with the turntable paused and stationary' }
            $result.inspect.difference = Measure-DeckDifference $result.inspect.preview
            if ($result.inspect.difference -lt 29) { throw 'The left sleeve did not visibly move to the inspection position' }

            Invoke-DeckTap 564 500 'open' $result.cancel
            $result.cancel.preview = Save-DeckPreview "$name-return"
            $result.cancel.events = @(Read-DeckLog $result.cancel.since)
            if ($result.cancel.events -cmatch "$unexpected|\btap sleeve=") {
                throw 'Unexpected turntable input during sleeve return'
            }
            $result.cancel.difference = Measure-DeckDifference $result.cancel.preview
            if ($result.cancel.difference -gt 12) { throw 'The left sleeve did not return to its starting position' }
            $result.passed = $true
        } catch {
            $result.passed = $false
            $result.error = $_.Exception.Message
            throw
        } finally {
            $result | ConvertTo-Json -Depth 8 | Set-Content -Encoding utf8 -LiteralPath "$logdir/$name.json"
        }
    }
} finally { $baseline.Dispose() }
Write-Output "12 sleeve inspections and returns passed. Results: $logdir"
