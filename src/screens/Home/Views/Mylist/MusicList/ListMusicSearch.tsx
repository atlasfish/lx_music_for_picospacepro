// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { useRef, useImperativeHandle, forwardRef, useState, useEffect, useCallback } from 'react'
import SearchTipList, { type SearchTipListProps as _SearchTipListProps, type SearchTipListType } from '@/components/SearchTipList'
import { useI18n } from '@/lang'
import { isSpatial } from '@/xr/platform'
import { Feedback } from '@/xr/Panel'
import { searchListMusic } from './listAction'
import Button from '@/components/common/Button'
import { createStyle } from '@/utils/tools'
import Text from '@/components/common/Text'
import { useTheme } from '@/store/theme/hook'
import { FlatList, Pressable, View, StyleSheet } from 'react-native'
import { scaleSizeH } from '@/utils/pixelRatio'
import { getListMusics } from '@/core/list'
import listState from '@/store/list/state'

type SearchTipListProps = _SearchTipListProps<LX.Music.MusicInfo>
interface ListMusicSearchProps {
  onScrollToInfo: (info: LX.Music.MusicInfo) => void
  onSearchActiveChange?: (active: boolean) => void
}
export const ITEM_HEIGHT = isSpatial ? 68 : scaleSizeH(46)

export interface ListMusicSearchType {
  search: (keyword: string, height: number) => void
  hide: () => void
}

export default forwardRef<ListMusicSearchType, ListMusicSearchProps>(({ onScrollToInfo, onSearchActiveChange }, ref) => {
  const searchTipListRef = useRef<SearchTipListType<LX.Music.MusicInfo>>(null)
  const [{ keyword, revision }, setSearch] = useState({ keyword: '', revision: 0 })
  const refresh = useCallback(() => { setSearch(search => ({ ...search, revision: search.revision + 1 })) }, [])
  const setKeyword = (text: string) => {
    setSearch(search => text === search.keyword ? search : { keyword: text, revision: search.revision + 1 })
  }
  const [result, setResult] = useState<{
    keyword: string
    revision: number
    id: string
    matches: LX.Music.MusicInfo[] | null
  }>()
  const height = useRef(0)
  const theme = useTheme()
  const t = useI18n()

  useImperativeHandle(ref, () => ({
    search(text, size) {
      height.current = size
      setKeyword(text)
      if (isSpatial) onSearchActiveChange?.(!!text)
    },
    hide() {
      setKeyword('')
      if (isSpatial) onSearchActiveChange?.(false)
    },
  }))

  useEffect(() => {
    if (!keyword) return
    const id = listState.activeListId
    let current = true
    const timer = setTimeout(() => {
      void getListMusics(id).then(list => {
        if (!current || id !== listState.activeListId) return
        const matches = searchListMusic(list, keyword)
        if (isSpatial) setResult({ keyword, revision, id, matches })
        else {
          searchTipListRef.current?.setHeight(height.current)
          searchTipListRef.current?.setList(matches)
        }
      }).catch(() => {
        if (!current || id !== listState.activeListId) return
        if (isSpatial) setResult({ keyword, revision, id, matches: null })
        else searchTipListRef.current?.setList([])
      })
    }, 200)
    return () => { current = false; clearTimeout(timer) }
  }, [keyword, revision])

  useEffect(() => {
    const handleChange = (ids: string[]) => {
      if (ids.includes(listState.activeListId)) refresh()
    }
    global.state_event.on('mylistToggled', refresh)
    global.app_event.on('myListMusicUpdate', handleChange)
    return () => {
      global.state_event.off('mylistToggled', refresh)
      global.app_event.off('myListMusicUpdate', handleChange)
    }
  }, [refresh])

  if (!keyword) return null
  if (isSpatial) {
    const matches = result?.keyword === keyword && result.revision === revision && result.id === listState.activeListId
      ? result.matches
      : undefined
    return (
      <View style={[StyleSheet.absoluteFill, { backgroundColor: theme['c-main-background'] }]} pointerEvents="auto">
        {matches?.length ? (
          <FlatList
            style={styles.results}
            contentContainerStyle={styles.resultRows}
            data={matches}
            keyExtractor={item => item.id}
            keyboardShouldPersistTaps="handled"
            renderItem={({ item }) => (
              <Pressable accessibilityRole="button" accessibilityLabel={item.name} onPress={() => { onScrollToInfo(item) }}
                style={({ pressed }) => [styles.item, styles.resultRow, {
                  backgroundColor: theme[pressed ? 'c-button-background-selected' : 'c-button-background'],
                }]}>
                <View style={styles.itemName}>
                  <Text numberOfLines={1} size={17} style={styles.resultTitle}>{item.name}</Text>
                  <Text style={styles.subName} numberOfLines={1} size={14} color={theme['c-font-label']}>{[item.singer, item.meta.albumName].filter(Boolean).join(' · ')}</Text>
                </View>
                <Text style={styles.itemSource} size={14} color={theme['c-font-label']}>{item.source.toUpperCase()}</Text>
              </Pressable>
            )}
          />
        ) : (
          <Feedback text={t(matches === undefined ? 'list_loading' : matches === null ? 'xr_load_failure' : 'xr_results_empty')}
            retry={matches === null ? refresh : undefined} />
        )}
      </View>
    )
  }

  const renderItem = ({ item, index }: { item: LX.Music.MusicInfo, index: number }) => {
    return (
      <Button style={styles.item} onPress={() => { onScrollToInfo(item) }} key={index}>
        <View style={styles.itemName}>
          <Text numberOfLines={1}>{item.name}</Text>
          <Text style={styles.subName} numberOfLines={1} size={12} color={theme['c-font-label']}>{[item.singer, item.meta.albumName].filter(Boolean).join(' - ')}</Text>
        </View>
        <Text style={styles.itemSource} size={12} color={theme['c-font-label']}>{item.source}</Text>
      </Button>
    )
  }
  const getkey: SearchTipListProps['keyExtractor'] = item => item.id
  const getItemLayout: SearchTipListProps['getItemLayout'] = (data, index) => {
    return { length: ITEM_HEIGHT, offset: ITEM_HEIGHT * index, index }
  }

  return (
    <SearchTipList
      key={keyword}
      ref={searchTipListRef}
      renderItem={renderItem}
      onPressBg={() => searchTipListRef.current?.setList([])}
      keyExtractor={getkey}
      getItemLayout={getItemLayout}
    />
  )
})


const styles = createStyle({
  results: {
    flex: 1,
  },
  resultRows: {
    paddingHorizontal: 16,
    paddingVertical: 8,
    gap: 8,
  },
  resultRow: {
    borderRadius: 18,
    gap: 12,
  },
  resultTitle: {
    fontWeight: '600',
  },
  item: {
    height: ITEM_HEIGHT,
    flexDirection: 'row',
    alignItems: 'center',
    paddingLeft: 15,
    paddingRight: 15,
    // backgroundColor: 'rgba(0, 0, 0, 0.2)',
  },
  itemName: {
    flexGrow: 1,
    flexShrink: 1,
  },
  subName: {
    marginTop: 2,
  },
  itemSource: {
    flexGrow: 0,
    flexShrink: 0,
  },
})

