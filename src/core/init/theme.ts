// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.

import { Appearance } from 'react-native'
import { getIsSupportedAutoTheme, onAppearanceChange } from '@/utils/tools'
import { setShouldUseDarkColors, refreshTheme } from '@/core/theme'
import settingState from '@/store/setting/state'
import StatusBar from '@/components/common/StatusBar'
// import { Dimensions, PixelRatio } from 'react-native'


export default async(setting: LX.AppSetting) => {
  if (getIsSupportedAutoTheme()) {
    const initial = Appearance.getColorScheme()
    if (initial === 'light' || initial === 'dark') setShouldUseDarkColors(initial === 'dark')

    onAppearanceChange(color => {
      if (color !== 'light' && color !== 'dark') return
      setShouldUseDarkColors(color === 'dark')
      if (settingState.setting['common.isAutoTheme']) void refreshTheme()
    })
  }

  await refreshTheme(true)

  global.state_event.on('themeUpdated', (theme) => {
    StatusBar.setBarStyle(theme.isDark ? 'light-content' : 'dark-content')
  })
  // onDimensionChange(({ window }) => {
  //   let screenW = window.width
  //   let screenH = window.height
  //   if (screenW > screenH) {
  //     const temp = screenW
  //     screenW = screenH
  //     screenH = temp
  //   }
  //   global.lx.windowInfo.screenW = screenW
  //   global.lx.windowInfo.screenH = screenH
  //   global.lx.windowInfo.screenPxW = PixelRatio.getPixelSizeForLayoutSize(screenW)
  //   global.lx.windowInfo.screenPxH = PixelRatio.getPixelSizeForLayoutSize(screenH)
  //   console.log('change', global.lx.windowInfo)
  // })
}
