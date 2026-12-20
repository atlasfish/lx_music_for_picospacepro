# Dot-source from the repository root in PowerShell 7. Use only with an
# isolated local PICO-OS6.cmd start --ui-control session.
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$picoRoot = Split-Path -Parent $repoRoot
$pico = Join-Path $picoRoot 'PICO-OS6.cmd'
$client = Join-Path $picoRoot 'PICO/OS6-Local/Runtime/skills/emulator-test-server-client/client.py'
$logdir = Join-Path $picoRoot 'Logs'
$ff = (Get-ChildItem "$repoRoot/xr/build/capture" -Recurse -Filter 'ffmpeg*.exe' -ErrorAction SilentlyContinue | Select-Object -First 1).FullName
$lab = 'cn.toside.music.mobile.xr.lab'
$activity = 'cn.toside.music.mobile.MainActivity'
$adbArgs = @('-P','5038','-s','emulator-5580')
function Assert-LxInstance {
    if (-not ((& $pico status | Out-String) -match '5038 emulator-5580')) { throw 'PICO-OS6.cmd instance not running' }
}
Assert-LxInstance

function Get-LxEvents([int]$count=14) {
    $lp=adb @adbArgs shell pidof $lab
    if(!$lp){'LAB NOT RUNNING'; adb @adbArgs logcat -d -v brief -b crash -t 20;return}
    adb @adbArgs logcat -d --pid=$lp -v brief LXRoom:I ReactNativeJS:I AndroidRuntime:E LXDeck:I LXStage:I LXAudio:I '*:S' |
        Select-Object -Last $count | ForEach-Object {$_.Substring(0,[math]::Min($_.Length,260))}
}
function Write-LxStageExit([string]$AppPid,[string]$Since,[string]$Report) {
    # Keep the SDK and app logs on the same clock, scoped to this run and PID.
    if ($AppPid -notmatch '^[1-9][0-9]*$' -or (adb @adbArgs shell pidof $lab) -ne $AppPid) {
        throw 'The stage process changed before the exit check'
    }
    adb @adbArgs logcat -d -T $Since --pid=$AppPid -v threadtime LXRoom:I LifeCycle:I '*:E' |
        python -X utf8 -B "$PSScriptRoot/read_stage_exit.py" --pid $AppPid --package $lab --output $Report
    if ($LASTEXITCODE) { throw 'Cannot read SDK stage cleanup' }
    $events=Get-Content -LiteralPath $Report -Raw | ConvertFrom-Json
    if ($events.lookupFailures -or $events.destroyedStages -ne 1 -or $events.missingAppExitMarkers) {
        Write-Warning "Check SDK cleanup and exit events in $Report"
    }
}
function Get-LxSun {
    $lp=adb @adbArgs shell pidof $lab
    if(!$lp){Get-LxEvents;return}
    adb @adbArgs logcat -d --pid=$lp -v brief LXRoom:I LXStage:V AndroidRuntime:E '*:S' |
        Select-String 'sun mesh|sunlight|LXStage|stage ready|prepared|stage loaded|AndroidRuntime' | Select-Object -Last 28
}
function Get-LxHit([int]$num=6) {
    $lp=adb @adbArgs shell pidof $lab
    if(!$lp){return}
    adb @adbArgs logcat -d --pid=$lp -v brief | Select-String 'action=ACTION_DOWN|sui_hitTest\]\[.\] spatialHitTestResult|mAction=1,' | ForEach-Object {
        $_.Line -replace ', toolType.*','' -replace '^.*?rawZ=(.+?), kind=.*?mLocation3DX=(.+?), mLocation3DY=(.+?), .*$','Z $1  input $2 $3'
    } | Select-Object -Last $num | ForEach-Object { $_.Substring(0,[Math]::Min($_.Length,175)) }
}
function Save-LxFrame([string]$name,[int]$width=1080) {
    $frame="$logdir/lx-$name.png"
    $r=python -I -X utf8 $client --port 20182 screenshot --file-path $frame | ConvertFrom-Json
    if(!$r.ok){$r;throw "screenshot failed"}
    Add-Type -AssemblyName System.Drawing
    $file=[Drawing.Image]::FromFile($frame)
    $height=[int]($width*608/1080)
    $preview=[Drawing.Bitmap]::new($width,$height)
    $g=[Drawing.Graphics]::FromImage($preview)
    $g.InterpolationMode=[Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.DrawImage($file,0,0,$width,$height)
    $g.Dispose();$file.Dispose()
    $preview.Save("$logdir/lx-$name-view.png",[Drawing.Imaging.ImageFormat]::Png);$preview.Dispose()
}
function Touch-Lx([double]$X,[double]$Y,[int]$delay=700) {
    $look=@{keyframes=@(@{atMs=0;x=$X/1080;y=($Y+236)/1080;depthMeters=1.25})}|ConvertTo-Json -Compress -Depth 4
    $path='[{"hand":"right","keyframes":[{"atMs":0,"x":0.58,"y":0.72,"depthMeters":0.48,"gesture":"open"},{"atMs":350,"x":0.58,"y":0.72,"depthMeters":0.48,"gesture":"pinch"},{"atMs":530,"x":0.58,"y":0.72,"depthMeters":0.48,"gesture":"open"},{"atMs":720,"x":0.58,"y":0.72,"depthMeters":0.48,"gesture":"release"}]}]'
    $r=python -I -X utf8 $client --port 20182 hand-sequence --tracks $path --gaze $look --wait
    if($LASTEXITCODE){$r;throw "hand failed"}
    Start-Sleep -Milliseconds $delay
}
# The vendor sends a normal ReleaseGesture even if the last open keyframe
# is omitted. Neither variant emulates tracking loss. See DeckMotionTest.
function Drag-Lx([double]$X,[double]$Y,[double]$dx,[double]$dy,[double]$dz=0,[int]$delay=680,[Alias('Lose')][switch]$DirectRelease) {
    $gaze=@{keyframes=@(@{atMs=0;x=$X/1080;y=($Y+236)/1080;depthMeters=1.15})}|ConvertTo-Json -Compress -Depth 4
    $frames=@(@{atMs=0;x=.5;y=.65;depthMeters=.5;gesture='open'},@{atMs=330;x=.5;y=.65;depthMeters=.5;gesture='pinch'})
    foreach($i in 0..8){ $frames+=@{atMs=(500+110*$i);x=(.5+$dx*$i/8);y=(.65+$dy*$i/8);depthMeters=(.5+$dz*$i/8);gesture='pinch'} }
    if(!$DirectRelease){ $frames+=@{atMs=1530;x=(.5+$dx);y=(.65+$dy);depthMeters=(.5+$dz);gesture='open'} }
    $frames+=@{atMs=1750;x=(.5+$dx);y=(.65+$dy);depthMeters=(.5+$dz);gesture='release'}
    $track=ConvertTo-Json -InputObject @(@{hand='right';keyframes=$frames}) -Depth 5 -Compress
    $r=python -I -X utf8 $client --port 20182 hand-sequence --tracks $track --gaze $gaze --wait
    if($LASTEXITCODE){$r;throw "drag failed"}
    Start-Sleep -Milliseconds $delay
}
function Find-LxHeader {
    Save-LxFrame header
    $src=[Drawing.Bitmap]::new("$logdir/lx-header-view.png")
    # Locate the solid scene button for both room palettes. Require a row
    # of pixels inside it so a coloured edge or hover mark can't set the offset.
    $ys=@()
    try {
        foreach ($y in 27..162) {
            $votes=0
            foreach ($x in 861,872,881,894,906) {
                $col = $src.GetPixel($x,$y)
                if (($col.R -ge 232 -and $col.G -ge 172 -and $col.G -le 216 -and $col.B -lt 168) -or
                    ($col.R -ge 118 -and $col.R -le 180 -and $col.G -ge 43 -and $col.G -le 91 -and $col.B -lt 49)) { $votes++ }
            }
            if ($votes -ge 3) { $ys+=$y }
        }
    } finally { $src.Dispose() }
    if($ys.Count -ge 14 -and $ys.Count -le 44 -and $ys[-1]-$ys[0] -le 44) {
        return [math]::Round(($ys[-1]+$ys[0])/2)
    }
    return 0
}
function Show-LxLab {
    $y=Find-LxHeader
    if($y -eq 0){Start-Sleep -Milliseconds 1100; $y=Find-LxHeader}
    if($y -eq 0){throw "Check $logdir/lx-header.png"}
    return $y
}
function Install-LxLab([string]$ApkPath) {
    Assert-LxInstance
    if ($lab -cne 'cn.toside.music.mobile.xr.lab') {throw 'Ordinary Lab only'}
    if ($ApkPath) {
        # Probe builds may invalidate the ordinary Gradle output directory.
        # The exported Lab remains independent of those temporary build trees.
        $file=(Resolve-Path -LiteralPath $ApkPath).Path
        $check=(Get-Content -LiteralPath "$file.sha256" -Raw).Trim()
        if ($check -ne "$((Get-FileHash -LiteralPath $file).Hash)  $(Split-Path -Leaf $file)") {throw 'Invalid exported Lab checksum'}
    } else {
        $dir="$repoRoot/android/app/build/outputs/apk/lab"
        $meta=Get-Content -LiteralPath "$dir/output-metadata.json" -Raw | ConvertFrom-Json
        if($meta.elements.Count -ne 1 -or $meta.applicationId -ne $lab){throw 'Build the ordinary lab variant first'}
        $file=Join-Path $dir $meta.elements[0].outputFile
    }
    $info = (aapt dump badging $file | Out-String)
    if(!$info.Contains("package: name='$lab'") -or !$info.Contains("native-code: 'arm64-v8a'")) {throw 'Expecting the arm64 lab artifact'}
    adb @adbArgs install -r $file
    if ($LASTEXITCODE) {throw 'Lab install failed'}
    adb @adbArgs shell am start -n "$lab/$activity"
    Start-Sleep -Seconds 8
    Get-LxEvents 6
}
function Start-LxTestBuild([string]$label) {
    & "$repoRoot/xr/tools/Build-Player.ps1" -Variant lab -Label $label
    Install-LxLab
}
function Save-LxClip([string]$name,[scriptblock]$actions) {
    $clip="$logdir/lx-$name.mp4"
    $state=(python -I -X utf8 $client --port 20182 recording status | ConvertFrom-Json).data
    if($state.recording){throw 'Recording already active'}
    $status=python -I -X utf8 $client --port 20182 recording start --file-path $clip --no-capture-cursor | ConvertFrom-Json
    if(!$status.ok){$status;throw 'record start failed'}
    try { & $actions } finally {
        $end=python -I -X utf8 $client --port 20182 recording stop | ConvertFrom-Json
        if(!$end.ok){$end;throw 'record stop failed'}
    }
    Get-Item -LiteralPath $clip | Select-Object -Property Length,FullName
}
function Show-LxClip([string]$name,[string]$fps='2',[string]$tile='3x5',[int]$width=340) {
    & $ff -loglevel error -y -i "$logdir/lx-$name.mp4" -vf "fps=$fps,scale=$($width):-2,tile=$tile" -frames:v 1 "$logdir/lx-$name-view.png"
}
