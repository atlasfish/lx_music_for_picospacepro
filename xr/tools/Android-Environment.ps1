# Dot-sourced inside the build scripts' environment save/restore scope.
# Prefer an explicit JDK, SDK and Gradle cache. A neighbouring offline toolchain
# is optional and never required by a public checkout.
$workspace = (Resolve-Path (Join-Path $PSScriptRoot '../../..')).Path
if (!$env:JAVA_HOME) {
    $bundledJdk = Join-Path $workspace 'Unity/Editors/6000.3.25f1/Editor/Data/PlaybackEngines/AndroidPlayer/OpenJDK'
    if (Test-Path -LiteralPath "$bundledJdk/bin/javac.exe") {
        $env:JAVA_HOME = $bundledJdk
    } else {
        $javac = Get-Command 'javac.exe' -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($javac) { $env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent $javac.Source) }
    }
}
if (!$env:JAVA_HOME -or !(Test-Path -LiteralPath "$env:JAVA_HOME/bin/javac.exe")) {
    throw 'Set JAVA_HOME to a JDK 17 installation.'
}
if (!$env:ANDROID_HOME) {
    $env:ANDROID_HOME = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
}
if (!(Test-Path -LiteralPath "$env:ANDROID_HOME/build-tools/35.0.0/aapt.exe")) {
    throw 'Set ANDROID_HOME to an Android SDK with Build Tools 35.0.0.'
}
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$cache = Join-Path $workspace 'Android/Gradle'
if (!$env:GRADLE_USER_HOME -and (Test-Path -LiteralPath "$cache/wrapper/dists/gradle-8.10.2-bin")) {
    $env:GRADLE_USER_HOME = $cache
}
$env:Path = "$env:JAVA_HOME/bin;$env:ANDROID_HOME/build-tools/35.0.0;$env:ANDROID_HOME/platform-tools;$env:Path"
$env:ENTRY_FILE = $null
