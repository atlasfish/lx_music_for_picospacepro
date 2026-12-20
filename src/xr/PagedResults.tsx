import { type ReactNode, useEffect, useRef, useState } from 'react'
import { FlatList, Pressable, StyleSheet, View } from 'react-native'
import OnlineList, { type OnlineListType, type OnlineSelection } from '@/components/OnlineList'
import Image from '@/components/common/Image'
import Text from '@/components/common/Text'
import { NAV_SHEAR_NATIVE_IDS } from '@/config/constant'
import commonState from '@/store/common/state'
import { navigations } from '@/navigation'
import { useSettingValue } from '@/store/setting/hook'
import { type ListInfoItem } from '@/store/songlist/state'
import { useI18n } from '@/lang'
import { useTheme } from '@/store/theme/hook'
import { Chip, Feedback, p } from './Panel'

type Track = LX.Music.MusicInfoOnline
type Status = 'loading' | 'refreshing' | 'end' | 'error' | 'idle'
type Load<T> = (page: number, refresh: boolean) => Promise<{ list: T[], hasMore: boolean }>

// Source actions return the accumulated list, including previous pages.
// Mount a new result set per query so slow pages cannot replace a later filter.
function usePages<T>(load: Load<T>, setList: (items: T[], append: boolean) => void, setStatus: (status: Status) => void) {
  const [state, setState] = useState<'loading' | 'ready' | 'empty' | 'error'>('loading')
  const cursor = useRef(0)
  const busy = useRef(false)
  const alive = useRef(false)
  const ended = useRef(false)
  const [retryRefresh, setRetryRefresh] = useState(false)
  const t = useI18n()
  const theme = useTheme()
  const request = async(refresh: boolean) => {
    if (!alive.current || busy.current || (ended.current && !refresh)) return
    const page = refresh ? 1 : cursor.current + 1
    busy.current = true
    setRetryRefresh(false)
    setStatus(refresh && cursor.current ? 'refreshing' : 'loading')
    if (!cursor.current) setState('loading')
    try {
      const { list, hasMore } = await load(page, refresh)
      if (!alive.current) return
      cursor.current = list.length ? page : 0
      ended.current = !hasMore || !list.length
      setList(list, page > 1)
      setState(list.length ? 'ready' : 'empty')
      setStatus(ended.current ? 'end' : 'idle')
    } catch {
      if (!alive.current) return
      setRetryRefresh(refresh && cursor.current > 0)
      if (!cursor.current) setState('error')
      setStatus('error')
    } finally {
      busy.current = false
    }
  }

  useEffect(() => {
    alive.current = true
    void request(false)
    return () => { alive.current = false }
    // The owner keys this component by the complete set of query parameters.
  }, []) // eslint-disable-line react-hooks/exhaustive-deps

  return {
    onRefresh: () => { void request(true) },
    onLoadMore: () => { if (cursor.current) void request(retryRefresh) },
    refreshError: retryRefresh ? (
      <View style={[p.row, { paddingVertical: 6 }]} accessibilityLiveRegion="polite">
        <Text size={16} style={p.fill}>{t('xr_load_failure')}</Text>
        <Chip label={t('version_btn_failed')} onPress={() => { void request(true) }} />
      </View>
    ) : null,
    overlay: state === 'ready' ? null : (
      <View style={[StyleSheet.absoluteFill, { backgroundColor: theme['c-main-background'] }]}>
        <Feedback text={t(state === 'error' ? 'xr_load_failure' : state === 'empty' ? 'xr_results_empty' : 'list_loading')}
          retry={state === 'loading' ? undefined : () => { void request(true) }} />
      </View>
    ),
  }
}

export function TrackResults({ load, showSource, fitRows, onPlayList, toolbar }: {
  load: Load<Track>
  showSource?: boolean
  fitRows?: number
  onPlayList?: (index: number) => void
  toolbar?: (selection: OnlineSelection, toggleSelection: () => void) => ReactNode
}) {
  const ref = useRef<OnlineListType>(null)
  const [selection, setSelection] = useState<OnlineSelection>({ active: false, selectedCount: 0, loadedCount: 0 })
  const { overlay, refreshError, ...handlers } = usePages(load, (list, append) => ref.current?.setList(list, append, showSource),
    status => ref.current?.setStatus(status))
  const toggleSelection = () => {
    if (selection.active) ref.current?.exitSelection()
    else ref.current?.enterSelection()
  }
  return (
    <View style={p.fill}>
      {refreshError}
      {toolbar?.(selection, toggleSelection)}
      <View style={p.fill}>
        <View style={[p.fill, overlay && { opacity: 0 }]} pointerEvents={overlay ? 'none' : 'auto'}
          importantForAccessibility={overlay ? 'no-hide-descendants' : 'auto'}>
          <OnlineList ref={ref} {...handlers} fitRows={fitRows} rowType={onPlayList ? 'medium' : 'full'} onPlayList={onPlayList}
            onSelectionChange={toolbar ? setSelection : undefined} />
        </View>
        {overlay}
      </View>
    </View>
  )
}

export function PlaylistResults({ load, showSource }: { load: Load<ListInfoItem>, showSource?: boolean }) {
  const theme = useTheme()
  const t = useI18n()
  const sourceNames = useSettingValue('common.sourceNameType')
  const [list, setList] = useState<ListInfoItem[]>([])
  const [status, setStatus] = useState<Status>('loading')
  const { overlay, refreshError, onRefresh, onLoadMore } = usePages(load, setList, setStatus)
  return (
    <View style={p.fill}>
      {refreshError}
      <FlatList data={list} numColumns={5} style={p.fill} columnWrapperStyle={grid.row}
        refreshing={status === 'refreshing'} onRefresh={onRefresh} initialNumToRender={10}
        keyExtractor={(item, index) => [item.source, item.id, index].join('_')}
        onEndReachedThreshold={0.5} onEndReached={() => { if (status === 'idle') onLoadMore() }}
        renderItem={({ item }) => (
          <Pressable accessibilityRole="button" accessibilityLabel={item.name}
            style={({ pressed }) => [grid.card, { opacity: pressed ? 0.72 : 1 }]}
            onPress={() => { navigations.pushSonglistDetailScreen(commonState.componentIds.home!, item) }}>
            <Image url={item.img} style={grid.art} nativeID={`${NAV_SHEAR_NATIVE_IDS.songlistDetail_pic}_from_${item.id}`} />
            <Text size={16} style={[p.title, grid.name]} numberOfLines={2}>{item.name}</Text>
            <Text color={theme['c-font-label']} numberOfLines={1} size={14}>
              {[showSource ? t(`source_${sourceNames}_${item.source}`) : '', item.author].filter(Boolean).join(' · ')}
            </Text>
          </Pressable>
        )}
        ListFooterComponent={overlay != null || refreshError ? null : status === 'error' && list.length
          ? <Feedback text={t('xr_load_failure')} retry={onLoadMore} />
          : status === 'loading' && list.length ? <Feedback text={t('list_loading')} /> : null}
      />
      {overlay}
    </View>
  )
}

const grid = StyleSheet.create({
  row: { paddingBottom: 22 },
  card: { width: '18%', marginHorizontal: '1%', gap: 8 },
  name: { flexGrow: 1 },
  art: { width: '100%', aspectRatio: 1, borderRadius: 20 },
})
