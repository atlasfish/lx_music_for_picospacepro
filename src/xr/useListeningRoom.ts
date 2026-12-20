import { useEffect, useMemo, useState } from 'react'
import { DeviceEventEmitter } from 'react-native'
import { Navigation } from 'react-native-navigation'
import { LIST_IDS, MUSIC_TOGGLE_MODE_LIST, type NAV_ID_Type } from '@/config/constant'
import { setNavActiveId, updateSetting } from '@/core/common'
import { setAutoTheme, setRoomTheme } from '@/core/theme'
import { useTheme } from '@/store/theme/hook'
import { useI18n, type Message } from '@/lang'
import { getListMusics, addListMusics, removeListMusics, setActiveList } from '@/core/list'
import { playListById, playPrev, playNext, togglePlay } from '@/core/player/player'
import { addTempPlayList, removeTempPlayList } from '@/core/player/tempPlayList'
import { setPlaybackRate as lyricRate } from '@/core/lyric'
import { useLrcPlay, useLrcSet } from '@/plugins/lyric'
import { activeVerse, lyricOffset, wordTimings } from './wordTiming'
import { isInitialized, setPlaybackRate, setVolume } from '@/plugins/player'
import { useMyList } from '@/store/list/hook'
import { useIsPlay, usePlayerMusicInfo, useStatusText } from '@/store/player/hook'
import player from '@/store/player/state'
import playerActions from '@/store/player/action'
import { useSetting } from '@/store/setting/hook'
import settings from '@/store/setting/state'
import { useStatus } from '@/store/sync/hook'
import { getListMusicSync } from '@/utils/listManage'
import { navigations, screenNames } from '@/navigation'
import { AUDITION, room } from './audition'

interface Command {
  action: string
  list: string
  value: string
  number: number
}

const song = (m: LX.Player.PlayMusic, list: string | null, later = -1) => {
  const info = 'progress' in m ? m.metadata.musicInfo : m
  return {
    id: m.id,
    list: list ?? '',
    title: info.name,
    artist: info.singer,
    later,
    album: info.meta.albumName ?? '',
    cover: info.meta.picUrl ?? '',
    length: info.interval ?? '',
  }
}

const songs = (id: string | null) => getListMusicSync(id).map(m => song(m, id))

const playlistInfo = (list: LX.List.MyListInfo) => {
  const kind = list.id === LIST_IDS.LOVE ? 'favorites'
    : list.id === LIST_IDS.DEFAULT ? 'default'
      : 'source' in list && list.source ? 'saved' : 'created'
  return { id: list.id, title: list.name, kind }
}

