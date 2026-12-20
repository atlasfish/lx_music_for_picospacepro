import { toNewMusicInfo } from '@/utils'

type Track = LX.Music.MusicInfoOnline
interface Page {
  list: Track[]
  page: number
  limit: number
  total: number
  maxPage: number
}
const PAGE_SIZE = 30

// A provider page can contain fewer usable songs than the player displays.
// Browsing, playing and collecting share one sequential read of the source.
function trackPages<T extends Page>(read: (page: number) => Promise<T>) {
  const tracks: Track[] = []
  const seen = new Set<string>()
  let first: T | undefined
  let sourcePage = 0
  let stalled = false
  let total = 0
  let ended = false
  let pending: Promise<void> | undefined

  const next = async() => {
    const data = await read(sourcePage + 1)
    const reported = Number(data.total)
    const limit = Number(data.limit)
    if (!Number.isSafeInteger(reported) || reported < 0 || !Number.isSafeInteger(limit) || limit < 0 ||
      (!limit && reported > 0) || (!reported && data.list.length)) {
      throw new Error('Invalid source page size or total')
    }
    const songs = data.list.map(song => toNewMusicInfo(song) as Track)
    // Some providers filter unavailable tracks. A blank page can still have a
    // valid successor. Repeated stalls must fail without publishing a partial list.
    const noProgress = !songs.some(song => !seen.has(song.id))
    const lastPage = (sourcePage + 1) * limit >= reported
    if (noProgress && (stalled || (lastPage && (reported > 0 || tracks.length > 0)))) {
      throw new Error('No new tracks from source')
    }
    stalled = noProgress
    for (const song of songs) {
      if (seen.has(song.id)) continue
      seen.add(song.id)
      tracks.push(song)
    }
    first ??= { ...data, list: [] }
    sourcePage++
    ended = lastPage || tracks.length >= reported || songs.length >= reported
    total = ended ? tracks.length : reported
  }
  const fill = async(count: number) => {
    while (tracks.length < count) {
      if (ended) return
      pending ??= next().finally(() => { pending = undefined })
      await pending
    }
  }
  return {
    async page(page: number): Promise<T> {
      if (!Number.isSafeInteger(page) || page < 1) throw new Error('Invalid page')
      await fill(page * PAGE_SIZE)
      return {
        ...first!,
        list: tracks.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE),
        page,
        limit: PAGE_SIZE,
        total,
        maxPage: Math.ceil(total / PAGE_SIZE),
      }
    },
    async all() {
      await fill(Infinity)
      return tracks.slice()
    },
  }
}

export function createTrackPages<T extends Page>(read: (source: LX.OnlineSource, id: string, page: number) => Promise<T>) {
  const cache = new Map<string, ReturnType<typeof trackPages<T>>>()
  return (source: LX.OnlineSource, id: string, mode: 'cached' | 'refresh' | 'snapshot') => {
    // A source sync must not replace pages beneath a list the user is browsing.
    if (mode === 'snapshot') return trackPages(async page => read(source, id, page))
    const key = `${source}__${id}`
    let pages = cache.get(key)
    if (!pages || mode === 'refresh') {
      pages = trackPages(async page => {
        const result = await read(source, id, page)
        if (cache.get(key) !== pages) throw new Error('List refreshed during loading')
        return result
      })
      cache.set(key, pages)
    }
    return pages
  }
}
