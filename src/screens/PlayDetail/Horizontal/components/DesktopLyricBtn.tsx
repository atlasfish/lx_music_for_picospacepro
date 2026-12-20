// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import Btn from './Btn'
import { useSettingValue } from '@/store/setting/hook'
import DesktopLyricEnable, { type DesktopLyricEnableType } from '@/components/DesktopLyricEnable'
import { memo, useRef } from 'react'
import { toggleDesktopLyricLock } from '@/core/desktopLyric'
import { updateSetting } from '@/core/common'
import settingState from '@/store/setting/state'
import { Chip } from '@/xr/Panel'


export default memo(({ spatialLabel }: { spatialLabel?: string }) => {
  const enabledLyric = useSettingValue('desktopLyric.enable')
  const desktopLyricEnableRef = useRef<DesktopLyricEnableType>(null)
  const update = () => {
    desktopLyricEnableRef.current?.setEnabled(!enabledLyric)
  }
  const updateLock = () => {
    const isLock = !settingState.setting['desktopLyric.isLock']
    void toggleDesktopLyricLock(isLock).then(() => {
      updateSetting({ 'desktopLyric.isLock': isLock })
    })
  }

  return (
    <>
      {spatialLabel
        ? <Chip icon={enabledLyric ? 'lyric-on' : 'lyric-off'} selected={enabledLyric} label={spatialLabel} onPress={update} onLongPress={updateLock} />
        : <Btn icon={enabledLyric ? 'lyric-on' : 'lyric-off'} onPress={update} onLongPress={updateLock} />}
      <DesktopLyricEnable ref={desktopLyricEnableRef} />
    </>
  )
})
