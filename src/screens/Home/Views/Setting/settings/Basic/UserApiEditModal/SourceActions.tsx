import { useRef, useState } from 'react'
import { StyleSheet, TextInput, View } from 'react-native'
import { useI18n } from '@/lang'
import { useTheme } from '@/store/theme/hook'
import { state } from '@/store/userApi'
import { setApiSource } from '@/core/apiSource'
import { importUserApi } from '@/core/userApi'
import { getUserApiScript } from '@/utils/data'
import { existsFile, writeFile } from '@/utils/fs'
import { confirmDialog } from '@/utils/tools'
import ChoosePath, { type ChoosePathType } from '@/components/common/ChoosePath'
import Dialog, { type DialogType } from '@/components/common/Dialog'
import Text from '@/components/common/Text'
import { Chip, p } from '@/xr/Panel'
import { room } from '@/xr/audition'

type Source = LX.UserApi.UserApiInfo

export async function activateSource(item: Source) {
  const t = global.i18n.t.bind(global.i18n)
  const allow = await confirmDialog({
    title: t('xr_source_warning', { name: item.name }),
    message: t('user_api_note'),
    cancelButtonText: t('cancel'),
    confirmButtonText: t('xr_source_enable'),
  })
  if (allow && state.list.some(entry => entry.id === item.id)) setApiSource(item.id)
}

// Reading, editing and exporting never invoke the script. The upstream
// importer validates the new copy and keeps the active source untouched.
export default function SourceActions({ item, active, remove }: { item: Source, active: boolean, remove: () => void }) {
  const theme = useTheme()
  const t = useI18n()
  const editor = useRef<DialogType>(null)
  const folder = useRef<ChoosePathType>(null)
  const [original, setOriginal] = useState('')
  const [script, setScript] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const read = async() => {
    const text = await getUserApiScript(item.id)
    if (!text) throw new Error('Missing source')
    return text
  }
  const open = async() => {
    if (busy) return
    setBusy(true)
    try {
      const text = await read()
      setScript(text)
      setOriginal(text)
      setError('')
      editor.current?.setVisible(true)
    } catch {
      room.message(t('xr_source_unavailable'))
    } finally { setBusy(false) }
  }
  const save = async() => {
    if (busy || !script || original === script) return
    if (state.list.length >= 20) { setError(t('user_api_max_tip')); return }
    setBusy(true)
    try {
      await importUserApi(script)
      editor.current?.setVisible(false)
      room.message(t('xr_source_saved'))
    } catch {
      setError(t('user_api_add_failed_tip'))
    } finally { setBusy(false) }
  }
  const exportFile = async(path: string) => {
    setBusy(true)
    try {
      const text = await read()
      const safeName = item.name.replace(/[^\w\u4e00-\u9fff.-]+/g, '-').slice(0, 32)
      const file = 'LX-' + safeName + '-' + Date.now() + '.js'
      const target = path.replace(/\/+$/, '') + '/' + file
      if (await existsFile(target)) throw new Error('Filename collision')
      await writeFile(target, text)
      room.message(t('xr_source_exported', { file }))
    } catch {
      room.message(t('xr_source_export_failed'))
    } finally { setBusy(false) }
  }
  return (
    <>
      <View style={[p.row, s.actions]}>
        <Chip label={t(active ? 'xr_source_disable' : 'xr_source_enable')} disabled={busy} onPress={() => {
          if (active) setApiSource('')
          else void activateSource(item)
        }} />
        <Chip label={t('xr_source_edit')} onPress={() => { void open() }} disabled={busy} />
        <Chip label={t('list_export')} disabled={busy} onPress={() => folder.current?.show({ title: t('xr_source_folder'), dirOnly: true })} />
        <Chip label={t('delete')} flat disabled={busy} onPress={remove} />
      </View>
      <ChoosePath ref={folder} onConfirm={path => { void exportFile(path) }} />
      <Dialog ref={editor} title={item.name} height="94%" bgHide={false} onHide={() => { setScript(''); setOriginal('') }}>
        <View style={s.editor}>
          <Text color={theme['c-font-label']}>{error || t('xr_source_check')}</Text>
          <TextInput multiline style={[s.script, { color: theme['c-font'], backgroundColor: theme['c-primary-input-background'] }]}
            autoCorrect={false} spellCheck={false} autoCapitalize="none" textAlignVertical="top"
            autoComplete="off" value={script} editable={!busy} accessibilityLabel={t('xr_source_edit')} onChangeText={setScript} />
          <Chip label={t('xr_source_save')} primary disabled={busy || !script.trim() || script === original} onPress={() => { void save() }} />
        </View>
      </Dialog>
    </>
  )
}

const s = StyleSheet.create({
  actions: { flexWrap: 'wrap', marginTop: 8 },
  editor: { flex: 1, padding: 12, gap: 10 },
  script: { flex: 1, fontFamily: 'monospace', fontSize: 18, padding: 14, borderRadius: 16 },
})
