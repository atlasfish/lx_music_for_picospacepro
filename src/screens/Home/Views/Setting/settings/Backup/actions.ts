// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { LIST_IDS } from '@/config/constant'
import { createList, getListMusics, overwriteList, overwriteListFull, overwriteListMusics } from '@/core/list'
import { filterFileName, filterMusicList, fixNewMusicInfoQuality, toNewMusicInfo } from '@/utils'
import { log } from '@/utils/log'
import { confirmDialog, handleReadFile, handleSaveFile, showImportTip, toast } from '@/utils/tools'
import listState from '@/store/list/state'
import { isSpatial } from '@/xr/platform'


const getAllLists = async() => {
  const lists = []
  lists.push(await getListMusics(listState.defaultList.id).then(musics => ({ ...listState.defaultList, list: musics })))
  lists.push(await getListMusics(listState.loveList.id).then(musics => ({ ...listState.loveList, list: musics })))

  for await (const list of listState.userList) {
    lists.push(await getListMusics(list.id).then(musics => ({ ...list, list: musics })))
  }

  return lists
}

type FullList = LX.ConfigFile.MyListInfoPart['data']
interface BackupFile {
  type: string
  data?: unknown
  defaultList?: { list: unknown }
  playList?: unknown
}

const nonEmpty = (value: unknown): value is string => typeof value === 'string' && value.trim().length > 0

// Validate every entry before filtering duplicates. Silently dropping malformed
// tracks can turn a damaged backup into an instruction to empty a local list.
const readTracks = (tracks: unknown, legacy: boolean) => {
  if (!Array.isArray(tracks)) throw new Error('Invalid track list')
  const music = tracks.map((item: unknown) => {
    const track = legacy ? toNewMusicInfo(item) : item as LX.Music.MusicInfo
    if (!nonEmpty(track?.id) || !nonEmpty(track.name) || !nonEmpty(track.source) || !track.meta ||
        (track.singer != null && typeof track.singer !== 'string')) throw new Error('Invalid track')
    if (track.source === 'local') {
      if (!nonEmpty(track.meta.filePath)) throw new Error('Missing local track path')
    } else if ((!nonEmpty(track.meta.songId) && typeof track.meta.songId !== 'number') ||
        !Array.isArray(track.meta.qualitys) || !track.meta._qualitys || typeof track.meta._qualitys !== 'object') {
      throw new Error('Invalid online track')
    }
    return fixNewMusicInfoQuality(track)
  })
  return filterMusicList(music)
}

const readList = (value: unknown, legacy: boolean): FullList => {
  const list = value as LX.List.UserListInfoFull
  if (!nonEmpty(list?.id) || !nonEmpty(list.name)) throw new Error('Invalid list')
  return {
    name: list.name,
    id: list.id,
    list: readTracks(list.list, legacy),
    source: list.source,
    sourceListId: list.sourceListId,
    locationUpdateTime: list.locationUpdateTime ?? null,
  }
}

const showConfirm = async() => {
  return confirmDialog({
    title: isSpatial ? global.i18n.t('setting_backup_part_import_list') : '',
    message: global.i18n.t('list_import_part_confirm_tip'),
    cancelButtonText: global.i18n.t(isSpatial ? 'cancel' : 'dialog_cancel'),
    confirmButtonText: global.i18n.t(isSpatial ? 'setting_backup_all_import' : 'confirm_button_text'),
    bgClose: false,
  })
}

const restoreLists = async(data: unknown, legacy: boolean) => {
  if (!Array.isArray(data) || !data.length) throw new Error('Invalid playlist backup')
  const lists = data.map((item: unknown) => readList(item, legacy))
  if (new Set(lists.map(list => list.id)).size !== lists.length) throw new Error('Duplicate list ID')
  if (!await showConfirm()) return false

  const allLists = await getAllLists()
  const existing = new Map(allLists.map(list => [list.id, list]))
  for (const list of lists) {
    const target = existing.get(list.id)
    if (target) target.list = list.list
    else allLists.push(list)
  }
  const [defaultList, loveList, ...userList] = allLists
  await overwriteListFull({ defaultList: defaultList.list, loveList: loveList.list, userList: userList as LX.List.UserListInfoFull[] })
  return true
}

const restorePart = async(list: FullList, position = listState.userList.length) => {
  const target = listState.allList.find(item => item.id === list.id)
  if (target) {
    let createCopy = false
    const confirm = await confirmDialog({
      title: isSpatial ? global.i18n.t('setting_backup_part_import_list') : '',
      message: global.i18n.t('list_import_part_confirm', { importName: list.name, localName: target.name }),
      cancelButtonText: global.i18n.t(isSpatial ? 'cancel' : 'dialog_cancel'),
      confirmButtonText: global.i18n.t(isSpatial ? 'sync__mode_overwrite_label' : 'list_import_part_button_confirm'),
      alternative: { label: global.i18n.t('list_create'), onPress: () => { createCopy = true } },
    })
    if (createCopy) {
      await createList({ ...list, id: undefined, position: Math.max(position, -1) })
    } else if (confirm) {
      list.name = target.name
      await overwriteList(list)
    } else return false
  } else {
    await createList({ ...list, position: Math.max(position, -1) })
  }
  return true
}

const importPlayList = async(path: string, displayName?: string, position?: number) => {
  const config = await handleReadFile<BackupFile>(path, displayName)
  if (config.type === 'playListPart' || config.type === 'playListPart_v2') {
    return restorePart(readList(config.data, config.type === 'playListPart'), position)
  }
  // The playlist menu only accepts single-list files.
  if (position === undefined) {
    switch (config.type) {
      case 'defautlList': // 兼容 0.6.2 及以前版本
      case 'allData': {
        if (config.type === 'allData' && !config.defaultList) return restoreLists(config.playList, true)
        const list = config.type === 'allData' ? config.defaultList : config.data as { list: unknown }
        const tracks = readTracks(list?.list, true)
        if (!await showConfirm()) return false
        await overwriteListMusics(LIST_IDS.DEFAULT, tracks)
        return true
      }
      case 'playList':
      case 'playList_v2':
        return restoreLists(config.data, config.type === 'playList')
      case 'allData_v2':
        return restoreLists(config.playList, false)
    }
  }
  showImportTip(config.type)
  return false
}

export const handleImportList = (path: string, displayName?: string, position?: number) => {
  toast(global.i18n.t('setting_backup_part_import_list_tip_unzip'))
  void importPlayList(path, displayName, position).then(imported => {
    if (imported) toast(global.i18n.t('setting_backup_part_import_list_tip_success'))
  }).catch((err) => {
    log.error(err)
    toast(global.i18n.t('setting_backup_part_import_list_tip_error'))
  })
}

const exportList = async(path: string, list?: LX.List.MyListInfo) => {
  if (list) {
    await handleSaveFile(`${path}/lx_list_part_${filterFileName(list.name)}.lxmc`, {
      type: 'playListPart_v2',
      data: { ...list, list: await getListMusics(list.id) },
    })
  } else {
    await handleSaveFile(path + '/lx_list.lxmc', { type: 'playList_v2', data: await getAllLists() })
  }
}

export const handleExportList = (path: string, list?: LX.List.MyListInfo) => {
  toast(global.i18n.t('setting_backup_part_export_list_tip_zip'))
  void exportList(path, list).then(() => {
    toast(global.i18n.t('setting_backup_part_export_list_tip_success'))
  }).catch((err: unknown) => {
    log.error(err)
    toast(global.i18n.t('setting_backup_part_export_list_tip_failed') + (err instanceof Error ? ': ' + err.message : ''))
  })
}
