// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { useRef, useImperativeHandle, forwardRef, useState } from 'react'
import ConfirmAlert, { type ConfirmAlertType } from '@/components/common/ConfirmAlert'
import Text from '@/components/common/Text'
import { View } from 'react-native'
import Input from '@/components/common/Input'
import { createUserList, updateUserList } from '@/core/list'
import { confirmDialog, createStyle } from '@/utils/tools'
import { useTheme } from '@/store/theme/hook'
import { useI18n } from '@/lang'
import listState from '@/store/list/state'
import { isSpatial } from '@/xr/platform'

export interface ListNameEditType {
  showCreate: (position: number) => void
  show: (listInfo: LX.List.UserListInfo) => void
}

type Target = { position: number } | { list: LX.List.UserListInfo }

export default forwardRef<ListNameEditType, {}>((props, ref) => {
  const t = useI18n()
  const theme = useTheme()
  const alertRef = useRef<ConfirmAlertType>(null)
  const [target, edit] = useState<Target>({ position: 0 })
  const [text, setText] = useState('')
  const [busy, wait] = useState(false)
  const [failed, fail] = useState(false)

  // Set the draft before mounting the sheet. A render-frame delay used to
  // leave the previous name in a new list, or clear a pending rename.
  const open = (next: Target) => {
    edit(next)
    setText('list' in next ? next.list.name : '')
    fail(false)
    alertRef.current?.setVisible(true)
  }
  useImperativeHandle(ref, () => ({
    showCreate(position) { open({ position }) },
    show(list) { open({ list }) },
  }))

  const save = async() => {
    const name = text.trim().slice(0, 100)
    if (!name || busy) return
    wait(true)
    fail(false)
    try {
      if ('list' in target) {
        await updateUserList([{ ...target.list, name }])
      } else {
        if (listState.userList.some(l => l.name === name) && !await confirmDialog({ message: t('list_duplicate_tip') })) return
        const now = Date.now()
        await createUserList(target.position, [{ id: `userlist_${now}`, name, locationUpdateTime: now }])
      }
      alertRef.current?.setVisible(false)
    } catch {
      fail(true)
    } finally { wait(false) }
  }
  const title = t('list' in target ? 'list_rename_title' : 'list_create')

  return (
    <ConfirmAlert ref={alertRef} title={isSpatial ? title : undefined} disabledConfirm={busy || !text.trim()} onConfirm={() => { void save() }}>
      <View style={styles.content}>
        {!isSpatial ? <Text style={{ marginBottom: 5 }}>{title}</Text> : null}
        <Input autoFocus editable={!busy} accessibilityLabel={title} maxLength={100}
          placeholder={t('list_create_input_placeholder')} value={text} onChangeText={setText}
          style={{ ...styles.input, backgroundColor: theme['c-primary-input-background'] }} />
        {failed ? <Text accessibilityLiveRegion="polite">{t('xr_failed_action')}</Text> : null}
      </View>
    </ConfirmAlert>
  )
})

const styles = createStyle({
  content: { flexGrow: 1, flexShrink: 1, flexDirection: 'column' },
  input: { flexGrow: 1, flexShrink: 1, minWidth: 290, borderRadius: 4 },
})


