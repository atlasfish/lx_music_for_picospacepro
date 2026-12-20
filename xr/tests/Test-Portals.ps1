# Starts from the top of the lab Listen page in Chinese on Sunset Rail.
# Use the isolated lab only, with an already running PICO-OS6.cmd --ui-control instance.
param([string]$Run='portals', [switch]$Capture, [switch]$CheckQueue)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Emulator.ps1"
if($Run -notmatch '^[A-Za-z0-9_-]+$'){throw 'Choose a simple run name'}
$lp=adb @adbArgs shell pidof $lab
$active=adb @adbArgs shell dumpsys activity activities |Select-String 'ResumedActivity:'
if(!$lp -or !($active -match 'cn\.toside\.music\.mobile\.xr\.lab/')) {throw 'Open the lab player first'}
$y=Show-LxLab
$dock=$y+438
$log="$logdir/lx-$Run.log"
$stamp=adb @adbArgs shell date '+%m-%d_%H:%M:%S.000'
$stamp=$stamp.Trim().Replace('_',' ')
function Read-PortalLog {
    adb @adbArgs logcat -d -T $stamp --pid=$lp -v threadtime LXRoom:I LXStage:V AndroidRuntime:E '*:S' |
        Set-Content -Encoding utf8 -LiteralPath $log
    if ($LASTEXITCODE) { throw 'Cannot read the lab scene log' }
}
function Wait-PortalStep([int]$index,[string]$scene) {
    # Cold asset loads and recording both affect frame times. Do not aim the
    # next gesture at the hidden dock or accept an earlier visit to this scene.
    $timer=[Diagnostics.Stopwatch]::StartNew()
    do {
        Read-PortalLog
        $rows=Get-Content -LiteralPath $log
        if($rows -match 'FATAL EXCEPTION|Failed to open|Could not release') {
            throw "Scene error on the way to $scene. See $log"
        }
        $ready=@($rows -match 'stage ready [A-Z]+ ms=')
        if ($ready.Count -ge $index) {
            if ($ready.Count -ne $index -or $ready[-1] -notmatch "stage ready $scene ms=") {
                throw "Unexpected scene at step $index. See $log"
            }
            Start-Sleep -Milliseconds 550
            return
        }
        Start-Sleep -Milliseconds 180
    } while ($timer.Elapsed.TotalSeconds -lt 18)
    throw "Scene $scene did not finish transition $index. See $log"
}
function Invoke-WindowRoute {
    Touch-Lx 882 $y 1800
    Wait-PortalStep 1 'TRAIN'
    $buttons=@{TRAIN=283;HYPER=359;RAIN=436}
    $index=1
    foreach($scene in 'RAIN','HYPER','TRAIN','HYPER','RAIN','TRAIN') {
        Touch-Lx $buttons[$scene] $dock 1600
        Wait-PortalStep (++$index) $scene
    }
    Touch-Lx 196 $dock 1700
}
function Save-QueueAndLyrics([string]$Phase) {
    # Inspect the very same session on both sides of the entire route.
    # Avoid altering the playlist or seeking while capturing these frames.
    $top=Show-LxLab
    Touch-Lx 398 $top 800
    Save-LxFrame "$Run-$Phase-queue" 1080
    Touch-Lx 260 $top 800
    Save-LxFrame "$Run-$Phase-lyrics" 1080
}
# Select the first sample, then seek near the start to keep one track for
# the full six-way route even if LX resumed a previous playback position.
Touch-Lx 799 ($y+193) 1050
Touch-Lx 799 ($y+136) 1550
Touch-Lx 431 ($y+463) 900
Read-PortalLog
$lastSong=Select-String -Path $log -Pattern 'player id=' | Select-Object -Last 1
if(!$lastSong -or $lastSong.Line -notmatch 'local__lx_xr_coast playing=true') {
    if(!$lastSong -or $lastSong.Line -notmatch 'local__lx_xr_coast playing=false') {
        throw 'Select the first built-in track from the sample list and retry'
    }
    Touch-Lx 274 ($y+464) 1700
    Read-PortalLog
    $lastSong=Select-String -Path $log -Pattern 'player id=' | Select-Object -Last 1
    if($lastSong.Line -notmatch 'local__lx_xr_coast playing=true') { throw 'Lab audio has not started' }
}
if ($CheckQueue) { Save-QueueAndLyrics 'before' }
try {
    if ($Capture) { Save-LxClip $Run { Invoke-WindowRoute } }
    else { Invoke-WindowRoute }
} finally { Read-PortalLog }
Save-LxFrame "$Run-return" 920
if ($CheckQueue) {
    Save-QueueAndLyrics 'after'
    Read-PortalLog
}
Write-LxStageExit $lp $stamp "$logdir/lx-$Run-exit.json"
$report=python -B "$PSScriptRoot/portal_check.py" $log
if (!$report) { throw "No portal report for $log" }
$report | Set-Content -Encoding utf8 "$logdir/lx-$Run.json"
$result=Get-Content "$logdir/lx-$Run.json" -Raw | ConvertFrom-Json
$result.reveals | Select-Object source,destination,loadAndRevealMs | Format-Table
if ($result.issues.Count) { throw ($result.issues -join '; ') }
