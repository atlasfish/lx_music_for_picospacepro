// Only catalog-lab.gradle can select this entry. Run the normal bootstrap
// synchronously, then patch providers before asynchronous data initialization.
require('../../index')
const { NativeModules, Image, DeviceEventEmitter } = require('react-native')
const { lab, applicationId } = NativeModules.LXRoom
if (!lab || !/^cn\.toside\.music\.mobile\.xr\.catalog\.r[a-f0-9]{10}$/.test(applicationId)) {
  throw new Error('LX_CATALOG_LAB_V1 requires its own sandbox')
}
const covers = [
  'asset:///listening/coast.png',
  Image.resolveAssetSource(require('../../src/theme/themes/images/china_ink.jpg')).uri,
  'asset:///space/sunset.jpg',
  Image.resolveAssetSource(require('../../src/theme/themes/images/myzcbg.jpg')).uri,
  'asset:///listening/egret.png',
  Image.resolveAssetSource(require('../../src/theme/themes/images/jqbg.jpg')).uri,
  'asset:///space/blue.jpg',
]
require('./catalog-fixture').install(require('../../src/utils/musicSdk').default, covers,
  () => NativeModules.LXRoom.installSamples())

// Opt in through a separate bundle entry with -Cabinet. The standard catalog
// entry keeps its original library.
module.exports.enableCabinetFixture = () =>
  require('./cabinet-fixture').install(NativeModules.LXRoom, DeviceEventEmitter, covers)

// Stage private test documents only. Opening them is a separate, explicit action.
const report = message => console.log('LX_CATALOG_FILES ' + message)
void require('./catalog-files').prepare({
  room: NativeModules.LXRoom,
  fs: {
    ...require('../../src/utils/fs'),
    // The shared LX wrapper only exports moveFile. Copy the packaged track
    // with the file system's native cp so the original remains untouched.
    copyFile: require('react-native-file-system').FileSystem.cp,
  },
  media: require('../../src/utils/localMediaMetadata'),
  backup: require('../../src/utils/tools'),
  report,
}).catch(error => report('setup failed ' + error.message))
