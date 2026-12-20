// node --test xr/tests/playlist-browser-check.cjs
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { EventEmitter } = require('node:events')
const { readFileSync } = require('node:fs')
const { createRequire } = require('node:module')
const { resolve } = require('node:path')
const ts = require('typescript')
const deps = createRequire(resolve(__dirname, '../build/panel-tests/package.json'))
const React = deps('react')
const { create, act } = deps('react-test-renderer')

test('browsing LX playlists keeps the playback queue and only publishes the latest selection', async t => {
  const noop = () => {}
  const subscription = () => ({ remove: noop })
  const globals = { state_event: new EventEmitter(), app_event: new EventEmitter() }
  const archives = [], managed = [], loaded = []
  let command, finishOld, tree
  const old = new Promise(resolve => { finishOld = resolve })
  let lists = [
    { id: 'default', name: 'Default' }, { id: 'love', name: 'Favorites' },
    { id: 'mine', name: 'Road' }, { id: 'remote', name: 'Road', source: 'kw', sourceListId: '42' },
  ]
  const tracks = id => [{ id: 'track-' + id, name: id, meta: {} }]
  const room = { lab: true, uiState: noop, sync: noop, lyrics: noop, state: noop,
    archive: data => archives.push(data) }
  const mocks = {
    react: React,
    'react-native': { DeviceEventEmitter: { emit: noop, addListener(_, fn) { command = fn; return subscription() } } },
    'react-native-navigation': { Navigation: { events: () => ({
      registerCommandListener: subscription, registerComponentWillAppearListener: subscription,
      registerComponentDidDisappearListener: subscription,
    }) } },
    '@/config/constant': { LIST_IDS: { LOVE: 'love', DEFAULT: 'default' } },
    '@/core/common': { setNavActiveId: noop }, '@/core/theme': {}, '@/lang': { useI18n: () => key => key },
    '@/core/list': {
      getListMusics: async id => { loaded.push(id); return id === 'mine' ? old : tracks(id) },
      setActiveList: id => managed.push(id),
    },
    '@/core/player/player': {}, '@/core/player/tempPlayList': {}, '@/core/lyric': {}, '@/plugins/player': {},
    '@/plugins/lyric': { useLrcSet: () => [], useLrcPlay: noop },
    '@/store/list/hook': { useMyList: () => lists }, '@/store/theme/hook': { useTheme: () => ({}) },
    '@/store/player/hook': { useIsPlay: () => true, usePlayerMusicInfo: () => ({}), useStatusText: noop },
    '@/store/player/state': { progress: {}, tempPlayList: [], playedList: [], playInfo: { playerListId: 'default' } },
    '@/store/player/action': {}, '@/store/setting/state': {}, '@/store/sync/hook': { useStatus: () => ({}) },
    '@/store/setting/hook': { useSetting: () => ({}) }, '@/utils/listManage': { getListMusicSync: tracks },
    '@/navigation': {}, './audition': { room, AUDITION: 'samples' },
    './wordTiming': { lyricOffset: () => 0, activeVerse: () => -1 },
  }
  const source = readFileSync(resolve(__dirname, '../../src/xr/useListeningRoom.ts'), 'utf8')
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: { target: ts.ScriptTarget.ES2021, module: ts.ModuleKind.CommonJS, esModuleInterop: true },
  })
  const hook = {}
  Function('exports', 'require', 'global', outputText)(hook, name => mocks[name], globals)
  function Home() { hook.useListeningRoom('home'); return null }
  await act(async() => { tree = create(React.createElement(Home)) })
  t.after(() => act(() => { tree.unmount() }))
  assert.deepEqual(archives[0].lists.map(l => l.kind), ['default', 'favorites', 'created', 'saved', 'samples'])
  assert.deepEqual(loaded, ['samples', 'love'])
  const select = value => act(async() => command({ action: 'select', value }))
  await select('mine')
  await select('remote')
  await act(async() => finishOld(tracks('mine')))
  assert.deepEqual(archives.map(a => a.selected), ['samples', 'remote'])
  const latest = archives.at(-1)
  assert.equal(latest.songs[0].list, 'remote')
  assert.equal(latest.queueTail[0].list, 'default')
  assert.equal(latest.favorites[0].list, 'love')
  const manage = list => act(() => command({ action: 'panel', value: 'nav_love', list }))
  manage('remote')
  lists = lists.slice(0, 3)
  await act(async() => { tree.update(React.createElement(Home)) })
  assert.equal(archives.at(-1).selected, 'samples')
  manage('samples')
  manage('remote')
  assert.deepEqual(managed, ['remote'])
  await select('love')
  assert.deepEqual(archives.at(-1).songs, archives.at(-1).favorites)
})
