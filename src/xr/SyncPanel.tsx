import { useCallback, useEffect, useRef, useState } from 'react'
import { Pressable, ScrollView, StyleSheet, TextInput, View } from 'react-native'
import Text from '@/components/common/Text'
import { useI18n } from '@/lang'
import { connectServer, disconnectServer } from '@/plugins/sync'
import { SYNC_CODE } from '@/plugins/sync/constants'
import { addSyncHostHistory, getSyncHost, getSyncHostHistory, removeSyncHostHistory, setSyncHost } from '@/plugins/sync/data'
import { useStatus } from '@/store/sync/hook'
import { useSettingValue } from '@/store/setting/hook'
import { useTheme } from '@/store/theme/hook'
import { updateSetting } from '@/core/common'
import { getWIFIIPV4Address } from '@/utils/nativeModules/utils'
import { Chip, p } from './Panel'
import { room } from './audition'

function explain(reason: string) {
  switch (reason) {
    case SYNC_CODE.msgBlockedIp: return 'setting_sync_code_blocked_ip'
    case SYNC_CODE.authFailed: return 'setting_sync_code_fail'
    case SYNC_CODE.unknownServiceAddress: return 'setting_sync_host_value_error_tip'
    case SYNC_CODE.lowServiceVersion: return 'xr_sync_early'
    case SYNC_CODE.highServiceVersion: return 'xr_sync_late'
    default: return 'xr_sync_fail'
  }
}

