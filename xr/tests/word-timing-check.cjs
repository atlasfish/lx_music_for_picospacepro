// node --test --test-concurrency=1 xr/tests/word-timing-check.cjs
// Component test uses the same offline renderer fixture as panel-check.cjs.
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { createRequire } = require('node:module')
const { resolve } = require('node:path')
const { readFileSync } = require('node:fs')
const ts = require('typescript')

function load(name, mocks = {}) {
  const text = readFileSync(resolve(__dirname, '../../src', name), 'utf8')
  const result = ts.transpileModule(text, {
    fileName: name, reportDiagnostics: true,
    compilerOptions: { target: ts.ScriptTarget.ES2020, module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX },
  })
  assert.deepEqual(result.diagnostics, [])
  const exports = {}
  Function('exports', 'require', result.outputText)(exports, id => {
    assert.ok(Object.hasOwn(mocks, id), id)
    return mocks[id]
  })
  return exports
}
const timing = load('xr/wordTiming.ts')
const { wordTimings, verseIndex, lyricOffset, activeVerse } = timing

test('LX aligns by raw LRC time and text, retaining UTF-16, whitespace and repeated stamps', async() => {
  const { default: Parser } = await import('lrc-file-parser')
  const { lines } = new Parser({ lyric: '[offset:+250]\n[00:00.01]Intro\n[00:01.03][00:02.04]  你🎧 好  ' })
  const words = wordTimings('[offset:+250]\r\n[00:01.03][00:02.04]<5,120>  你<150,99>🎧 <300,90>好  ', lines)
  const ranges = [{ start: 5, end: 125, from: 0, to: 1 }, { start: 150, end: 249, from: 1, to: 4 }, { start: 300, end: 390, from: 4, to: 5 }]
  assert.deepEqual(words, [[], ranges, ranges])
  assert.deepEqual(wordTimings('[00:01.003]<0,200>詞', [{ time: 1003, text: '詞' }]), [[{ start: 0, end: 200, from: 0, to: 1 }]])
})

test('ordinary, stale and invalid lines never acquire synthetic words', () => {
  for (const source of [null, undefined, '', '[00:01.00]A', '[00:01.00]<0,200>B', '[00:02.00]<0,200>A',
    '[00:01.00]<0,0>A', '[00:01.00]<-1,1>A', '[00:01.00]<0,999999999999999999999>A']) {
    assert.deepEqual(wordTimings(source, [{ time: 1000, text: 'A' }]), [[]])
  }
})

test('seek boundaries apply offset once and work in either direction', () => {
  const lines = [{ time: 200 }, { time: 1000 }]
  assert.deepEqual([900, 100, 99, 899].map(ms => verseIndex(lines, ms + lyricOffset('[OFFSET:+100]'))), [1, 0, -1, 0])
  assert.equal(lyricOffset('[offset:-50]'), -50)
  assert.equal(lyricOffset('[offset:x]'), 0)
  assert.equal(verseIndex([], 1000), -1)
})

test('position samples advance past a frozen lyric callback and recover after seeks', () => {
  const lines = ['Intro', 'Repeat', 'Bridge', 'Repeat', 'End'].map((text, i) => ({ text, time: 1000 + i * 3000 }))
  const frozen = { line: 1, text: 'Repeat' }
  const at = seconds => activeVerse(lines, seconds, true, frozen)
  assert.deepEqual([4, 6.999, 7, 10, 13, 20].map(at), [1, 1, 2, 3, 4, 4])
  assert.deepEqual([11, 1.5, 0, 8].map(at), [3, 0, -1, 2])
  assert.equal(activeVerse(lines, 0.9, true, { line: 0, text: 'Intro' }), -1)
  assert.equal(activeVerse([], 5, true, frozen), -1)
})

test('a matching callback can lead by one media second only while playing', () => {
  const lines = [{ time: 0, text: 'A' }, { time: 2700, text: 'B' }, { time: 3000, text: 'C' }]
  const active = { line: 2, text: 'C' }
  assert.equal(activeVerse(lines, 1.999, true, active), 0)
  assert.equal(activeVerse(lines, 2, true, active), 2)
  assert.equal(activeVerse(lines, 2.9, false, active), 1)
  assert.equal(activeVerse(lines, 2.9, true, { line: 2, text: 'Old song' }), 1)
})

