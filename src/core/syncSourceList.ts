// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { setListUpdateTime } from '@/utils/data'
import { overwriteListMusics, setFetchingListStatus } from './list'
import { getListDetailAll } from '@/core/songlist'
import { getListDetailAll as getBoardListAll } from '@/core/leaderboard'

const syncing = new Set<string>()

export default async({ id, source, sourceListId }: LX.List.UserListInfo) => {
  if (!source || !sourceListId) return
  if (syncing.has(id)) throw new Error('Source sync already in progress')
  const savedId = String(sourceListId)
  const board = savedId.startsWith('board__')
  const prefix = board ? 'board__' : `${source}__`
  const remoteId = savedId.startsWith(prefix) ? savedId.slice(prefix.length) : savedId
  if (!remoteId) throw new Error('Missing source list ID')
  syncing.add(id)
  try {
    setFetchingListStatus(id, true)
    const list = board ? await getBoardListAll(remoteId, true) : await getListDetailAll(source, remoteId, true)
    if (!list.length) throw new Error('Refusing to replace a saved list with an empty source')
    await overwriteListMusics(id, list)
    await setListUpdateTime(id, Date.now())
  } finally {
    syncing.delete(id)
    setFetchingListStatus(id, false)
  }
}
