// node --test xr/tests/track-panel-check.cjs (uses panel-check's renderer)
const assert = require('node:assert/strict')
const { test } = require('node:test')
const { readFileSync } = require('node:fs')
const { createRequire } = require('node:module')
const path = require('node:path')
const { compileFunction } = require('node:vm')
const ts = require('typescript')

const deps = createRequire(path.resolve(__dirname, '../build/panel-tests/package.json'))
const React = deps('react')
const { act, create } = deps('react-test-renderer')

test('track details show full text in a bounded scroll area and keep the favorite button outside', async t => {
  const title = 'Long title with alternate performances and recording information '.repeat(5)
  const artist = 'Artist and guest performers '.repeat(7)
  const album = 'Album and expanded edition credits '.repeat(7)
  const first = { id: 'first', name: title, singer: artist, source: 'kw', meta: { albumName: album } }
  const second = { id: 'second', name: 'Next track', singer: 'Next artist', source: 'local', meta: { albumName: 'Next album' } }
  let track = first
  const id = value => value
  const modal = React.forwardRef(() => null)
  const mocks = {
    react: React,
    'react/jsx-runtime': deps('react/jsx-runtime'),
    'react-native': { Pressable: 'Pressable', ScrollView: 'ScrollView', StyleSheet: { create: id }, View: 'View' },
    '@/components/common/Text': 'Text',
    '@/components/common/Image': 'Image',
    '@/components/common/Icon': { Icon: 'Icon' },
    '@/lang': { useI18n: () => key => key === 'source_real_kw' ? 'Kuwo' : key },
    '@/navigation': {},
    '@/store/player/hook': {
      usePlayMusicInfo: () => ({ musicInfo: track }),
      usePlayerMusicInfo: () => track ?? {},
    },
    '@/store/setting/hook': { useSettingValue: key => ({ 'common.langId': 'en_us', 'common.sourceNameType': 'real' })[key] },
    '@/store/theme/hook': { useTheme: () => ({}) },
    '@/config/constant': { LIST_IDS: { LOVE: 'favorites' } },
    '@/core/list': { getListMusics: async() => [second] },
    './audition': {},
    '@/components/MusicAddModal': modal,
    '@/components/TimeoutExitEditModal': { default: modal, __esModule: true, useTimeInfo: () => ({ active: false }) },
    '@/screens/PlayDetail/components/SettingPopup': modal,
    '@/screens/PlayDetail/Horizontal/components/DesktopLyricBtn': 'DesktopLyricBtn',
    '@/screens/PlayDetail/Horizontal/Lyric': 'Lyric',
    './Panel': { Chip: 'Chip', p: { row: { flexDirection: 'row' }, fill: { flex: 1 }, title: {} } },
  }
  const filename = path.resolve(__dirname, '../../src/xr/TrackPanel.tsx')
  const { outputText } = ts.transpileModule(readFileSync(filename, 'utf8'), {
    fileName: filename,
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2021, jsx: ts.JsxEmit.ReactJSX, esModuleInterop: true },
  })
  const exports = {}
  const run = compileFunction(outputText, ['exports', 'require', 'global'], { filename })
  run(exports, name => {
    assert(Object.hasOwn(mocks, name), 'Unexpected dependency ' + name)
    return mocks[name]
  }, { app_event: { on() {}, off() {} } })

  const panel = () => React.createElement(exports.default, { componentId: 'details' })
  let tree
  await act(async() => { tree = create(panel()) })
  t.after(() => act(async() => { tree.unmount() }))
  const showTrack = async next => {
    track = next
    await act(async() => { tree.update(panel()) })
  }
  const findText = (root, value) => root.findAllByType('Text').find(node => node.props.children === value)
  const details = () => tree.root.findAllByType('ScrollView').find(node => !node.props.horizontal)
  const favorite = () => tree.root.findAllByType('Pressable').find(node => ['collect', 'xr_unsave'].includes(node.props.accessibilityLabel))
  const scroll = details()
  assert.ok(scroll)
  assert.notEqual(scroll.props.scrollEnabled, false)
  const styles = [scroll.props.style, scroll.parent.props.style].flat(Infinity).filter(Boolean)
  assert.ok(styles.some(({ maxHeight }) => {
    const limit = typeof maxHeight === 'string' && maxHeight.endsWith('%') ? Number(maxHeight.slice(0, -1)) : maxHeight
    return Number.isFinite(limit) && limit > 0
  }), 'Expected a positive maximum height for the track details')

  for (const value of [title, [artist, 'Kuwo', album].join('   ·   ')]) {
    const node = findText(scroll, value)
    assert.ok(node, 'Expected full track details in the scroll area')
    assert.equal(node.props.numberOfLines || 0, 0)
  }
  assert.equal(favorite().props.accessibilityLabel, 'collect')
  assert.ok(!scroll.findAllByType('Pressable').includes(favorite()))

  await showTrack(second)
  assert.ok(findText(details(), second.name))
  assert.ok(findText(details(), 'Next artist   ·   Local music   ·   Next album'))
  assert.equal(findText(tree.root, title), undefined)
  assert.equal(favorite().props.accessibilityLabel, 'xr_unsave')

  await showTrack(null)
  assert.ok(findText(details(), 'No track selected'))
  assert.equal(findText(tree.root, second.name), undefined)
  assert.equal(favorite(), undefined)
})
