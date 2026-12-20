// node xr/tests/dislike-check.cjs
const assert = require('node:assert/strict')
const { test } = require('node:test')
const { readFileSync } = require('node:fs')
const { createRequire } = require('node:module')
const path = require('node:path')
const { compileFunction } = require('node:vm')
const ts = require('typescript')

const deps = createRequire(path.resolve(__dirname, '../build/panel-tests/package.json'))
const React = deps('react')
const { create, act } = deps('react-test-renderer')
const identity = value => value
const flushEvents = () => new Promise(resolve => setImmediate(resolve))

function fixture(records = new Map()) {
  const frames = []
  const notices = []
  const writes = []
  const globals = { i18n: { t: identity }, lx: { fontSize: 1.3 } }
  const load = (file, imports = {}) => {
    const filename = path.resolve(__dirname, '../../src', file)
    const { outputText } = ts.transpileModule(readFileSync(filename, 'utf8'), {
      fileName: filename,
      compilerOptions: {
        module: ts.ModuleKind.CommonJS,
        target: ts.ScriptTarget.ES2021,
        jsx: ts.JsxEmit.ReactJSX,
        esModuleInterop: true,
      },
    })
    const exports = {}
    const run = compileFunction(outputText, ['exports', 'require', 'global', 'requestAnimationFrame'], { filename })
    run(exports, name => {
      assert(Object.hasOwn(imports, name), 'Unexpected dependency ' + name)
      return imports[name]
    }, globals, callback => frames.push(callback))
    return exports
  }

  const native = { NativeModules: {}, StyleSheet: { create: identity }, View: 'View', ScrollView: 'ScrollView' }
  const constants = load('config/constant.ts', { 'react-native': native })
  const data = load('utils/data.ts', {
    '@/config/constant': constants,
    './common': { throttle: identity },
    '@/plugins/storage': {
      getData: async key => records.get(key),
      saveData: async(key, value) => {
        writes.push([key, value])
        records.set(key, value)
      },
    },
  })
  const manager = load('utils/dislikeManage.ts', { '@/config/constant': constants, './data': data })
  const state = load('store/dislikeList/state.ts')
  const eventClass = load('event/Event.ts')
  const event = load('store/dislikeList/event.ts', { '@/event/Event': eventClass })
  const store = load('store/dislikeList/index.ts', {
    './state': state,
    './action': load('store/dislikeList/action.ts', {
      './state': state,
      './event': event,
      '@/config/constant': constants,
    }),
    './hook': load('store/dislikeList/hook.ts', { './state': state, './event': event, react: React }),
  })
  const core = load('core/dislikeList.ts', { '@/store/dislikeList': store, '@/utils/dislikeManage': manager })
  globals.dislike_event = load('event/dislikeEvent.ts', {
    './Event': eventClass,
    '@/utils/dislikeManage': manager,
    '@/core/dislikeList': core,
    '@/utils/data': data,
  }).createDislikeEventHub()

  const mountEditor = async t => {
    const reactImports = {
      react: React,
      'react/jsx-runtime': deps('react/jsx-runtime'),
      'react-native': native,
      '@/components/common/Text': 'Text',
      '@/lang': { useI18n: () => (key, values) => values ? key + ' ' + values.num : key },
      '@/utils/tools': { createStyle: identity, toast: message => notices.push(message) },
      '@/xr/platform': { isSpatial: true },
    }
    const editorDir = 'screens/Home/Views/Setting/settings/Other/'
    const subTitle = load('screens/Home/Views/Setting/components/SubTitle.tsx', reactImports).default
    const modal = load(editorDir + 'DislikeEditModal.tsx', {
      ...reactImports,
      '@/store/theme/hook': { useTheme: () => ({}) },
      '@/components/common/Button': 'DialogButton',
      '@/components/common/Input': React.forwardRef((props, ref) => React.createElement('Input', { ...props, ref })),
      '@/components/common/Dialog': React.forwardRef(({ children }, ref) => {
        const [visible, setVisible] = React.useState(false)
        React.useImperativeHandle(ref, () => ({ setVisible }))
        return visible ? React.createElement('Dialog', null, children) : null
      }),
    }).default
    const Editor = load(editorDir + 'DislikeList.tsx', {
      ...reactImports,
      '../../components/SubTitle': subTitle,
      '../../components/Button': 'EditorButton',
      './DislikeEditModal': modal,
      '@/core/dislikeList': core,
      '@/store/dislikeList': store,
    }).default
    let tree
    await act(async() => { tree = create(React.createElement(Editor)) })
    t.after(() => act(async() => { tree.unmount() }))
    return {
      open: async() => {
        await act(async() => { tree.root.findByType('EditorButton').props.onPress() })
        while (frames.length) {
          await act(async() => { frames.shift()() })
        }
      },
      input: () => tree.root.findByType('Input').props.value,
      type: value => act(async() => { tree.root.findByType('Input').props.onChangeText(value) }),
      choose: label => act(async() => {
        const button = tree.root.findAllByType('DialogButton').find(node => node.props.children.props.children === label)
        assert(button, 'Missing dialog choice ' + label)
        button.props.onPress()
        await flushEvents()
      }),
      count: () => tree.root.findAllByType('Text').find(node =>
        node.props.children.startsWith('setting__other_dislike_list_label'),
      ).props.children,
    }
  }

  return { load, core, data, notices, writes, mountEditor, restore: async() => core.setDislikeInfo(await core.getDislikeInfo()) }
}

