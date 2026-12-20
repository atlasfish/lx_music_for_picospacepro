// node --test xr/tests/lifecycle-check.cjs
// Application code runs with isolated in-memory lists, events and fake clocks.
// Native services, system settings and network providers are never contacted.
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { EventEmitter } = require('node:events')
const { compileFunction } = require('node:vm')
const fs = require('node:fs')
const path = require('node:path')
const ts = require('typescript')
const root = path.resolve(__dirname, '../../src')
const flush = () => new Promise(resolve => setImmediate(resolve))
const unused = () => {}
const noop = async() => {}
const track = { id: 'A', source: 'local', interval: '01:40', name: 'A', singer: 'LX', meta: {} }
const second = { ...track, id: 'B', name: 'B', interval: '01:24' }
const resume = { listId: 'fixture', index: 0, time: 39.25, maxTime: 0 }

function runtime() {
  const app = new EventEmitter()
  const state = new EventEmitter()
  const global = {
    app_event: app,
    state_event: state,
    lx: { playerStatus: {}, gettingUrlId: '' },
    i18n: { t: key => key },
  }
  const scheduled = new Map()
  const intervals = new Map()
  let sequence = 0
  const clock = {
    setTimeout(fn, delay = 0) { scheduled.set(++sequence, { fn, delay }); return sequence },
    clearTimeout(id) { scheduled.delete(id) },
    setInterval(fn, delay) { intervals.set(++sequence, { fn, delay }); return sequence },
    clearInterval(id) { intervals.delete(id) },
  }
  const load = (file, mocks = {}) => {
    const filename = path.join(root, file)
    const { outputText } = ts.transpileModule(fs.readFileSync(filename, 'utf8'), {
      compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2021, esModuleInterop: true },
    })
    const exports = {}
    const dependency = name => {
      assert.ok(Object.hasOwn(mocks, name), 'Unmocked dependency ' + name)
      return mocks[name]
    }
    const execute = compileFunction(outputText, ['exports', 'require', 'global', ...Object.keys(clock)], { filename })
    execute(exports, dependency, global, ...Object.values(clock))
    return exports
  }
  const runTimeouts = () => {
    for (const [id, { fn }] of Array.from(scheduled.entries())) {
      scheduled.delete(id)
      fn()
    }
  }
  return { load, app, state, global, scheduled, intervals, runTimeouts, clock }
}

test('legacy restore keeps duration, remembers time only by choice and follows the song after list reordering', () => {
  const { load } = runtime()
  const { resumePoint, intervalSeconds } = load('core/init/player/resume.ts')
  assert.deepEqual(resumePoint(resume, [track], false), { ...resume, musicId: 'A', time: 0, maxTime: 100 })
  assert.equal(resumePoint({ ...resume, musicId: 'A' }, [second, track], true).index, 1)
  assert.equal(resumePoint({ ...resume, musicId: 'A' }, [second], true), null)
  assert.equal(resumePoint({ ...resume, index: -1 }, [track], true), null)
  assert.equal(resumePoint({ ...resume, time: Infinity }, [track], true).time, 0)
  assert.equal(resumePoint({ ...resume, time: 190 }, [track], true).time, 100)
  assert.equal(intervalSeconds({ ...track, interval: '1:02:03' }), 3723)
  assert.equal(intervalSeconds({ ...track, interval: '05:99' }), 0)
})

