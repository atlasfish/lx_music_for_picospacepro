// node --test xr/tests/compact-lyrics-check.cjs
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
const noop = () => {}
const identity = value => value
const key = 'xr.showDesktopLyric'

function load(file, mocks = {}, globals = {}) {
  const source = readFileSync(resolve(__dirname, '../../src', file), 'utf8')
  const result = ts.transpileModule(source, {
    fileName: file, reportDiagnostics: true,
    compilerOptions: { target: ts.ScriptTarget.ES2021, module: ts.ModuleKind.CommonJS,
      jsx: ts.JsxEmit.ReactJSX, esModuleInterop: true },
  })
  assert.deepEqual(result.diagnostics, [])
  const exports = {}
  Function('exports', 'require', 'global', result.outputText)(exports, name => {
    assert.ok(Object.hasOwn(mocks, name), 'Unexpected dependency ' + name)
    return mocks[name]
  }, globals)
  return exports
}

async function restore(saved) {
  const config = load('config/setting.ts', {
    '@/config/constant': { storageDataPrefix: { setting: 'settings' } },
    '@/config/defaultSetting': load('config/defaultSetting.ts'),
    '@/plugins/storage': { getData: async() => JSON.parse(saved), saveData: noop },
    './migrateSetting': load('config/migrateSetting.ts', { '@/utils': {} }),
    './migrate': {}, '@/utils/tools': {}, '@/store/setting/state': {},
  })
  return (await config.initSetting()).setting
}

test('old or malformed settings keep compact lyrics off, regardless of Android overlay choice', async() => {
  for (const value of [undefined, false, 'true', 1, null]) {
    const saved = await restore(JSON.stringify({ 'desktopLyric.enable': true, [key]: value }))
    assert.equal(saved[key], false)
    assert.equal(saved['desktopLyric.enable'], true)
  }
})

