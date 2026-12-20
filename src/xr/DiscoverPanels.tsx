import { useEffect, useRef, useState } from 'react'
import { Pressable, ScrollView, StyleSheet, TextInput, View } from 'react-native'
import Text from '@/components/common/Text'
import { useI18n } from '@/lang'
import { useTheme } from '@/store/theme/hook'
import { getSongListSetting, saveSongListSetting, getLeaderboardSetting, saveLeaderboardSetting } from '@/utils/data'
import playlists, { type ListInfoItem, type TagInfo } from '@/store/songlist/state'
import boards, { type BoardItem } from '@/store/leaderboard/state'
import { getList, getTags } from '@/core/songlist'
import { getBoardsList, getListDetail as getBoardPage } from '@/core/leaderboard'
import { handleCollect, handlePlay } from '@/screens/Home/Views/Leaderboard/listAction'
import { navigations } from '@/navigation'
import commonState from '@/store/common/state'
import { Chip, Feedback, Sources, p } from './Panel'
import { PlaylistResults, TrackResults } from './PagedResults'
import { room } from './audition'
import { useSheetBack } from './SheetHost'

type Source = LX.OnlineSource
type Filters = Awaited<ReturnType<typeof getSongListSetting>>

function Categories({ source, value, choose }: {
  source: Source
  value: string
  choose: (name: string, id: string) => void
}) {
  const t = useI18n()
  const [info, update] = useState<TagInfo | null>(null)
  const [failed, fail] = useState(false)
  const [attempt, retry] = useState(0)
  useEffect(() => {
    let current = true
    fail(false)
    void getTags(source).then(tags => { if (current) update(tags) }).catch(() => { if (current) fail(true) })
    return () => { current = false }
  }, [source, attempt])
  const tags = info ? [{ name: t('songlist_tag_hot'), list: info.hotTag }, ...info.tags] : []
  return (
    <ScrollView keyboardShouldPersistTaps="handled" contentContainerStyle={s.groups}>
      <View style={p.row}>
        <Chip label={t('xr_all')} selected={!value} onPress={() => { choose('', '') }} />
      </View>
      {!info ? <Feedback text={t(failed ? 'xr_load_failure' : 'list_loading')} retry={failed ? () => { retry(attempt + 1) } : undefined} /> : null}
      {tags.map(({ name, list }, idx) => list.length
        ? <View key={idx} style={s.group}>
            <Text size={17} style={p.title}>{name}</Text>
            <View style={s.cloud}>
              {list.map((tag, i) => (
                <Chip key={i} label={tag.name} selected={value === tag.id} onPress={() => { choose(tag.name, tag.id) }} />
              ))}
            </View>
          </View>
        : null)}
    </ScrollView>
  )
}

function OpenPlaylist({ source, close }: { source: Source, close: () => void }) {
  const t = useI18n()
  const theme = useTheme()
  const [value, setValue] = useState('')
  const submit = () => {
    const id = value.trim()
    if (!id) return
    close()
    navigations.pushSonglistDetailScreen(commonState.componentIds.home!, { id, author: '', name: '', source })
  }
  return (
    <ScrollView keyboardShouldPersistTaps="handled" contentContainerStyle={s.groups}>
      <View style={p.row}>
        <TextInput value={value} onChangeText={setValue} maxLength={500} autoCapitalize="none" autoCorrect={false}
          returnKeyType="go" onSubmitEditing={submit} placeholder={t('songlist_open_input_placeholder')}
          accessibilityLabel={t('songlist_open_input_placeholder')} placeholderTextColor={theme['c-font-label']}
          style={[p.input, p.fill, { color: theme['c-font'], backgroundColor: theme['c-primary-input-background'] }]} />
        <Chip label={t('songlist_open')} primary disabled={!value.trim()} onPress={submit} />
      </View>
      <Text color={theme['c-font-label']} size={16}>{t('songlist_open_input_tip')}</Text>
    </ScrollView>
  )
}

function PlaylistGrid({ source, tagId, sortId }: Filters) {
  const items = useRef(new Map<string, ListInfoItem>())
  return <PlaylistResults load={async(page, refresh) => {
    const data = await getList(source, tagId, sortId, page, refresh)
    // Recommendation pages can repeat nearly all cards and report a placeholder total.
    const cards = items.current
    if (page === 1) cards.clear()
    const before = cards.size
    for (const item of data.list) {
      const key = `${item.source}:${item.id}`
      if (!cards.has(key)) cards.set(key, item)
    }
    return { list: Array.from(cards.values()), hasMore: cards.size > before && page * data.limit < data.total }
  }} />
}

