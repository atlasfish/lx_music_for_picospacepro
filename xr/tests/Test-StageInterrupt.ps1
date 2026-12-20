# Ordinary, isolated Lab only. Start on Listen with Sunset Rail selected.
# With -SystemHome the OS can ask the tester to confirm leaving the Lab.
[CmdletBinding()]
param(
    [ValidatePattern('^[A-Za-z0-9_-]{1,36}$')][string]$Run='interrupt',
    [switch]$SystemHome,
    [ValidateRange(1,3)][int]$AtStep=1,
    [ValidateSet('TRAIN','RAIN','HYPER')][string]$From='TRAIN',
    [ValidateSet('RAIN','TRAIN','HYPER')][string]$To='RAIN'
)
$ErrorActionPreference='Stop'
. "$PSScriptRoot/Emulator.ps1"
if ($From -eq $To) {throw 'Select a different destination'}
$lp=adb @adbArgs shell pidof $lab
$output=Join-Path $logdir "lx-$Run"
if (Test-Path -LiteralPath "$output-exit.json") {throw 'Use a fresh run name'}
function Assert-InterruptLab {
    $active=adb @adbArgs shell dumpsys activity activities | Select-String 'ResumedActivity:'
    if ($lp -notmatch '^[1-9][0-9]+$' -or !($active -match [regex]::Escape("$lab/")) -or
        (adb @adbArgs shell pidof $lab) -ne $lp) {throw 'Ordinary Lab lost the foreground'}
}
function Read-InterruptLog {
    $lines=adb @adbArgs logcat -d -T $stamp --pid=$lp -v threadtime LXRoom:I LXStage:W AndroidRuntime:E '*:S'
    if ($LASTEXITCODE) {throw 'Could not read scene events'}
    return $lines
}
function Wait-InterruptEvent([string]$Pattern, [int]$Seconds=12) {
    $timer=[Diagnostics.Stopwatch]::StartNew()
    do {
        $events=Read-InterruptLog
        if ($events -match 'FATAL EXCEPTION|Failed to open|Could not release') {throw 'Scene error'}
        if ($events -match $Pattern) {return}
        Start-Sleep -Milliseconds 90
    } while ($timer.Elapsed.TotalSeconds -lt $Seconds)
    throw "Event timed out: $Pattern"
}
Assert-InterruptLab
$y=Show-LxLab
$stamp=(adb @adbArgs shell date '+%m-%d_%H:%M:%S.000').Trim().Replace('_',' ')
try {
    Touch-Lx 882 $y 1700
    Wait-InterruptEvent "stage ready $From ms="
    Start-Sleep -Milliseconds 540
    Assert-InterruptLab
    $buttons=@{TRAIN=283;HYPER=359;RAIN=436}
    Touch-Lx $buttons[$To] ($y+438) 100
    Wait-InterruptEvent "portal step $AtStep .*from=$From to=$To"
    Assert-InterruptLab
    if ((Read-InterruptLog) -match "stage ready $To ms=") {throw 'Missed the live preview'}
    if ($SystemHome) {
        adb @adbArgs shell input keyevent KEYCODE_HOME
        Write-Output 'If prompted, confirm Back to Home in the simulator.'
        Wait-InterruptEvent 'stage stopped' 75
    } else {
        adb @adbArgs shell input keyevent KEYCODE_BACK
    }
    Wait-InterruptEvent 'stage exited'
    Start-Sleep -Milliseconds 2200
    Assert-InterruptLab
    $null=Show-LxLab
    Save-LxFrame "$Run-return" 1080
} finally {
    Read-InterruptLog | Set-Content -LiteralPath "$output.log" -Encoding utf8
    Write-LxStageExit $lp $stamp "$output-exit.json"
}
$result=Get-Content "$output-exit.json" -Raw|ConvertFrom-Json
if ($result.lookupFailures -or $result.missingAppExitMarkers -or $result.destroyedStages -ne 1) {
    throw 'Stage cleanup did not pass'
}
$events=Get-Content "$output.log"
$exits=@($result.events | Where-Object event -eq 'sceneMemory exit')
if ($exits.Count -eq 0 -or ($exits | Where-Object worlds -ne 0) -or
    (!$SystemHome -and ($events -match "stage ready $To ms="))) {throw 'Unexpected final state'}
$noCache=$null -ne $result.sceneLifecycleAnomalies
if ($noCache) {
    $lifecycle=$result.sceneLifecycleAnomalies
    if ($lifecycle.unexpectedWorldCounts -or $lifecycle.unexpectedSceneOrder -or
        $lifecycle.unexpectedScenePreloads) {throw 'Unexpected scene retention or preload'}
    if (!($result.events | Where-Object event -eq 'sceneMemory entered') -or
        !($result.events | Where-Object event -eq "sceneMemory ready-$From")) {
        throw 'Missing initial scene memory markers'
    }
    if (!($result.events | Where-Object event -eq "sceneMemory unloaded-$From") -or
        !($result.events | Where-Object { $_.event -eq 'stage loaded' -and $_.scene -eq $To })) {
        throw 'The switch did not unload the initial scene and load the target'
    }
    if (!$SystemHome -and ($result.events | Where-Object event -eq "sceneMemory ready-$To")) {
        throw 'The interrupted scene became ready'
    }
    if ($From -in @('TRAIN','RAIN') -and !($result.events | Where-Object {
        $_.event -eq 'mesh detach' -and $_.mesh -eq 'LakeFlock' -and $_.total -eq 1
    })) {throw 'Missing gull mesh detach for the initial scene'}
}
$intents=@($result.events | Where-Object event -eq 'stage exit intent')
if (!$SystemHome -and ($noCache -or $intents.Count -gt 0)) {
    # Build 102 clears the active scene while revealing the target.
    $expectedSource=if ($noCache) {'ROOM'} else {$From}
    if ($intents.Count -ne 1 -or $intents[0].source -ne $expectedSource -or $intents[0].target -ne $To) {
        throw 'Back did not arrive during the intended live reveal'
    }
    $pending=@($events -match 'stage exit requested frames=')
    if ($pending.Count -ne 1) {throw 'Expected one exit request after Back'}
    $reloaded=@($result.events | Where-Object event -eq 'scene prepared')
    if ($reloaded.Count -gt 0 -and $reloaded[-1].scene -ne $From) {
        throw 'An interrupted scene replaced the previous destination'
    }
    $events -match 'stage exit intent '
    $pending[0]
}
if ($SystemHome -and !($events -match 'closing hidden stage')) {
    Write-Warning 'The system closed its own stage. Check whether the hidden-stage path was exercised.'
}
Write-Output "PASS $From -> $To. Inspect $output.log and $output-exit.json."
