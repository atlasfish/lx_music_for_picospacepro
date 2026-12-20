// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { memo } from 'react'

import { View, Pressable, StyleSheet } from 'react-native'
import { isSpatial } from '@/xr/platform'
import { useTheme } from '@/store/theme/hook'
import Text from '@/components/common/Text'
import { Icon } from '@/components/common/Icon'
import { useI18n } from '@/lang'

import CheckBox, { type CheckBoxProps } from '@/components/common/CheckBox'
import { createStyle, tipDialog } from '@/utils/tools'


export default memo((props: CheckBoxProps) => {
  const theme = useTheme()
  const t = useI18n()
  if (isSpatial && props.label) {
    const { check, disabled, need, label, onChange, helpTitle, helpDesc } = props
    return (
      <View style={[xr.row, { borderColor: theme['c-border-background'] }]}>
        <Pressable accessibilityRole="switch" accessibilityLabel={label} accessibilityState={{ checked: check, disabled }}
          disabled={disabled === true || (need === true && check)} onPress={() => { onChange(!check) }}
          style={({ pressed }) => [xr.hit, { opacity: disabled ? 0.6 : pressed ? 0.75 : 1 }]}>
          <Text style={{ flex: 1 }} size={16}>{label}</Text>
          <View style={[xr.toggle, {
            alignItems: check ? 'flex-end' : 'flex-start',
            backgroundColor: theme[check ? 'c-primary' : 'c-primary-input-background'],
          }]}>
            <View style={[xr.thumb, { backgroundColor: check ? theme['c-content-background'] : theme['c-font-label'] }]} />
          </View>
        </Pressable>
        {helpTitle ?? helpDesc
          ? <Pressable accessibilityRole="button" accessibilityLabel={helpTitle ?? label} style={xr.help}
              onPress={() => { void tipDialog({ title: helpTitle ?? label, message: helpDesc, btnText: t('understand') }) }}>
              <Icon name="help" rawSize={24} color={theme['c-font-label']} />
            </Pressable>
          : null}
      </View>
    )
  }
  return (
    <View style={styles.container}>
      <CheckBox {...props} />
    </View>
  )
})

const xr = StyleSheet.create({
  row: { flexDirection: 'row-reverse', alignItems: 'center', borderBottomWidth: StyleSheet.hairlineWidth },
  hit: { flex: 1, flexDirection: 'row', alignItems: 'center', minHeight: 65, paddingVertical: 10, gap: 20 },
  help: { justifyContent: 'center', alignItems: 'center', width: 52, height: 56 },
  toggle: { width: 58, padding: 5, borderRadius: 20 },
  thumb: { width: 24, height: 24, borderRadius: 12 },
})

const styles = createStyle({
  container: {
    paddingLeft: 25,
    // marginTop: -10,
    // marginBottom: 0,
  },
})