test('cold start restores metadata before playback and defers optional autoplay until setup completes', async() => {
  for (const auto of [false, true]) {
    const { load, global, runTimeouts } = runtime()
    const settings = { 'player.startupAutoPlay': auto, 'player.isSavePlayTime': true }
    const player = { playInfo: {}, playMusicInfo: {}, musicInfo: {}, progress: {} }
    const events = []
    const list = [track, second]
    const progress = (time, duration) => {
      player.progress = { nowPlayTime: time, maxPlayTime: duration }
      events.push(['restore', time, duration])
    }
    const play = load('core/player/player.ts', {
      '@/plugins/player': {
        isInitialized: () => true,
        isEmpty: () => true,
        initTrackInfo: async() => { await flush(); events.push(['metadata']) },
        setResource: (song, source, time) => events.push(['play', song.id, source, time]),
      },
      '@/core/player/playStatus': { setStatusText: unused },
      '@/store/player/state': player,
      '@/store/setting/state': { setting: settings },
      '@/core/player/playInfo': {
        getList: () => list,
        setPlayListId: id => { player.playInfo.playerListId = id },
        setPlayMusicInfo: (listId, m) => {
          player.playMusicInfo = { listId, musicInfo: m }
          player.musicInfo = m
        },
      },
      '@/core/player/playedList': { clearPlayedList: unused },
      '@/core/player/tempPlayList': { clearTempPlayeList: unused },
      '@/core/music': { getMusicUrl: async() => 'local.ogg', getPicPath: async() => undefined, getLyricInfo: async() => new Promise(unused) },
      '@/utils/message': {},
      '@/utils/common': {},
      './utils': {},
      'react-native-background-timer': { setTimeout: unused },
      '@/utils/tools': { debounceBackgroundTimer: fn => fn },
      '@/config/constant': {},
      '@/core/list': {},
      '@/core/dislikeList': {},
      '@/core/player/progress': { setProgress: progress },
      '@/xr/platform': { isSpatial: true },
    })
    const restore = load('core/init/player/playInfo.ts', {
      '@/utils/data': { getPlayInfo: async() => resume },
      '@/core/list': { getListMusics: async() => list },
      '@/core/player/player': play,
      '@/store/player/state': player,
      './resume': load('core/init/player/resume.ts'),
    }).default
    await restore(settings)
    assert.equal(global.lx.restorePlayInfo, null)
    assert.deepEqual(events, [['restore', 39.25, 100], ['metadata']])
    runTimeouts()
    await flush()
    assert.equal(events.length, auto ? 3 : 2)
    if (auto) assert.deepEqual(events.at(-1), ['play', 'A', 'local.ogg', 39.25])
  }
})

function progressHarness() {
  const r = runtime()
  const settings = { 'player.isSavePlayTime': false, 'player.playbackRate': 1 }
  const player = {
    playInfo: { playIndex: 0 },
    playMusicInfo: { musicInfo: track, listId: 'fixture', isTempPlay: false },
    musicInfo: { id: 'A' },
    progress: { nowPlayTime: 0, maxPlayTime: 0 },
    isPlay: false,
  }
  const saved = []
  const lyrics = []
  const native = {
    getPosition: async() => 12,
    getDuration: async() => 101,
    isEmpty: () => false,
    setCurrentTime: noop,
  }
  const listen = r.load('core/init/player/playProgress.ts', {
    '@/core/list': { updateListMusics: noop },
    '@/core/lyric': { handlePlay: time => lyrics.push(time) },
    '@/core/player/progress': {
      setMaxplayTime: total => { player.progress.maxPlayTime = total },
      setNowPlayTime: now => { player.progress.nowPlayTime = now },
      setProgress: (now, total) => { player.progress = { nowPlayTime: now, maxPlayTime: total } },
    },
    '@/plugins/player': native,
    '@/utils/common': {},
    '@/utils/data': { savePlayInfo: async value => saved.push(value) },
    '@/utils/tools': { throttleBackgroundTimer: fn => () => r.clock.setTimeout(fn) },
    'react-native-background-timer': r.clock,
    '@/store/player/state': player,
    '@/store/setting/state': { setting: settings },
    '@/utils/nativeModules/utils': { onScreenStateChange: cb => r.app.on('screen', cb) },
    'react-native': { AppState: { addEventListener: (name, cb) => r.app.on(name, cb) } },
    './resume': r.load('core/init/player/resume.ts'),
  }).default
  listen()
  return { ...r, settings, player, saved, native, lyrics }
}

test('paused seeks persist, seek cancels stale position responses, screen-off saves slow down and temporary tracks are isolated', async() => {
  const { app, player, saved, settings, native, intervals, runTimeouts, lyrics, state } = progressHarness()
  app.emit('musicToggled')
  assert.equal(saved.at(-1).maxTime, 100)
  player.isPlay = true
  app.emit('play')
  await flush()
  assert.equal(saved.at(-1).maxTime, 101)
  assert.equal(saved.at(-1).time, 0)
  settings['player.isSavePlayTime'] = true
  app.emit('screen', 'OFF')
  assert.equal(Array.from(intervals.values())[0].delay, 5000)
  await flush()
  let finish
  native.getPosition = async() => new Promise(resolve => { finish = resolve })
  app.emit('change', 'active')
  app.emit('setProgress', 47)
  finish(3)
  await flush()
  assert.equal(player.progress.nowPlayTime, 47)
  assert.deepEqual(lyrics, [47000])
  player.isPlay = false
  native.getPosition = async() => 47
  app.emit('pause')
  app.emit('setProgress', 61.5)
  await flush()
  assert.equal(saved.at(-1).time, 61.5)
  assert.equal(intervals.size, 0)
  state.emit('configUpdated', ['player.playbackRate'])
  assert.equal(intervals.size, 0)
  const count = saved.length
  player.playMusicInfo.isTempPlay = true
  app.emit('musicToggled')
  runTimeouts()
  assert.equal(saved.length, count)
})