test('paused seek, manual offset, resume, tap and clear exercise the detail view', () => {
  const deps = createRequire(resolve(__dirname, '../build/panel-tests/package.json'))
  const React = deps('react')
  const { create, act } = deps('react-test-renderer')
  const h = React.createElement
  const ctx = React.createContext(null)
  const state = { nowPlayTime: 0, isPlay: false, lrc: '[offset:200]', lxlrc: '[00:02.00]<0,100>A<100,400>B' }
  let lines = [{ time: 1000, text: 'Intro', extendedLyrics: [] }, { time: 2000, text: 'AB', extendedLyrics: ['翻译', 'roma'] }]
  const settings = { 'playDetail.lyricOffset': 100, 'player.playbackRate': 2, 'playDetail.horizontal.style.lrcFontSize': 140 }
  const positions = [], durations = [], taps = [], scroll = []
  const noop = () => {}
  global.requestAnimationFrame = fn => fn()
  global.cancelAnimationFrame = noop
  global.app_event = { setProgress: value => taps.push(value) }
  const FlatList = React.forwardRef(({ data, renderItem }, ref) => {
    React.useImperativeHandle(ref, () => ({ scrollToIndex: options => scroll.push(options), scrollToOffset: noop }))
    return data.map((item, index) => React.cloneElement(renderItem({ item, index }), { key: index }))
  })
  const read = () => React.useContext(ctx)
  const View = load('screens/PlayDetail/Horizontal/Lyric.tsx', {
    react: React, 'react/jsx-runtime': deps('react/jsx-runtime'),
    'react-native': {
      View: 'View', Pressable: 'Pressable', FlatList, Easing: { linear: noop },
      Animated: {
        Text: 'Word',
        Value: class { setValue(ms) { positions.push(ms) } interpolate() {} },
        timing: (_, opts) => ({ start: () => durations.push(opts.duration), stop: noop }),
      },
    },
    '@/plugins/lyric': { useLrcSet: () => lines, useLrcPlay: () => ({ line: 1, text: 'AB' }) },
    '@/utils/tools': { createStyle: x => x }, '@/utils/pixelRatio': { setSpText: x => x },
    '@/store/theme/hook': { useTheme: () => ({ 'c-primary': 'active' }) },
    '@/store/setting/hook': { useSettingValue: key => settings[key] },
    '@/components/common/Text': { AnimatedColorText: 'Line' },
    '@/store/player/state': { default: state },
    '@/store/player/hook': { useProgress: read, useIsPlay: () => read().isPlay, usePlayerMusicInfo: read },
    '@/xr/wordTiming': timing, '@/xr/platform': { isSpatial: true },
    '@/utils/scroll': {}, '../components/PlayLine': {},
  }).default
  let tree
  const render = changes => act(() => {
    Object.assign(state, changes)
    const view = h(ctx.Provider, { value: { ...state } }, h(View))
    if (!tree) tree = create(view)
    else tree.update(view)
  })
  render({ nowPlayTime: 1.85 })
  assert.equal(positions.at(-1), 150)
  assert.deepEqual(durations, [])
  assert.deepEqual(tree.root.findAllByType('Line').slice(2).map(n => n.children[0]), ['翻译', 'roma'])
  tree.root.findAllByType('Pressable')[1].props.onPress()
  assert.deepEqual(taps, [1.7])
  render({ nowPlayTime: 1 })
  assert.deepEqual(scroll.at(-1), { index: 0, animated: false, viewPosition: 0.5 })
  assert.equal(tree.root.findAllByType('Word').length, 0)
  render({ nowPlayTime: 1.75 })
  assert.equal(positions.at(-1), 50)
  assert.deepEqual(scroll.at(-1), { index: 1, animated: false, viewPosition: 0.5 })
  render({ isPlay: true })
  assert.deepEqual(durations, [225])
  render({ isPlay: false, nowPlayTime: 1.99 })
  assert.equal(positions.at(-1), 290)
  const list = () => tree.root.findByType(FlatList).props
  act(() => list().onLayout({ nativeEvent: { layout: { width: 940, height: 400 } } }))
  assert.equal(list().ListHeaderComponent.props.style.height, 200)
  assert.equal(list().ListFooterComponent.props.style.height, 200)
  const pendingLayout = scroll.length
  act(() => list().onContentSizeChange(940, 512))
  assert.equal(scroll.length, pendingLayout + 1)
  assert.deepEqual(scroll.at(-1), { index: 1, animated: false, viewPosition: 0.5 })
  lines = [{ time: 0, text: 'Single line', extendedLyrics: [] }]
  render({ lrc: '[00:00.00]Single line', lxlrc: null, nowPlayTime: 70 })
  assert.equal(list().ListHeaderComponent, null)
  assert.equal(list().ListFooterComponent, null)
  assert.equal(list().contentContainerStyle.justifyContent, 'center')
  assert.equal(tree.root.findByType('Pressable').props.accessibilityState.selected, true)
  render({ lrc: '', lxlrc: null })
  assert.equal(tree.root.findAllByType('Line').length, 0)
  act(() => tree.unmount())
})

