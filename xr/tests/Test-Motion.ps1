# Uses the Kotlin compiler packaged with this project's Gradle distribution.
# No ADB, Android install, daemon or network. Run after the first offline build.
param([string]$JavaHome=$env:JAVA_HOME, [string]$GradleHome=$env:GRADLE_USER_HOME, [switch]$WithPortalPose)
$ErrorActionPreference='Stop'
$root=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$parent=Split-Path $root
if (!$JavaHome) { $JavaHome=Join-Path $parent 'Unity/Editors/6000.3.25f1/Editor/Data/PlaybackEngines/AndroidPlayer/OpenJDK' }
if (!$GradleHome) { $GradleHome=Join-Path $parent 'Android/Gradle' }
$java=Join-Path $JavaHome 'bin/java.exe'
$dist=Join-Path $GradleHome 'wrapper/dists/gradle-8.10.2-bin'
$lib=(Get-ChildItem -LiteralPath $dist -Filter 'kotlin-compiler-embeddable-*.jar' -File -Recurse | Select-Object -First 1).DirectoryName
if (!$lib) { throw 'Build the project first so its Gradle distribution is available' }
$stdlib=(Get-ChildItem -LiteralPath $lib -Filter 'kotlin-stdlib-*.jar' -File | Select-Object -First 1).FullName
$sources=Join-Path $root 'android/app/src/main/java/cn/toside/music/mobile/xr'
$out=Join-Path $root 'xr/build/tests'
New-Item -ItemType Directory -Force -Path $out | Out-Null
$jar=Join-Path $out 'MotionTests.jar'
& $java '-Xmx384m' '-XX:ActiveProcessorCount=2' -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $stdlib -d $jar "$sources/TrackFilter.kt" "$sources/CoverUri.kt" "$PSScriptRoot/TrackFilterTest.kt" "$sources/DeckMotion.kt" "$sources/Cabinet.kt" "$PSScriptRoot/CabinetTest.kt" "$sources/DepthRelief.kt" "$PSScriptRoot/DepthReliefTest.kt" "$sources/ReliefCache.kt" "$PSScriptRoot/ReliefCacheTest.kt" "$sources/CoverField.kt" "$sources/CoverSpace.kt" "$sources/DepthCut.kt" "$sources/CoverMatte.kt" "$sources/CoverLayers.kt" "$PSScriptRoot/CoverSpaceTest.kt" "$PSScriptRoot/DepthCutTest.kt" "$PSScriptRoot/CoverLayersTest.kt" "$sources/DeckPose.kt" "$PSScriptRoot/DeckPoseTest.kt" "$PSScriptRoot/DeckPlacementTest.kt" "$sources/WindowExpansion.kt" "$PSScriptRoot/DeckMotionTest.kt" "$PSScriptRoot/WindowExpansionTest.kt" "$sources/MeshUploadPacer.kt" "$PSScriptRoot/MeshUploadPacerTest.kt" "$sources/SceneChoice.kt" "$PSScriptRoot/SceneChoiceTest.kt" "$sources/StageEye.kt" "$PSScriptRoot/StageEyeTest.kt" "$sources/StageExitGate.kt" "$PSScriptRoot/StageExitGateTest.kt" "$sources/StageCaption.kt" "$PSScriptRoot/StageCaptionTest.kt" "$sources/ScrubberTrack.kt" "$PSScriptRoot/ScrubberTrackTest.kt"
if ($LASTEXITCODE) { throw 'Cannot compile motion tests' }
foreach ($test in 'TrackFilterTestKt','CabinetTestKt','DepthReliefTestKt','ReliefCacheTestKt','CoverSpaceTestKt','DepthCutTestKt','CoverLayersTestKt','DeckMotionTestKt','DeckPoseTestKt','DeckPlacementTestKt','WindowExpansionTestKt','MeshUploadPacerTestKt','SceneChoiceTestKt','StageEyeTestKt','StageExitGateTestKt','StageCaptionTestKt','ScrubberTrackTestKt') {
    & $java '-Xmx64m' -cp "$jar;$stdlib" "cn.toside.music.mobile.xr.$test"
    if ($LASTEXITCODE) { throw "Failure in $test" }
}

if ($WithPortalPose) {
    # Exercise the exact PICO math implementation with the local SDK. The
    # extracted jar is a build artifact, never an app or handoff dependency.
    $foundation=Join-Path $GradleHome 'caches/modules-2/files-2.1/com.pico.spatial.foundation/foundation/6.3.4'
    $aar=Get-ChildItem -LiteralPath $foundation -Filter 'foundation-6.3.4.aar' -File -Recurse | Select-Object -First 1
    if (!$aar) { throw 'Build the PICO target first to cache the 6.3.4 foundation AAR.' }
    $sdk=Join-Path $out 'math-api-foundation-6.3.4.jar'
    $archive=[IO.Compression.ZipFile]::OpenRead($aar.FullName)
    try {
        [IO.Compression.ZipFileExtensions]::ExtractToFile($archive.GetEntry('classes.jar'),$sdk,$true)
    } finally { $archive.Dispose() }
    & $java '-Xmx128m' '-XX:ActiveProcessorCount=2' -cp "$jar;$sdk;$stdlib" "$PSScriptRoot/PortalPoseCheck.java"
    if ($LASTEXITCODE) { throw 'Invalid portal pose or stereo coverage.' }
}