test('maintenance editor saves, revises, removes and restores normalized dislike rules', async t => {
  const storage = new Map()
  const { core, mountEditor, notices, writes, data } = fixture(storage)
  const editor = await mountEditor(t)
  await editor.open()
  assert.equal(editor.input(), '')
  await editor.type('Never saved')
  await editor.choose('cancel')
  assert.deepEqual(writes, [])

  await editor.open()
  assert.equal(editor.input(), '')
  await editor.type('  Song Only \r\n@Artist Only\r\nDuet@Lead\r\nAT#Night@Lead\r\nsong only  ')
  await editor.choose('confirm')
  const savedRules = 'song only\n@artist only\nduet@lead\nat#night@lead'
  assert.equal(await data.getDislikeListRules(), savedRules)
  assert.equal(editor.count(), 'setting__other_dislike_list_label 4')
  assert.deepEqual(notices, ['setting__other_dislike_list_saved_tip'])
  assert.equal(core.hasDislike({ name: ' SONG ONLY ', singer: 'Guest' }), true)
  assert.equal(core.hasDislike({ name: 'Song only extended', singer: 'Guest' }), false)
  assert.equal(core.hasDislike({ name: 'Other', singer: 'ARTIST ONLY' }), true)
  assert.equal(core.hasDislike({ name: 'Duet', singer: 'Other' }), false)
  assert.equal(core.hasDislike({ progress: 100, metadata: { musicInfo: { name: 'Duet', singer: 'Lead' } } }), true)
  assert.equal(core.hasDislike({ name: 'At@Night', singer: 'Lead' }), true)
  assert.equal(core.hasDislike(null), false)

  await editor.open()
  assert.equal(editor.input(), savedRules + '\n')
  await editor.choose('confirm')
  assert.equal(writes.length, 1)
  assert.equal(notices.length, 1)
  await editor.open()
  await editor.type('Song Revised\nDuet@New Lead')
  await editor.choose('confirm')
  assert.equal(editor.count(), 'setting__other_dislike_list_label 2')
  const restarted = fixture(storage)
  await restarted.restore()
  assert.equal(restarted.core.hasDislike({ name: 'Song Only' }), false)
  assert.equal(restarted.core.hasDislike({ singer: 'Artist Only' }), false)
  assert.equal(restarted.core.hasDislike({ name: 'Song Revised' }), true)
  assert.equal(restarted.core.hasDislike({ name: 'Duet', singer: 'Lead' }), false)
  assert.equal(restarted.core.hasDislike({ name: 'Duet', singer: 'New Lead' }), true)

  await editor.open()
  await editor.type('')
  await editor.choose('confirm')
  assert.equal(await data.getDislikeListRules(), '')
  assert.equal(editor.count(), 'setting__other_dislike_list_label 0')
  assert.equal(core.hasDislike({ name: 'Duet', singer: 'New Lead' }), false)
})

test('online dislike action respects confirmation and advances when the current track becomes disliked', async() => {
  const storage = new Map()
  const { load, core, data, notices, writes } = fixture(storage)
  const current = { name: 'Current@Live', singer: 'Lead@Band' }
  const other = { name: 'Another@Live' }
  const skips = []
  let confirmed = false
  const prompts = []
  const { handleDislikeMusic } = load('components/OnlineList/listAction.ts', {
    '@/config/constant': {},
    '@/core/list': {},
    '@/core/player/player': { playNext: forced => skips.push(forced) },
    '@/core/player/tempPlayList': {},
    '@/store/setting/state': {},
    '@/utils/listManage': {},
    '@/utils/tools': {
      confirmDialog: async({ message }) => {
        prompts.push(message)
        return confirmed
      },
      toast: message => notices.push(message),
    },
    '@/core/dislikeList': core,
    '@/store/player/state': { playMusicInfo: { musicInfo: current } },
    '@/utils/musicSdk': {},
    '@/utils': {},
    '@/utils/data': data,
  })
  await handleDislikeMusic(current)
  assert.deepEqual(writes, [])
  assert.deepEqual(notices, [])
  assert.deepEqual(skips, [])

  confirmed = true
  await handleDislikeMusic(other)
  await handleDislikeMusic({ name: ' ANOTHER@LIVE ' })
  assert.equal(await data.getDislikeListRules(), 'another#live')
  assert.equal(core.hasDislike({ name: 'Another@Live', singer: 'Guest' }), true)
  assert.equal(core.hasDislike({ name: 'Another', singer: 'Live' }), false)
  assert.deepEqual(skips, [])

  await handleDislikeMusic(current)
  assert.equal(await data.getDislikeListRules(), 'another#live\ncurrent#live@lead#band')
  assert.equal(core.hasDislike(current), true)
  assert.equal(core.hasDislike({ ...current, singer: 'Guest' }), false)
  assert.deepEqual(skips, [true])
  assert.deepEqual(prompts, [
    'lists_dislike_music_singer_tip',
    'lists_dislike_music_tip',
    'lists_dislike_music_tip',
    'lists_dislike_music_singer_tip',
  ])
  assert.deepEqual(notices, Array(3).fill('lists_dislike_music_add_tip'))

  await core.addDislikeInfo([{ singer: 'Other@Band' }])
  const restarted = fixture(storage)
  await restarted.restore()
  assert.equal(restarted.core.hasDislike(current), true)
  assert.equal(restarted.core.hasDislike({ name: 'Solo', singer: 'Other@Band' }), true)
  assert.equal(restarted.core.hasDislike({ name: 'Solo', singer: 'Other' }), false)
  await restarted.core.overwirteDislikeInfo('another#live\n@other#band')
  assert.equal(restarted.core.hasDislike(current), false)
  assert.equal(restarted.core.hasDislike({ name: 'Solo', singer: 'Other@Band' }), true)
  await restarted.core.clearDislikeInfo()
  assert.equal(await restarted.data.getDislikeListRules(), '')
  assert.equal(restarted.core.hasDislike({ name: 'Solo', singer: 'Other@Band' }), false)
})
