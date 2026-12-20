// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { useRef, useImperativeHandle, useEffect, forwardRef, useState } from 'react'
import ConfirmAlert, { type ConfirmAlertType } from '@/components/common/ConfirmAlert'
import Text from '@/components/common/Text'
import Input from '@/components/common/Input'
import { View } from 'react-native'
import { createStyle, toast } from '@/utils/tools'
import { useTheme } from '@/store/theme/hook'
import { useI18n } from '@/lang'
import { httpFetch } from '@/utils/request'
import { importUserApi } from '@/core/userApi'
import { isSpatial } from '@/xr/platform'

export interface ScriptImportOnlineType {
  show: () => void
}

export default forwardRef<ScriptImportOnlineType, {}>((props, ref) => {
  const t = useI18n()
  const theme = useTheme()
  const title = t('user_api_btn_import_online')
  const alertRef = useRef<ConfirmAlertType>(null)
  const [text, setText] = useState('')
  const [busy, wait] = useState(false)
  const [error, setError] = useState('')
  const current = useRef<ReturnType<typeof httpFetch> | null>(null)
  const cancel = () => {
    current.current?.cancelHttp()
    current.current = null
  }
  useEffect(() => cancel, [])
  useImperativeHandle(ref, () => ({
    show() {
      cancel()
      setText('')
      setError('')
      wait(false)
      alertRef.current?.setVisible(true)
    },
  }))

  const handleImport = async() => {
    if (busy || current.current) return
    const url = text.trim()
    if (!/^https?:\/\/[^\s/?#]+(?:[/?#]\S*)?$/i.test(url)) {
      setError(t('xr_source_url'))
      return
    }
    setError('')
    wait(true)
    let request: ReturnType<typeof httpFetch> | null = null
    try {
      request = httpFetch(url)
      current.current = request
      const { body } = await request.promise
      if (current.current !== request) return
      if (typeof body !== 'string' || !body.trim()) {
        setError(t('user_api_add_failed_tip'))
        return
      }
      if (body.length > 9_000_000) {
        setError(t('xr_source_size'))
        return
      }
      try {
        await importUserApi(body)
      } catch {
        if (current.current === request) setError(t('user_api_add_failed_tip'))
        return
      }
      if (current.current === request) {
        toast(t('user_api_import_success_tip'))
        current.current = null
        wait(false)
        alertRef.current?.setVisible(false)
      }
    } catch {
      if (current.current === request) setError(t('xr_load_failure'))
    } finally {
      if (current.current === request) {
        current.current = null
        wait(false)
      }
    }
  }

  return (
    <ConfirmAlert ref={alertRef} onHide={cancel} title={isSpatial ? title : undefined}
      onConfirm={() => { void handleImport() }} disabledConfirm={busy || !text.trim()}
      confirmText={t(busy ? 'user_api_btn_import_online_input_loading' : 'user_api_btn_import_online_input_confirm')}>
      <View style={styles.content}>
        {!isSpatial ? <Text style={{ marginBottom: 5 }}>{title}</Text> : null}
        <Input autoFocus editable={!busy} accessibilityLabel={title} inputMode="url" autoCorrect={false}
          value={text} onChangeText={setText} placeholder={t('user_api_btn_import_online_input_tip')}
          style={{ ...styles.input, backgroundColor: theme['c-primary-input-background'] }} />
        {error ? <Text accessibilityLiveRegion="polite" style={{ marginTop: 12 }}>{error}</Text> : null}
      </View>
    </ConfirmAlert>
  )
})

const styles = createStyle({
  content: { flexGrow: 1, flexShrink: 1, flexDirection: 'column' },
  input: { flexGrow: 1, flexShrink: 1, minWidth: 290, borderRadius: 4 },
})


