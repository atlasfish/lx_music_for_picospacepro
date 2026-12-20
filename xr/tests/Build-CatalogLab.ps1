# Compile only. No emulator, installation, or device access.
param([switch]$OmitRain, [switch]$ExitFaults, [switch]$StaticCabin, [switch]$Cabinet, [switch]$Offline)
$ErrorActionPreference='Stop'
$root=(Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$parent=Split-Path $root
$scope=[guid]::NewGuid().ToString('N').Substring(0,10)
$pkg="cn.toside.music.mobile.xr.catalog.r$scope"
$out=Join-Path $root "xr/build/catalog/$scope"
$init=Join-Path $PSScriptRoot 'catalog-lab.gradle'
$log=Join-Path $out 'build.log'
$previous=@{}
foreach ($name in 'Path','JAVA_HOME','ANDROID_HOME','ANDROID_SDK_ROOT','GRADLE_USER_HOME','ENTRY_FILE') {
    $previous[$name]=[Environment]::GetEnvironmentVariable($name,'Process')
}
New-Item -Path $out -ItemType Directory | Out-Null
Push-Location -LiteralPath "$root/android"
try {
    . (Join-Path $PSScriptRoot '../tools/Android-Environment.ps1')
    $aapt=Join-Path $env:ANDROID_HOME 'build-tools/35.0.0/aapt.exe'
    Write-Output "Building $pkg. Log $log"
    $build=@(':app:assembleLab','--no-daemon','--console=plain','--max-workers=2','--init-script',$init,
        '-Pkotlin.compiler.execution.strategy=in-process',
        '-Dorg.gradle.jvmargs=-Xmx3072m -XX:MaxMetaspaceSize=1024m -XX:ActiveProcessorCount=4 -Dfile.encoding=UTF-8',
        '-PlxNdkVersion=24.0.8215888',"-PlxCatalogScope=$scope")
    if ($Offline) { $build+='--offline' }
    if ($OmitRain) { $build+='-PlxOmitRain=true' }
    if ($ExitFaults) { $build+='-PlxExitFaults=true' }
    if ($StaticCabin) { $build+='-PlxStaticCabin=true' }
    if ($Cabinet) { $build+='-PlxCabinet=true' }
    & .\gradlew.bat @build *> $log
    if ($LASTEXITCODE) {
        Get-Content -LiteralPath $log -Tail 35
        throw "Catalog build failed. See $log"
    }
    $files=@(Get-ChildItem -LiteralPath "$out/app/outputs/apk/lab" -File -Filter '*.apk')
    if ($files.Count -ne 1) { throw 'Expected a single isolated APK' }
    $apk=$files[0].FullName
    $info=& $aapt dump badging $apk | Out-String
    if ($LASTEXITCODE -or !$info.Contains("package: name='$pkg'") -or
        $info -notmatch "(?m)^native-code:\s+'arm64-v8a'[ \t]*\r?$" -or
        $info.Contains("android.permission.INTERNET")) { throw 'APK identity, ABI or network permission mismatch' }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip=[IO.Compression.ZipFile]::OpenRead($apk)
    try {
        $hasRain=$null -ne $zip.GetEntry('assets/space/ridge.glb')
        if ($hasRain -eq $OmitRain.IsPresent) { throw 'Unexpected ridge.glb packaging' }
        $hasExitFaults=$null -ne $zip.GetEntry('assets/LX_CATALOG_EXIT_FAULTS')
        if ($hasExitFaults -ne $ExitFaults.IsPresent) { throw 'Unexpected exit fault fixture' }
        $hasLightProfile=$null -ne $zip.GetEntry('assets/space/visibility.lut')
        if ($hasLightProfile -eq $StaticCabin.IsPresent) { throw 'Unexpected lighting profile packaging' }
        foreach ($file in Get-ChildItem -LiteralPath "$root/android/app/src/main/assets/space" -File) {
            if ($OmitRain -and $file.Name -eq 'ridge.glb') { continue }
            if ($StaticCabin -and $file.Name -eq 'visibility.lut') { continue }
            if (!$zip.GetEntry("assets/space/$($file.Name)")) { throw "Missing scene asset $($file.Name)" }
        }
        $reader=[IO.StreamReader]::new($zip.GetEntry('assets/index.android.bundle').Open(),[Text.Encoding]::ASCII,$false)
        try {
            if (!$reader.ReadToEnd().Contains('LX_CATALOG_LAB_V1')) { throw 'Catalog marker missing from bundle' }
        } finally { $reader.Dispose() }
    } finally { $zip.Dispose() }
    # A subsequent scoped Lab build may clean the prior Gradle APK output.
    # Keep the verified artifact and its manifest outside that task's tree.
    $export=Join-Path $out 'package'
    New-Item -Path $export -ItemType Directory | Out-Null
    $record=Join-Path $files[0].DirectoryName 'output-metadata.json'
    $meta=Get-Content -LiteralPath $record -Raw | ConvertFrom-Json
    if ($meta.applicationId -ne $pkg -or $meta.elements.Count -ne 1 -or
        $meta.elements[0].outputFile -ne $files[0].Name) { throw 'Catalog metadata mismatch' }
    Copy-Item -LiteralPath $apk,$record -Destination $export
    $file=Join-Path $export $files[0].Name
    $hash=(Get-FileHash -LiteralPath $apk).Hash
    if ((Get-FileHash -LiteralPath $file).Hash -ne $hash) { throw 'Catalog APK copy mismatch' }
    "$hash  $($files[0].Name)" | Set-Content -LiteralPath "$file.sha256" -Encoding ascii
    Write-Output "Package $pkg" 'ABI arm64-v8a' 'INTERNET absent' "ridge.glb present $hasRain" "Exit fault fixture $hasExitFaults" "Lighting profile present $hasLightProfile" "APK $file"
} finally {
    Pop-Location
    foreach ($name in $previous.Keys) {
        # PowerShell can coerce a missing variable to an empty string when
        # invoking SetEnvironmentVariable. Metro treats an empty ENTRY_FILE
        # as a path to the project directory on the next build.
        if ($null -eq $previous[$name]) {
            Remove-Item -LiteralPath "Env:$name" -ErrorAction SilentlyContinue
        } else {
            [Environment]::SetEnvironmentVariable($name,$previous[$name],'Process')
        }
    }
}
