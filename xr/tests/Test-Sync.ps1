# Run ./xr/tests/Test-Sync.ps1 -Extended from the repository, with the
# PICO-OS6.cmd instance running. Only generated, per-run probe apps are used.
# -Extended -MergeChoices -Songs 2048 -HoldSeconds 1200 brings A back
# to the foreground after B's cold recovery. Browse or switch scenes in A.
# Leave playback, list loop, sync settings and the generated library alone.
param(
    [switch]$Extended,
    [switch]$MergeChoices,
    [ValidateRange(8,2048)][int]$Songs=512,
    [switch]$BuildOnly,
    [ValidatePattern('^[a-f0-9]{10}$')][string]$ReuseBuild,
    [string]$Server,
    [ValidateRange(0,86400)][int]$HoldSeconds=0
)
$ErrorActionPreference='Stop'
$root=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$parent=Split-Path $root
if (!$Server) { $Server=Join-Path $parent 'Logs/lx-references/sync-server' }
$Server=(Resolve-Path -LiteralPath $Server).Path
$scope=if ($ReuseBuild) { $ReuseBuild } else { [guid]::NewGuid().ToString('N').Substring(0,10) }
$out=Join-Path $root "xr/build/sync/apks-$scope"
$init=Join-Path $PSScriptRoot 'sync-probes.gradle'
$savedPath=$env:Path
$savedJdk=$env:JAVA_HOME
$savedSdk=$env:ANDROID_HOME
$savedRoot=$env:ANDROID_SDK_ROOT
$savedGradle=$env:GRADLE_USER_HOME
$savedEntry=$env:ENTRY_FILE
Push-Location -LiteralPath $root
try {
    # Only the Gradle-selected sync entry may run in these disposable clients.
    $env:ENTRY_FILE=$null
    if (!$BuildOnly) {
        $status=& (Join-Path $parent 'PICO-OS6.cmd') status | Out-String
        if ($status -notmatch 'QEMU\s+\d+[^\n]*5038 emulator-5580\b') { throw 'PICO-OS6.cmd status mismatch' }
    }
    $env:JAVA_HOME=Join-Path $parent 'Unity/Editors/6000.3.25f1/Editor/Data/PlaybackEngines/AndroidPlayer/OpenJDK'
    $env:ANDROID_HOME=Join-Path $env:LOCALAPPDATA 'Android/Sdk'
    $env:ANDROID_SDK_ROOT=$env:ANDROID_HOME
    $env:GRADLE_USER_HOME=Join-Path $parent 'Android/Gradle'
    $env:Path="$env:JAVA_HOME/bin;$env:ANDROID_HOME/build-tools/35.0.0;$env:ANDROID_HOME/platform-tools;$savedPath"
    Write-Output "Disposable Android scope $scope"
    if (!$ReuseBuild) {
        New-Item -Path $out -ItemType Directory | Out-Null
        foreach ($role in 'a','b') {
            Write-Output "Building scoped ARM64 probe $role"
            $log=Join-Path $out "$role-build.log"
            Push-Location -LiteralPath "$root/android"
            try {
                $build=@(':app:assembleLab','--offline','--no-daemon','--console=plain','--max-workers=2','--init-script',$init,
                    '-Pkotlin.compiler.execution.strategy=in-process',
                    '-Dorg.gradle.jvmargs=-Xmx3072m -XX:MaxMetaspaceSize=1024m -XX:ActiveProcessorCount=4 -Dfile.encoding=UTF-8',
                    '-PlxNdkVersion=24.0.8215888',"-PlxSyncRole=$role","-PlxSyncScope=$scope")
                & .\gradlew.bat @build *> $log
                if ($LASTEXITCODE) {
                    Get-Content -LiteralPath $log -Tail 35
                    throw "Probe $role failed. See $log"
                }
            } finally { Pop-Location }
            $artifact=@(Get-ChildItem -LiteralPath "$root/xr/build/sync-app/outputs/apk/lab" -File -Filter '*.apk')
            if ($artifact.Count -ne 1) { throw 'Expected one isolated Lab artifact' }
            $info=& aapt dump badging $artifact[0].FullName | Out-String
            $pkg="cn.toside.music.mobile.xr.probe$role.r$scope"
            if (!$info.Contains("package: name='$pkg'") -or !$info.Contains("native-code: 'arm64-v8a'")) {
                throw 'Probe APK identity or ABI mismatch'
            }
            Copy-Item -LiteralPath $artifact[0].FullName -Destination (Join-Path $out "$role.apk")
        }
    }
    if ($BuildOnly) {
        Write-Output "Ready for Test-Sync.ps1 -Extended -ReuseBuild $scope"
    } else {
        $check=@('-B','-X','utf8','xr/tests/sync_check.py',$Server,'--scope',$scope,'--songs',"$Songs")
        if ($Extended -or $MergeChoices -or $HoldSeconds) { $check+='--extended' }
        if ($MergeChoices) { $check+='--merge-choices' }
        if ($HoldSeconds) { $check+=@('--hold-seconds',"$HoldSeconds") }
        & python @check
        if ($LASTEXITCODE) { throw "Scoped sync test failed for $scope" }
    }
} finally {
    Pop-Location
    $env:Path=$savedPath
    $env:JAVA_HOME=$savedJdk
    $env:ANDROID_HOME=$savedSdk
    $env:ANDROID_SDK_ROOT=$savedRoot
    $env:GRADLE_USER_HOME=$savedGradle
    $env:ENTRY_FILE=$savedEntry
}
