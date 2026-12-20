# One scene at a time. Start on the Chinese Listen page of the ordinary
# isolated Lab with the first built-in track paused (1x), lyrics visible,
# ambience off, and the chosen scene selected as the initial destination.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateSet('TRAIN','RAIN','HYPER')][string]$Scene,
    [ValidateSet('OFF','SOFT','NORMAL','STRONG')][string[]]$Levels=@('OFF','SOFT','NORMAL','STRONG'),
    [ValidatePattern('^[A-Za-z0-9_-]{1,36}$')][string]$Run='comparison',
    [ValidateRange(10,24)][int]$Seconds=13,
    [ValidateRange(5,68)][double]$SongSecond=34.5,
    [ValidateRange(0,30)][int]$SettleSeconds=0
)
$ErrorActionPreference='Stop'
. "$PSScriptRoot/Emulator.ps1"
$wanted=$Scene.ToUpperInvariant()
$out=Join-Path $repoRoot "xr/build/tests/$Run"
New-Item -ItemType Directory -Force -Path $out | Out-Null
$selector=@{OFF=470; SOFT=552; NORMAL=630; STRONG=710}
$labPid=adb @adbArgs shell pidof $lab
if(!$labPid -or $labPid -notmatch '^[0-9]+$') {throw 'Open the ordinary Lab first'}
function Assert-RhythmLab {
    $active=adb @adbArgs shell dumpsys activity activities | Select-String 'ResumedActivity:'
    if(!($active -match [regex]::Escape("$lab/")) -or (adb @adbArgs shell pidof $lab) -ne $labPid) {
        throw 'Foreground or Lab process changed. Stopping the capture.'
    }
}
function Read-RhythmLog([string]$Since) {
    $from=if($Since) { @('-T',$Since) } else { @() }
    $records=adb @adbArgs logcat -d @from --pid=$labPid -v threadtime LXRoom:I LXStage:W AndroidRuntime:E '*:S'
    if ($LASTEXITCODE) { throw 'Cannot read Lab events' }
    return $records
}
function Get-CoastState([bool]$Playing) {
    $last=(Read-RhythmLog | Select-String 'player id=' | Select-Object -Last 1).Line
    if ($last -notmatch 'player id=local__lx_xr_coast playing=(true|false) at=([.0-9]+) length=100\b' -or
        ($Matches[1] -eq 'true') -ne $Playing) {throw "Expected the first audition track with playing=$Playing. Last update $last"}
    return [double]::Parse($Matches[2],[Globalization.CultureInfo]::InvariantCulture)
}
function Wait-RhythmLog([string]$Since,[string]$Needle,[int]$Limit=15) {
    $watch=[Diagnostics.Stopwatch]::StartNew()
    do {
        $records=Read-RhythmLog $Since
        if($records -match 'FATAL EXCEPTION|Failed to open|Could not release') {throw 'Unexpected stage failure'}
        if($records -match $Needle) {return}
        Start-Sleep -Milliseconds 230
    } while ($watch.Elapsed.TotalSeconds -lt $Limit)
    throw "Did not see $Needle in this take"
}
foreach($item in $Levels) {
    $mode=$item.ToUpperInvariant()
    $take="$($wanted.ToLowerInvariant())-$($mode.ToLowerInvariant())"
    $clipName="$Run-$take"
    $dest=Join-Path $out "$take.mp4"
    if(Test-Path -LiteralPath $dest) {throw "Use a new run name to avoid replacing $dest"}
    Assert-LxInstance
    Assert-RhythmLab
    $null=Get-CoastState $false
    $y=Show-LxLab
    $dock=$y+438
    $stamp=(adb @adbArgs shell date '+%m-%d_%H:%M:%S.000').Trim().Replace('_',' ')
    # A precise paused seek provides one common 80 BPM passage for all takes.
    # Chinese, default text scale. The visible track now ends before Mini.
    Touch-Lx ([math]::Round(417+282*$SongSecond/100)) ($y+463) 1040
    $seek=Get-CoastState $false
    if([math]::Abs($seek-$SongSecond) -gt 1.5) {throw "Check the seek position $seek"}
    Write-Output "$take paused at $seek"
    try {
        Touch-Lx 882 $y 1850
        Wait-RhythmLog $stamp "stage ready $wanted ms="
        Assert-RhythmLab
        Start-Sleep -Milliseconds 360
        Touch-Lx 717 $dock 450
        Touch-Lx $selector[$mode] ($y+375) 620
        Wait-RhythmLog $stamp "stage $wanted music=false .*mode=$mode mix=0\.0" 9
        # Let the passing train clear the window for a water/lighting comparison.
        # This does not alter the route speed, scene clock or media position.
        if ($SettleSeconds) { Start-Sleep -Seconds $SettleSeconds }
        Assert-RhythmLab
        Touch-Lx 842 $dock 1000
        $start=Get-CoastState $true
        if([math]::Abs($start-$seek) -gt 3) {throw 'Playback did not start at the paused position'}
        Save-LxClip $clipName {Start-Sleep -Seconds $Seconds}
        Assert-RhythmLab
        $end=Get-CoastState $true
        Touch-Lx 842 $dock 1100
        $null=Get-CoastState $false
        Touch-Lx 196 $dock 1600
        Wait-RhythmLog $stamp 'sceneMemory event=exit worlds=0'
        # Inspect only this take before the vendor log buffer rotates.
        $report=Join-Path $out "$take-exit.json"
        Write-LxStageExit $labPid $stamp $report
        $record=Read-RhythmLog $stamp
        $pulse=@($record -match "rhythm kick $wanted mode=$mode ").Count
        if (($mode -eq 'OFF') -ne ($pulse -eq 0)) {throw "Unexpected kick count $pulse at $mode"}
        if([math]::Abs(($end-$start)-$Seconds) -gt 2.5) {throw "Check the audio clock in $take"}
        Copy-Item -LiteralPath "$logdir/lx-$clipName.mp4" -Destination $dest
        Write-Output "$take $start to $end seconds, $pulse visual kicks"
    } finally {
        Read-RhythmLog $stamp | Set-Content -Encoding utf8 -LiteralPath "$out/$take.log"
    }
}
