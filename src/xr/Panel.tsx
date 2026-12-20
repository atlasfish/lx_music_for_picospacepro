import { type ReactNode, useState } from 'react'
import { Pressable, ScrollView, StyleSheet, View, type ViewStyle, type StyleProp } from 'react-native'
import Text from '@/components/common/Text'
import { Icon } from '@/components/common/Icon'
import { useTheme } from '@/store/theme/hook'
import { useI18n } from '@/lang'
import { useSettingValue } from '@/store/setting/hook'

interface ChipProps {
  label: string
  onPress: () => void
  onLongPress?: () => void
  selected?: boolean
  disabled?: boolean
  primary?: boolean
  flat?: boolean
  icon?: string
  style?: StyleProp<ViewStyle>
}

export function Chip({ label, onPress, onLongPress, selected, primary, flat, disabled, icon, style }: ChipProps) {
  const theme = useTheme()
  const [focus, setFocus] = useState(false)
  const background = primary ? theme['c-primary'] : selected ? theme['c-button-background-selected'] : flat ? 'transparent' : theme['c-button-background']
  const color = primary ? (theme.isDark ? '#171B21' : '#FFFCF7') : selected ? theme['c-primary-font'] : theme['c-font']
  return (
    <Pressable accessibilityRole="button" accessibilityLabel={label} accessibilityState={{ selected, disabled }}
      onPress={onPress} onLongPress={onLongPress} disabled={disabled}
      onHoverIn={() => { setFocus(true) }} onHoverOut={() => { setFocus(false) }}
      onFocus={() => { setFocus(true) }} onBlur={() => { setFocus(false) }}
      style={({ pressed }) => [p.chip, style, {
        backgroundColor: pressed && !primary ? theme['c-button-background-selected'] : background,
        borderColor: focus || selected ? theme['c-primary'] : 'transparent',
        opacity: disabled ? 0.55 : pressed ? 0.78 : 1,
      }]}>
      {icon ? <Icon name={icon} rawSize={21} color={color} /> : null}
      <Text numberOfLines={1} size={16} style={{ flexShrink: 1, fontWeight: primary === true || selected === true ? '700' : '500' }} color={color}>{label}</Text>
    </Pressable>
  )
}

export function Sources<S extends LX.OnlineSource | 'all'>({ options, value, onChange }: {
  options: readonly S[]
  value: S
  onChange: (source: S) => void
}) {
  const t = useI18n()
  const type = useSettingValue('common.sourceNameType')
  return (
    <ScrollView style={p.sourceBar} horizontal keyboardShouldPersistTaps="handled"
      showsHorizontalScrollIndicator={false} contentContainerStyle={p.row}>
      {options.map(id => (
        <Chip key={id} label={t(`source_${type}_${id}`)} selected={value === id} flat onPress={() => { onChange(id) }} />
      ))}
    </ScrollView>
  )
}

export function Feedback({ text, retry, children }: { text: string, retry?: () => void, children?: ReactNode }) {
  const t = useI18n()
  const theme = useTheme()
  return (
    <View style={p.feedback}>
      {children}
      <Text size={17} style={{ textAlign: 'center' }} color={theme['c-font-label']}>{text}</Text>
      {retry ? <Chip label={t('version_btn_failed')} onPress={retry} /> : null}
    </View>
  )
}

// The RN surface occupies only part of the spatial window. Use dp rather than
// deriving the control geometry from the size of the Android display.
export const p = StyleSheet.create({
  fill: { flex: 1 },
  inset: { flex: 1, paddingHorizontal: 24, paddingVertical: 16, gap: 14 },
  row: { flexDirection: 'row', alignItems: 'center', gap: 12 },
  title: { fontWeight: '700', flexShrink: 1 },
  chip: { flexDirection: 'row', gap: 9, alignItems: 'center', justifyContent: 'center', borderWidth: 1.5, borderRadius: 32, minHeight: 56, paddingHorizontal: 20, paddingVertical: 8, maxWidth: '100%' },
  sourceBar: { flexGrow: 0, flexShrink: 0 },
  feedback: { flex: 1, alignItems: 'center', justifyContent: 'center', padding: 18, gap: 18 },
  input: { minHeight: 64, paddingHorizontal: 18, borderRadius: 18, fontSize: 22 },
})
