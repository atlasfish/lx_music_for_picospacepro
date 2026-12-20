/* Synthetic provider responses for catalog-entry.js only. Keep raw SDK track
 * shapes here so the app still performs conversion, sorting and pagination. */
const titles = [
  '海风', '天光落在旧站台 · Platform 7', '穿过隧道后我们终于看到了夏天最后一片蓝色的海',
  '雨停以后', '白鹭来信', '月亮邮差', '夜航到海岸', '山雾', '星光不赶路',
  '潮汐日历', '雪落小镇', '晴窗', '晚风吹过桥', '一号站台', '远山与海',
  '灯塔在等谁', '旧唱片店', '听雨的人', '沿河慢跑', '云上的钢琴', '第七次日出',
]
const singers = ['林岸', '弦月与风', '小满、北方海港室内乐团、远行合唱组', '渡川', '南枝', '阿澈', '岛屿电台']
const sets = [
  '海边慢车', '山水之间的器乐小品', '在落日消失之前，沿着无人经过的海岸线一直走到灯塔',
  '午后的旧唱片店', '白鹭与晚风', '雨停之后的钢琴', '夜航与星光', '末班电车',
  '云上的来信', '晚霞里的民谣', '窗外下着雨', '从清晨听到黄昏', '远山的小路', '深蓝时刻',
]
const seasons = ['春日', '盛夏', '初秋']
const topics = ['通勤', '放松', '旅行', '钢琴', '民谣', '器乐']
const hot = ['海', '晚风', '雨', '山', '星光', '白鹭', '钢琴', '岛屿电台']
const boards = ['热歌榜', '新歌榜', '飙升榜', '华语原创榜', '独立音乐榜', '民谣榜', '轻音乐榜',
  '沉浸式现场演奏与室内乐精选榜', '旅行榜', '器乐榜', '钢琴榜', '夜听榜']
const notes = [
  '最喜欢中段那几秒的停顿，像列车进了隧道，再出来时整片海忽然亮了。',
  '第一次听是在回家的车上。今天又路过同一个站台，刚好是黄昏，窗外的树已经长高了。\n想把这一段分享给坐在窗边的朋友。',
  '开头的声音是潮水吗？', '听到第二遍才发现右边还有一把吉他。', '把音量调小一点，很适合读书。',
  '末尾那几个钢琴和弦太好听了，等一个完整的现场版。', '晚安，明天见。', '今天的散步歌单又多了一首。',
  '从第一段的木吉他，到后半段慢慢加入的大提琴，再到最后只剩下安静的环境声，像走完了一条很长的小路。每一次听都能注意到不同的细节。',
]
const rotate = (items, n) => [...items.slice(n), ...items.slice(0, n)]
const matches = (query, text) => query.trim().toLowerCase().split(/\s+/).every(word => text.toLowerCase().includes(word))

