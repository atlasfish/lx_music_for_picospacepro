// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { readMetadata } from '@/utils/localMediaMetadata'
import { handleImportList } from '@/screens/Home/Views/Setting/settings/Backup/actions'
import { handleImportLocalFile } from '@/screens/Home/Views/Setting/settings/Basic/UserApiEditModal/action'
import { type FileType } from '@/utils/fs'
import { confirmDialog } from '@/utils/tools'
import playerState from '@/store/player/state'
import { addTempPlayList } from '@/core/player/tempPlayList'
import { LIST_IDS } from '@/config/constant'
import { playNext } from '@/core/player/player'
import { buildLocalMusicInfo, buildLocalMusicInfoByFilePath } from '@/screens/Home/Views/Mylist/MyList/listAction'
import { isSpatial } from '@/xr/platform'


export const handleFileLXMCAction = async(file: FileType, jsonMime = false) => {
  const message = global.i18n.t('deep_link_file_lxmc_confirm_tip', { name: file.name })
  if (!(await confirmDialog(isSpatial ? {
    title: global.i18n.t('setting_backup_part_import_list'),
    message,
    cancelButtonText: global.i18n.t('cancel'),
    confirmButtonText: global.i18n.t('setting_backup_all_import'),
  } : { message }))) return

  handleImportList(file.path, jsonMime ? file.name + '.json' : file.name)
}

export const handleFileMusicAction = async(file: FileType) => {
  const info = await readMetadata(file.path).catch(() => null)
  const isPlaying = !!playerState.playMusicInfo.musicInfo
  const musicInfo = info ? buildLocalMusicInfo(file.path, info) : buildLocalMusicInfoByFilePath(file)
  if (!musicInfo.name) musicInfo.name = file.name
  addTempPlayList([{ listId: LIST_IDS.PLAY_LATER, musicInfo, isTop: true }])
  if (isPlaying) await playNext()
}

export const handleFileJSAction = async(file: FileType) => {
  const message = global.i18n.t('deep_link_file_js_confirm_tip', { name: file.name })
  if (!(await confirmDialog(isSpatial ? {
    title: global.i18n.t('setting_basic_source'),
    message: message + '\n\n' + global.i18n.t('user_api_note'),
    cancelButtonText: global.i18n.t('cancel'),
    confirmButtonText: global.i18n.t('user_api_btn_import'),
  } : { message }))) return

  handleImportLocalFile(file.path)
}
