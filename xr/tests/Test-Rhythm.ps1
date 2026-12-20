# From the repo, run ./xr/tests/Test-Rhythm.ps1. No Android device is used.
param([string]$JavaHome=$env:JAVA_HOME, [string]$Ffmpeg, [switch]$Stress)
$ErrorActionPreference='Stop'
$root=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
if (!$JavaHome) {
    $JavaHome=Join-Path (Split-Path $root) 'Unity/Editors/6000.3.25f1/Editor/Data/PlaybackEngines/AndroidPlayer/OpenJDK'
}
$javac=Join-Path $JavaHome 'bin/javac.exe'
$java=Join-Path $JavaHome 'bin/java.exe'
if (!(Test-Path -LiteralPath $javac)) {
    $javac=(Get-Command javac -CommandType Application).Source
    $java=(Get-Command java -CommandType Application).Source
}
Push-Location -LiteralPath $root
try {
    $out='xr/build/tests/rhythm'
    $audio='xr/audio/cn/toside/xr/audio'
    $scene='android/app/src/main/java/cn/toside/music/mobile/xr'
    New-Item -ItemType Directory -Force -Path $out | Out-Null
    $sources=@("$audio/MusicMeter.java", "$audio/RoomMix.java", "$scene/WaveField.java", "$scene/RhythmDrive.java",
        "$scene/GullFlight.java", "$scene/ReflectionWind.java", "xr/tests/GullFlightTest.java",
        "$scene/SceneMeasurements.java", "xr/tests/RoomMixTest.java", "xr/tests/MusicMeterTest.java", "xr/tests/RhythmSceneTest.java")
    & $javac -encoding UTF-8 -d $out @sources
    if ($LASTEXITCODE) { throw 'Rhythm test compilation failed' }
    if (!$Ffmpeg) {
        $Ffmpeg=(Get-ChildItem xr/build/capture -Recurse -Filter 'ffmpeg*.exe' -ErrorAction SilentlyContinue | Select-Object -First 1).FullName
        if (!$Ffmpeg) { $Ffmpeg=(Get-Command ffmpeg -CommandType Application -ErrorAction SilentlyContinue).Source }
    }
    $fixtures=@()
    if ($Ffmpeg) {
        foreach ($track in 'coast','egret','orbit') {
            & $Ffmpeg -loglevel error -threads 1 -y -i "android/app/src/main/assets/listening/$track.ogg" -ac 2 -ar 44100 -f s16le "$out/$track.pcm"
            if ($LASTEXITCODE) { throw "Cannot read $track.ogg" }
            $fixtures+="$out/$track.pcm"
        }
    } else { Write-Output 'ffmpeg unavailable. Running all synthetic tests without the three bundled tracks.' }
    & $java -cp $out RoomMixTest
    if ($LASTEXITCODE) { throw 'RoomMix regression' }
    & $java -cp $out cn.toside.xr.audio.MusicMeterTest @fixtures
    if ($LASTEXITCODE) { throw 'MusicMeter regression' }
    & $java -Xmx32m -cp $out cn.toside.music.mobile.xr.GullFlightTest
    if ($LASTEXITCODE) { throw 'GullFlight regression' }
    $sceneArguments=@()
    if ($Stress) { $sceneArguments+='--stress' }
    & $java -Xmx32m -cp $out cn.toside.music.mobile.xr.RhythmSceneTest @sceneArguments
    if ($LASTEXITCODE) { throw 'RhythmScene regression' }
} finally {
    Pop-Location
}
