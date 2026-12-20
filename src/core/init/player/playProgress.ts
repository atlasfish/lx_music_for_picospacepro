// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { updateListMusics } from '@/core/list'
import { handlePlay as syncLyric } from '@/core/lyric'
import { setMaxplayTime, setNowPlayTime, setProgress as updateProgress } from '@/core/player/progress'
import { setCurrentTime, getDuration, getPosition, isEmpty } from '@/plugins/player'
import { formatPlayTime2 } from '@/utils/common'
import { savePlayInfo } from '@/utils/data'
import { throttleBackgroundTimer } from '@/utils/tools'
import BackgroundTimer from 'react-native-background-timer'
import playerState from '@/store/player/state'
import settingState from '@/store/setting/state'
import { onScreenStateChange } from '@/utils/nativeModules/utils'
import { AppState } from 'react-native'
import { intervalSeconds } from './resume'

// Recheck the current item when a delayed save fires. A temporary/externally
// opened track must not replace the user's normal playlist resume point.
const saveCurrent = () => {
  const { musicInfo, listId, isTempPlay } = playerState.playMusicInfo
  const index = playerState.playInfo.playIndex
  if (!musicInfo || !listId || isTempPlay || index < 0 || musicInfo.id !== playerState.musicInfo.id) return
  const { nowPlayTime, maxPlayTime } = playerState.progress
  void savePlayInfo({
    musicId: musicInfo.id,
    listId,
    index,
    time: settingState.setting['player.isSavePlayTime'] && Number.isFinite(nowPlayTime) ? Math.max(0, nowPlayTime) : 0,
    maxTime: Number.isFinite(maxPlayTime) && maxPlayTime > 0 ? maxPlayTime : intervalSeconds(musicInfo),
  }).catch(() => { console.warn('Playback position could not be saved') })
}
const delaySavePlayInfo = throttleBackgroundTimer(saveCurrent, 2000)

export default () => {
  let updateTimeout: number | null = null
  let isScreenOn = true
  let positionRequest = 0
  let trackRevision = 0

  const sampleTime = () => {
    if (isEmpty()) return
    const request = ++positionRequest
    const id = playerState.musicInfo.id
    void getPosition().then(position => {
      if (request !== positionRequest || !id || id !== playerState.musicInfo.id ||
        !Number.isFinite(position) || position < 0) return
      setNowPlayTime(position)
      if (settingState.setting['player.isSavePlayTime'] && !playerState.playMusicInfo.isTempPlay) {
        if (playerState.isPlay) delaySavePlayInfo()
        else saveCurrent()
      }
    }).catch(() => { /* Player detached between poll and response. */ })
  }

  const getMaxTime = async() => {
    const revision = trackRevision
    const { musicInfo, listId, isTempPlay } = playerState.playMusicInfo
    if (!musicInfo) return
    const length = await getDuration().catch(() => 0)
    if (revision !== trackRevision || musicInfo.id !== playerState.musicInfo.id) return
    if (!Number.isFinite(length) || length <= 0) return
    setMaxplayTime(length)
    saveCurrent()
    if (listId && !isTempPlay && 'source' in musicInfo && !musicInfo.interval) {
      void updateListMusics([{
        id: listId,
        musicInfo: { ...musicInfo, interval: formatPlayTime2(length) },
      }]).catch(() => { /* A playlist can disappear during a sync. */ })
    }
  }

  const clearUpdateTimeout = () => {
    positionRequest++
    if (updateTimeout == null) return
    BackgroundTimer.clearInterval(updateTimeout)
    updateTimeout = null
  }
  const startUpdateTimeout = () => {
    clearUpdateTimeout()
    if (!playerState.isPlay || (!isScreenOn && !settingState.setting['player.isSavePlayTime'])) return
    const rate = settingState.setting['player.playbackRate']
    const delay = isScreenOn ? 1000 / (rate > 0 ? rate : 1) : 5000
    updateTimeout = BackgroundTimer.setInterval(sampleTime, delay)
    sampleTime()
  }

  const setProgress = (time: number, maxTime?: number) => {
    if (!playerState.musicInfo.id || !Number.isFinite(time)) return
    const maximum = maxTime != null && Number.isFinite(maxTime) && maxTime > 0 ? maxTime : playerState.progress.maxPlayTime
    const target = Math.max(0, maximum > 0 ? Math.min(time, maximum) : time)
    positionRequest++
    if (maxTime != null) updateProgress(target, maximum)
    else setNowPlayTime(target)
    if (!isEmpty()) void setCurrentTime(target).catch(() => { /* A switch invalidated the seek. */ })
    // The transport, a clicked lyric line and Android RemoteSeek share this path.
    if (playerState.isPlay) syncLyric(target * 1000)
    saveCurrent()
  }

  const handlePlay = () => {
    void getMaxTime()
    startUpdateTimeout()
  }
  const handlePause = () => {
    const wasPlaying = updateTimeout != null
    clearUpdateTimeout()
    if (wasPlaying) {
      saveCurrent()
      // Pausing between polls also stops the active lyric. Read its final
      // position even when cold-start resume is disabled.
      sampleTime()
    }
  }
  const handleStop = () => {
    trackRevision++
    clearUpdateTimeout()
    updateProgress(0, 0)
  }

  const handleSetPlayInfo = () => {
    trackRevision++
    clearUpdateTimeout()
    const track = playerState.playMusicInfo.musicInfo
    if (track) {
      const hint = intervalSeconds(track)
      if (hint) setMaxplayTime(hint)
    }
    saveCurrent()
  }

  const handleConfigUpdated: typeof global.state_event.configUpdated = keys => {
    if (keys.includes('player.isSavePlayTime')) saveCurrent()
    if (keys.includes('player.playbackRate') || keys.includes('player.isSavePlayTime')) startUpdateTimeout()
  }

  const handleScreenStateChanged: Parameters<typeof onScreenStateChange>[0] = state => {
    isScreenOn = state === 'ON'
    startUpdateTimeout()
  }
  AppState.addEventListener('change', state => {
    if (state === 'active') handleScreenStateChanged('ON')
    else if (settingState.setting['player.isSavePlayTime']) saveCurrent()
  })

  global.app_event.on('play', handlePlay)
  global.app_event.on('pause', handlePause)
  global.app_event.on('stop', handleStop)
  global.app_event.on('error', clearUpdateTimeout)
  global.app_event.on('setProgress', setProgress)
  global.app_event.on('musicToggled', handleSetPlayInfo)
  global.state_event.on('configUpdated', handleConfigUpdated)
  onScreenStateChange(handleScreenStateChanged)
}
