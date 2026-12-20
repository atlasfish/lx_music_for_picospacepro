// node xr/tests/settings-check.cjs
// Uses the existing xr/build/panel-tests React renderer and in-memory services.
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
const src = path.resolve(__dirname, '../../src')
const settingsDir = 'screens/Home/Views/Setting/settings/'
const identity = value => value
const noop = () => {}

function fixture() {
  const frames = []
  const native = { NativeModules: {}, StyleSheet: { create: identity }, View: 'View', ScrollView: 'ScrollView' }
  const mocks = {
    react: React,
    'react/jsx-runtime': deps('react/jsx-runtime'),
    'react-native': native,
    '../../components/Button': 'Button',
    '../../components/CheckBoxItem': 'CheckBox',
    '@/components/common/Text': 'Text',
    '@/lang': { useI18n: () => identity },
  }
  const load = (file, extra = {}) => {
    const filename = path.join(src, file)
    const { outputText } = ts.transpileModule(readFileSync(filename, 'utf8'), {
      fileName: filename,
      compilerOptions: {
        module: ts.ModuleKind.CommonJS,
        target: ts.ScriptTarget.ES2021,
        jsx: ts.JsxEmit.ReactJSX,
        esModuleInterop: true,
      },
    })
    const imports = { ...mocks, ...extra }
    const exports = {}
    const run = compileFunction(outputText, ['exports', 'require', 'global', 'requestAnimationFrame', 'console'], { filename })
    run(exports, name => {
      assert(Object.hasOwn(imports, name), 'Unexpected dependency ' + name)
      return imports[name]
    }, { lx: { fontSize: 1 } }, callback => frames.push(callback), { log: noop })
    return exports
  }
  const mount = async(t, Component) => {
    let tree
    await act(async() => { tree = create(React.createElement(Component)) })
    t.after(() => act(async() => { tree.unmount() }))
    return {
      one: type => tree.root.findByType(type).props,
      all: type => tree.root.findAllByType(type).map(node => node.props),
    }
  }
  return { load, mount, native, frames }
}

