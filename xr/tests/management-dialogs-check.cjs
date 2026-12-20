// node --test xr/tests/management-dialogs-check.cjs (uses panel-check's renderer)
const { test } = require('node:test')
const assert = require('node:assert/strict')
const path = require('node:path')
const { readFileSync } = require('node:fs')
const { compileFunction } = require('node:vm')
const { createRequire } = require('node:module')
const ts = require('typescript')
const deps = createRequire(path.resolve(__dirname, '../build/panel-tests/package.json'))
const React = deps('react')
const { act, create } = deps('react-test-renderer')
const h = React.createElement
const id = v => v
const playlist = { id: 'mix', name: 'Mix' }
const song = { id: 'track', name: 'Song', source: 'kw', interval: '03:22', meta: {} }
const Alert = React.forwardRef((props, ref) => {
  const [visible, setVisible] = React.useState(false)
  React.useImperativeHandle(ref, () => ({ setVisible }))
  return visible ? h('Alert', props) : null
})

async function mount(t, file, spatial, target, props = {}) {
  const frames = []
  const mocks = {
    react: React,
    'react/jsx-runtime': deps('react/jsx-runtime'),
    'react-native': { View: 'View', ScrollView: 'ScrollView', FlatList: 'List', TouchableOpacity: 'Row' },
    '@/lang': { useI18n: () => id },
    '@/xr/platform': { isSpatial: spatial },
    '@/store/setting/hook': { useSettingValue: () => 'alias' },
    '@/store/theme/hook': { useTheme: () => ({}) },
    '@/utils/tools': { createStyle: id },
    '@/utils/pixelRatio': { scaleSizeH: id },
    '@/utils/hooks': { useUnmounted: () => React.useRef(false) },
    '@/components/common/Text': 'Text',
    '@/components/common/Icon': { Icon: 'Icon' },
    '@/components/common/Button': 'Button',
    '@/components/common/CheckBox': 'CheckBox',
    '@/components/common/ConfirmAlert': Alert,
    '@/components/common/Dialog': Alert,
    '@/components/common/Input': React.forwardRef((props, ref) => h('Input', { ...props, ref })),
    '@/core/list': { getListMusics: async() => [song] },
    '@/core/player/player': {},
    './utils': { filterDuplicateMusic: async() => [{ musicInfo: song, id: song.id }] },
    '../MusicList/listAction': {},
    '@/utils/log': { getLogs: async() => 'error' },
    '../../components/SubTitle': 'SubTitle',
    '../../components/Button': 'Open',
    '../../components/CheckBoxItem': 'CheckBoxItem',
  }
  const filename = path.resolve(__dirname, '../../src/screens/Home/Views', file + '.tsx')
  const { outputText } = ts.transpileModule(readFileSync(filename, 'utf8'), {
    fileName: filename,
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2021, jsx: ts.JsxEmit.ReactJSX, esModuleInterop: true },
  })
  const exports = {}
  const run = compileFunction(outputText, ['exports', 'require', 'global', 'requestAnimationFrame', 'setTimeout'], { filename })
  const schedule = cb => frames.push(cb)
  run(exports, name => {
    assert(Object.hasOwn(mocks, name), 'Unexpected dependency ' + name)
    return mocks[name]
  }, { i18n: { t: id }, lx: {} }, schedule, schedule)
  const ref = React.createRef()
  let tree
  await act(async() => { tree = create(h(exports.default, target === undefined ? props : { ...props, ref })) })
  t.after(() => act(async() => { tree.unmount() }))
  const one = type => tree.root.findByType(type).props
  await act(async() => { target === undefined ? one('Open').onPress() : ref.current.show(target) })
  while (frames.length) await act(async() => { frames.shift()() })
  return { one, tree }
}