test('dragging selects and seeks to the lyric under the visible play line', () => {
  const deps = createRequire(resolve(__dirname, '../build/panel-tests/package.json'))
  const React = deps('react')
  const { create, act } = deps('react-test-renderer')
  const PlayLine = load('screens/PlayDetail/components/PlayLine.tsx', {
    react: React, 'react/jsx-runtime': deps('react/jsx-runtime'),
    'react-native': {
      View: 'View', TouchableOpacity: 'TouchableOpacity',
      Animated: { View: 'Ruler', Value: class {}, timing: () => ({ start: callback => callback() }) },
    },
    '@/components/common/Text': { default: 'TimeLabel' },
    '@/utils/tools': { createStyle: styles => styles },
    '@/utils': { formatPlayTime2: seconds => `${seconds}s` },
    '@/store/theme/hook': { useTheme: () => ({}) },
    '@/theme': { BorderWidths: { normal2: 1 } },
    '@/components/common/Icon': { Icon: 'Icon' },
  }).default
  const originalFrame = global.requestAnimationFrame
  global.requestAnimationFrame = callback => callback()
  const ref = React.createRef()
  const seeks = []
  const onPlayLine = seconds => seeks.push(seconds)
  let tree
  try {
    act(() => { tree = create(React.createElement(PlayLine, { ref, onPlayLine })) })
    act(() => {
      ref.current.updateLayoutInfo({ spaceHeight: 40, lineHeights: [50, 50] })
      ref.current.updateLyricLines([{ time: 12000 }, { time: 34000 }])
      ref.current.updateScrollInfo({ contentOffset: { y: 5 }, layoutMeasurement: { height: 200 } })
    })
    assert.equal(tree.root.findAllByType('Ruler').length, 0)
    act(() => ref.current.setVisible(true))
    assert.equal(tree.root.findByType('Ruler').props.style.top, '40%')
    assert.deepEqual(tree.root.findByType('TimeLabel').children, ['12s'])
    tree.root.findByType('TouchableOpacity').props.onPress()

    act(() => tree.update(React.createElement(PlayLine, { ref, onPlayLine, centered: true })))
    assert.equal(tree.root.findByType('Ruler').props.style.top, '50%')
    assert.deepEqual(tree.root.findByType('TimeLabel').children, ['34s'])
    tree.root.findByType('TouchableOpacity').props.onPress()
    assert.deepEqual(seeks, [12, 34])
    act(() => ref.current.setVisible(false))
    assert.equal(tree.root.findAllByType('Ruler').length, 0)
  } finally {
    if (tree) act(() => tree.unmount())
    if (originalFrame == null) delete global.requestAnimationFrame
    else global.requestAnimationFrame = originalFrame
  }
})