test('desktop lyrics handle a declined overlay prompt and a successful enable after granting permission', async(t) => {
  const { load, mount, frames, native } = fixture()
  const calls = []
  const settings = {
    'desktopLyric.enable': false,
    'desktopLyric.isLock': true,
    'desktopLyric.isSingleLine': true,
    'desktopLyric.showToggleAnima': false,
    'desktopLyric.width': 480,
    'desktopLyric.maxLineNum': 2,
    'desktopLyric.style.fontSize': 280,
    'desktopLyric.style.opacity': 65,
    'desktopLyric.style.lyricUnplayColor': '#111111',
    'desktopLyric.style.lyricPlayedColor': '#eeeeee',
    'desktopLyric.style.lyricShadowColor': '#222222',
    'desktopLyric.position.x': 35,
    'desktopLyric.position.y': 60,
    'desktopLyric.textPosition.x': 'left',
    'desktopLyric.textPosition.y': 'bottom',
    'playDetail.horizontal.style.lrcFontSize': 310,
    'playDetail.style.align': 'center',
  }
  let hasPermission = false
  native.NativeModules.LyricModule = {
    checkOverlayPermission() {
      calls.push(['permission'])
      if (!hasPermission) throw Error('Overlay denied')
    },
    openOverlayPermissionActivity: () => calls.push(['open system settings']),
    showDesktopLyric: config => calls.push(['show', config]),
    hideDesktopLyric: () => calls.push(['hide']),
    setLyric: (...lyrics) => calls.push(['lyrics', ...lyrics]),
    toggleLock: value => calls.push(['lock', value]),
  }
  const desktopLyric = load('core/desktopLyric.ts', {
    '@/utils/nativeModules/lyricDesktop': load('utils/nativeModules/lyricDesktop.ts'),
    '@/store/setting/state': { setting: settings },
    '@/store/player/state': { musicInfo: { lrc: '[00:01]Fixture' }, isPlay: false },
    '@/utils/simplify-chinese-main': {},
    '@/plugins/player': {},
  })
  const tools = { createStyle: identity, toast: text => calls.push(['toast', text]) }
  const deps = {
    '@/utils/tools': tools,
    '@/core/desktopLyric': desktopLyric,
    '@/core/common': { updateSetting: patch => Object.assign(settings, patch) },
    '@/store/setting/hook': { useSettingValue: key => settings[key] },
  }
  const ConfirmAlert = load('components/common/ConfirmAlert.tsx', {
    '@/utils/tools': tools,
    '@/lang/index': { useI18n: () => identity },
    '@/store/theme/hook': { useTheme: () => ({}) },
    '@/xr/platform': { isSpatial: true },
    './Button': 'Button',
    './Text': 'Text',
    './Dialog': React.forwardRef(({ children }, ref) => {
      const [visible, setVisible] = React.useState(false)
      React.useImperativeHandle(ref, () => ({ setVisible }))
      return visible ? React.createElement('Dialog', null, children) : null
    }),
  }).default
  const Enable = load('components/DesktopLyricEnable.tsx', {
    ...deps,
    '@/components/common/ConfirmAlert': ConfirmAlert,
  }).default
  const Visibility = load(settingsDir + 'LyricDesktop/IsShowLyric.tsx', {
    ...deps,
    '@/components/DesktopLyricEnable': Enable,
    '@/store/theme/hook': { useTheme: () => ({}) },
  }).default
  const visibility = await mount(t, Visibility)
  const toggle = enabled => act(async() => { visibility.one('CheckBox').onChange(enabled) })
  const choose = name => act(async() => {
    const button = visibility.all('Button').find(node => node.children.props.children === name)
    assert(button, 'Missing permission choice ' + name)
    button.onPress()
  })
  await toggle(true)
  await act(async() => { frames.shift()() })
  assert(visibility.all('Text').some(node => node.children === 'setting_lyric_desktop_permission_tip'))
  await choose('disagree')
  assert.equal(visibility.all('Dialog').length, 0)
  assert.equal(settings['desktopLyric.enable'], false)
  assert.deepEqual(calls, [['permission'], ['toast', 'disagree_tip']])

  await toggle(true)
  await choose('agree_go')
  assert.equal(visibility.all('Dialog').length, 0)
  assert.deepEqual(calls.slice(-2), [['permission'], ['open system settings']])
  hasPermission = true
  await toggle(true)
  assert.equal(settings['desktopLyric.enable'], true)
  assert.deepEqual(calls.slice(-3), [
    ['permission'],
    ['show', {
      isLock: true, isSingleLine: true, isShowToggleAnima: false,
      width: 480, maxLineNum: 2, textSize: 28, alpha: 0.65,
      unplayColor: '#111111', playedColor: '#eeeeee', shadowColor: '#222222',
      lyricViewX: 35, lyricViewY: 60, textX: 'LEFT', textY: 'BOTTOM',
    }],
    ['lyrics', '[00:01]Fixture', '', ''],
  ])

  const Lock = load(settingsDir + 'LyricDesktop/IsLockLyric.tsx', deps).default
  const lock = await mount(t, Lock)
  assert.equal(lock.one('CheckBox').check, true)
  await act(async() => { lock.one('CheckBox').onChange(false) })
  assert.equal(settings['desktopLyric.isLock'], false)
  await toggle(false)
  assert.equal(settings['desktopLyric.enable'], false)
  assert.deepEqual(calls.slice(-2), [['lock', false], ['hide']])
  assert.equal(settings['playDetail.horizontal.style.lrcFontSize'], 310)
  assert.equal(settings['playDetail.style.align'], 'center')
})

