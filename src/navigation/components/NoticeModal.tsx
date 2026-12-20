import { useCallback, useEffect } from 'react'
import { Pressable, ScrollView, StyleSheet, View } from 'react-native'
import { Navigation } from 'react-native-navigation'
import { getNotice } from '@/xr/notice'
import { Chip, p } from '@/xr/Panel'
import Text from '@/components/common/Text'
import { useTheme } from '@/store/theme/hook'
import { useSheetBack } from '@/xr/SheetHost'

export default function NoticeModal({ componentId }: { componentId: string }) {
  const theme = useTheme()
  const notice = getNotice(componentId)
  const answer = useCallback((value: boolean) => {
    if (!getNotice(componentId)) return
    notice?.finish(value)
    void Navigation.dismissOverlay(componentId)
  }, [componentId, notice])
  useSheetBack(!!notice, () => {
    if (notice?.bgClose) answer(false)
  })
  useEffect(() => () => { notice?.finish(false) }, [notice])
  if (!notice) return null
  return (
    <View style={s.wrap}>
      <Pressable style={StyleSheet.absoluteFill} disabled={!notice.bgClose} onPress={() => { answer(false) }} />
      <View style={[s.body, { backgroundColor: theme['c-content-background'], borderColor: theme['c-border-background'] }]}>
        {notice.title ? <Text size={21} style={p.title}>{notice.title}</Text> : null}
        <ScrollView style={s.content} keyboardShouldPersistTaps="handled">
          <Text style={s.copy} selectable size={16}>{notice.message}</Text>
        </ScrollView>
        <View style={s.actions}>
          {notice.never ? <Chip label={notice.never.label} onPress={() => {
            if (!getNotice(componentId)) return
            notice.never?.onPress()
            answer(false)
          }} /> : null}
          {notice.cancel ? <Chip label={notice.cancel} onPress={() => { answer(false) }} /> : null}
          <Chip primary label={notice.confirm} onPress={() => { answer(true) }} />
        </View>
      </View>
    </View>
  )
}

const s = StyleSheet.create({
  wrap: { flex: 1, justifyContent: 'center', alignItems: 'center', backgroundColor: 'rgba(8,11,15,0.48)' },
  body: { width: '74%', maxHeight: '88%', padding: 32, gap: 20, borderRadius: 32, borderWidth: 1 },
  content: { flexGrow: 0 },
  copy: { lineHeight: 33 },
  actions: { ...p.row, justifyContent: 'flex-end', flexWrap: 'wrap' },
})