// This panel never reads or writes the protocol's saved device key. Authentication,
// feature negotiation and conflict resolution all remain inside plugins/sync.
export default function SyncPanel() {
  const t = useI18n()
  const theme = useTheme()
  const enabled = useSettingValue('sync.enable')
  const status = useStatus()
  const [host, setHost] = useState('')
  const [code, setCode] = useState('')
  const [ip, setIp] = useState('')
  const [history, setHistory] = useState<string[]>([])
  const [phase, setPhase] = useState<'idle' | 'saving' | 'connecting'>('idle')
  const [error, setError] = useState('')
  const edited = useRef(false)
  const refresh = useCallback(async() => { setHistory([...(await getSyncHostHistory())]) }, [])
  const failure = useCallback(() => { room.message(t('xr_failed_action')) }, [t])
  useEffect(() => {
    void getSyncHost().then(address => { if (!edited.current) setHost(address) }).catch(failure)
    void getWIFIIPV4Address().then(setIp).catch(() => {})
    void refresh().catch(failure)
  }, [refresh, failure])
  const busy = phase !== 'idle'
  const needsCode = enabled && (status.message === SYNC_CODE.missingAuthCode || status.message === SYNC_CODE.authFailed)
  const dest = host.trim().replace(/^https?:/i, str => str.toLowerCase())
  const address = /^https?:\/\/(?:\[[0-9a-f:]+\]|[^\s/:@?#[\]\\]+)(?::(\d{1,5}))?(?:\/\S*)?$/i.exec(dest)
  const valid = !!address && (!address[1] || (Number(address[1]) > 0 && Number(address[1]) <= 65535))
  const connect = async() => {
    if (busy || !valid || (needsCode && !code.trim())) return
    setPhase('saving')
    setError('')
    try {
      await setSyncHost(dest)
      await addSyncHostHistory(dest)
      await refresh()
      updateSetting({ 'sync.enable': true })
      setPhase('connecting')
      await connectServer(dest, code.trim() || undefined)
    } catch (err) {
      const reason = (err as Error).message
      if (reason !== SYNC_CODE.missingAuthCode) setError(reason)
    } finally {
      setCode('')
      setPhase('idle')
    }
  }
  const stop = () => {
    updateSetting({ 'sync.enable': false })
    void disconnectServer()
    setError('')
    setCode('')
  }
  const choose = (address: string) => {
    if (enabled || busy) return
    edited.current = true
    setHost(address)
    setError('')
    void setSyncHost(address).catch(failure)
  }
  const canEdit = !enabled && !busy
  const connected = enabled && status.status
  const pending = busy || (enabled && status.message === SYNC_CODE.connecting)
  const reason = !connected ? (error || (enabled ? status.message : '')) : ''
  const warning = !valid && host ? 'setting_sync_host_value_error_tip'
    : reason && reason !== SYNC_CODE.missingAuthCode && !pending ? explain(reason) : null
  const input = [p.input, { backgroundColor: theme['c-primary-input-background'], color: theme['c-font'] }]
  return (
    <View style={s.wrap}>
      <ScrollView style={s.form} contentContainerStyle={s.pad} keyboardShouldPersistTaps="handled">
        <View style={p.row}>
          <View style={[s.dot, { backgroundColor: connected ? (theme.isDark ? '#79DBC4' : '#166C56') : theme['c-primary'] }]} />
          <Text size={20} style={p.title} accessibilityLiveRegion="polite">
            {t(connected ? 'setting_sync_status_enabled' : pending ? 'xr_sync_busy' : needsCode ? 'xr_sync_code' : enabled ? 'xr_sync_wait' : 'sync_status_disabled')}
          </Text>
        </View>
        <View style={{ gap: 4 }}>
          <Text size={15} color={theme['c-font-label']}>{t('xr_sync_desc')}</Text>
          {ip ? <Text size={15} color={theme['c-font-label']} selectable>{t('setting_sync_address', { address: ip })}</Text> : null}
        </View>
        <Text size={16} style={s.label} color={theme['c-primary-font']}>{t('setting_sync_host_label')}</Text>
        <TextInput style={input} value={host} onChangeText={v => { edited.current = true; setHost(v); setError('') }}
          accessibilityLabel={t('setting_sync_host_label')} inputMode="url" placeholder="https://host:port"
          placeholderTextColor={theme['c-font-label']} autoCorrect={false} autoCapitalize="none" editable={canEdit}
          onEndEditing={() => {
            if ((valid || !dest) && canEdit && edited.current) void setSyncHost(dest).catch(failure)
          }} />
        {needsCode ? (
          <TextInput style={input} autoCapitalize="none" autoCorrect={false} autoComplete="off"
            accessibilityLabel={t('setting_sync_code_input_tip')} secureTextEntry value={code}
            onChangeText={setCode} placeholder={t('setting_sync_code_input_tip')} editable={!busy}
            placeholderTextColor={theme['c-font-label']} onSubmitEditing={() => { void connect() }} />
        ) : null}
        {warning ? <Text color={theme['c-primary-font']} accessibilityLiveRegion="polite">{t(warning)}</Text> : null}
        <View style={[p.row, s.actions]}>
          {!connected ? <Chip primary label={t(needsCode ? 'xr_sync_auth' : enabled ? 'version_btn_failed' : 'xr_sync_connect')}
            disabled={!valid || pending || (needsCode && !code.trim())} onPress={() => { void connect() }} /> : null}
          {enabled ? <Chip label={t('xr_sync_stop')} disabled={phase === 'saving'} onPress={stop} /> : null}
        </View>
      </ScrollView>
      <View style={[s.history, { borderColor: theme['c-border-background'] }]}>
        <Text size={19} style={p.title}>{t('setting_sync_history')}</Text>
        <ScrollView keyboardShouldPersistTaps="handled">
          {history.length ? history.map((item, i) => (
            <View key={item} style={[p.row, s.entry, { borderColor: theme['c-border-background'] }]}>
              <Pressable style={({ pressed }) => [s.saved, {
                backgroundColor: pressed || item === dest ? theme['c-button-background-selected'] : 'transparent',
              }]} disabled={!canEdit} accessibilityRole="button" accessibilityLabel={item}
                accessibilityState={{ selected: item === dest, disabled: !canEdit }} onPress={() => { choose(item) }}>
                <Text numberOfLines={2} size={16} color={theme[item === dest ? 'c-primary-font' : 'c-font']}>{item}</Text>
              </Pressable>
              <Chip label={t('delete')} disabled={busy} onPress={() => {
                void removeSyncHostHistory(i).then(refresh).catch(failure)
              }} />
            </View>
          )) : <Text color={theme['c-font-label']}>{t('xr_sync_empty')}</Text>}
        </ScrollView>
      </View>
    </View>
  )
}

const s = StyleSheet.create({
  wrap: { flex: 1, flexDirection: 'row', paddingVertical: 18 },
  form: { flex: 1.4 },
  pad: { paddingHorizontal: 28, paddingVertical: 8, gap: 14 },
  history: { flex: 1, paddingVertical: 8, paddingHorizontal: 26, gap: 18, borderLeftWidth: 1 },
  entry: { paddingVertical: 10, borderBottomWidth: StyleSheet.hairlineWidth },
  saved: { flex: 1, paddingHorizontal: 12, borderRadius: 14, minHeight: 56, justifyContent: 'center' },
  actions: { marginTop: 8, flexWrap: 'wrap' },
  dot: { width: 14, height: 14, borderRadius: 7 },
  label: { marginTop: 12 },
})