const initialFilters = (source: Source) => ({
  source,
  sortId: playlists.sortList[source]?.[0]?.id ?? '',
  tagName: '',
  tagId: '',
})

export function PlaylistPanel() {
  const t = useI18n()
  const theme = useTheme()
  const [data, set] = useState<Filters | null>(null)
  const [sheet, reveal] = useState<'tags' | 'link' | null>(null)
  useSheetBack(sheet !== null, () => { reveal(null) })
  useEffect(() => {
    let current = true
    void getSongListSetting().then(saved => {
      if (!current) return
      const source = playlists.sources.includes(saved.source) ? saved.source : playlists.sources[0]
      const valid = playlists.sortList[source]?.some(sort => sort.id === saved.sortId)
      set(valid && source === saved.source ? saved : initialFilters(source))
    }).catch(() => { if (current) set(initialFilters(playlists.sources[0])) })
    return () => { current = false }
  }, [])
  if (!data) return <Feedback text={t('list_loading')} />
  const { source, sortId, tagId, tagName } = data
  const update = (changes: Partial<Filters>) => {
    set({ ...data, ...changes })
    void saveSongListSetting(changes)
  }
  return (
    <View style={p.inset}>
      <View style={p.row}>
        <View style={p.fill}>
          <Sources options={playlists.sources} value={source} onChange={id => { if (id !== source) update(initialFilters(id)) }} />
        </View>
        <Chip selected={sheet === 'link'} label={sheet === 'link' ? t('close') : t('xr_playlist_open')}
          icon={sheet === 'link' ? 'remove' : 'add_folder'} onPress={() => { reveal(sheet === 'link' ? null : 'link') }} />
      </View>
      <View style={[s.filters, { borderColor: theme['c-border-background'] }]}>
        <View style={p.fill}>
          <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={p.row} keyboardShouldPersistTaps="handled">
            {source === 'kw' && tagId ? (
              // Kuwo's category feed ignores sort order. Keep it for the unfiltered view.
              sheet === 'tags'
                ? <Text size={17} style={p.title}>{tagName}</Text>
                : <Chip label={t('xr_all')} flat onPress={() => { reveal(null); update({ tagName: '', tagId: '' }) }} />
            ) : playlists.sortList[source]?.map(sort => (
              <Chip key={sort.id} label={t(`songlist_${sort.tid}`)} selected={sort.id === sortId} flat
                onPress={() => { reveal(null); update({ sortId: sort.id }) }} />
            ))}
          </ScrollView>
        </View>
        <Chip style={s.tag} selected={sheet === 'tags' || !!tagId} label={sheet === 'tags' ? t('close') : tagName || t('songlist_tags')}
          icon={sheet === 'tags' ? 'remove' : 'menu'} onPress={() => { reveal(sheet === 'tags' ? null : 'tags') }} />
      </View>
      <View style={p.fill}>
        <View style={[p.fill, sheet && { opacity: 0 }]} pointerEvents={sheet ? 'none' : 'auto'}
          importantForAccessibility={sheet ? 'no-hide-descendants' : 'auto'}>
          <PlaylistGrid {...data} key={JSON.stringify([source, sortId, tagId])} />
        </View>
        {sheet ? <View style={[StyleSheet.absoluteFill, { backgroundColor: theme['c-content-background'] }]}>
          {sheet === 'tags'
            ? <Categories key={source} source={source} value={tagId} choose={(tagName, tagId) => {
              update({ tagName, tagId })
              reveal(null)
            }} />
            : <OpenPlaylist source={source} close={() => { reveal(null) }} />}
        </View> : null}
      </View>
    </View>
  )
}

function BoardTracks({ board, source }: { board: BoardItem, source: Source }) {
  const items = useRef<LX.Music.MusicInfoOnline[]>([])
  const [pending, busy] = useState(false)
  const [available, enable] = useState(false)
  const t = useI18n()
  const perform = async(action: () => Promise<void>) => {
    if (pending) return
    busy(true)
    try { await action() } catch { room.message(t('xr_failed_action')) } finally { busy(false) }
  }
  const play = (index: number) => { void perform(async() => handlePlay(board.id, items.current, index)) }
  return (
    <View style={[p.fill, s.group]}>
      <View style={p.row}>
        <Text numberOfLines={1} size={18} style={[p.fill, p.title]}>{board.name}</Text>
        <Chip label={t('collect')} icon="love" onPress={() => { void perform(async() => handleCollect(board.id, board.name, source)) }} disabled={pending || !available} />
        <Chip label={t('play_all')} icon="play" primary onPress={() => { play(0) }} disabled={pending || !available} />
      </View>
      <TrackResults onPlayList={play} load={async(page, refresh) => {
        const data = await getBoardPage(board.id, page, refresh)
        items.current = page === 1 ? data.list : [...items.current, ...data.list]
        enable(items.current.length > 0)
        return { list: items.current, hasMore: data.list.length > 0 && page * data.limit < data.total }
      }} />
    </View>
  )
}