test('late duration responses cannot overwrite a new track and the resume placeholder is not seeked', async() => {
  const { app, saved, native, player } = progressHarness()
  let finish
  native.getDuration = async() => new Promise(resolve => { finish = resolve })
  player.isPlay = true
  app.emit('play')
  player.musicInfo.id = second.id
  player.playMusicInfo.musicInfo = second
  app.emit('musicToggled')
  finish(251)
  await flush()
  assert.equal(player.progress.maxPlayTime, 84)
  assert.equal(saved.at(-1).musicId, 'B')
  native.isEmpty = () => true
  native.setCurrentTime = async() => assert.fail('placeholder seek')
  app.emit('setProgress', 32)
  assert.equal(player.progress.nowPlayTime, 32)
})

test('concurrent player setup shares one operation and failure permits a later retry', async() => {
  const { load, global } = runtime()
  let calls = 0
  const setup = load('plugins/player/index.ts', {
    'react-native-track-player': {
      setupPlayer: async() => {
        if (++calls === 1) throw new Error('not ready')
      },
    },
    './utils': { migratePlayerCache: noop, updateOptions: noop, setVolume: noop, setPlaybackRate: noop },
  })
  await assert.rejects(setup.initial({ cacheSize: 1 }), /not ready/)
  assert.equal(global.lx.playerStatus.isIniting, false)
  await Promise.all([setup.initial({ cacheSize: 1 }), setup.initial({ cacheSize: 1 })])
  assert.equal(calls, 2)
  assert.ok(setup.isInitialized())
})

test('media controls register once, ignore invalid seeks, and forward headphone / focus state', async() => {
  const { load, global } = runtime()
  const event = new EventEmitter()
  const result = []
  const action = name => (...args) => { result.push([name, ...args]) }
  let register
  const api = new Proxy({}, { get: (_, key) => key })
  const service = load('plugins/player/service.ts', {
    'react-native-track-player': {
      registerPlaybackService: fn => { register = fn() },
      addEventListener: (name, cb) => event.on(name, cb),
      Event: api,
      State: api,
    },
    './utils': { isTempId: () => false, isEmpty: () => false },
    '@/core/common': { exitApp: action('exit') },
    './playList': { getCurrentTrackId: async() => 'A' },
    '@/core/player/player': {
      pause: action('pause'), play: action('play'), playNext: action('next'), playPrev: action('prev'),
    },
  }).default
  global.app_event = new Proxy({}, { get: (_, key) => action(key) })
  service()
  service()
  await register()
  await register()
  assert.equal(event.listenerCount('RemotePlay'), 1)
  for (const key of ['RemotePlay', 'RemotePause', 'RemoteNext', 'RemotePrevious']) event.emit(key)
  event.emit('RemoteSeek', { position: 8.5 })
  event.emit('RemoteSeek', { position: NaN })
  event.emit('PlaybackState', { state: 'Paused' })
  event.emit('PlaybackState', { state: 'Playing' })
  event.emit('RemoteStop')
  assert.deepEqual(result, [
    ['play'], ['pause'], ['next'], ['prev'], ['setProgress', 8.5],
    ['playerPause'], ['pause'], ['playerPlaying'], ['play'], ['exit', 'Remote Stop'],
  ])
})

