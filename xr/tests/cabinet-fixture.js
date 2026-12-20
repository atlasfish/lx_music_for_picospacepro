const list = 'lx_catalog_cabinet'

// Track title, album, artist, and the index of a bundled image.
const tracks = [
  ['月台灯', '日落支线', '岸声', 0],
  ['末班信号', '日落支线', '岸声', 0],
  ['渡口', '纸上的河', '留白'],
  ['风停以后', '橘色天际', '汀南'],
  ['重回北坡', '雾山邮局', '北窗'],
  ['涟漪', '天空的倒影', '水纹'],
  ['夜航记', '群青航线', '钟与潮'],
  ['远青', '晴空低处', '屿录', 6],
  ['门前梧桐', '旧城慢拍', '木格'],
  ['潮声寄来', '无风港', '潮信'],
  ['隔山的雨', '回声山谷', '北窗'],
  ['玻璃海', '透明地平线', '屿录'],
  ['檐下水光', '雨停一刻', '水纹', 4],
  ['合上窗', '晚霞留影', '汀南', 2],
  ['浮标', '第七颗星', '钟与潮'],
  ['纸飞机', '素纸留声', '留白'],
  ['里巷微光', '半明半暗', '木格'],
  ['凌晨四点', '空白磁带', '砂时'],
]

const installed = new WeakSet()

function install(room, events, covers) {
  if (installed.has(room)) return
  const favorites = tracks.map(([title, album, artist, cover], i) => ({
    id: `${list}_${i + 1}`,
    list,
    title,
    artist,
    album,
    cover: cover === undefined ? '' : covers[cover],
    length: '',
    later: -1,
  }))
  const archive = room.archive
  const emit = events.emit
  room.archive = data => archive.call(room, { ...data, favorites })
  events.emit = function(event, ...args) {
    // The jackets exist only on the native display shelf. Suppress commands
    // for their private list before they can reach LX's queue or playback.
    if (event === 'LXRoomCommand' && args[0]?.list === list) return
    return emit.call(this, event, ...args)
  }
  installed.add(room)
}

module.exports = { install }