const handleCommand = async({ action, value, list, number }: Command) => {
  const setting = settings.setting
  const current = player.playMusicInfo.musicInfo
  switch (action) {
    case 'theme':
      if (value === 'day' || value === 'night' || value === 'auto') await setRoomTheme(value)
      else if (value === 'manual') setAutoTheme(false)
      break
    case 'toggle':
      if (current) togglePlay()
      else {
        const first = getListMusicSync(list)[0] ?? getListMusicSync(AUDITION)[0]
        if (first) await playListById(getListMusicSync(list).length ? list : AUDITION, first.id)
      }
      break
    case 'prev': await playPrev(); break
    case 'next': await playNext(); break
    case 'toggleDesktopLyric':
      updateSetting({ 'xr.showDesktopLyric': !setting['xr.showDesktopLyric'] })
      break
    case 'seek': {
      if (player.musicInfo.id !== value || !player.progress.maxPlayTime || !Number.isFinite(number)) return
      const target = Math.max(0, Math.min(number, player.progress.maxPlayTime))
      global.app_event.setProgress(target)

      break
    }
    case 'mode': {
      const index = MUSIC_TOGGLE_MODE_LIST.indexOf(setting['player.togglePlayMethod'])
      updateSetting({ 'player.togglePlayMethod': MUSIC_TOGGLE_MODE_LIST[(index + 1) % MUSIC_TOGGLE_MODE_LIST.length] })
      break
    }
    case 'rate': {
      if (number < 0.5 || number > 2 || !Number.isFinite(number)) return
      if (isInitialized()) await setPlaybackRate(number)
      updateSetting({ 'player.playbackRate': number })
      await lyricRate(number)
      break
    }
    case 'volume':
      if (number < 0 || number > 1 || !Number.isFinite(number)) return
      if (isInitialized()) await setVolume(number)
      updateSetting({ 'player.volume': number })
      break
    case 'raiseLater':
    case 'lowerLater':
    case 'firstLater': {
      const queued = player.tempPlayList[number]
      if (queued?.musicInfo.id !== value || (queued.listId ?? '') !== list) return
      playerActions.moveTempPlayList(number, action === 'firstLater' ? 0 : number + (action === 'raiseLater' ? -1 : 1))
      break
    }
    case 'replay': {
      const entry = player.playedList.find(e => e.musicInfo.id === value && (e.listId ?? '') === list)
      if (!entry) return
      addTempPlayList([{ musicInfo: entry.musicInfo, listId: entry.listId, isTop: true }])
      if (current) await playNext()
      break
    }
    case 'play':
    case 'nextUp':
    case 'later':
    case 'removeLater':
    case 'favorite': {
      if ((action === 'play' || action === 'removeLater') && number >= 0) {
        const entry = player.tempPlayList[number]
        if (!entry || entry.musicInfo.id !== value || (entry.listId ?? '') !== list) return
        if (action === 'play') {
          playerActions.moveTempPlayList(number, 0)
          await playNext()
        } else removeTempPlayList(number)
        return
      }
      const m = value ? getListMusicSync(list).find(item => item.id === value) : current
      if (!m) { room.message(global.i18n.t('room_removed')); return }
      const info = 'progress' in m ? m.metadata.musicInfo : m
      if (action === 'play') {
        await playListById(list, m.id)
      } else if (action === 'later' || action === 'nextUp') {
        addTempPlayList([{ listId: list, musicInfo: m, isTop: action === 'nextUp' }])
        room.message(global.i18n.t(current ? 'room_queued' : 'room_started'))
      } else if (action === 'favorite') {
        if ((await getListMusics(LIST_IDS.LOVE)).some(t => t.id === info.id)) {
          await removeListMusics(LIST_IDS.LOVE, [info.id])
          room.message(global.i18n.t('room_unsaved'))
        } else {
          await addListMusics(LIST_IDS.LOVE, [info], setting['list.addMusicLocationType'])
          room.message(global.i18n.t('room_saved'))
        }
      }
      break
    }
  }
}

const fail = (err: unknown) => {
  console.warn('LXRoom command failed', err)
  room.message(global.i18n.t('room_action_error'))
}

