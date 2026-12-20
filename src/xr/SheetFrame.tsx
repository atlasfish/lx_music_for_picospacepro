import { type ReactNode } from 'react'
import { Pressable, StyleSheet, View } from 'react-native'
import { useTheme } from '@/store/theme/hook'
import { useI18n } from '@/lang'
import Text from '@/components/common/Text'
import { Icon } from '@/components/common/Icon'

interface Props {
  title?: string
  close?: () => void
  height?: number | `${number}%`
  children: ReactNode
}

// The headset keyboard is a separate surface. Sizing from its Android inset
// can make an editor shorter than its header and hide both confirmation buttons.
export default function SheetFrame({ title, close, height, children }: Props) {
  const theme = useTheme()
  const t = useI18n()
  return (
    <View style={s.frame}>
      <View style={[s.card, { height, backgroundColor: theme['c-content-background'], borderColor: theme['c-border-background'] }]}
        onStartShouldSetResponder={() => true}>
        {!!title || !!close
          ? <View style={[s.header, { borderColor: theme['c-border-background'] }]}>
              <Text style={s.label} size={18} numberOfLines={1}>{title}</Text>
              {close ? <Pressable accessibilityRole="button" accessibilityLabel={t('close')} onPress={close}
                style={({ pressed }) => [s.close, { backgroundColor: theme[pressed ? 'c-button-background-selected' : 'c-button-background'] }]}>
                <Icon name="remove" rawSize={19} />
              </Pressable> : null}
            </View>
          : null}
        {children}
      </View>
    </View>
  )
}

const s = StyleSheet.create({
  frame: { flex: 1, justifyContent: 'center', alignItems: 'center' },
  card: { width: '78%', maxHeight: '94%', borderRadius: 28, borderWidth: 1, paddingHorizontal: 16, paddingBottom: 10, overflow: 'hidden' },
  header: { flexDirection: 'row', alignItems: 'center', gap: 22, paddingVertical: 8, paddingLeft: 10, minHeight: 68, borderBottomWidth: 1 },
  label: { fontWeight: '700', flex: 1 },
  close: { width: 54, height: 54, borderRadius: 27, justifyContent: 'center', alignItems: 'center' },
})