test('local notification art clears for the next track, disabled art and stale metadata', async() => {
  const { load, clock, runTimeouts } = runtime()
  const history = []
  const user = { setting: { 'player.isShowNotificationImage': true } }
  const current = { musicInfo: { id: 'A' }, progress: { maxPlayTime: 84 } }
  const service = load('plugins/player/playList.ts', {
    'react-native-track-player': {
      getState: async() => 1,
      State: { Playing: 1 },
      updateNowPlayingMetadata: async data => history.push(data),
    },
    'react-native-background-timer': clock,
    '@/config': { defaultUrl: 'placeholder' },
    '@/store/setting/state': user,
    '@/store/player/state': current,
  })
  const push = async(id, pic) => {
    service.delayUpdateMusicInfo({ id, pic, name: id, singer: 'LX' })
    runTimeouts()
    await flush()
  }
  await push('A', 'file:///cover.png')
  current.musicInfo = { id: 'B' }
  await push('B', null)
  await push('A', 'file:///stale.png')
  user.setting['player.isShowNotificationImage'] = false
  await push('B', 'content://provider/2')
  assert.deepEqual(history.map(v => v.artwork), ['file:///cover.png', undefined, undefined])
  assert.ok(history.every(v => v.duration === 84))
})

test('settings launch is not permission, returns are rechecked and missing focus callbacks eventually clean up', async() => {
  for (const mode of ['unavailable', 'rejected', 'granted', 'timeout']) {
    const { load, intervals, scheduled, runTimeouts } = runtime()
    const activity = new EventEmitter()
    const native = {
      openNotificationPermissionActivity: async() => {
        if (mode === 'rejected') throw new Error('unavailable')
        return mode !== 'unavailable'
      },
      isNotificationsEnabled: async() => mode === 'granted',
    }
    const utils = load('utils/nativeModules/utils.ts', {
      'react-native': {
        NativeModules: { UtilsModule: native },
        AppState: {
          currentState: 'active',
          addEventListener(name, cb) {
            activity.on(name, cb)
            return { remove: () => activity.off(name, cb) }
          },
        },
      },
    })
    const result = utils.requestNotificationPermission()
    await flush()
    if (mode === 'granted') Array.from(intervals.values())[0].fn()
    if (mode === 'timeout') runTimeouts()
    assert.equal(await result, mode === 'granted')
    assert.equal(activity.listenerCount('change'), 0)
    assert.equal(scheduled.size + intervals.size, 0)
  }
})

test('only explicit confirmation opens notification settings, never-show persists and the lab skips prompts', async() => {
  const { load } = runtime()
  const entries = new Map()
  const calls = []
  let decision = 'deny'
  const host = { message: unused }
  const tools = load('utils/tools.ts', {
    'react-native': {
      NativeModules: { LXRoom: host },
      Platform: { OS: 'android', constants: { Release: '14' } },
      AppState: { currentState: 'active' },
    },
    '@react-native-clipboard/clipboard': {},
    '@/config/constant': { storageDataPrefix: { notificationTipEnable: 'note', ignoringBatteryOptimizationTipEnable: 'battery' } },
    '@/utils/fs': { temporaryDirectoryPath: '/fixture' },
    '@/utils/nativeModules/utils': {
      isIgnoringBatteryOptimization: async() => false,
      isNotificationsEnabled: async() => false,
      requestNotificationPermission: async() => { calls.push('notification'); return true },
      requestIgnoreBatteryOptimization: async() => { calls.push('battery'); return false },
    },
    '@/utils/musicSdk': {},
    '@/plugins/storage': {
      getData: async key => entries.get(key),
      saveData: async(key, value) => entries.set(key, value),
    },
    'react-native-background-timer': {},
    './pixelRatio': {},
    './index': {},
    'react-native-quick-md5': {},
    '@/utils/windowSizeTools': {},
    '@/xr/notice': {
      showNotice: async notice => {
        calls.push(decision)
        if (decision === 'never') notice.never.onPress()
        return decision === 'yes'
      },
    },
    '@/xr/platform': { isSpatial: true },
  })
  await tools.checkNotificationPermission()
  decision = 'yes'
  await tools.checkNotificationPermission()
  decision = 'never'
  await tools.checkIgnoringBatteryOptimization()
  await tools.checkIgnoringBatteryOptimization()
  host.lab = true
  await tools.checkNotificationPermission()
  assert.deepEqual(calls, ['deny', 'yes', 'notification', 'never'])
  assert.equal(entries.get('battery'), '1')
})

