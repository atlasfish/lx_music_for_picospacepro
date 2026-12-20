// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { getPlayInfo } from '@/utils/data'
import { getListMusics } from '@/core/list'
import { playList, play } from '@/core/player/player'
import playerState from '@/store/player/state'
import { resumePoint } from './resume'

export default async(setting: LX.AppSetting) => {
  const info = await getPlayInfo().catch(() => null)
  global.lx.restorePlayInfo = null
  if (!info?.listId || typeof info.listId !== 'string') return

  const list = await getListMusics(info.listId).catch(() => [])
  const saved = resumePoint(info, list, setting['player.isSavePlayTime'])
  if (!saved) return
  global.lx.restorePlayInfo = saved
  try {
    await playList(saved.listId, saved.index)
  } catch {
    // A revoked file or unavailable media service must not prevent startup.
    console.warn('Previous track could not be restored')
    return
  } finally {
    if (global.lx.restorePlayInfo === saved) global.lx.restorePlayInfo = null
  }

  if (setting['player.startupAutoPlay']) {
    // Allow the playback event subscribers to attach, but don't start another
    // song if an incoming file or control already changed the active selection.
    setTimeout(() => {
      if (playerState.musicInfo.id === saved.musicId && playerState.playMusicInfo.listId === saved.listId &&
        !playerState.isPlay && !global.lx.gettingUrlId) play()
    })
  }
}
