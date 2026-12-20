# Build the developer-signed ARM64 PICO packages without running a desktop
# emulator or installing anything. From PowerShell 7 run ./xr/tools/Build-Player.ps1
[CmdletBinding()]
param(
    [ValidateSet('lab','preview','both')][string]$Variant = 'both',
    [ValidateRange(1,4)][int]$Workers = 2,
    [switch]$WithFirstRun,
    [switch]$Offline,
    [string]$Label = 'player',
    [string]$Output
)
$ErrorActionPreference = 'Stop'
if ($Label -notmatch '^[a-zA-Z0-9_.-]{1,48}$') {throw 'Invalid build label.'}
$repo = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$parent = Split-Path -Parent $repo
if ($Output) { $Output = [IO.Path]::GetFullPath($Output, $PWD.Path) }
$saved = @{}
foreach ($key in 'JAVA_HOME','ANDROID_HOME','ANDROID_SDK_ROOT','GRADLE_USER_HOME','Path','NODE_OPTIONS','ENTRY_FILE') {
    $saved[$key] = [Environment]::GetEnvironmentVariable($key)
}
Push-Location (Join-Path $repo 'android')
try {
    . (Join-Path $PSScriptRoot 'Android-Environment.ps1')
    $env:NODE_OPTIONS = '--max-old-space-size=1536'
    $logDir = Join-Path $repo 'xr/build/logs'
    [void][IO.Directory]::CreateDirectory($logDir)
    $log = Join-Path $logDir "lx-$Label.log"
    $kinds = if ($Variant -eq 'both') { 'lab','preview' } else { $Variant.ToLowerInvariant() }
    $build = @($kinds | ForEach-Object { ':app:assemble' + (Get-Culture).TextInfo.ToTitleCase($_) })
    if ($WithFirstRun) {
        $scope = [guid]::NewGuid().ToString('N').Substring(0,10)
        $build += @(':app:assembleFirstRun',"-PlxFirstRunScope=$scope")
        Write-Output "One-time first-launch sandbox cn.toside.music.mobile.xr.firstuse.r$scope"
    }
    if ($Offline) { $build += '--offline' }
    $build += @('--no-daemon','--console=plain',"--max-workers=$Workers",
        '-PlxNdkVersion=24.0.8215888', '-Pkotlin.compiler.execution.strategy=in-process',
        '-Dorg.gradle.jvmargs=-Xmx3072m -XX:MaxMetaspaceSize=1024m -XX:ActiveProcessorCount=4 -Dfile.encoding=UTF-8')
    & .\gradlew.bat @build *> $log
    if ($LASTEXITCODE) {
        Select-String -Path $log -Pattern '^e:|^> .*FAILED|error:|^Execution failed|^> Could not|^> A failure' | Select-Object -Last 15
        Get-Content $log -Tail 20
        throw "Build failed. See $log"
    }
    Get-Content $log -Tail 2
    foreach ($kind in $kinds) {
        $pkg = if ($kind -eq 'lab') { 'cn.toside.music.mobile.xr.lab' } else { 'cn.toside.music.mobile.xr' }
        $dir = Join-Path $repo "android/app/build/outputs/apk/$kind"
        $meta = Get-Content -LiteralPath "$dir/output-metadata.json" -Raw | ConvertFrom-Json
        if ($meta.applicationId -ne $pkg -or $meta.elements.Count -ne 1) {throw "Unexpected $kind metadata"}
        $apk = (Resolve-Path -LiteralPath "$dir/$($meta.elements[0].outputFile)").Path
        $info = & aapt dump badging $apk | Out-String
        if ($LASTEXITCODE -or !$info.Contains("package: name='$pkg'") -or !$info.Contains("native-code: 'arm64-v8a'")) {
            throw "Unexpected $kind package or ABI"
        }
        & apksigner verify $apk
        if ($LASTEXITCODE) { throw "Signature check failed for $kind" }
        $zip = [IO.Compression.ZipFile]::OpenRead($apk)
        try {
            foreach ($file in 'assets/index.android.bundle','assets/space/seat.rail','assets/room-colors.json','assets/listening/coast.ogg') {
                if (!$zip.GetEntry($file)) { throw "Missing asset $file" }
            }
        } finally { $zip.Dispose() }
        $hash = (Get-FileHash -Algorithm SHA256 $apk).Hash
        if ($Output) {
            $dest = if ($kind -eq 'lab') { Join-Path $Output Lab } else { $Output }
            New-Item -ItemType Directory -Force -Path $dest | Out-Null
            $name = "LX-Music-XR-v0.4-arm64-$kind.apk"
            $file = Join-Path $dest $name
            Copy-Item -LiteralPath $apk -Destination $file
            if ((Get-FileHash -Algorithm SHA256 $file).Hash -ne $hash) { throw 'APK copy mismatch' }
            "$hash  $name" | Set-Content -LiteralPath "$file.sha256" -Encoding ascii
        }
        "$kind $pkg $($meta.elements[0].versionName) $hash"
    }
} finally {
    Pop-Location
    foreach ($key in $saved.Keys) {
        if ($null -eq $saved[$key]) {
            Remove-Item -LiteralPath "Env:$key" -ErrorAction SilentlyContinue
        } else {
            [Environment]::SetEnvironmentVariable($key,$saved[$key],'Process')
        }
    }
}
