// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import TrackPlayer from 'react-native-track-player'
import { updateOptions, setVolume, setPlaybackRate, migratePlayerCache } from './utils'

// const listenEvent = () => {
//   TrackPlayer.addEventListener('playback-error', err => {
//     console.log('playback-error', err)
//   })
//   TrackPlayer.addEventListener('playback-state', info => {
//     console.log('playback-state', info)
//   })
//   TrackPlayer.addEventListener('playback-track-changed', info => {
//     console.log('playback-track-changed', info)
//   })
//   TrackPlayer.addEventListener('playback-queue-ended', info => {
//     console.log('playback-queue-ended', info)
//   })
// }

interface SetupOptions {
  volume: number
  playRate: number
  cacheSize: number
  isHandleAudioFocus: boolean
  isEnableAudioOffload: boolean
}

const setup = async({ volume, playRate, cacheSize, isHandleAudioFocus, isEnableAudioOffload }: SetupOptions) => {
  console.log('Cache Size', cacheSize * 1024)
  await migratePlayerCache()
  await TrackPlayer.setupPlayer({
    maxCacheSize: cacheSize * 1024,
    maxBuffer: 1000,
    waitForBuffer: true,
    handleAudioFocus: isHandleAudioFocus,
    audioOffload: isEnableAudioOffload,
    autoUpdateMetadata: false,
  })
  try {
    await updateOptions()
    await setVolume(volume)
    await setPlaybackRate(playRate)
    global.lx.playerStatus.isInitialized = true
  } catch (err) {
    // Roll back only the just-created, not yet usable native service.
    await TrackPlayer.destroy().catch(() => {})
    throw err
  }
  // listenEvent()
}

// Two rapid presses can arrive before the native player is ready.
let pending: Promise<void> | null = null
const initial = async(options: SetupOptions) => {
  if (pending) return pending
  if (global.lx.playerStatus.isInitialized) return
  global.lx.playerStatus.isIniting = true
  pending = setup(options).finally(() => {
    global.lx.playerStatus.isIniting = false
    pending = null
  })
  return pending
}

const isInitialized = () => global.lx.playerStatus.isInitialized && !pending


export {
  initial,
  isInitialized,
  setVolume,
  setPlaybackRate,
}

export {
  setResource,
  setPause,
  setPlay,
  setCurrentTime,
  getDuration,
  setStop,
  resetPlay,
  getPosition,
  updateMetaData,
  onStateChange,
  isEmpty,
  useBufferProgress,
  initTrackInfo,
} from './utils'
