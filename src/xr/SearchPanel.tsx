import { useEffect, useRef, useState } from 'react'
import { Pressable, ScrollView, StyleSheet, TextInput, View } from 'react-native'
import { Icon } from '@/components/common/Icon'
import Text from '@/components/common/Text'
import { useI18n } from '@/lang'
import { useSettingValue } from '@/store/setting/hook'
import { useTheme } from '@/store/theme/hook'
import searchState, { type SearchType } from '@/store/search/state'
import songState, { type Source } from '@/store/search/music/state'
import playlistState from '@/store/search/songlist/state'
import { getSearchSetting, saveSearchSetting } from '@/utils/data'
import { addHistoryWord, clearHistoryList, getSearchHistory, removeHistoryWord, setSearchText, setSearchType } from '@/core/search/search'
import * as songs from '@/core/search/music'
import * as playlists from '@/core/search/songlist'
import { getList } from '@/core/hotSearch'
import musicSdk from '@/utils/musicSdk'
import { Chip, Feedback, Sources, p } from './Panel'
import { PlaylistResults, TrackResults } from './PagedResults'
import { useSheetBack } from './SheetHost'
import SearchSettings from '@/screens/Home/Views/Setting/settings/Search'

function History({ submit }: { submit: (word: string) => void }) {
  const [words, setWords] = useState<string[]>([])
  const t = useI18n()
  const theme = useTheme()
  useEffect(() => {
    let live = true
    void getSearchHistory().then(list => { if (live) setWords([...list]) })
    return () => { live = false }
  }, [])
  const remove = (word: string) => {
    const i = searchState.historyList.indexOf(word)
    if (i >= 0) removeHistoryWord(i)
    setWords([...searchState.historyList])
  }
  return (
    <View style={p.fill}>
      <View style={[p.row, styles.head]}>
        <Text style={[p.title, p.fill]} size={18}>{t('search_history_search')}</Text>
        {words.length ? <Chip label={t('xr_clear')} icon="eraser" flat onPress={() => { clearHistoryList(); setWords([]) }} /> : null}
      </View>
      {words.length
        ? <ScrollView keyboardShouldPersistTaps="handled">
            {words.map(word => (
              <View style={p.row} key={word}>
                <Pressable accessibilityRole="button" onPress={() => { submit(word) }} onLongPress={() => { remove(word) }}
                  style={({ pressed }) => [styles.history, pressed && { backgroundColor: theme['c-button-background-selected'] }]}>
                  <Text numberOfLines={1} size={16}>{word}</Text>
                </Pressable>
                <Pressable style={styles.icon} onPress={() => { remove(word) }} accessibilityRole="button" accessibilityLabel={t('xr_remove_history', { name: word })}>
                  <Icon name="remove" rawSize={18} color={theme['c-font-label']} />
                </Pressable>
              </View>
            ))}
          </ScrollView>
        : <Text color={theme['c-font-label']} style={styles.hint}>{t('xr_history_empty')}</Text>}
    </View>
  )
}

function Hot({ source, submit }: { source: Source, submit: (word: string) => void }) {
  const t = useI18n()
  const theme = useTheme()
  const [words, setWords] = useState<string[] | null>(null)
  const [failed, fail] = useState(false)
  const [attempt, retry] = useState(0)
  useEffect(() => {
    let live = true
    setWords(null)
    fail(false)
    void getList(source, true).then(list => { if (live) setWords([...new Set(list)]) })
      .catch(() => { if (live) { fail(true); setWords([]) } })
    return () => { live = false }
  }, [source, attempt])
  return (
    <View style={p.fill}>
      <View style={[p.row, styles.head]}><Text style={p.title} size={18}>{t('search_hot_search')}</Text></View>
      {!words?.length
        ? <View style={p.row}>
            <Text color={theme['c-font-label']} style={styles.hint}>{t(failed ? 'xr_load_failure' : words ? 'xr_empty' : 'list_loading')}</Text>
            {words ? <Chip label={t('xr_refresh')} onPress={() => { retry(attempt + 1) }} /> : null}
          </View>
        : <ScrollView contentContainerStyle={styles.cloud} keyboardShouldPersistTaps="handled">
            {words.map(word => <Chip key={word} label={word} onPress={() => { submit(word) }} />)}
          </ScrollView>}
    </View>
  )
}

