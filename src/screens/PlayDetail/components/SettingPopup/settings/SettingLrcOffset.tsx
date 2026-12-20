import { useState } from 'react'
import { updateSetting } from '@/core/common'
import { useI18n } from '@/lang'
import { useSettingValue } from '@/store/setting/hook'
import SpatialSlider from './SpatialSlider'

export default function SettingLrcOffset() {
  const t = useI18n()
  const value = useSettingValue('playDetail.lyricOffset') ?? 0
  const [preview, setPreview] = useState<number | null>(null)
  const current = preview ?? value
  const commit = (ms: number) => {
    setPreview(null)
    if (ms !== value) updateSetting({ 'playDetail.lyricOffset': ms })
  }
  return <SpatialSlider label={t('play_detail_setting_lrc_offset')} value={value}
    display={(current > 0 ? '+' : '') + (current / 1000).toFixed(1) + ' s'}
    min={-5000} max={5000} step={100} resetValue={0} reset={() => { commit(0) }}
    onStart={setPreview} onPreview={ms => { if (preview != null) setPreview(ms) }} onCommit={commit} />
}