test('maintenance cancels or confirms resource cleanup and clears metadata by category', async(t) => {
  const { load, mount } = fixture()
  const records = new Map([
    ['url:track', 'cached URL'], ['source:track', 'matched track'], ['lyric:track', 'cached lyric'],
    ['list:favorites', ['track']], ['dislike', 'ignored keyword'],
  ])
  const data = load('utils/data.ts', {
    '@/plugins/storage': {
      getAllKeys: async() => [...records.keys()],
      removeDataMultiple: async(keys) => { for (const key of keys) records.delete(key) },
    },
    '@/config/constant': { storageDataPrefix: { musicUrl: 'url:', musicOtherSource: 'source:', lyric: 'lyric:' } },
    './common': { throttle: identity },
  })
  const calls = []
  const bytes = { app: 12, player: 23 }
  let allowCleanup = false
  const shared = {
    '../../components/SubTitle': load('screens/Home/Views/Setting/components/SubTitle.tsx', {
      '@/utils/tools': { createStyle: identity },
      '@/xr/platform': { isSpatial: true },
    }).default,
    '@/utils/data': data,
    '@/utils/tools': {
      toast: text => calls.push(text),
      confirmDialog: async({ message }) => { calls.push(message); return allowCleanup },
      resetNotificationPermissionCheck: async() => calls.push('reset notifications'),
      resetIgnoringBatteryOptimizationCheck: async() => calls.push('reset battery optimization'),
    },
  }
  const Resource = load(settingsDir + 'Other/ResourceCache.tsx', {
    ...shared,
    '@/utils/nativeModules/cache': {
      getAppCacheSize: async() => bytes.app,
      clearAppCache: async() => { bytes.app = 0 },
    },
    '@/plugins/player/utils': {
      getCacheSize: async() => bytes.player,
      clearCache: async() => { bytes.player = 0 },
    },
    '@/utils': { sizeFormate: size => `${size} B` },
  }).default
  const resource = await mount(t, Resource)
  const cleanResources = () => act(async() => { resource.one('Button').onPress() })
  const resourceText = () => resource.all('Text').map(node => node.children)
  assert.deepEqual(resourceText(), ['setting__other_resource_cache', 'setting_other_cache_size35 B'])
  await cleanResources()
  assert.deepEqual(calls, ['confirm_tip'])
  assert.deepEqual(bytes, { app: 12, player: 23 })
  assert.equal(records.has('url:track'), true)

  allowCleanup = true
  await cleanResources()
  assert.deepEqual(bytes, { app: 0, player: 0 })
  assert.deepEqual(resourceText(), ['setting__other_resource_cache', 'setting_other_cache_size0 B'])
  assert.equal(resource.one('Button').disabled, false)
  assert.deepEqual(calls.slice(1), [
    'confirm_tip', 'reset notifications', 'reset battery optimization', 'setting_other_cache_clear_success_tip',
  ])
  assert.deepEqual([...records.keys()], ['source:track', 'lyric:track', 'list:favorites', 'dislike'])

  const Meta = load(settingsDir + 'Other/MetaCache.tsx', shared).default
  const meta = await mount(t, Meta)
  const clean = label => act(async() => { meta.all('Button').find(button => button.children === label).onPress() })
  const counts = () => meta.all('Text').map(node => node.children)
  assert.deepEqual(counts(), ['setting__other_meta_cache', 'setting__other_other_source_label1', 'setting__other_lyric_raw_label1'])
  await clean('setting__other_other_source_clear_btn')
  assert.deepEqual(counts(), ['setting__other_meta_cache', 'setting__other_other_source_label0', 'setting__other_lyric_raw_label1'])
  await clean('setting__other_lyric_raw_clear_btn')
  assert.deepEqual(counts(), ['setting__other_meta_cache', 'setting__other_other_source_label0', 'setting__other_lyric_raw_label0'])
  assert.deepEqual([...records.entries()], [['list:favorites', ['track']], ['dislike', 'ignored keyword']])
})
