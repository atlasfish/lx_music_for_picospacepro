import { NativeModules } from 'react-native'
import { setMusicList } from '@/utils/listManage'

export const room = NativeModules.LXRoom as {
  lab: boolean
  applicationId: string
  version: string
  panelWidth: number
  panelHeight: number
  installSamples: () => Promise<string>
  state: (data: object) => void
  lyrics: (id: string, data: object[]) => void
  archive: (data: object) => void
  sync: (enabled: boolean, online: boolean, status: string) => void
  appearance: (dark: boolean, automatic: boolean, accent: string, name: string, locale: string, fontScale: number) => void
  uiState: (ready: boolean, overlay: boolean) => void
  detailArt: (owner: string, x: number, y: number, width: number, height: number) => void
  sheet: (open: boolean) => void
  message: (text: string) => void
}

export const AUDITION = 'xr_audition'
export const auditionLyrics = new Map<string, LX.Music.LyricInfo>()

const records = [
  {
    key: 'coast',
    name: '海岸慢车',
    interval: '01:40',
    album: '日落支线',
    lines: [
      '开往海边的慢车', '把黄昏折进车窗', '远处亮起的灯火', '和浪花排成一行',
      '沿着铁轨的方向', '风把云吹得很长', '谁在下一站等我', '手里提着一袋夕阳',
      '把今天放在身旁', '让车厢轻轻摇晃', '山的轮廓渐渐蓝了', '船在水面上写信',
      '远处亮起的灯火', '和浪花排成一行', '开往海边的慢车', '再陪我走一段', '晚安，海岸',
    ],
    gap: 6,
  },
  {
    key: 'egret',
    name: '白鹭过境',
    interval: '01:24',
    album: '天空的倒影',
    lines: [
      '刚下过雨的清晨', '风推开一面镜子', '一只白鹭掠过', '带起一圈圈涟漪',
      '我把脚步放慢', '云朵在水里呼吸', '一时分不清天际', '还是脚下的潮汐',
      '最轻的那片羽毛', '落在蓝色尽头', '水面又静了下来', '只留下风的回音',
    ],
    gap: 7,
  },
  { key: 'orbit', name: '无名轨道', interval: '01:04', album: '轨迹', lines: [], gap: 0 },
]

// A memory-only library. LX sees real local files, and its sync userList never
// includes this shelf. Only an explicit user action adds a record to Favorites.
export const installAudition = async() => {
  const directory = await room.installSamples()
  const tracks = records.map(({ key, name, interval, album, lines, gap }): LX.Music.MusicInfoLocal => {
    const id = 'local__lx_xr_' + key
    const path = directory + '/' + key
    const rows = lines.map((text, i) => {
      const seconds = i * gap
      const stamp = '[' + String(Math.floor(seconds / 60)).padStart(2, '0') + ':' +
        String(seconds % 60).padStart(2, '0') + '.00]'
      return { stamp, text }
    })
    // Coast is an original 80 BPM instrumental. Its accompanying verse
    // follows eight beats per phrase, with five beats for the closing coda.
    const lyric = rows.map(({ stamp, text }) => stamp + text).join('\n')
    const lxlyric = key === 'coast' ? rows.map(({ stamp, text }, i) => {
      const beats = i === rows.length - 1 ? 5 : 8
      return stamp + Array.from(text, (char, j) => {
        const duration = (j === text.length - 1 ? beats - j : 1) * 750
        return '<' + String(j * 750) + ',' + String(duration) + '>' + char
      }).join('')
    }).join('\n') : undefined
    auditionLyrics.set(id, { lyric, lxlyric })
    return {
      id,
      name,
      interval,
      singer: '洛雪 · 原创试听',
      source: 'local',
      meta: {
        albumName: album,
        songId: path + '.ogg',
        filePath: path + '.ogg',
        ext: 'ogg',
        picUrl: lines.length ? 'file://' + path + '.png' : null,
      },
    }
  })
  setMusicList(AUDITION, tracks)
}