for (const spatial of [true, false]) {
  test((spatial ? 'XR' : 'Phone') + ' playlist dialogs show the name once, with matching row geometry', async t => {
    for (const [file, label] of [['DuplicateMusic', 'lists__duplicate'], ['ListMusicSort', 'list_sort']]) {
      const { one, tree } = await mount(t, 'Mylist/MyList/' + file, spatial, playlist)
      assert.equal(one('Alert').title, spatial ? label + ' · Mix' : undefined)
      assert.equal(tree.root.findAllByType('Text').filter(el => el.props.children === 'Mix').length, spatial ? 0 : 1)
      if (file === 'DuplicateMusic') {
        const list = one('List')
        const height = spatial ? 68 : 56
        assert.deepEqual(list.getItemLayout(list.data, 2), { length: height, offset: height * 2, index: 2 })
        let row
        await act(async() => { row = create(list.renderItem({ item: list.data[0], index: 0 })) })
        assert.equal(row.toJSON().props.style.height, height)
        const buttons = row.root.findAllByType('Button')
        assert(row.root.findAllByType('Text').some(node => node.props.children === (spatial ? 'source_alias_kw' : 'kw')))
        assert.equal(row.root.findAllByType('Text').find(node => node.props.children === '03:22').props.size, spatial ? 15 : 13)
        if (spatial) assert.deepEqual(buttons.map(b => b.props.style.width), [48, 48])
        else assert.deepEqual(buttons.map(b => b.props.style.padding), [8, 8])
        act(() => { row.unmount() })
      }
    }
  })

  test((spatial ? 'XR' : 'Phone') + ' settings editors keep rules and log controls available', async t => {
    const rules = await mount(t, 'Setting/settings/Other/DislikeEditModal', spatial, 'Song@Artist')
    assert.equal(rules.one('Alert').title, spatial ? 'setting__other_dislike_list' : undefined)
    assert.equal(rules.one('Alert').height, spatial ? '94%' : '80%')
    assert.equal(rules.one('Input').value, 'Song@Artist\n')
    assert.equal(rules.one('Input').multiline, true)
    const tips = rules.tree.root.findAllByType('Text').find(node => node.props.children === 'setting_dislike_list_tips')
    assert.ok(tips, 'Rule instructions are present')
    assert.equal(tips.parent.type, spatial ? 'ScrollView' : 'View')
    if (spatial) {
      assert.equal(tips.parent.props.style.flexGrow, 0)
      assert.equal(tips.parent.props.style.maxHeight, '60%')
      assert.equal(tips.parent.props.nestedScrollEnabled, true)
      assert.equal(tips.parent.props.persistentScrollbar, true)
      assert.equal(tips.parent.findAllByType('Input').length, 0)
    }
    assert.deepEqual(rules.tree.root.findAllByType('Button').map(button => button.findByType('Text').props.children), ['cancel', 'confirm'])
    const log = await mount(t, 'Setting/settings/Other/Log', spatial)
    assert.equal(log.one('Alert').title, spatial ? 'setting_other_log' : undefined)
    assert.equal(log.one('Alert').showConfirm, true)
    const options = log.tree.root.findAllByType('CheckBoxItem')
    assert.equal(options.length, 2)
    assert.equal(options[0].parent.props.style.marginLeft, spatial ? 0 : -25)
  })
}

test('XR position accepts typed digits via Confirm and passes zero-based positions for single and batch changes', async t => {
  for (const selectedList of [[], [song, { id: 'other' }]]) {
    const target = { musicInfo: song, listId: playlist.id, selectedList, index: 0, single: !selectedList.length }
    const moves = []
    const { one } = await mount(t, 'Mylist/MusicList/MusicPositionModal', true, target, {
      onUpdatePosition: (...args) => moves.push(args),
    })
    assert.equal(one('Alert').title, 'change_position')
    assert.equal(one('Text').children, selectedList.length ? 'change_position_music_multi_title' : 'change_position_music_title')
    for (const value of ['0', '3']) {
      act(() => { one('Input').onChangeText(value) })
      act(() => { one('Alert').onConfirm() })
    }
    assert.deepEqual(moves, [[target, 2]])
  }
})
