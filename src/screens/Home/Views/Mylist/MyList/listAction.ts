// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { addListMusics, getListMusics, removeListMusics, removeUserList, setFetchingListStatus, updateListMusics } from '@/core/list'
import { confirmDialog, toast } from '@/utils/tools'
import syncSourceList from '@/core/syncSourceList'
import { log } from '@/utils/log'
import { formatPlayTime2 } from '@/utils'
import { handleImportList, handleExportList } from '@/screens/Home/Views/Setting/settings/Backup/actions'
import { readMetadata, scanAudioFiles, type MusicMetadataFull } from '@/utils/localMediaMetadata'
import settingState from '@/store/setting/state'
import listState from '@/store/list/state'
import { type FileType } from '@/utils/fs'

export const handleRemove = (listInfo: LX.List.UserListInfo) => {
  void confirmDialog({
    message: global.i18n.t('list_remove_tip', { name: listInfo.name }),
    confirmButtonText: global.i18n.t('list_remove_tip_button'),
  }).then(isRemove => {
    if (!isRemove) return
    void removeUserList([listInfo.id])
  })
}

export const handleImport = (path: string, position: number) => {
  handleImportList(path, undefined, position)
}

export const handleExport = (listInfo: LX.List.MyListInfo, path: string) => {
  handleExportList(path, listInfo)
}

export const handleSync = (listInfo: LX.List.UserListInfo) => {
  void confirmDialog({
    message: global.i18n.t('list_sync_confirm_tip', { name: listInfo.name }),
    confirmButtonText: global.i18n.t('list_remove_tip_button'),
  }).then(isSync => {
    if (!isSync) return
    void syncSourceList(listInfo).then(() => {
      toast(global.i18n.t('list_update_success', { name: listInfo.name }))
    }).catch(() => {
      toast(global.i18n.t('list_update_error', { name: listInfo.name }))
    })
  })
}

export const buildLocalMusicInfoByFilePath = (file: FileType): LX.Music.MusicInfoLocal => {
  const index = file.name.lastIndexOf('.')
  return {
    id: file.path,
    name: file.name.substring(0, index),
    singer: '',
    source: 'local',
    interval: null,
    meta: {
      albumName: '',
      filePath: file.path,
      songId: file.path,
      picUrl: '',
      ext: file.name.substring(index + 1),
    },
  }
}
export const buildLocalMusicInfo = (filePath: string, metadata: MusicMetadataFull): LX.Music.MusicInfoLocal => {
  return {
    id: filePath,
    name: metadata.name,
    singer: metadata.singer,
    source: 'local',
    interval: formatPlayTime2(metadata.interval),
    meta: {
      albumName: metadata.albumName,
      filePath,
      songId: filePath,
      picUrl: '',
      ext: metadata.ext,
    },
  }
}
const updateLocalMusicMetadata = async(listId: string, placeholders: LX.Music.MusicInfoLocal[]) => {
  const updates: Array<{ id: string, musicInfo: LX.Music.MusicInfoLocal }> = []
  const failed = new Set<LX.Music.MusicInfo>()
  for (let index = 0; index < placeholders.length; index += 5) {
    const batch = placeholders.slice(index, index + 5)
    const results = await Promise.allSettled(batch.map(async music => readMetadata(music.meta.filePath)))
    for (const [i, result] of results.entries()) {
      const music = batch[i]
      if (result.status === 'fulfilled' && result.value) {
        updates.push({ id: listId, musicInfo: buildLocalMusicInfo(music.meta.filePath, result.value) })
      } else {
        failed.add(music)
        if (result.status === 'rejected') log.warn('Read local music metadata failed:', music.meta.filePath.split('/').at(-1), result.reason)
      }
    }
  }
  if (updates.length) await updateListMusics(updates)
  const total = placeholders.length
  if (failed.size) {
    const current = await getListMusics(listId)
    // The list retains inserted object references and skips IDs it already contains.
    const failedNewIds = current.filter(music => failed.has(music)).map(music => music.id)
    if (failedNewIds.length) await removeListMusics(listId, failedNewIds)
    log.warn('Parse metadata failed:\n' + Array.from(failed, music => music.id.split('/').at(-1)).join('\n'))
    toast(global.i18n.t('list_select_local_file_result_failed_tip', { total, success: total - failed.size, failed: failed.size }), 'long')
  } else {
    toast(global.i18n.t('list_select_local_file_result_tip', { total }), 'long')
  }
}

export const handleImportMediaFile = async(listInfo: LX.List.MyListInfo, path: string) => {
  const { id } = listInfo
  if (!path || listState.fetchingListStatus[id]) return

  setFetchingListStatus(id, true)
  try {
    const placeholders = new Map<string, LX.Music.MusicInfoLocal>()
    for (const file of await scanAudioFiles(path)) {
      if (!placeholders.has(file.path)) placeholders.set(file.path, buildLocalMusicInfoByFilePath(file))
    }
    if (!placeholders.size) {
      toast(global.i18n.t('list_select_local_file_empty_tip'), 'long')
      return
    }
    const musicInfos = Array.from(placeholders.values())
    await addListMusics(id, musicInfos, settingState.setting['list.addMusicLocationType'])
    toast(global.i18n.t('list_select_local_file_temp_add_tip', { total: musicInfos.length }), 'long')
    await updateLocalMusicMetadata(id, musicInfos)
  } catch (err) {
    log.error('Import local music failed:', err)
    toast(global.i18n.t('list_import_tip__failed'), 'long')
  } finally {
    setFetchingListStatus(id, false)
  }
}
