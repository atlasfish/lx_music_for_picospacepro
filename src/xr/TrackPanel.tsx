import { useEffect, useRef, useState } from 'react'
import { DeviceEventEmitter, Pressable, ScrollView, StyleSheet, View, type LayoutRectangle } from 'react-native'
import Text from '@/components/common/Text'
import Image from '@/components/common/Image'
import { useI18n } from '@/lang'
import { navigations, pop, useNavigationComponentDidAppear, useNavigationComponentDidDisappear } from '@/navigation'
import { usePlayerMusicInfo, usePlayMusicInfo } from '@/store/player/hook'
import { useSettingValue } from '@/store/setting/hook'
import { useTheme } from '@/store/theme/hook'
import { LIST_IDS } from '@/config/constant'
import { addListMusics, getListMusics, removeListMusics } from '@/core/list'
import { Icon } from '@/components/common/Icon'
import { room } from './audition'
import MusicAddModal, { type MusicAddModalType } from '@/components/MusicAddModal'
import TimeoutExitEditModal, { type TimeoutExitEditModalType, useTimeInfo } from '@/components/TimeoutExitEditModal'
import SettingPopup, { type SettingPopupType } from '@/screens/PlayDetail/components/SettingPopup'
import DesktopLyricBtn from '@/screens/PlayDetail/Horizontal/components/DesktopLyricBtn'
import Lyric from '@/screens/PlayDetail/Horizontal/Lyric'
import { Chip, p } from './Panel'

const labels = {
  zh_cn: ['歌曲详情', '加入歌单', '评论', '暂无歌词', '本地音乐', '未选择曲目'],
  zh_tw: ['歌曲詳情', '加入歌單', '評論', '暫無歌詞', '本機音樂', '未選擇歌曲'],
  en_us: ['Track details', 'Add to list', 'Comments', 'No lyrics', 'Local music', 'No track selected'],
}

function SaveTrack({ track }: { track: LX.Music.MusicInfo }) {
  const theme = useTheme()
  const t = useI18n()
  const location = useSettingValue('list.addMusicLocationType')
  const [saved, setSaved] = useState<boolean | null>(null)
  const [busy, setBusy] = useState(false)
  useEffect(() => {
    let active = true
    let revision = 0
    const refresh = () => {
      const current = ++revision
      void getListMusics(LIST_IDS.LOVE).then(items => {
        if (active && current === revision) setSaved(items.some(item => item.id === track.id))
      }).catch(() => { if (active && current === revision) setSaved(null) })
    }
    refresh()
    global.app_event.on('myListMusicUpdate', refresh)
    return () => { active = false; global.app_event.off('myListMusicUpdate', refresh) }
  }, [track.id])
  const toggle = async() => {
    if (saved == null || busy) return
    setBusy(true)
    try {
      if (saved) await removeListMusics(LIST_IDS.LOVE, [track.id])
      else await addListMusics(LIST_IDS.LOVE, [track], location)
      setSaved(!saved)
      room.message(t(saved ? 'room_unsaved' : 'room_saved'))
    } catch { room.message(t('room_action_error')) } finally { setBusy(false) }
  }
  return (
    <Pressable accessibilityRole="button" accessibilityLabel={saved ? t('xr_unsave') : t('collect')}
      accessibilityState={{ selected: saved === true, disabled: busy || saved == null }}
      disabled={busy || saved == null} onPress={() => { void toggle() }}
      style={({ pressed }) => [s.favorite, {
        backgroundColor: saved === true || pressed ? theme['c-button-background-selected'] : theme['c-button-background'],
        borderColor: saved ? theme['c-primary'] : 'transparent',
      }]}>
      {saved
        ? <Text accessible={false} allowFontScaling={false} style={s.savedHeart} color={theme['c-primary']}>{'\u2665\uFE0E'}</Text>
        : <Icon name="love" rawSize={26} color={theme['c-font-label']} />}
    </Pressable>
  )
}