function links(initial = null, isSpatial = false) {
  const r = runtime()
  const { load } = r
  const calls = []
  const register = new EventEmitter()
  const files = new Map()
  const config = { LIST_IDS: { PLAY_LATER: 'later', TEMP: 'temp' } }
  const player = { playMusicInfo: { musicInfo: track } }
  const actions = Object.fromEntries(['collectMusic', 'dislikeMusic', 'pause', 'play', 'playNext', 'playPrev',
    'togglePlay', 'uncollectMusic', 'playList'].map(k => [k, (...args) => { calls.push([k, ...args]) }]))
  const fixtures = {
    current: { answer: false },
    utils: {
      tipDialog: ({ message }) => calls.push(['error', message]),
      confirmDialog: async options => { calls.push(['confirm', options]); return fixtures.current.answer },
    },
    enqueue: { addTempPlayList: list => calls.push(['queue', list[0].musicInfo.name, list[0].isTop]) },
    state: { tempListMeta: {} },
    catalog: {
      getListDetail: async(id, source) => { calls.push(['lookup', source, id]); return { list: [track] } },
      getListDetailAll: async() => [track, second],
    },
    setTempList: async(id, list) => { fixtures.state.tempListMeta.id = id; calls.push(['temp', id, list.length]) },
  }
  const utils = load('core/init/deeplink/utils.js', { '@/utils/tools': fixtures.utils })
  const music = {
    '@/config/constant': config,
    '@/store/player/state': player,
    '@/core/player/tempPlayList': fixtures.enqueue,
    '@/core/player/player': actions,
  }
  const songlist = load('core/init/deeplink/playSonglist.ts', {
    '@/config/constant': config,
    '@/core/player/player': actions,
    '@/core/list': { setTempList: fixtures.setTempList },
    '@/core/songlist': fixtures.catalog,
    '@/store/list/state': fixtures.state,
  })
  const links = load('core/init/deeplink/index.ts', {
    'react-native': {
      Linking: {
        getInitialURL: async() => initial,
        addEventListener: (event, cb) => register.on(event, cb),
      },
    },
    './utils': utils,
    './fileAction': load('core/init/deeplink/fileAction.ts', {
      ...music,
      '@/utils/localMediaMetadata': { readMetadata: async() => { throw new Error('No tags') } },
      '@/screens/Home/Views/Setting/settings/Backup/actions': {
        handleImportList: (path, name) => calls.push(['backup', path, name]),
      },
      '@/screens/Home/Views/Setting/settings/Basic/UserApiEditModal/action': {
        handleImportLocalFile: path => calls.push(['script', path]),
      },
      '@/utils/tools': fixtures.utils,
      '@/xr/platform': { isSpatial },
      '@/screens/Home/Views/Mylist/MyList/listAction': { buildLocalMusicInfoByFilePath: file => ({ name: file.name }) },
    }),
    './playerAction': load('core/init/deeplink/playerAction.ts', { '@/core/player/player': actions }),
    './musicAction': load('core/init/deeplink/musicAction.js', {
      ...music,
      './utils': utils,
      '@/utils': { decodeName: s => s, toNewMusicInfo: x => x },
      '@/core/music/utils': {
        getOtherSource: async m => { calls.push(['search', m.name, m.singer]); return [m] },
      },
    }),
    './songlistAction': load('core/init/deeplink/songlistAction.js', { './utils': utils, './playSonglist': songlist }),
    '@/utils/fs': {
      stat: async link => files.get(link),
      extname: name => name.includes('.') ? name.split('.').at(-1) : '',
    },
  })
  const send = async url => { register.emit('url', { url }); await flush() }
  return { ...r, ...fixtures, calls, register, files, send, init: links.initDeeplink }
}

test('cold/warm links dispatch once and do not replay a launch intent superseded during startup', async() => {
  let finishInitial
  const f = links(new Promise(resolve => { finishInitial = resolve }))
  const pending = f.init()
  await f.send('lxmusic://player/pause')
  finishInitial('lxmusic://player/play')
  await pending
  await f.init()
  assert.equal(f.register.listenerCount('url'), 1)
  for (const action of ['play', 'togglePlay', 'skipNext', 'skipPrev', 'collect', 'uncollect', 'dislike']) {
    await f.send('lxmusic://player/' + action)
  }
  assert.deepEqual(f.calls.map(x => x[0]), ['pause', 'play', 'togglePlay', 'playNext', 'playPrev',
    'collectMusic', 'uncollectMusic', 'dislikeMusic'])
})

