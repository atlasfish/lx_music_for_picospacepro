import { useRef, useState } from 'react'
import { ScrollView, StyleSheet, View } from 'react-native'
import Image from '@/components/common/Image'
import Text from '@/components/common/Text'
import { useI18n } from '@/lang'
import { useTheme } from '@/store/theme/hook'
import { useSettingValue } from '@/store/setting/hook'
import { type ListDetailInfo, type ListInfoItem } from '@/store/songlist/state'
import { getListDetail } from '@/core/songlist'
import { pop } from '@/navigation'
import { NAV_SHEAR_NATIVE_IDS } from '@/config/constant'
import { Chip, p } from '@/xr/Panel'
import { TrackResults } from '@/xr/PagedResults'
import { room } from '@/xr/audition'
import { handleCollect, handlePlay } from './listAction'

export default function SpatialDetail({ componentId, info }: { componentId: string, info: ListInfoItem }) {
  const theme = useTheme()
  const t = useI18n()
  const sourceNames = useSettingValue('common.sourceNameType')
  const [meta, update] = useState<ListDetailInfo['info']>({})
  const [count, setCount] = useState(0)
  const [busy, lock] = useState(false)
  const items = useRef<LX.Music.MusicInfoOnline[]>([])
  const name = info.name || (meta.name ?? '')
  const author = meta.author ?? info.author
  const plays = info.play_count ?? meta.play_count
  const desc = meta.desc ?? info.desc
  const action = async(run: () => Promise<void>) => {
    if (busy) return
    lock(true)
    try { await run() } catch { room.message(t('xr_failed_action')) } finally { lock(false) }
  }
  const play = (index: number) => { void action(async() => handlePlay(info.id, info.source, items.current, index)) }
  const collect = () => { void action(async() => handleCollect(info.id, info.source, name)) }
  return (
    <View style={s.frame}>
      <View style={[p.row, s.heading, { borderColor: theme['c-border-background'] }]}>
        <Chip label={t('back')} icon="chevron-left" onPress={() => { void pop(componentId) }} />
        <Text style={p.title} size={20} color={theme['c-primary-font']}>{t('xr_playlist_title')}</Text>
        <Text style={p.fill} numberOfLines={1} color={theme['c-font-label']}>{t(`source_${sourceNames}_${info.source}`)}</Text>
        <Chip icon="love" label={t('collect_songlist')} onPress={collect} disabled={busy || !name || !count} />
        <Chip icon="play" label={t('play_all')} primary onPress={() => { play(0) }} disabled={busy || !count} />
      </View>
      <View style={s.body}>
        <ScrollView style={[s.sidebar, { borderColor: theme['c-border-background'] }]} contentContainerStyle={s.details}>
          <Image nativeID={`${NAV_SHEAR_NATIVE_IDS.songlistDetail_pic}_to_${info.id}`} url={info.img ?? meta.img} style={s.cover} />
          <View style={s.text} nativeID={NAV_SHEAR_NATIVE_IDS.songlistDetail_title}>
            <Text size={19} style={p.title}>{name}</Text>
            {author ? <Text color={theme['c-font-label']}>{t('xr_playlist_author', { name: author })}</Text> : null}
            {plays ? <Text color={theme['c-font-label']}>{t('xr_playlist_plays', { n: plays })}</Text> : null}
            {desc ? <Text selectable>{desc}</Text> : null}
          </View>
        </ScrollView>
        <TrackResults onPlayList={play}
          toolbar={({ active, selectedCount, loadedCount }, toggleSelection) => (
            <View style={[p.row, s.toolbar]}>
              <Text size={17} style={[p.fill, p.title]} numberOfLines={1}>
                {active && count > loadedCount
                  ? t('xr_playlist_partial', { total: count, loaded: loadedCount })
                  : count ? t('xr_playlist_size', { n: count }) : t('xr_entries')}
              </Text>
              <Chip label={active ? t('xr_selected_tracks', { n: selectedCount }) : t('xr_multi')}
                selected={active} disabled={!active && loadedCount === 0} icon="checkbox-marked" onPress={toggleSelection} />
            </View>
          )}
          load={async(page, refresh) => {
            const data = await getListDetail(info.id, info.source, page, refresh)
            if (page === 1) update(data.info ?? {})
            items.current = page === 1 ? data.list : [...items.current, ...data.list]
            setCount(data.total || items.current.length)
            return { list: items.current, hasMore: data.list.length > 0 && page * data.limit < data.total }
          }} />
      </View>
    </View>
  )
}

const s = StyleSheet.create({
  frame: { flex: 1, paddingHorizontal: 40, paddingTop: 26, paddingBottom: 28, gap: 22 },
  heading: { paddingBottom: 20, borderBottomWidth: 1, gap: 20 },
  body: { flex: 1, flexDirection: 'row', gap: 24 },
  sidebar: { width: '34%', flexGrow: 0, flexShrink: 0, borderRightWidth: 1 },
  details: { paddingRight: 28, alignItems: 'center', gap: 18 },
  cover: { width: '80%', aspectRatio: 1, borderRadius: 22 },
  text: { alignSelf: 'stretch', gap: 10 },
  toolbar: { paddingHorizontal: 12, paddingBottom: 8 },
})
