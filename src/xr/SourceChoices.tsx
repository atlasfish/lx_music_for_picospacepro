import { useEffect, useRef, useState } from 'react'
import { FlatList, Pressable, StyleSheet, View } from 'react-native'
import Text from '@/components/common/Text'
import { Icon } from '@/components/common/Icon'
import { useI18n } from '@/lang'
import { useSettingValue } from '@/store/setting/hook'
import { useTheme } from '@/store/theme/hook'
import { Chip, Feedback, Sources, p } from './Panel'
import { room } from './audition'

type Match = LX.Music.MusicInfoOnline
interface Props {
  original: LX.Music.MusicInfo
  sources: LX.OnlineSource[]
  lists: Partial<Record<LX.OnlineSource, Match[]>>
  source: LX.OnlineSource | ''
  loading: boolean
  error: boolean
  onSource: (source: LX.OnlineSource) => void
  onReload: () => void
  onPlay: (item: Match) => void
  onOpen: (item: Match) => void
  onConfirm: (item: Match) => Promise<void>
}

export default function SourceChoices({
  original, sources, lists, source, loading, error, onSource,
  onReload, onPlay, onOpen, onConfirm,
}: Props) {
  const t = useI18n()
  const theme = useTheme()
  const type = useSettingValue('common.sourceNameType')
  const [choice, choose] = useState('')
  const [busy, setBusy] = useState(false)
  const saving = useRef(false)
  useEffect(() => { choose('') }, [source, lists, original.id])
  const matches = source ? lists[source] ?? [] : []
  const selected = matches.find(item => item.id === choice && item.id !== original.id)
  const submit = async() => {
    if (saving.current || !selected || loading || error) return
    saving.current = true
    setBusy(true)
    try { await onConfirm(selected) } catch {
      room.message(t('toggle_source_failed'))
    } finally {
      saving.current = false
      setBusy(false)
    }
  }
  const sourceName = (song: LX.Music.MusicInfo) => song.source === 'local'
    ? t('xr_local_source') : t(`source_${type}_${song.source}`)
  const summary = (song: LX.Music.MusicInfo) => (
    <View style={p.fill}>
      <Text size={16} numberOfLines={1} style={p.title}>{song.name}</Text>
      <Text size={15} numberOfLines={1} color={theme['c-font-label']}>
        {[sourceName(song), song.singer, song.interval].filter(Boolean).join(' · ')}
      </Text>
    </View>
  )
  return (
    <View style={s.body}>
      {source && sources.length ? (
        <Sources options={sources} value={source} onChange={next => {
          if (!saving.current && next !== source) { choose(''); onSource(next) }
        }} />
      ) : null}
      {loading || error || !matches.length ? (
        <Feedback text={t(loading ? 'list_loading' : error ? 'xr_load_failure' : 'xr_source_no_match')}
          retry={loading ? undefined : onReload} />
      ) : (
        <FlatList key={source} style={p.fill} data={matches} keyExtractor={item => item.id}
          keyboardShouldPersistTaps="handled" renderItem={({ item }) => {
            const current = item.id === original.id
            const checked = selected === item
            const album = [item.singer, item.meta.albumName].filter(Boolean).join(' · ')
            return (
              <View style={[s.row, { borderColor: theme['c-border-background'] }]}>
                <Pressable accessibilityRole="radio" accessibilityLabel={[item.name, album, item.interval].filter(Boolean).join(' · ')}
                  accessibilityState={{ checked, disabled: current || busy }} disabled={current || busy}
                  onPress={() => { choose(item.id) }}
                  style={({ pressed }) => [s.choice, {
                    backgroundColor: pressed || checked ? theme['c-button-background-selected'] : 'transparent',
                    borderColor: checked ? theme['c-primary'] : 'transparent',
                  }]}>
                  <View style={p.fill}>
                    <Text size={17} style={p.title} numberOfLines={1}>{item.name}</Text>
                    <Text size={15} color={theme['c-font-label']} numberOfLines={1}>{album}</Text>
                  </View>
                  {current ? <Text size={15} color={theme['c-primary-font']}>{t('xr_original_track')}</Text>
                    : <View style={[s.radio, { borderColor: theme[checked ? 'c-primary' : 'c-font-label'] }]}>
                        {checked ? <View style={[s.dot, { backgroundColor: theme['c-primary'] }]} /> : null}
                      </View>}
                </Pressable>
                <Text size={16} color={theme['c-font-label']} numberOfLines={1}>{item.interval}</Text>
                <Pressable accessibilityRole="button" disabled={busy} accessibilityLabel={t('music_source_detail') + ' · ' + item.name}
                  onPress={() => { onOpen(item) }} style={({ pressed }) => [s.action,
                    { backgroundColor: theme[pressed ? 'c-button-background-selected' : 'c-button-background'] }]}>
                  <Icon name="share" rawSize={22} color={theme['c-font']} />
                </Pressable>
                <Chip label={t('play')} icon="play" disabled={busy} onPress={() => { onPlay(item) }} />
              </View>
            )
          }} />
      )}
      <View style={[s.footer, { borderColor: theme['c-border-background'] }]}>
        {summary(original)}
        {selected ? <><Text size={20}>→</Text>{summary(selected)}</> : null}
        <Chip label={t('music_toggle__confirm')} primary={!!selected} disabled={!selected || busy || loading || error}
          onPress={() => { void submit() }} />
      </View>
    </View>
  )
}

const s = StyleSheet.create({
  body: { flex: 1, gap: 9, paddingTop: 10 },
  row: { ...p.row, minHeight: 77, paddingVertical: 4, borderBottomWidth: 1 },
  choice: { ...p.row, flex: 1, minHeight: 66, paddingHorizontal: 14, paddingVertical: 6, borderRadius: 18, borderWidth: 1.5 },
  radio: { width: 20, height: 20, borderRadius: 10, borderWidth: 1.5, justifyContent: 'center', alignItems: 'center' },
  dot: { width: 10, height: 10, borderRadius: 5 },
  action: { width: 56, height: 56, alignItems: 'center', justifyContent: 'center', borderRadius: 28 },
  footer: { ...p.row, minHeight: 72, paddingHorizontal: 8, paddingTop: 9, paddingBottom: 4, borderTopWidth: 1 },
})