test('only the original Coast poem has authored cues, covering all 17 lines', async() => {
  const { default: Parser } = await import('lrc-file-parser')
  const { installAudition, auditionLyrics } = load('xr/audition.ts', {
    'react-native': { NativeModules: { LXRoom: { installSamples: async() => '/samples' } } },
    '@/utils/listManage': { setMusicList() {} },
  })
  await installAudition()
  const { lyric, lxlyric } = auditionLyrics.get('local__lx_xr_coast')
  const { lines } = new Parser({ lyric })
  const cues = wordTimings(lxlyric, lines)
  assert.equal(lines.length, 17)
  lines.forEach((line, i) => {
    assert.equal(cues[i].length, line.text.length)
    assert.equal(cues[i].at(-1).end, i === 16 ? 3750 : 6000)
    assert.equal(line.time, i * 6000)
  })
  assert.equal(auditionLyrics.get('local__lx_xr_egret').lxlyric, undefined)
  assert.equal(auditionLyrics.get('local__lx_xr_orbit').lyric, '')
})

test('offset slider advances in tenths, previews locally and resets to zero', () => {
  const deps = createRequire(resolve(__dirname, '../build/panel-tests/package.json'))
  const React = deps('react')
  const { create, act } = deps('react-test-renderer')
  const shared = { react: React, 'react/jsx-runtime': deps('react/jsx-runtime'), '@/lang': { useI18n: () => k => k } }
  const slider = load('screens/PlayDetail/components/SettingPopup/settings/SpatialSlider.tsx', {
    ...shared, 'react-native': { View: 'View', StyleSheet: { create: x => x } },
    '@react-native-community/slider': { default: 'Slider' }, '@/components/common/Text': { default: 'Text' },
    '@/xr/Panel': { Chip: 'Chip' }, '@/store/theme/hook': { useTheme: () => ({}) },
  })
  const key = 'playDetail.lyricOffset'
  let value = 0
  const View = load('screens/PlayDetail/components/SettingPopup/settings/SettingLrcOffset.tsx', {
    ...shared, './SpatialSlider': slider, '@/core/common': { updateSetting: data => { value = data[key] } },
    '@/store/setting/hook': { useSettingValue: () => value },
  }).default
  let tree
  act(() => { tree = create(React.createElement(View)) })
  const chip = i => tree.root.findAllByType('Chip')[i].props
  const track = () => tree.root.findByType('Slider').props
  assert.equal(chip(2).disabled, true)
  act(() => chip(1).onPress())
  assert.equal(value, 100)
  act(() => tree.update(React.createElement(View)))
  assert.equal(chip(2).disabled, false)
  act(() => track().onSlidingStart(100))
  act(() => track().onValueChange(-5000))
  assert.equal(track().accessibilityValue.text, '-5.0 s')
  assert.equal(value, 100)
  act(() => track().onSlidingComplete(-5000))
  assert.equal(value, -5000)
  act(() => chip(2).onPress())
  assert.equal(value, 0)
  act(() => tree.unmount())
})

test('file and global offsets combine in the real parser and delaying exits the last line', async() => {
  const deps = createRequire(resolve(__dirname, '../build/panel-tests/package.json'))
  const React = deps('react')
  const { create, act } = deps('react-test-renderer')
  const plugin = load('plugins/lyric.ts', { react: React, 'lrc-file-parser': await import('lrc-file-parser') })
  await plugin.init()
  plugin.setGlobalOffset(500)
  plugin.setLyric('[offset:200]\n[00:00.00]Intro\n[00:03.00]End')
  let current, tree
  function Read() {
    current = plugin.useLrcPlay().text
    return null
  }
  act(() => { tree = create(React.createElement(Read)) })
  const oldWindow = global.window
  global.window = { requestAnimationFrame: () => 1, cancelAnimationFrame() {} }
  try {
    act(() => plugin.play(2400))
    assert.equal(current, 'End')
    act(() => plugin.setGlobalOffset(-500, 2400))
    assert.equal(current, 'Intro')
  } finally {
    act(() => { plugin.pause(); tree.unmount() })
    if (oldWindow == null) delete global.window
    else global.window = oldWindow
  }
})