export const useListeningRoom = (componentId: string) => {
  const theme = useTheme()
  const t = useI18n()
  const samplesLabel = t('room_samples')
  const info = usePlayerMusicInfo()
  const isPlay = useIsPlay()
  const status = useStatusText()
  const settings = useSetting()
  const sync = useStatus()
  const lists = useMyList()
  const raw = useLrcSet()
  const offset = useMemo(() => lyricOffset(info.lrc), [info.lrc]) + (settings['playDetail.lyricOffset'] ?? 0)
  const lines = useMemo(() => {
    if (!info.lrc) return []
    const words = wordTimings(info.lxlrc, raw)
    return raw.map((line, index) => ({
      text: line.text,
      time: Math.round(line.time - offset),
      extra: line.extendedLyrics?.join('\n') ?? '',
      words: words[index],
    }))
  }, [info.lrc, info.lxlrc, raw, offset])
  const active = useLrcPlay()
  const [progress, setProgress] = useState(player.progress)
  const [selected, select] = useState(AUDITION)
  const [changes, setChanges] = useState(0)
  const [overlay, setOverlay] = useState(false)
  const [panel, setPanel] = useState('')
  const ready = room.lab || settings['common.isAgreePact']

  useEffect(() => {
    if (room.lab) DeviceEventEmitter.emit('LXRoomLabReady')
    const refresh = () => { setChanges(n => n + 1) }
    const screens = new Set<string>()
    // Expand RNN before its overlay or pushed screen must signal didAppear.
    const commands = Navigation.events().registerCommandListener((name) => {
      if (name === 'push' || name === 'showOverlay' || name === 'showModal') setOverlay(true)
    })
    const appear = Navigation.events().registerComponentWillAppearListener(({ componentName, componentId }) => {
      if (componentName === screenNames.HOME_SCREEN) return
      screens.add(componentId)
      setOverlay(true)
    })
    const disappear = Navigation.events().registerComponentDidDisappearListener(({ componentId }) => {
      screens.delete(componentId)
      setOverlay(screens.size > 0)
    })
    // Do not suspend progress events when the volume or full stage takes focus.
    global.state_event.on('playProgressChanged', setProgress)
    global.state_event.on('playTempPlayListChanged', refresh)
    global.state_event.on('playPlayedListChanged', refresh)
    global.state_event.on('playInfoChanged', refresh)
    global.app_event.on('myListMusicUpdate', refresh)
    return () => {
      commands.remove()
      appear.remove()
      disappear.remove()
      global.state_event.off('playProgressChanged', setProgress)
      global.state_event.off('playTempPlayListChanged', refresh)
      global.state_event.off('playPlayedListChanged', refresh)
      global.state_event.off('playInfoChanged', refresh)
      global.app_event.off('myListMusicUpdate', refresh)
    }
  }, [])

  const automatic = settings['common.isAutoTheme']
  const language = settings['common.langId'] ?? 'zh_cn'
  useEffect(() => {
    if (theme.id) {
      const name = theme.id === 'black' || theme.id === 'xr_day'
        ? ''
        : t(`theme_${theme.id}` as keyof Message) || theme.name
      // The settings preview can change immediately, but LX applies its
      // chosen text size on restart. Use that same scale on both surfaces.
      room.appearance(theme.isDark, automatic, theme['c-primary'], name, language, global.lx.fontSize)
    }
  }, [theme, automatic, language, t])
  useEffect(() => { room.uiState(ready, overlay) }, [ready, overlay])
  useEffect(() => {
    room.sync(settings['sync.enable'], sync.status, sync.message ?? '')
  }, [settings, sync])

  useEffect(() => {
    const events = DeviceEventEmitter.addListener('LXRoomCommand', (command: Command) => {
      if (!ready) return
      const { action, value } = command
      if (action === 'select') select(value)
      else if (action === 'detail') navigations.pushPlayDetailScreen(componentId, true)
      else if (action === 'panel') {
        if (value === 'nav_love' && lists.some(item => item.id === command.list)) setActiveList(command.list)
        if (value.startsWith('nav_')) setNavActiveId(value as NAV_ID_Type)
        setPanel(value)
      } else void handleCommand(command).catch(fail)
    })
    return () => { events.remove() }
  }, [componentId, ready, lists])

  useEffect(() => {
    if (!ready) return
    let disposed = false
    const load = async() => {
      if (selected !== AUDITION && !lists.some(l => l.id === selected)) {
        select(AUDITION)
        return
      }
      await Promise.all([getListMusics(selected), selected === LIST_IDS.LOVE ? null : getListMusics(LIST_IDS.LOVE)])
      if (disposed) return
      const queue = player.tempPlayList.map((m, i) => song(m.musicInfo, m.listId, i))
      const id = player.playInfo.playerListId
      room.archive({
        selected,
        lists: [...lists.map(playlistInfo), { id: AUDITION, title: samplesLabel, kind: 'samples' }],
        songs: songs(selected),
        favorites: songs(LIST_IDS.LOVE),
        samples: songs(AUDITION),
        queue,
        queueList: id ?? '',
        queueTail: id === selected || id === AUDITION || id === LIST_IDS.LOVE ? [] : songs(id),
        loveList: LIST_IDS.LOVE,
        history: player.playedList.slice().reverse().map(m => song(m.musicInfo, m.listId)),
      })
    }
    void load().catch(error => {
      if (disposed) return
      if (selected !== AUDITION) select(AUDITION)
      fail(error)
    })
    return () => { disposed = true }
  }, [selected, lists, changes, ready, samplesLabel])

  useEffect(() => {
    room.lyrics(info.id ?? '', lines)
  }, [info.id, lines])

  useEffect(() => {
    room.state({
      id: info.id ?? '',
      title: info.name,
      artist: info.singer,
      cover: info.pic ?? '',
      playing: isPlay,
      time: progress.nowPlayTime,
      duration: progress.maxPlayTime,
      status,
      mode: settings['player.togglePlayMethod'],
      volume: settings['player.volume'],
      rate: settings['player.playbackRate'],
      line: activeVerse(lines, progress.nowPlayTime, isPlay, active),
      desktopLyric: settings['xr.showDesktopLyric'],
      lyricSize: settings['playDetail.horizontal.style.lrcFontSize'] / 10 * 1.14,
      lyricAlign: settings['playDetail.style.align'],
    })
  }, [active, info, lines, progress, isPlay, status, settings])

  return { ready, panel }
}