function provider(source, offset, sortList, covers, samples) {
  const cover = i => covers[(i + offset) % covers.length]
  function paged(items, page = 1, limit = 18) {
    const total = items.length
    const maxPage = Math.ceil(total / limit)
    return { list: items.slice((page - 1) * limit, page * limit), total, page, limit, maxPage, allPage: maxPage, source }
  }
  const tracks = Array.from({ length: titles.length * 2 }, (_, i) => {
    const songmid = 'catalog-' + source + '-' + i
    const albumId = source + '-' + i % sets.length
    const types = [{ type: '128k', size: '3.2M' }]
    if (i % 3 !== 2) types.push({ type: '320k', size: '8.1M' })
    if (i % 3 === 0) types.push({ type: 'flac', size: '24.3M' })
    const name = titles[i % titles.length] + (i < titles.length ? '' : '（海岸现场版）')
    return {
      name, songmid, source, img: cover(i), albumId, albumName: sets[i % sets.length],
      singer: singers[(i + offset) % singers.length], interval: ['01:40', '01:24', '01:04'][i % 3],
      types, _types: Object.fromEntries(types.map(t => [t.type, { size: t.size }])),
      hash: songmid, songId: i + 1, albumMid: albumId, strMediaMid: songmid, copyrightId: songmid,
    }
  })
  const playlists = seasons.flatMap((season, s) => sets.map((title, n) => {
    const i = s * sets.length + n
    return {
      source, id: 'catalog-' + source + '-' + i, name: season + ' · ' + title, img: cover(i),
      author: singers[(i + offset) % singers.length], total: String(tracks.length),
      play_count: i % 3 ? (i * 2.7).toFixed(1) + '万' : '932',
      time: '2026-0' + (s + 3) + '-12',
      desc: '沿途采集的声音，留给想慢下来的人。\n' + title + '，从一段安静的前奏开始。戴上耳机，听听窗外的风，也听听远处的弦乐。\n离线目录测试，曲目与统计均为模拟数据。',
    }
  }))
  function detail(index, page) {
    const order = rotate(tracks, (index * 5 + offset) % tracks.length)
    // Three source pages exercise the player's two visible 30-song pages.
    return paged(order, page, 20)
  }
  const tags = ['场景', '风格'].map((name, group) => ({
    name, list: topics.slice(group * 3, group * 3 + 3).map((topic, n) => ({
      source, id: String(group * 3 + n + 1), name: topic, parent_id: String(group + 1), parent_name: name,
    })),
  }))
  function comments(isHot) {
    return async (song, page, limit) => {
      const records = Array.from({ length: isHot ? 19 : 34 }, (_, i) => {
        const id = [song.songmid, isHot ? 'hot' : 'new', i].join('-')
        const reply = i % 4 === 0 ? [{ id: id + '-reply', userName: '候车室', text: '我也想起了那趟慢车。', reply: [] }] : []
        return {
          id, userId: 'listener-' + i, userName: singers[(i + 3) % singers.length] + String(i + 1),
          text: notes[(i + (isHot ? 0 : 3)) % notes.length], avatar: cover(i),
          likedCount: isHot ? Math.round(16254 / (i + 1)) : i % 5, reply, replyNum: reply.length,
          location: ['福建', '江苏', '云南', '上海'][i % 4], timeStr: (i + 1) + (isHot ? '天前' : '分钟前'),
        }
      })
      const { list, ...meta } = paged(records, page, limit)
      return { ...meta, comments: list }
    }
  }
  return {
    init: async () => {},
    hotSearch: { getList: async () => ({ source, list: hot.slice() }) },
    tipSearch: { search: async q => [q, ...titles.filter(t => t !== q && t.includes(q)).slice(0, 5)] },
    musicSearch: { search: async (q, page, limit) => paged(tracks.filter(t =>
      matches(q, [t.name, t.singer, t.albumName, 'lx xr demo test'].join(' '))), page, limit) },
    songList: {
      sortList,
      getTags: async () => ({ source, tags, hotTag: tags.map(t => t.list[0]) }),
      getList: async (sortId, tagId, page) => {
        const items = playlists.filter((_, i) => !tagId || i % topics.length === Number(tagId) - 1)
        const sort = sortList.find(s => s.id === sortId)
        if (sort?.tid === 'hot') items.reverse()
        else if (sort?.tid !== 'new') items.push(...items.splice(0, 4))
        return { ...paged(items, page), sortId, tagId }
      },
      search: async (q, page, limit) => paged(playlists.filter(t =>
        matches(q, [t.name, t.author, 'lx xr demo test'].join(' '))), page, limit),
      getListDetail: async (id, page) => {
        const index = playlists.findIndex(p => p.id === id)
        if (index < 0) throw new Error('离线目录中没有此歌单')
        return { ...detail(index, page), info: playlists[index], id }
      },
    },
    leaderboard: {
      getBoards: async () => ({ source, list: boards.map((name, i) => ({
        name, id: source + '__' + (16 + i), bangid: String(16 + i),
      })) }),
      getList: async (id, page) => ({ ...detail(Number(id) - 16, page), id: source + '__' + id }),
    },
    comment: { getHotComment: comments(true), getComment: comments(false) },
    getPic: async song => song.img,
    getMusicDetailPageUrl: () => '',
    // The original comment screen follows the current track. Play only
    // bundled audition files for our own IDs, never a provider URL.
    getMusicUrl: song => ({ promise: samples().then(directory => {
      const index = tracks.findIndex(t => t.songmid === song.songmid)
      if (index < 0) throw new Error('离线目录中没有此曲目')
      const key = ['coast', 'egret', 'orbit'][index % 3]
      return { url: 'file://' + directory + '/' + key + '.ogg', type: '128k' }
    }) }),
    getLyric: () => ({ promise: Promise.resolve({ lyric: '[00:00.00]离线目录测试 · 原创试听音频' }) }),
  }
}

function install(sdk, covers, samples) {
  sdk.supportQuality[''] = {}
  sdk.sources.forEach(({ id }, offset) => {
    // Mutate each provider in place so the SDK's named exports use it too.
    sdk.supportQuality[''][id] = ['128k']
    Object.assign(sdk[id], provider(id, offset, sdk[id].songList.sortList, covers, samples))
  })
}
module.exports = { install }