const BOARD_HEIGHT = 68
export function LeaderboardPanel() {
  const theme = useTheme()
  const t = useI18n()
  const [source, change] = useState<Source | null>(null)
  const [board, select] = useState<BoardItem | null>(null)
  const [list, setList] = useState<BoardItem[] | null>(null)
  const [attempt, retry] = useState(0)
  const [failed, fail] = useState(false)
  const rail = useRef<ScrollView>(null)
  const initialOffset = useRef<number | null>(null)
  useEffect(() => {
    let current = true
    const load = async() => {
      const saved = await getLeaderboardSetting()
      if (!current) return
      if (!source) {
        change(boards.sources.includes(saved.source) ? saved.source : boards.sources[0])
        return
      }
      setList(null)
      select(null)
      fail(false)
      const options = await getBoardsList(source)
      if (!current) return
      setList(options)
      if (!options.length) return
      const index = Math.max(0, options.findIndex(b => b.id === saved.boardId))
      initialOffset.current = Math.max(0, index - 1) * BOARD_HEIGHT
      select(options[index])
      void saveLeaderboardSetting({ source, boardId: options[index].id })
    }
    void load().catch(() => { if (current) fail(true) })
    return () => { current = false }
  }, [source, attempt])
  const retryLoad = () => { fail(false); retry(attempt + 1) }
  return (
    <View style={p.inset}>
      {source ? <Sources options={boards.sources} value={source} onChange={next => {
        if (next !== source) {
          fail(false)
          setList(null)
          select(null)
          change(next)
        }
      }} /> : null}
      {failed || !list?.length
        ? <Feedback text={t(failed ? 'xr_load_failure' : list ? 'xr_empty' : 'list_loading')} retry={failed || list ? retryLoad : undefined} />
        : <View style={[s.body, { borderColor: theme['c-border-background'] }]}>
            <ScrollView ref={rail} onContentSizeChange={() => {
              if (initialOffset.current === null) return
              rail.current?.scrollTo({ y: initialOffset.current, animated: false })
              initialOffset.current = null
            }} style={[s.rail, { borderColor: theme['c-border-background'] }]}>
              {list.map(item => {
                const active = item.id === board?.id
                return (
                  <Pressable key={item.id} accessibilityState={{ selected: active }} accessibilityRole="button"
                    style={({ pressed }) => [s.option, {
                      borderColor: active ? theme['c-primary'] : 'transparent',
                      backgroundColor: active || pressed ? theme['c-button-background-selected'] : 'transparent',
                    }]}
                    onPress={() => {
                      if (!source) return
                      select(item)
                      void saveLeaderboardSetting({ source, boardId: item.id })
                    }}>
                    <Text size={16} numberOfLines={2} color={active ? theme['c-primary-font'] : theme['c-font']}>{item.name}</Text>
                  </Pressable>
                )
              })}
            </ScrollView>
            {board && source ? <BoardTracks key={board.id} board={board} source={source} /> : null}
          </View>}
    </View>
  )
}

const s = StyleSheet.create({
  groups: { paddingVertical: 8, gap: 24, paddingHorizontal: 10 },
  group: { gap: 14 },
  cloud: { flexDirection: 'row', flexWrap: 'wrap', gap: 12 },
  tag: { maxWidth: '32%' },
  filters: { ...p.row, paddingBottom: 14, borderBottomWidth: 1 },
  body: { flex: 1, flexDirection: 'row', gap: 20, borderTopWidth: 1, paddingTop: 12 },
  rail: { width: '25%', flexGrow: 0, flexShrink: 0, borderRightWidth: 1, paddingRight: 14 },
  option: { borderWidth: 1.5, borderRadius: 20, paddingHorizontal: 16, justifyContent: 'center', height: BOARD_HEIGHT - 6, marginBottom: 6 },
})
