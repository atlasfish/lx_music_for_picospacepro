// node xr/tests/order-check.cjs
// P03 exercises the original selection, history and player-ended handlers.
// The debounce boundary records the selected track without opening an audio stream.
// The Spatial mode button and native end-of-stream event delivery require device coverage.
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { EventEmitter } = require('node:events')
const { compileFunction } = require('node:vm')
const fs = require('node:fs')
const path = require('node:path')
const ts = require('typescript')

const root = path.resolve(__dirname, '../../src')
const compiled = new Map()
const listId = 'fixture'
const songs = ['A', 'B', 'C'].map(id => ({ id, name: id, singer: 'LX', source: 'local', meta: {} }))
const noop = () => {}

async function runtime(mode, current = 'A', rolls = []) {
  const app = new EventEmitter()
  for (const event of ['musicToggled', 'pause', 'setProgress']) app[event] = (...args) => app.emit(event, ...args)

  const stateEvents = new EventEmitter()
  for (const event of ['playInfoChanged', 'playMusicInfoChanged', 'playerMusicInfoChanged', 'playProgressChanged',
    'playPlayedListChanged', 'playTempPlayListChanged', 'playStateChanged', 'playStateTextChanged']) {
    stateEvents[event] = (...args) => stateEvents.emit(event, ...args)
  }

  const global = { app_event: app, state_event: stateEvents, lx: {}, i18n: { t: key => key } }
  const settings = { 'player.togglePlayMethod': mode }
  const scheduledSongs = []
  let randomCalls = 0
  const randomMath = Object.create(Math)
  randomMath.random = () => {
    assert.ok(randomCalls < rolls.length, 'Unexpected RNG call')
    return rolls[randomCalls++]
  }

  const mocks = {
    'react-native': { NativeModules: {} },
    'react-native-background-timer': {},
    '@/store/setting/state': { setting: settings },
    '@/store/dislikeList': { state: { dislikeInfo: { names: new Set(), musicNames: new Set(), singerNames: new Set() } } },
    '@/utils/listManage': { getListMusicSync: id => id === listId ? songs : [] },
    '@/utils': { formatPlayTime2: String },
    '@/utils/message': {},
    '@/utils/tools': { debounceBackgroundTimer: () => song => scheduledSongs.push(song.id) },
    '@/plugins/player': { isInitialized: () => true, setStop: async() => {} },
    '@/plugins/player/playList': {},
    '@/core/list': {},
    '@/core/music': {},
    '@/core/dislikeList': {},
    '@/xr/platform': { isSpatial: true },
  }

  const modules = new Map()
  function load(filename) {
    if (modules.has(filename)) return modules.get(filename)
    const exports = {}
    modules.set(filename, exports)
    if (!compiled.has(filename)) {
      const { outputText } = ts.transpileModule(fs.readFileSync(filename, 'utf8'), {
        compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2021, esModuleInterop: true },
      })
      compiled.set(filename, compileFunction(outputText, ['exports', 'require', 'global', 'Math'], { filename }))
    }
    function dependency(name) {
      if (Object.hasOwn(mocks, name)) return mocks[name]
      assert.ok(name.startsWith('@/') || name.startsWith('./'), 'Unmocked dependency ' + name)
      const resolved = name.startsWith('@/') ? path.join(root, name.slice(2)) : path.resolve(path.dirname(filename), name)
      return load(resolved + '.ts')
    }
    compiled.get(filename)(exports, dependency, global, randomMath)
    return exports
  }

  const player = load(path.join(root, 'core/player/player.ts'))
  const state = load(path.join(root, 'store/player/state.ts')).default
  await load(path.join(root, 'core/init/player/player.ts')).default(settings)
  await player.playListById(listId, current)
  scheduledSongs.length = 0
  return {
    player,
    state,
    scheduledSongs,
    history: () => state.playedList.map(entry => entry.musicInfo.id),
    randomCalls: () => randomCalls,
    async endTrack() {
      app.emit('playerEnded')
      await new Promise(resolve => setImmediate(resolve))
    },
  }
}

for (const [mode, start, auto, manual, preview] of [
  ['listLoop', 'C', 'A', 'A', 'A'],
  ['list', 'B', 'C', 'C', 'C'],
  ['list', 'C', null, 'A', null],
  ['singleLoop', 'B', 'B', 'C', 'B'],
  ['none', 'B', null, 'C', null],
]) {
  test(`${mode} from ${start}: preload, automatic end and manual next`, async() => {
    const automatic = await runtime(mode, start)
    assert.equal((await automatic.player.getNextPlayMusicInfo())?.musicInfo.id ?? null, preview)
    await automatic.endTrack()
    assert.deepEqual(automatic.scheduledSongs, auto ? [auto] : [])
    assert.equal(automatic.state.playMusicInfo.musicInfo.id, auto ?? start)
    assert.equal(automatic.state.statusText, 'player__end')

    const direct = await runtime(mode, start)
    await direct.player.playNext()
    assert.deepEqual(direct.scheduledSongs, [manual])
    assert.equal(direct.state.playMusicInfo.musicInfo.id, manual)
    assert.deepEqual(direct.history(), [])
  })
}

test('random preloads an unplayed track, reuses history and starts a new cycle after exhaustion', async() => {
  const run = await runtime('random', 'A', [0.75, 0, 0])
  assert.deepEqual(run.history(), ['A'])
  assert.equal((await run.player.getNextPlayMusicInfo()).musicInfo.id, 'C')
  assert.equal((await run.player.getNextPlayMusicInfo()).musicInfo.id, 'C')
  await run.endTrack()
  assert.equal(run.randomCalls(), 1)
  await run.player.playNext()
  assert.deepEqual(run.history(), ['A', 'C', 'B'])
  assert.equal(run.randomCalls(), 2)

  await run.player.playPrev()
  assert.equal((await run.player.getNextPlayMusicInfo()).musicInfo.id, 'B')
  await run.player.playNext()
  assert.deepEqual(run.scheduledSongs, ['C', 'B', 'C', 'B'])
  assert.deepEqual(run.history(), ['A', 'C', 'B'])
  assert.equal(run.randomCalls(), 2)

  await run.endTrack()
  assert.deepEqual(run.scheduledSongs, ['C', 'B', 'C', 'B', 'A'])
  assert.deepEqual(run.history(), ['A'])
  assert.equal(run.randomCalls(), 3)
})