function Results({ text, source, type }: { text: string, source: Source, type: SearchType }) {
  if (type === 'music') {
    return <TrackResults fitRows={4} showSource={source === 'all'} load={async(page, refresh) => {
      if (refresh) songs.clearListInfo(source)
      const list = await songs.search(text, page, source, true)
      return { list, hasMore: (songState.listInfos[source]?.maxPage ?? 0) > page }
    }} />
  }
  return <PlaylistResults showSource={source === 'all'} load={async(page, refresh) => {
    if (refresh) playlists.clearListInfo(source)
    const list = await playlists.search(text, page, source, true)
    const info = playlistState.listInfos[source]!
    const pages = source === 'all' ? Math.max(0, ...Object.values(playlistState.maxPages)) : Math.ceil(info.total / info.limit)
    return { list, hasMore: page < pages }
  }} />
}

const getSources = (type: SearchType): Source[] => ['all', ...(type === 'music' ? songState : playlistState).sources.filter(id => id !== 'all')]

export default function SearchPanel() {
  const t = useI18n()
  const theme = useTheme()
  const field = useRef<TextInput>(null)
  const [draft, edit] = useState(searchState.searchText)
  const [text, search] = useState(searchState.searchText)
  const [focused, focus] = useState(false)
  const [preferences, setPreferences] = useState(false)
  const [suggestions, suggest] = useState<string[]>([])
  const suggesting = focused && suggestions.length > 0
  const covered = preferences || suggesting
  useSheetBack(covered, () => {
    setPreferences(false)
    focus(false)
    field.current?.blur()
  })
  const [filters, setFilters] = useState<{ source: Source, type: SearchType } | null>(null)
  const [run, restart] = useState(0)
  const { source, type } = filters ?? { source: 'all', type: 'music' }
  const hot = useSettingValue('search.isShowHotSearch')
  const recent = useSettingValue('search.isShowHistorySearch')
  useEffect(() => {
    let live = true
    void getSearchSetting().then(({ type, source }) => {
      if (live) setFilters({ type, source: getSources(type).includes(source) ? source : 'all' })
    }).catch(() => { if (live) setFilters({ type: 'music', source: 'all' }) })
    return () => { live = false }
  }, [])
  useEffect(() => {
    let live = true
    suggest([])
    const query = draft.trim()
    if (!focused || !query || query === text) return
    const pending = setTimeout(() => {
      void musicSdk[searchState.temp_source].tipSearch.search(query)
        .then((list: string[]) => { if (live) suggest([...new Set(list)]) }).catch(() => {})
    }, 280)
    return () => { live = false; clearTimeout(pending) }
  }, [draft, text, focused])
  const submit = (input: string) => {
    const value = input.trim()
    focus(false)
    field.current?.blur()
    setPreferences(false)
    edit(value)
    search(value)
    setSearchText(value)
    if (value) void addHistoryWord(value)
    if (value === text) restart(run + 1)
  }
  const filter = (type: SearchType, id: Source) => {
    const source = getSources(type).includes(id) ? id : 'all'
    setPreferences(false)
    setFilters({ type, source })
    setSearchType(type)
    void saveSearchSetting({ type, source })
    if (draft.trim() !== text) submit(draft)
  }
  const placeholder = t(type === 'music' ? 'xr_search_music' : 'xr_search_list')
  if (!filters) return <Feedback text={t('list_loading')} />
  return (
    <View style={p.inset}>
      <View style={p.row}>
        <View style={[p.row, styles.box, { backgroundColor: theme['c-primary-input-background'], borderColor: focused ? theme['c-primary'] : 'transparent' }]}>
          <Icon name="search-2" rawSize={25} color={theme['c-font-label']} />
          <TextInput style={[styles.field, { color: theme['c-font'] }]} placeholder={placeholder} accessibilityLabel={placeholder}
            placeholderTextColor={theme['c-font-label']} selectionColor={theme['c-primary']} ref={field} value={draft}
            onChangeText={edit} onFocus={() => { setPreferences(false); focus(true) }} onBlur={() => { focus(false) }} autoComplete="off"
            autoCorrect={false} autoCapitalize="none" returnKeyType="search" onSubmitEditing={e => { submit(e.nativeEvent.text) }} />
          {draft || text
            ? <Pressable style={styles.icon} accessibilityRole="button" accessibilityLabel={t('xr_clear')} onPress={() => { submit('') }}>
                <Icon name="remove" rawSize={20} color={theme['c-font-label']} />
              </Pressable>
            : null}
        </View>
        <Chip primary label={t('nav_search')} onPress={() => { submit(draft) }} disabled={!draft.trim()} style={styles.submit} />
        <View style={[styles.separator, { backgroundColor: theme['c-border-background'] }]} />
        <Chip flat selected={type === 'music'} label={t('search_type_music')} onPress={() => { filter('music', source) }} />
        <Chip flat selected={type === 'songlist'} label={t('search_type_songlist')} onPress={() => { filter('songlist', source) }} />
      </View>
      <View style={[p.row, styles.sources, { borderColor: theme['c-border-background'] }]}>
        <Text color={theme['c-font-label']} size={15}>{t('xr_source')}</Text>
        <View style={p.fill}><Sources options={getSources(type)} value={source} onChange={id => { filter(type, id) }} /></View>
        <Chip label={t(preferences ? 'close' : 'xr_preferences')} icon={preferences ? 'remove' : 'slider'}
          selected={preferences} onPress={() => { field.current?.blur(); focus(false); setPreferences(!preferences) }} />
      </View>
      <View style={p.fill}>
        <View style={[p.fill, covered && { opacity: 0 }]} pointerEvents={covered ? 'none' : 'auto'}
          importantForAccessibility={covered ? 'no-hide-descendants' : 'auto'}>
          {text
            ? <Results key={JSON.stringify([source, type, text, run])} type={type} source={source} text={text} />
            : hot || recent
              ? <View style={styles.trays}>
                  {recent ? <History submit={submit} /> : null}
                  {recent && hot ? <View style={{ width: 1, backgroundColor: theme['c-border-background'] }} /> : null}
                  {hot ? <Hot source={source} submit={submit} /> : null}
                </View>
              : <Feedback text={t('xr_search_tip')}><Icon name="search-2" rawSize={44} color={theme['c-primary']} /></Feedback>}
        </View>
        {preferences
          ? <ScrollView style={[StyleSheet.absoluteFill, { backgroundColor: theme['c-content-background'] }]} contentContainerStyle={styles.preferences}>
              <SearchSettings />
            </ScrollView>
          : null}
        {!preferences && suggesting
          ? <View style={[StyleSheet.absoluteFill, { backgroundColor: theme['c-content-background'] }]}>
              <ScrollView contentContainerStyle={styles.cloud} keyboardShouldPersistTaps="handled" accessibilityLabel={t('xr_suggestions')}>
                {suggestions.map(word => <Chip key={word} label={word} onPress={() => { submit(word) }} />)}
              </ScrollView>
            </View>
          : null}
      </View>
    </View>
  )
}

const styles = StyleSheet.create({
  box: { flex: 1, paddingLeft: 21, paddingRight: 6, borderRadius: 22, borderWidth: 2 },
  field: { flex: 1, fontSize: 23, minHeight: 62, paddingVertical: 8 },
  icon: { width: 55, height: 55, justifyContent: 'center', alignItems: 'center' },
  head: { minHeight: 58, marginBottom: 8 },
  hint: { marginTop: 8, marginBottom: 8 },
  history: { flex: 1, minHeight: 56, justifyContent: 'center', paddingHorizontal: 10, borderRadius: 14 },
  separator: { width: 1, height: 38, marginHorizontal: 10 },
  submit: { minWidth: 115, minHeight: 64 },
  trays: { flex: 1, flexDirection: 'row', gap: 30, paddingHorizontal: 8 },
  sources: { gap: 24, paddingLeft: 8, borderBottomWidth: 1, paddingBottom: 12 },
  cloud: { flexDirection: 'row', flexWrap: 'wrap', gap: 12, paddingBottom: 16 },
  preferences: { paddingHorizontal: 12, paddingVertical: 8 },
})