test('compact bar and settings share the same switch without touching overlay permissions or lyric timing', async(t) => {
  const state = { setting: await restore('{"common.isAgreePact":true,"playDetail.lyricOffset":100}') }
  const initial = state.setting
  const globals = { state_event: new EventEmitter(), app_event: new EventEmitter() }
  const subscription = () => ({ remove: noop })
  let command, snapshot, verses
  const room = {
    uiState: noop, sync: noop, archive: noop, state: data => { snapshot = data },
    lyrics: (_, lines) => { verses = lines },
  }
  const raw = [{ time: 1000, text: 'First' }, { time: 2000, text: 'Second' }]
  const info = { id: 'song', lrc: '[00:01]First\n[00:02]Second' }
  const shared = {
    react: React, 'react/jsx-runtime': deps('react/jsx-runtime'),
    'react-native': { View: 'View', DeviceEventEmitter: { addListener(name, fn) {
      assert.equal(name, 'LXRoomCommand')
      command = fn
      return { remove: () => { command = null } }
    } } },
    '@/lang': { useI18n: () => identity },
    '@/store/setting/hook': load('store/setting/hook.ts', { react: React, './state': state }, globals),
    '@/core/common': { updateSetting(patch) {
      state.setting = { ...state.setting, ...patch }
      globals.state_event.emit('configUpdated', Object.keys(patch), patch)
    } },
  }
  const { useListeningRoom } = load('xr/useListeningRoom.ts', {
    ...shared,
    'react-native-navigation': { Navigation: { events: () => ({
      registerCommandListener: subscription, registerComponentWillAppearListener: subscription,
      registerComponentDidDisappearListener: subscription,
    }) } },
    '@/config/constant': { LIST_IDS: { LOVE: 'love' } },
    '@/core/list': { getListMusics: async() => [] }, '@/core/theme': {}, '@/core/player/player': {},
    '@/core/player/tempPlayList': {}, '@/core/lyric': {}, '@/plugins/player': {},
    '@/plugins/lyric': { useLrcSet: () => raw, useLrcPlay: () => ({ line: -1, text: '' }) },
    '@/store/list/hook': { useMyList: () => [] }, '@/store/theme/hook': { useTheme: () => ({}) },
    '@/store/player/hook': { useIsPlay: () => false, usePlayerMusicInfo: () => info, useStatusText: noop },
    '@/store/player/state': { progress: { nowPlayTime: 1.9 }, playMusicInfo: {}, tempPlayList: [], playedList: [], playInfo: {} },
    '@/store/player/action': {}, '@/store/setting/state': state, '@/store/sync/hook': { useStatus: () => ({}) },
    '@/utils/listManage': { getListMusicSync: () => [] }, '@/navigation': {},
    './audition': { room, AUDITION: 'samples' }, './wordTiming': load('xr/wordTiming.ts'),
  }, globals)
  const settingsDir = 'screens/Home/Views/Setting/settings/LyricDesktop/'
  const visibility = load(settingsDir + 'IsShowLyric.tsx', {
    ...shared, '@/utils/tools': { createStyle: identity }, '../../components/CheckBoxItem': 'Switch',
    '@/components/common/Text': 'Text', '@/store/theme/hook': { useTheme: () => ({}) },
    '@/components/DesktopLyricEnable': React.forwardRef((_, ref) => {
      React.useImperativeHandle(ref, () => ({ setEnabled: () => assert.fail('Unexpected Android overlay') }))
      return null
    }),
  })
  const overlayOptions = ['IsLockLyric', 'IsShowToggleAnima', 'IsSingleLine', 'Theme', 'TextSize', 'ViewWidth',
    'MaxLineNum', 'TextOpacity', 'TextPositionX', 'TextPositionY']
  const sectionMocks = {
    ...shared, '../../components/Section': 'Section', '../../components/SubTitle': 'SubTitle',
    './IsShowLyric': { ...visibility, __esModule: true },
    ...Object.fromEntries(overlayOptions.map(name => ['./' + name, name])),
  }
  const SpatialSettings = load(settingsDir + 'index.tsx', { ...sectionMocks, '@/xr/platform': { isSpatial: true } }).default
  const AndroidSettings = load(settingsDir + 'index.tsx', { ...sectionMocks, '@/xr/platform': { isSpatial: false } }).default
  function Home({ spatial }) {
    useListeningRoom('home')
    return React.createElement(spatial ? SpatialSettings : AndroidSettings)
  }
  let tree
  await act(async() => { tree = create(React.createElement(Home, { spatial: true })) })
  t.after(() => act(() => { tree.unmount() }))
  const switches = () => tree.root.findAllByType('Switch').map(node => node.props)
  const toggle = () => command({ action: 'toggleDesktopLyric' })
  assert.deepEqual(switches().map(item => item.label), ['xr_compact_lyrics', 'xr_overlay_lyrics'])
  assert.equal(tree.root.findByType('Text').props.children, 'xr_compact_lyrics_description')
  const overlay = tree.root.findByType('SubTitle')
  assert.equal(overlay.props.title, 'xr_overlay_lyrics_settings')
  assert.equal(overlay.findByType('Switch').props.label, 'xr_overlay_lyrics')
  for (const option of overlayOptions) assert.equal(overlay.findByType(option).type, option)
  assert.equal(snapshot.desktopLyric, false)
  assert.equal(verses[snapshot.line].text, 'Second')
  act(toggle)
  assert.equal(snapshot.desktopLyric, true)
  assert.equal(switches()[0].check, true)
  assert.deepEqual(state.setting, { ...initial, [key]: true })
  assert.equal((await restore(JSON.stringify(state.setting)))[key], true)
  act(() => { toggle(); toggle() })
  assert.equal(snapshot.desktopLyric, true)
  act(() => { switches()[0].onChange(false) })
  assert.equal(snapshot.desktopLyric, false)
  assert.deepEqual(state.setting, initial)
  assert.equal(verses[snapshot.line].text, 'Second')
  act(() => { tree.update(React.createElement(Home, { spatial: false })) })
  assert.deepEqual(switches().map(item => item.label), ['setting_lyric_desktop_enable'])
  assert.equal(tree.root.findAllByType('SubTitle').length, 0)
  assert.equal(tree.root.findAllByType('Text').length, 0)
})