// The same native transport is mounted under every screen. Reuse the upstream
// lyrics, actions and sleep timer without duplicating its three phone controls.
export default function TrackPanel({ componentId }: { componentId: string }) {
  // Keep the measured slot even when the native stereo surface owns the art.
  const [stereoId, setStereoId] = useState('')
  useEffect(() => {
    const subscription = DeviceEventEmitter.addListener('LXRoomCommand', ({ action, value, list }: { action: string, value: string, list: string }) => {
      if (action === 'detailStereo' && list === componentId) setStereoId(value)
    })
    return () => { subscription.remove() }
  }, [componentId])
  const [visible, setVisible] = useState(true)
  useNavigationComponentDidAppear(componentId, () => { setVisible(true) })
  useNavigationComponentDidDisappear(componentId, () => { setVisible(false) })
  const [page, setPage] = useState<LayoutRectangle>()
  const [body, setBody] = useState<LayoutRectangle>()
  const [release, setRelease] = useState<LayoutRectangle>()
  const [art, setArt] = useState<LayoutRectangle>()
  useEffect(() => {
    if (!visible || !page?.width || !page.height || !body || !release || !art?.width || !art.height) return
    room.detailArt(componentId, (body.x + release.x + art.x) / page.width,
      (body.y + release.y + art.y) / page.height, art.width / page.width, art.height / page.height)
    return () => { room.detailArt(componentId, 0, 0, 0, 0) }
  }, [componentId, visible, page, body, release, art])
  const t = useI18n()
  const language = useSettingValue('common.langId')
  const [now, add, comments, empty, local, untitled] = labels[language ?? 'zh_cn'] ?? labels.zh_cn
  const theme = useTheme()
  const playing = usePlayMusicInfo()
  const song = usePlayerMusicInfo()
  const current = playing.musicInfo
  const track = current && ('progress' in current ? current.metadata.musicInfo : current)
  const addRef = useRef<MusicAddModalType>(null)
  const timerRef = useRef<TimeoutExitEditModalType>(null)
  const settings = useRef<SettingPopupType>(null)
  const timeInfo = useTimeInfo()
  const sourceName = useSettingValue('common.sourceNameType')
  const source = !track ? '' : track.source === 'local' ? local : t(`source_${sourceName}_${track.source}`)
  const addTrack = () => {
    if (track) {
      addRef.current?.show({
        musicInfo: track,
        isMove: false,
        listId: playing.listId ?? '',
      })
    }
  }
  return (
    <View onLayout={e => { setPage(e.nativeEvent.layout) }} style={[s.page, { backgroundColor: theme['c-main-background'] }]}>
      <View style={p.row}>
        <Chip icon="chevron-left" label={t('back')} onPress={() => { void pop(componentId) }} />
        <Text size={19} style={s.title} color={theme['c-primary']} numberOfLines={1}>{now}</Text>
        <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={s.tools}>
          <Chip icon="add-music" label={add} onPress={addTrack} disabled={!track} />
          <Chip icon="comment" label={comments} disabled={!track} onPress={() => { navigations.pushCommentScreen(componentId) }} />
          <Chip icon="music_time" selected={timeInfo.active} label={t('xr_timeout_exit_title')} onPress={() => { timerRef.current?.show() }} />
          <Chip icon="slider" label={t('play_detail_setting_title')} onPress={() => { settings.current?.show() }} />
          <DesktopLyricBtn spatialLabel={t('setting_lyric_desktop')} />
        </ScrollView>
      </View>
      <View onLayout={e => { setBody(e.nativeEvent.layout) }} style={[s.body, { borderColor: theme['c-border-background'] }]}>
        <View onLayout={e => { setRelease(e.nativeEvent.layout) }} style={s.release}>
          <View onLayout={e => { setArt(e.nativeEvent.layout) }} style={s.art}>
            {visible && stereoId && stereoId === song.id ? null : <Image key={song.id} url={song.pic} style={s.pic} />}
          </View>
          <View style={[p.row, s.caption]}>
            <ScrollView key={`info:${song.id}`} style={p.fill} persistentScrollbar>
              <Text size={23} style={p.title}>{song.name || untitled}</Text>
              <Text size={16} color={theme['c-font-label']}>{[song.singer, source, track?.meta.albumName].filter(Boolean).join('   ·   ')}</Text>
            </ScrollView>
            {track ? <SaveTrack key={track.id} track={track} /> : null}
          </View>
        </View>
        <View style={[s.lyric, { backgroundColor: theme['c-primary-input-background'] }]}>
          {song.lrc ? <Lyric key={song.id} /> : <Text size={19} style={{ textAlign: 'center' }} color={theme['c-font-label']}>{empty}</Text>}
        </View>
      </View>
      <MusicAddModal ref={addRef} />
      <TimeoutExitEditModal ref={timerRef} timeInfo={timeInfo} spatial />
      <SettingPopup ref={settings} position="right" direction="horizontal" />
    </View>
  )
}

const s = StyleSheet.create({
  page: { flex: 1, paddingHorizontal: 36, paddingVertical: 24, gap: 22 },
  title: { marginLeft: 10, fontWeight: '700' },
  tools: { flexGrow: 1, flexDirection: 'row', justifyContent: 'flex-end', alignItems: 'center', gap: 12, paddingLeft: 20 },
  body: { flex: 1, flexDirection: 'row', paddingTop: 22, borderTopWidth: 1, gap: 28 },
  release: { width: '40%', alignItems: 'center', justifyContent: 'center', gap: 10 },
  art: { flex: 1, maxWidth: '100%', aspectRatio: 1, marginBottom: 8 },
  pic: { width: '100%', height: '100%', borderRadius: 28 },
  caption: { width: '100%', paddingHorizontal: 22, minHeight: 68, maxHeight: '58%' },
  favorite: { width: 58, height: 58, alignItems: 'center', justifyContent: 'center', borderRadius: 29, borderWidth: 1 },
  savedHeart: { fontSize: 30, lineHeight: 36, includeFontPadding: false },
  lyric: { flex: 1, justifyContent: 'center', borderRadius: 28, overflow: 'hidden', paddingHorizontal: 25 },
})
