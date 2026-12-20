// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import themeActions from '@/store/theme/action'
import { getTheme } from '@/theme/themes'
import { updateSetting } from './common'
import themeState from '@/store/theme/state'
import settingState from '@/store/setting/state'
import { roomPreset } from '@/theme/themes/room'

export const setShouldUseDarkColors = (shouldUseDarkColors: boolean) => {
  themeActions.setShouldUseDarkColors(shouldUseDarkColors)
}

export const applyTheme = (theme: LX.Theme) => {
  themeActions.setTheme(theme)
}

// A theme imported from storage can resolve after the user has picked another.
// Only the latest request may update the active appearance.
let revision = 0
export const refreshTheme = async(force = false) => {
  const token = ++revision
  const theme = await getTheme()
  if (token !== revision) return
  const settings = settingState.setting
  if (settings['common.isAutoTheme'] && settings['theme.id'] !== theme.id) {
    // Restore the last valid appearance when Android temporarily reports null.
    updateSetting({ 'theme.id': theme.id })
  }
  if (force || theme.id !== themeState.theme.id) applyTheme(theme)
}

export const setTheme = (id: string, dark: boolean) => {
  updateSetting({
    'common.isAutoTheme': false,
    'theme.id': id,
    [dark ? 'theme.darkId' : 'theme.lightId']: id,
  })
  void refreshTheme()
}

export const setRoomTheme = async(mode: 'day' | 'night' | 'auto') => {
  updateSetting(roomPreset(mode))
  return refreshTheme()
}

export const setAutoTheme = (enabled: boolean) => {
  updateSetting({ 'common.isAutoTheme': enabled })
  void refreshTheme()
}
