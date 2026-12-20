// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { initSetting, showPactModal } from '@/core/common'
import registerPlaybackService from '@/plugins/player/service'
import initTheme from './theme'
import initI18n from './i18n'
import initUserApi from './userApi'
import initPlayer from './player'
import dataInit from './dataInit'
import initSync from './sync'
import initCommonState from './common'
import { initDeeplink } from './deeplink'
import { setApiSource } from '@/core/apiSource'
import commonActions from '@/store/common/action'
import settingState from '@/store/setting/state'
import { checkUpdate } from '@/core/version'
import { bootLog } from '@/utils/bootLog'
import { cheatTip, checkIgnoringBatteryOptimization, checkNotificationPermission, isActive } from '@/utils/tools'
import playerState from '@/store/player/state'
import { installAudition, room } from '@/xr/audition'

let isFirstPush = true
// The XR navigator and its agreement must be ready before an optional prompt
// can be shown. Restoring a paused title does not require either permission.
const onFirstPlayback = () => {
  if (!settingState.setting['common.isAgreePact'] || !isActive()) return
  global.app_event.off('play', onFirstPlayback)
  void checkNotificationPermission().then(async() => {
    if (isActive()) await checkIgnoringBatteryOptimization()
  }).catch(() => { console.warn('Optional playback settings unavailable') })
}
const handlePushedHomeScreen = async() => {
  // Separate instrumentation package. No consent is recorded in a user profile.
  if (room?.lab) {
    void initDeeplink()
    return
  }
  await cheatTip()
  if (room && isFirstPush) {
    global.app_event.on('play', onFirstPlayback)
    if (playerState.isPlay) onFirstPlayback()
  }
  if (settingState.setting['common.isAgreePact']) {
    if (isFirstPush) {
      isFirstPush = false
      void checkUpdate()
      void initDeeplink()
    }
  } else {
    if (isFirstPush) isFirstPush = false
    showPactModal()
  }
}

let isInited = false
export default async() => {
  if (isInited) return handlePushedHomeScreen
  bootLog('Initing...')
  commonActions.setFontSize(global.lx.fontSize)
  bootLog('Font size changed.')
  const setting = await initSetting()
  bootLog('Setting inited.')
  // console.log(setting)

  await initTheme(setting)
  bootLog('Theme inited.')
  await initI18n(setting)
  bootLog('I18n inited.')

  await initUserApi(setting)
  bootLog('User Api inited.')

  setApiSource(setting['common.apiSource'])
  bootLog('Api inited.')

  registerPlaybackService()
  bootLog('Playback Service Registered.')
  if (room) await installAudition().catch(() => { room.message(global.i18n.t('room_samples_error')) })
  await initPlayer(setting)
  bootLog('Player inited.')
  await dataInit(setting)
  bootLog('Data inited.')
  await initCommonState(setting)
  bootLog('Common State inited.')

  void initSync(setting)
  bootLog('Sync inited.')

  // syncSetting()

  isInited ||= true

  return handlePushedHomeScreen
}
