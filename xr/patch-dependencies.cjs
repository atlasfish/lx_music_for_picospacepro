// Minimal, idempotent changes to the sources pinned in package-lock.json.
// Refuse a changed upstream signature rather than producing a half-wired APK.
const fs = require('node:fs')
const path = require('node:path')
function replace(file, before, after) {
  const target = path.join(__dirname, '..', 'node_modules', file)
  const source = fs.readFileSync(target, 'utf8').replace(/\r\n/g, '\n')
  if (source.includes(after)) return
  if (source.split(before).length !== 2) throw new Error('Recheck XR adapter for ' + file)
  fs.writeFileSync(target, source.replace(before, () => after))
}

// Gradle 8.10's Jvm.current is annotated non-null. Keep -Werror on.
replace('@react-native/gradle-plugin/src/main/kotlin/com/facebook/react/ReactPlugin.kt',
  'Jvm.current()?.javaVersion?.majorVersion', 'Jvm.current().javaVersion?.majorVersion')

// A single post-decode processor on the same Media3 player. The upstream
// service, cache, queue, audio focus and notifications retain ownership.
replace('react-native-track-player/android/src/main/java/com/guichaguri/trackplayer/service/MusicManager.java',
  'DefaultRenderersFactory renderersFactory = new DefaultRenderersFactory(service);',
  'DefaultRenderersFactory renderersFactory = new cn.toside.xr.audio.RoomRenderers(service);')

// The RNN navigator must own the splash, modal and overlay layers inside AndroidView.
// Its normal setRoot() removes the first child of its content container.
replace('react-native-navigation/lib/android/app/src/main/java/com/reactnativenavigation/NavigationActivity.java',
  'navigator.setContentLayout(findViewById(android.R.id.content));',
  'navigator.setContentLayout(navigationContent());\n    }\n\n    protected android.view.ViewGroup navigationContent() {\n        return findViewById(android.R.id.content);')
