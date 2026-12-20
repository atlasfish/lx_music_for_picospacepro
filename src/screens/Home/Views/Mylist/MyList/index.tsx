// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { useEffect, useRef, useState } from 'react'
import { isSpatial } from '@/xr/platform'
import { Chip } from '@/xr/Panel'
import { useI18n } from '@/lang'
import { useActiveListId, useListFetching, useMyList } from '@/store/list/hook'

import ListMenu, { type ListMenuType } from './ListMenu'
import ListNameEdit, { type ListNameEditType } from './ListNameEdit'
import List from './List'
import ListImportExport, { type ListImportExportType } from './ListImportExport'
import { handleRemove, handleSync } from './listAction'
import ListMusicSort, { type ListMusicSortType } from './ListMusicSort'
import DuplicateMusic, { type DuplicateMusicType } from './DuplicateMusic'


function LocalFiles({ open }: { open: ListImportExportType['selectFile'] }) {
  const t = useI18n()
  const lists = useMyList()
  const active = useActiveListId()
  const fetching = useListFetching(active)
  const index = lists.findIndex(item => item.id === active)
  return <Chip label={t('list_select_local_file')} icon="add-music" disabled={index < 0 || fetching} onPress={() => { open(lists[index], index) }} />
}

export default () => {
  const [visible, setVisible] = useState(isSpatial)
  const t = useI18n()
  const listMenuRef = useRef<ListMenuType>(null)
  const listNameEditRef = useRef<ListNameEditType>(null)
  const listMusicSortRef = useRef<ListMusicSortType>(null)
  const duplicateMusicRef = useRef<DuplicateMusicType>(null)
  const listImportExportRef = useRef<ListImportExportType>(null)

  useEffect(() => {
    let isInited = false
    const changeVisible = (visibleList: boolean) => {
      if (visibleList && !isInited) {
        requestAnimationFrame(() => {
          setVisible(true)
        })
        isInited = true
      }
    }
    global.app_event.on('changeLoveListVisible', changeVisible)

    return () => {
      global.app_event.off('changeLoveListVisible', changeVisible)
    }
  }, [])

  return (
    visible
      ? <>
          {isSpatial ? <Chip label={t('list_create')} icon="add_folder" onPress={() => listNameEditRef.current?.showCreate(0)} /> : null}
          <List onShowMenu={(info, position) => listMenuRef.current?.show(info, position)} />
          {isSpatial ? <LocalFiles open={(info, index) => listImportExportRef.current?.selectFile(info, index)} /> : null}
          <ListNameEdit ref={listNameEditRef} />
          <ListMusicSort ref={listMusicSortRef} />
          <DuplicateMusic ref={duplicateMusicRef} />
          <ListImportExport ref={listImportExportRef} />
          <ListMenu
            ref={listMenuRef}
            onNew={index => listNameEditRef.current?.showCreate(index)}
            onRename={info => listNameEditRef.current?.show(info)}
            onSort={info => listMusicSortRef.current?.show(info)}
            onDuplicateMusic={info => duplicateMusicRef.current?.show(info)}
            onImport={(info, position) => listImportExportRef.current?.import(info, position)}
            onExport={(info, position) => listImportExportRef.current?.export(info, position)}
            onRemove={info => { handleRemove(info) }}
            onSync={info => { handleSync(info) }}
            onSelectLocalFile={(info, position) => listImportExportRef.current?.selectFile(info, position)}
          />
          {/* <ImportExport actionType={actionType} visible={isShowChoosePath} hide={() => setShowChoosePath(false)} selectedListRef={selectedListRef} /> */}
        </>
      : null
  )
}
