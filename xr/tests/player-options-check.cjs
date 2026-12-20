// Uses the same isolated renderer as panel-check.cjs. No native player or device.
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { createRequire } = require('node:module')
const { readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const ts = require('typescript')
const deps = createRequire(resolve(__dirname, '../build/panel-tests/package.json'))
const React = deps('react')
const { act, create } = deps('react-test-renderer')
const h = React.createElement
const folder = 'screens/PlayDetail/components/SettingPopup/settings/'
const theme = { 'c-primary': '#934516', 'c-250': '#575E65', 'c-primary-font': '#934516' }
const settings = { 'player.volume': 0.29, 'player.playbackRate': 1.15,
  'playDetail.horizontal.style.lrcFontSize': 220, 'playDetail.vertical.style.lrcFontSize': 210 }
const calls = []
const record = event => async value => { calls.push([event, value]) }
const mocks = {
  react: React, 'react/jsx-runtime': deps('react/jsx-runtime'),
  'react-native': { View: 'View', Pressable: 'Pressable', StyleSheet: { create: s => s, hairlineWidth: 1 } },
  '@react-native-community/slider': 'Slider',
  '@/xr/platform': { isSpatial: true }, '@/store/theme/hook': { useTheme: () => theme },
  '@/components/common/Text': 'Text', '@/components/common/Slider': 'PhoneSlider',
  '@/components/common/ButtonPrimary': 'PhoneButton', '@/components/common/CheckBox': 'CheckBox',
  '@/components/common/Icon': { Icon: 'Icon' }, '@/lang': { useI18n: () => key => key },
  '@/store/setting/hook': { useSettingValue: key => settings[key] },
  '@/store/setting/state': { setting: settings }, '@/store/player/state': {},
  '@/core/common': { updateSetting: patch => Object.assign(settings, patch) },
  '@/plugins/player': { setVolume: record('volume'), setPlaybackRate: record('rate'), updateMetaData: record('metadata') },
  '@/core/lyric': { setPlaybackRate: record('lyricRate') }, './style': {},
  '@/utils/tools': { createStyle: s => s },
}
function load(file) {
  const source = readFileSync(resolve(__dirname, '../../src', file + '.tsx'), 'utf8')
  const js = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020, jsx: ts.JsxEmit.ReactJSX, esModuleInterop: true },
  }).outputText
  const exports = {}
  new Function('exports', 'require', js)(exports, name => {
    assert.ok(Object.hasOwn(mocks, name), 'Unexpected dependency ' + name)
    return mocks[name]
  })
  return exports
}
mocks['@/xr/Panel'] = load('xr/Panel')
mocks['./SpatialSlider'] = load(folder + 'SpatialSlider')
mocks['@/screens/Home/Views/Setting/components/CheckBoxItem'] = load('screens/Home/Views/Setting/components/CheckBoxItem')

test('XR timer shows the app-exit title and only starts for complete minutes', () => {
  const events = []
  const frames = []
  const timerStatus = { time: -1, isPlayedStop: false }
  const confirm = React.forwardRef(({ children, ...props }, ref) => {
    React.useImperativeHandle(ref, () => ({ setVisible: visible => events.push(['visible', visible]) }))
    return h('ConfirmAlert', props, children)
  })
  const timerMocks = {
    '@/components/common/ConfirmAlert': confirm,
    '@/components/common/Input': 'Input',
    './common/CheckBox': 'CheckBox',
    '@/utils/tools': { ...mocks['@/utils/tools'], toast: message => events.push(['toast', message]) },
    '@/core/player/timeoutExit': {
      cancelTimeoutExit: () => events.push(['cancel pending exit']),
      stopTimeoutExit: () => events.push(['stop']),
      startTimeoutExit: seconds => {
        timerStatus.time = seconds
        events.push(['start', seconds])
      },
      getTimeoutExitTime: () => timerStatus.time,
      useTimeoutExitTimeInfo: () => timerStatus,
    },
  }
  const oldMocks = Object.fromEntries(Object.keys(timerMocks).map(key => [key, mocks[key]]))
  const oldRequestAnimationFrame = global.requestAnimationFrame
  const oldTimeoutExit = settings['player.timeoutExit']
  let tree
  try {
    Object.assign(mocks, timerMocks)
    global.requestAnimationFrame = callback => frames.push(callback)
    const Modal = load('components/TimeoutExitEditModal').default
    const ref = React.createRef()
    const props = { ref, spatial: true, timeInfo: { active: false, isPlayedStop: false } }
    act(() => { tree = create(h(Modal, props)) })
    act(() => { ref.current.show() })
    while (frames.length) act(() => { frames.shift()() })
    const dialog = () => tree.root.findByType('ConfirmAlert').props
    const bodyText = () => tree.root.findAllByType('Text').map(node => node.props.children)
    const submit = value => {
      act(() => { tree.root.findByType('Input').props.onChangeText(value) })
      dialog().onConfirm()
    }
    assert.equal(dialog().title, 'xr_timeout_exit_title')
    assert.ok(!bodyText().includes('timeout_exit_tip_off'))
    assert.equal(tree.root.findByType('CheckBox').props.label, 'xr_timeout_exit_label_isPlayed')
    for (const invalid of ['0', '-5', 'abc1', '1.5', '1e2', '5 min']) {
      events.length = 0
      submit(invalid)
      assert.deepEqual(events, [['toast', 'input_error']], invalid)
      assert.equal(settings['player.timeoutExit'], oldTimeoutExit)
    }
    events.length = 0
    submit('1441')
    assert.deepEqual(events, [['toast', 'timeout_exit_tip_max']])
    for (const [input, minutes] of [[' 1 ', 1], ['1440', 1440]]) {
      events.length = 0
      submit(input)
      assert.deepEqual(events, [
        ['cancel pending exit'], ['start', minutes * 60],
        ['toast', 'xr_timeout_exit_tip_on'], ['visible', false],
      ])
      assert.equal(settings['player.timeoutExit'], String(minutes))
    }
    act(() => { tree.update(h(Modal, props)) })
    assert.ok(bodyText().includes('xr_timeout_exit_tip_on'))
    timerStatus.time = -1
    timerStatus.isPlayedStop = true
    act(() => { tree.update(h(Modal, props)) })
    assert.ok(bodyText().includes('timeout_exit_btn_wait_tip'))
  } finally {
    if (tree) act(() => { tree.unmount() })
    if (oldRequestAnimationFrame === undefined) delete global.requestAnimationFrame
    else global.requestAnimationFrame = oldRequestAnimationFrame
    if (oldTimeoutExit === undefined) delete settings['player.timeoutExit']
    else settings['player.timeoutExit'] = oldTimeoutExit
    for (const [key, value] of Object.entries(oldMocks)) {
      if (value === undefined) delete mocks[key]
      else mocks[key] = value
    }
  }
})