test('audio, opaque JSON URI, LXMC and user scripts preserve confirmation boundaries', async() => {
  const f = links()
  await f.init()
  const send = async(id, name, mimeType) => {
    const path = 'content://fixtures/' + id
    f.files.set(path, { path, name, mimeType, canRead: true })
    await f.send(path)
  }
  await send(1, 'Local.OGG', 'application/ogg')
  await send(2, 'sample.JSON', 'application/json')
  await send(3, 'API.JS', 'text/javascript')
  assert.deepEqual(f.calls.map(c => c[0]), ['queue', 'playNext', 'confirm', 'confirm'])
  assert.deepEqual(f.calls.slice(2), [
    ['confirm', { message: 'deep_link_file_lxmc_confirm_tip' }],
    ['confirm', { message: 'deep_link_file_js_confirm_tip' }],
  ])
  f.current.answer = true
  await send(4, 'list.JSON', 'application/json')
  await send(5, 'list.lxmc', 'application/octet-stream')
  await send(6, 'API.js', 'application/javascript')
  await send(7, '7', 'application/json')
  assert.deepEqual(f.calls.filter(c => c[0] !== 'confirm').slice(2), [
    ['backup', 'content://fixtures/4', 'list.JSON'],
    ['backup', 'content://fixtures/5', 'list.lxmc'],
    ['script', 'content://fixtures/6'],
    ['backup', 'content://fixtures/7', '7.json'],
  ])
})

test('XR file prompts label the import action and wait for an explicit answer', async() => {
  const f = links(null, true)
  await f.init()
  for (const [name, mimeType, options, importAction] of [
    ['list.lxmc', 'application/octet-stream', {
      title: 'setting_backup_part_import_list',
      message: 'deep_link_file_lxmc_confirm_tip',
      cancelButtonText: 'cancel',
      confirmButtonText: 'setting_backup_all_import',
    }, 'backup'],
    ['API.js', 'application/javascript', {
      title: 'setting_basic_source',
      message: 'deep_link_file_js_confirm_tip\n\nuser_api_note',
      cancelButtonText: 'cancel',
      confirmButtonText: 'user_api_btn_import',
    }, 'script'],
  ]) {
    const path = 'content://fixtures/' + name
    f.files.set(path, { path, name, mimeType, canRead: true })
    for (const accepted of [false, true]) {
      let answer
      f.current.answer = new Promise(resolve => { answer = resolve })
      await f.send(path)
      assert.deepEqual(f.calls.splice(0), [['confirm', options]])
      answer(accepted)
      await flush()
      const args = importAction === 'backup' ? [path, name] : [path]
      assert.deepEqual(f.calls.splice(0), accepted ? [[importAction, ...args]] : [])
    }
  }
})

test('song links play, search or enqueue once, and malformed data only shows an error', async() => {
  const f = links('lxmusic://music/searchPlay/' + encodeURIComponent('海岸慢车 - 洛雪'))
  await f.init()
  await f.send('lxmusic://music/play?data=' + encodeURIComponent(JSON.stringify({
    name: 'Orbit', singer: 'A', source: 'wy', songmid: '12', types: [{ type: '128k' }],
  })))
  await f.send('lxmusic://music/searchPlay?data=' + encodeURIComponent(JSON.stringify({ name: 'A & B', playLater: true })))
  await f.send('lxmusic://music/play?data=%not_valid')
  assert.deepEqual(f.calls, [
    ['search', '海岸慢车', '洛雪'], ['queue', '海岸慢车', true], ['playNext'],
    ['queue', 'Orbit', true], ['playNext'],
    ['search', 'A & B', ''], ['queue', 'A & B', undefined], ['error', 'deep_link__handle_error_tip'],
  ])
})

test('playlist URL is decoded once, uses one-based positions, fills later pages and ignores a stale response', async() => {
  const f = links()
  await f.init()
  const id = 'https://example.invalid/list?id=1&src=a%20b'
  await f.send('lxmusic://songlist/play/kw/' + encodeURIComponent(id) + '/1')
  assert.deepEqual(f.calls, [
    ['lookup', 'kw', id], ['temp', 'kw__' + id, 1], ['playList', 'temp', 0], ['temp', 'kw__' + id, 2],
  ])
  f.calls.length = 0
  let finish
  f.catalog.getListDetailAll = async() => new Promise(resolve => { finish = resolve })
  await f.send('lxmusic://songlist/play/kw/9/2')
  const earlier = finish
  await f.send('lxmusic://songlist/play/kw/10/2')
  earlier([track, second])
  finish([track, second])
  await flush()
  assert.deepEqual(f.calls, [['lookup', 'kw', '9'], ['lookup', 'kw', '10'], ['temp', 'kw__10', 2], ['playList', 'temp', 1]])
})
