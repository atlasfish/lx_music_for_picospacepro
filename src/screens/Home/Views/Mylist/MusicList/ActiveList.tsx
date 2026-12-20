// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { forwardRef, useEffect, useImperativeHandle, useMemo, useState } from 'react'
import { TouchableOpacity, View } from 'react-native'
import { isSpatial } from '@/xr/platform'
import { Chip, p } from '@/xr/Panel'
import { useI18n } from '@/lang'
import { usePlayMusicInfo } from '@/store/player/hook'
import { useMyList, useActiveListId, useListFetching } from '@/store/list/hook'

import { Icon } from '@/components/common/Icon'
import { BorderWidths } from '@/theme'
import { useTheme } from '@/store/theme/hook'

import listState from '@/store/list/state'
import { createStyle } from '@/utils/tools'
import { getListPrevSelectId } from '@/utils/data'
import { setActiveList } from '@/core/list'
import Text from '@/components/common/Text'
import { LIST_IDS } from '@/config/constant'
import Loading from '@/components/common/Loading'
import { useSettingValue } from '@/store/setting/hook'

export interface ActiveListProps {
  onShowSearchBar: () => void
  onScrollToTop: () => void
  onSelect: () => void
}
export interface ActiveListType {
  setVisibleBar: (visible: boolean, reserveSpace?: boolean) => void
}

export default forwardRef<ActiveListType, ActiveListProps>(({ onShowSearchBar, onScrollToTop, onSelect }, ref) => {
  const theme = useTheme()
  const t = useI18n()
  const lists = useMyList()
  const playback = usePlayMusicInfo()
  const currentListId = useActiveListId()
  const fetching = useListFetching(currentListId)
  const langId = useSettingValue('common.langId')
  const currentListName = useMemo(() => {
    switch (currentListId) {
      case LIST_IDS.TEMP:
        return global.i18n.t('list_name_temp')
      case LIST_IDS.DEFAULT:
        return global.i18n.t('list_name_default')
      case LIST_IDS.LOVE:
        return global.i18n.t('list_name_love')
      default:
        return listState.allList.find(l => l.id === currentListId)?.name ?? ''
    }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [currentListId, langId])
  const [visibleBar, setVisibleBar] = useState(true)
  const [reserveSpace, setReserveSpace] = useState(true)

  useImperativeHandle(ref, () => ({
    setVisibleBar(visible, reserveSpace = true) {
      setVisibleBar(visible)
      if (isSpatial) setReserveSpace(reserveSpace)
    },
  }))

  const showList = () => {
    global.app_event.changeLoveListVisible(true)
  }

  useEffect(() => {
    void getListPrevSelectId().then((id) => {
      setActiveList(id)
    })
  }, [])

  if (isSpatial) {
    if (!visibleBar && !reserveSpace) return null
    // Five 90dp rows fit below the header (522 - 2 * 4 - 64). Preserve the search overlay's height.
    const height = visibleBar ? 64 : 72
    return (
      <View pointerEvents={visibleBar ? 'auto' : 'none'} importantForAccessibility={visibleBar ? 'auto' : 'no-hide-descendants'}
        style={[p.row, { opacity: visibleBar ? 1 : 0, height, borderBottomWidth: 1, borderColor: theme['c-border-background'] }]}>
        <TouchableOpacity style={p.fill} onPress={onScrollToTop} accessibilityHint={t('xr_list_top')}>
          <Text numberOfLines={1} size={18} style={p.title}>{lists.find(l => l.id === currentListId)?.name ?? currentListName}</Text>
        </TouchableOpacity>
        {fetching ? <Loading color={theme['c-primary']} /> : null}
        {playback.listId && lists.some(list => list.id === playback.listId)
          ? <Chip label={t('xr_list_locate')} icon="play-outline" flat onPress={() => { global.app_event.jumpListPosition() }} /> : null}
        <Chip label={t('nav_search')} icon="search-2" onPress={onShowSearchBar} />
        <Chip label={t('xr_multi')} icon="checkbox-marked" onPress={onSelect} />
      </View>
    )
  }

  return (
    <TouchableOpacity onPress={showList} onLongPress={onScrollToTop} style={{ ...styles.currentList, opacity: visibleBar ? 1 : 0, borderBottomColor: theme['c-border-background'] }}>
      <Icon style={styles.currentListIcon} color={theme['c-button-font']} name="chevron-right" size={12} />
      { fetching ? <Loading color={theme['c-button-font']} style={styles.loading} /> : null }
      <Text style={styles.currentListText} numberOfLines={1} color={theme['c-button-font']}>{currentListName}</Text>
      <TouchableOpacity style={styles.currentListBtns} onPress={onShowSearchBar}>
        <Icon color={theme['c-button-font']} name="search-2" />
      </TouchableOpacity>
    </TouchableOpacity>
  )
})


const styles = createStyle({
  currentList: {
    flexDirection: 'row',
    paddingRight: 2,
    height: 36,
    alignItems: 'center',
    borderBottomWidth: BorderWidths.normal,
    // backgroundColor: 'rgba(0,0,0,0.2)',
  },
  currentListIcon: {
    paddingLeft: 15,
    paddingRight: 10,
    // paddingTop: 10,
    // paddingBottom: 0,
  },
  currentListText: {
    flex: 1,
    // minWidth: 70,
    // paddingLeft: 10,
    paddingRight: 10,
    // paddingTop: 10,
    // paddingBottom: 10,
  },
  loading: {
    marginRight: 5,
  },
  currentListBtns: {
    width: 46,
    justifyContent: 'center',
    alignItems: 'center',
    height: '100%',
    // backgroundColor: 'rgba(0,0,0,0.2)',
  },
})