function mount(name, props = {}) {
  const Component = load(folder + name).default
  let tree
  act(() => { tree = create(h(Component, props)) })
  return {
    refresh: () => act(() => { tree.update(h(Component, props)) }),
    slider: () => tree.root.findByType('Slider').props,
    button: label => tree.root.findAllByType('Pressable').find(p => p.props.accessibilityLabel === label).props,
  }
}

test('spatial volume uses 60dp slider, clear track colors, 56dp step buttons and rounded percent', () => {
  const row = mount('SettingVolume')
  assert.equal(row.slider().style.height, 60)
  assert.notEqual(row.slider().minimumTrackTintColor, row.slider().maximumTrackTintColor)
  assert.equal(row.slider().accessibilityValue.text, '29%')
  const plus = row.button('+')
  assert.equal(plus.style({ pressed: false })[0].minHeight, 56)
  act(() => { plus.onPress() })
  assert.equal(settings['player.volume'], 0.30)
  assert.deepEqual(calls.at(-1), ['volume', 0.30])
  act(() => { row.slider().onSlidingStart(30); row.slider().onValueChange(87) })
  assert.equal(row.slider().accessibilityValue.text, '87%')
  assert.equal(settings['player.volume'], 0.30)
  act(() => { row.slider().onSlidingComplete(100) })
  row.refresh()
  assert.equal(row.button('+').disabled, true)
})

test('rate respects minimum, synchronizes lyric rate and resets to normal speed', async () => {
  const row = mount('SettingPlaybackRate')
  assert.equal(row.slider().value, 115)
  act(() => { row.slider().onValueChange(0); row.slider().onSlidingComplete(0) })
  assert.equal(settings['player.playbackRate'], 0.6)
  assert.ok(calls.some(([key, value]) => key === 'lyricRate' && value === 0.6))
  row.refresh()
  assert.equal(row.button('−').disabled, true)
  await act(async () => { row.button('play_detail_setting_playback_rate_reset').onPress() })
  row.refresh()
  assert.equal(row.slider().accessibilityValue.text, '1.00×')
  assert.equal(row.button('play_detail_setting_playback_rate_reset').disabled, true)
  assert.ok(calls.some(([key, value]) => key === 'lyricRate' && value === 1))
})

test('font sizes stay orientation-specific, lyric drag switch and alignment persist', () => {
  const horizontal = mount('SettingLrcFontSize', { direction: 'horizontal' })
  const vertical = mount('SettingLrcFontSize', { direction: 'vertical' })
  act(() => { horizontal.button('+').onPress(); vertical.button('−').onPress() })
  assert.equal(settings['playDetail.horizontal.style.lrcFontSize'], 222)
  assert.equal(settings['playDetail.vertical.style.lrcFontSize'], 208)
  const toggle = mount('SettingLyricProgress').button('play_detail_setting_show_lyric_progress_setting')
  assert.equal(toggle.accessibilityRole, 'switch')
  act(() => { toggle.onPress() })
  assert.equal(settings['playDetail.isShowLyricProgressSetting'], true)
  const alignment = create(h(load(folder + 'SettingLrcAlign').default))
  act(() => { alignment.root.findByProps({ label: 'play_detail_setting_lrc_align_right' }).props.onChange() })
  assert.equal(settings['playDetail.style.align'], 'right')
})
