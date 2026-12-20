import { useState } from 'react'
import { StyleSheet, View } from 'react-native'
import Slider from '@react-native-community/slider'
import Text from '@/components/common/Text'
import { Chip } from '@/xr/Panel'
import { useTheme } from '@/store/theme/hook'
import { useI18n } from '@/lang'

interface Props {
  label: string
  value: number
  display: string
  min: number
  max: number
  step: number
  onStart: (value: number) => void
  onPreview: (value: number) => void
  onCommit: (value: number) => void
  reset?: () => void
  resetValue?: number
}

export default function SpatialSlider({ label, value, display, min, max, step, onStart, onPreview, onCommit, reset, resetValue }: Props) {
  const theme = useTheme()
  const t = useI18n()
  const [compact, setCompact] = useState(false)
  // Android can emit zero before the configured minimum is applied.
  const clamp = (n: number) => Math.min(max, Math.max(min, Math.round(n)))
  const adjust = (delta: number) => {
    const next = clamp(value + delta)
    if (next === value) return
    onPreview(next)
    onCommit(next)
  }
  return (
    <View onLayout={({ nativeEvent }) => { setCompact(nativeEvent.layout.width < 660) }}
      style={[s.row, compact && s.compact, { borderColor: theme['c-border-background'] }]}>
      <View style={[s.heading, !compact && s.wide]}>
        <Text size={17} style={s.label}>{label}</Text>
        <Text size={18} style={s.value} color={theme['c-primary-font']}>{display}</Text>
      </View>
      <View style={[s.controls, !compact && s.fill]}>
        <Chip style={s.step} label="−" disabled={value <= min} onPress={() => { adjust(-step) }} />
        <Slider style={s.slider} accessibilityRole="adjustable" accessibilityLabel={label}
          accessibilityValue={{ min, max, now: value, text: display }}
          minimumTrackTintColor={theme['c-primary']} maximumTrackTintColor={theme['c-250']}
          thumbTintColor={theme['c-primary']} minimumValue={min} maximumValue={max} step={step}
          value={value} onSlidingStart={n => { onStart(clamp(n)) }}
          onValueChange={n => { onPreview(clamp(n)) }} onSlidingComplete={n => { onCommit(clamp(n)) }} />
        <Chip style={s.step} label="+" disabled={value >= max} onPress={() => { adjust(step) }} />
        {reset ? <Chip label={t('play_detail_setting_playback_rate_reset')} onPress={reset} disabled={value === resetValue} /> : null}
      </View>
    </View>
  )
}

const s = StyleSheet.create({
  row: { flexDirection: 'row', alignItems: 'center', gap: 18, paddingVertical: 10, borderBottomWidth: StyleSheet.hairlineWidth },
  compact: { flexDirection: 'column', alignItems: 'stretch', gap: 6 },
  heading: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  wide: { width: 246 },
  label: { flex: 1 },
  value: { fontWeight: '700', fontVariant: ['tabular-nums'] },
  controls: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  fill: { flex: 1 },
  slider: { flex: 1, height: 60 },
  step: { width: 56, paddingHorizontal: 0 },
})
