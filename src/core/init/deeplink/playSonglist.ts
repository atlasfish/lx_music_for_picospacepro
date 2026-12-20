// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { LIST_IDS } from '@/config/constant'
import { setTempList } from '@/core/list'
import { playList } from '@/core/player/player'
import { getListDetail, getListDetailAll } from '@/core/songlist'
import listState from '@/store/list/state'

let request = 0
export const playSonglist = async(source: LX.OnlineSource, link: string | number, playIndex?: number) => {
  const token = ++request
  const id = String(link).trim()
  if (!id) throw new Error('Missing playlist')
  const listId = `${source}__${id}`
  const requested = playIndex && Number.isFinite(playIndex) ? Math.max(1, Math.trunc(playIndex)) : 1
  const first = (await getListDetail(id, source, 1)).list
  if (token !== request) return
  const started = requested <= first.length
  if (started) {
    await setTempList(listId, first)
    if (token !== request) return
    await playList(LIST_IDS.TEMP, requested - 1)
  }
  const list = await getListDetailAll(source, id)
  if (token !== request || (started && listState.tempListMeta.id !== listId)) return
  if (!list.length) throw new Error('Empty playlist')
  await setTempList(listId, list)
  if (!started && token === request) await playList(LIST_IDS.TEMP, Math.min(requested, list.length) - 1)
}
