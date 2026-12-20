// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { memo, useRef } from 'react'
import { View } from 'react-native'

import CheckBoxItem from '../../components/CheckBoxItem'

import { createStyle } from '@/utils/tools'

import { useI18n } from '@/lang'
import { useSettingValue } from '@/store/setting/hook'
import { useTheme } from '@/store/theme/hook'
import { updateSetting } from '@/core/common'
import Text from '@/components/common/Text'
import DesktopLyricEnable, { type DesktopLyricEnableType } from '@/components/DesktopLyricEnable'

export const CompactLyric = memo(() => {
  const t = useI18n()
  const theme = useTheme()
  const showCompactLyric = useSettingValue('xr.showDesktopLyric')

  return (
    <View style={styles.content}>
      <CheckBoxItem check={showCompactLyric} label={t('xr_compact_lyrics')}
        onChange={enable => { updateSetting({ 'xr.showDesktopLyric': enable }) }} />
      <Text size={14} style={styles.description} color={theme['c-font-label']}>{t('xr_compact_lyrics_description')}</Text>
    </View>
  )
})

export default memo(({ spatial = false }: { spatial?: boolean }) => {
  const t = useI18n()
  const isEnable = useSettingValue('desktopLyric.enable')
  const desktopLyricEnableRef = useRef<DesktopLyricEnableType>(null)

  const handleChangeEnableDesktopLyric = async(isEnable: boolean) => {
    desktopLyricEnableRef.current?.setEnabled(isEnable)
  }

  return (
    <View style={styles.content}>
      <CheckBoxItem check={isEnable} onChange={(enable) => { void handleChangeEnableDesktopLyric(enable) }}
        label={spatial ? t('xr_overlay_lyrics') : t('setting_lyric_desktop_enable')} />
      <DesktopLyricEnable ref={desktopLyricEnableRef} />
    </View>
  )
})

const styles = createStyle({
  content: {
    marginTop: 5,
  },
  description: {
    marginTop: 8,
  },
})
