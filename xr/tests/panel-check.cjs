// From the repo root, install only the test renderer in the ignored build tree:
// npm install --ignore-scripts --no-save --prefix xr/build/panel-tests react@18.2.0 react-test-renderer@18.2.0
// node --test xr/tests/panel-check.cjs
// These tests mount real TSX components with in-memory services. They do not
// access the network, start Android, import a user script or modify a library.
const assert = require('node:assert/strict')
const { test } = require('node:test')
const { createRequire } = require('node:module')
const path = require('node:path')
const fs = require('node:fs')
const ts = require('typescript')
const src = path.resolve(__dirname, '../../src')
const deps = createRequire(path.resolve(__dirname, '../build/panel-tests/package.json'))
const React = deps('react')
const { create, act } = deps('react-test-renderer')
const h = React.createElement
const wait = ms => new Promise(resolve => setTimeout(resolve, ms))
const translate = key => key
const noop = () => {}
const id = value => value
global.i18n = { t: translate }
global.requestAnimationFrame = fn => fn()

// Only application components are compiled. External interfaces are stubbed
// explicitly so a new native dependency cannot implicitly escape the fixture.
function fixture(extra = {}) {
  const calls = []
  const room = { sheet: flag => calls.push(['sheet', flag]), message: text => calls.push(['message', text]) }
  const settings = { 'common.sourceNameType': 'real' }
  const listeners = new Map()
  const events = {
    addListener(key, handler) {
      if (!listeners.has(key)) listeners.set(key, new Set())
      const group = listeners.get(key)
      group.add(handler)
      return { remove: () => group.delete(handler) }
    },
    emit(key, message) { for (const handler of [...(listeners.get(key) || [])]) handler(message) },
  }
  const theme = { isDark: true, 'c-primary': '#fdb', 'c-font': '#fff' }
  const mocks = {
    react: React,
    'react/jsx-runtime': deps('react/jsx-runtime'),
    'react-native': {
      NativeModules: { LXRoom: room },
      StyleSheet: { create: id, absoluteFill: {}, absoluteFillObject: {}, hairlineWidth: 1 },
      DeviceEventEmitter: events,
      BackHandler: { addEventListener: events.addListener },
      ...Object.fromEntries(['View', 'ScrollView', 'Pressable', 'TextInput', 'TouchableWithoutFeedback', 'TouchableHighlight', 'TouchableOpacity', 'RefreshControl', 'Modal'].map(name => [name, name])),
      Animated: { Value: class {}, View: 'AnimatedView', timing: () => assert.fail('Unexpected XR animation') },
      FlatList: React.forwardRef(({ data, renderItem, keyExtractor, ...props }, ref) => h('Grid', { ...props, ref }, data.map((item, index) =>
        React.cloneElement(renderItem({ item, index }), { key: keyExtractor(item, index) })))),
    },
    '@/store/theme/hook': { useTheme: () => theme },
    '@/store/setting/hook': { useSettingValue: key => settings[key] },
    '@/store/common/hook': { useStatusbarHeight: () => 0 },
    '@/store/common/state': { componentIds: { home: 'home' } },
    '@/screens/Home/Views/Setting/settings/Search': 'Preferences',
    '@/config/constant': { NAV_SHEAR_NATIVE_IDS: { songlistDetail_pic: 'cover' } },
    '@/lang': { useI18n: () => translate },
    '@/lang/index': { useI18n: () => translate },
    '@/utils/hooks': { useKeyboard: () => ({ keyboardShown: false }), useWindowSize: () => ({ width: 1280, height: 522 }) },
    '@/utils/hooks/useBackHandler': { useBackHandler: noop },
    '@/utils/tools': { createStyle: id },
    '@/utils/pixelRatio': { scaleSizeH: id, scaleSizeW: id },
    '@/components/common/Text': 'Text',
    '@/components/common/Image': 'Image',
    '@/components/common/Icon': { Icon: 'Icon' },
    '@/components/OnlineList': React.forwardRef((props, ref) => {
      const [list, setList] = React.useState([])
      const [status, setStatus] = React.useState('idle')
      React.useImperativeHandle(ref, () => ({ setList, setStatus, enterSelection: noop }))
      return h('Tracks', { ...props, list, status })
    }),
    '@/xr/audition': { room },
    '@/navigation': { navigations: { pushSonglistDetailScreen: (owner, info) => calls.push(['open', owner, info]) } },
    ...extra,
  }
  const cache = new Map()
  function load(name, dir = src) {
    const key = name.startsWith('.') ? '@/' + path.relative(src, path.resolve(dir, name)).replaceAll('\\', '/') : name
    if (mocks[key] !== undefined) return mocks[key]
    if (cache.has(key)) return cache.get(key)
    assert(key.startsWith('@/'), 'Unexpected dependency ' + key)
    const base = path.resolve(src, key.slice(2))
    const file = ['.tsx', '.ts', '/index.tsx', '/index.ts'].map(ext => base + ext).find(f => fs.existsSync(f))
    assert(file, 'Cannot resolve ' + key)
    const code = ts.transpileModule(fs.readFileSync(file, 'utf8'), {
      fileName: file,
      compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, target: ts.ScriptTarget.ES2021, esModuleInterop: true },
    }).outputText
    const exports = {}
    cache.set(key, exports)
    const run = require('node:vm').compileFunction(code, ['exports', 'require'], { filename: file })
    run(exports, request => load(request, path.dirname(file)))
    return exports
  }
  let tree
  async function render(node) {
    await act(async() => {
      if (tree) tree.update(node)
      else tree = create(node, { createNodeMock: () => ({ blur: noop, focus: noop, scrollTo: noop }) })
    })
  }
  const find = type => tree.root.findAllByType(type)
  const one = type => tree.root.findByType(type).props
  const button = label => find('Pressable').find(node => node.props.accessibilityLabel === label)?.props
  const press = async label => {
    const action = button(label)
    assert(action && !action.disabled, 'Missing or disabled action ' + label)
    await act(async() => { action.onPress() })
  }
  const unmount = async() => { await act(async() => { tree.unmount() }) }
  return { load, render, button, press, find, one, unmount, theme, calls, events, settings }
}

test('XR About shows localized upstream information and opens each credited source', async() => {
  const localeFiles = ['en-us', 'zh-cn', 'zh-tw']
  const polyHavenSlugs = [
    'the_sky_is_on_fire',
    'kloofendal_48d_partly_cloudy_puresky',
    'poly_wool_herringbone',
    'white_maple_veneer',
  ]
  for (const locale of localeFiles) {
    const strings = require(path.join(src, 'lang', locale + '.json'))
    const opened = []
    let agreementOpens = 0
    const ui = fixture({
      '@/xr/audition': { room: { version: '0.4' } },
      '@/screens/Home/Views/Setting/components/Section': 'Section',
      '@/core/common': { showPactModal: () => { agreementOpens++ } },
      '@/utils/tools': { createStyle: id, openUrl: url => { opened.push(url) } },
      '@/lang': { useI18n: () => (key, params = {}) => {
        assert(strings[key], 'Missing ' + locale + ' translation for ' + key)
        return strings[key].replace(/\{(\w+)\}/g, (_, name) => params[name])
      } },
    })
    const About = ui.load('@/screens/Home/Views/Setting/settings/About').default
    await ui.render(h(About))
    const text = ui.find('Text').map(node => node.props.children)
    assert(text.includes(strings.xr_about_upstream_author))
    assert(text.includes(strings.xr_about_upstream_signature))
    assert(text.includes(strings.xr_credits_audition))
    assert(!text.includes('本软件完全免费，代码已开源。开源地址：'))
    assert(text.some(value => typeof value === 'string' && value.includes('GRIP420')))
    assert(text.some(value => typeof value === 'string' && value.includes('own.guest')))

    const entries = ui.find('Pressable').filter(node => node.props.accessibilityRole === 'link')
    assert.equal(entries.length, polyHavenSlugs.length)
    for (const [index, key] of ['sunset', 'blue', 'seat', 'maple'].entries()) {
      const entry = entries[index]
      assert(entry.findAllByType('Text').some(node => node.props.children === strings['xr_credits_' + key]))
      assert(entry.props.style({ pressed: false })[0].minHeight >= 56)
      await act(async() => { entry.props.onPress() })
    }
    await ui.press('Poly Haven · CC0 1.0')
    await ui.press('CC BY 4.0')
    await ui.press(strings.xr_about_project)
    await ui.press(strings.xr_about_issue)
    await ui.press(strings.xr_about_pact)
    await ui.press(strings.xr_about_pact_online)
    assert.equal(agreementOpens, 1)
    assert.deepEqual(opened, [
      ...polyHavenSlugs.map(slug => 'https://polyhaven.com/a/' + slug),
      'https://polyhaven.com/license',
      'https://creativecommons.org/licenses/by/4.0/',
      'https://github.com/atlasfish/lx_music_for_picospacepro',
      'https://github.com/atlasfish/lx_music_for_picospacepro/issues',
      'https://github.com/lyswhut/lx-music-mobile#%E9%A1%B9%E7%9B%AE%E5%8D%8F%E8%AE%AE',
    ])
    await ui.unmount()
  }
})

test('spatial sheets survive rerenders and close one layer per Back action', async() => {
  const ui = fixture()
  const { SheetHost } = ui.load('@/xr/SheetHost')
  const Dialog = ui.load('@/components/common/Dialog').default
  const parent = React.createRef()
  const child = React.createRef()
  const body = text => h(SheetHost, null, h(Dialog, { ref: parent, title: 'Parent' },
    h('Text', null, text), h(Dialog, { ref: child, title: 'Nested' }, h('Text', null, 'Child'))))
  await ui.render(body('before'))
  await act(async() => { parent.current.setVisible(true) })
  const layers = () => ui.find('View').filter(v => v.props.accessibilityViewIsModal != null)
  const topLayer = () => {
    const top = layers().at(-1).props
    assert.equal(top.accessibilityViewIsModal, true)
    assert.equal(top.pointerEvents, 'auto')
    assert.equal(top.accessibilityElementsHidden, false)
    assert.equal(top.importantForAccessibility, 'auto')
    assert.notEqual(top.style.opacity, 0)
  }
  topLayer()
  await act(async() => { child.current.setVisible(true) })
  await ui.render(body('after'))
  assert.equal(layers().length, 2)
  topLayer()
  const covered = layers()[0].props
  assert.equal(covered.style.opacity, 0)
  assert.equal(covered.pointerEvents, 'none')
  assert.equal(covered.accessibilityViewIsModal, false)
  assert.equal(covered.accessibilityElementsHidden, true)
  assert.equal(covered.importantForAccessibility, 'no-hide-descendants')
  assert.equal(ui.find('Modal').length, 0)
  assert.equal(ui.find('TouchableWithoutFeedback').length, 2)
  assert(ui.find('Text').some(n => n.props.children === 'after'))
  const back = () => act(async() => { ui.events.emit('LXRoomCommand', { action: 'dismissSheet' }) })
  await back()
  assert.equal(layers().length, 1)
  topLayer()
  assert(ui.find('Text').some(n => n.props.children === 'after'))
  assert.equal(ui.find('TouchableWithoutFeedback').length, 1)
  assert(ui.find('Text').some(n => n.props.children === 'Parent'))
  await back()
  assert.equal(layers().length, 0)
  assert.deepEqual(ui.calls, [['sheet', true], ['sheet', false]])
  await ui.unmount()
})

test('notice requires a deliberate choice and falls back only on display failure', async() => {
  let latest
  const Navigation = {
    showOverlay: async({ component }) => { latest = component.id },
    dismissOverlay: async() => {},
  }
  const ui = fixture({ 'react-native-navigation': { Navigation } })
  const { showNotice, getNotice } = ui.load('@/xr/notice')
  const Notice = ui.load('@/navigation/components/NoticeModal').default
  const pending = showNotice({ title: 'Title', message: 'Body', confirm: 'OK', cancel: 'Cancel', bgClose: false })
  await ui.render(h(Notice, { componentId: latest }))
  await ui.press('Cancel')
  assert.equal(await pending, false)
  assert.equal(getNotice(latest), undefined)
  const accepted = showNotice({ title: 'Title', message: 'Body', confirm: 'OK', bgClose: false })
  await ui.render(h(Notice, { componentId: latest }))
  await ui.press('OK')
  assert.equal(await accepted, true)
  let ignored = 0
  const never = showNotice({ title: 'Reminder', message: 'Later?', confirm: 'Open', bgClose: true,
    never: { label: 'Never ask again', onPress: () => { ignored++ } },
  })
  await ui.render(h(Notice, { componentId: latest }))
  await ui.press('Never ask again')
  assert.equal(await never, false)
  assert.equal(ignored, 1)
  Navigation.showOverlay = async() => { throw Error('no activity') }
  assert.equal(await showNotice({}), null)
  Navigation.showOverlay = ({ component }) => { latest = component.id; throw Error('no navigator') }
  assert.equal(await showNotice({}), null)
  assert.equal(getNotice(latest), undefined)
  await ui.unmount()
})

test('all-source failures differ from empty results and a failed next page remains retryable', async() => {
  let failed = true
  const api = async() => {
    if (failed) throw Error('offline')
    return { list: ['new'], source: 'kw' }
  }
  const state = { sources: ['kw'], listInfos: { all: { limit: 30, list: [] }, kw: { list: ['previous'] } }, sourceList: {} }
  const actions = { setSearchText: noop, setSource: noop, setListInfo: value => value.list }
  const ui = fixture({
    '@/utils/musicSdk': { kw: { musicSearch: { search: api }, songList: { search: api }, hotSearch: { getList: api } } },
    '@/store/search/music/state': state, '@/store/search/songlist/state': state, '@/store/hotSearch/state': state,
    '@/store/search/music/action': actions, '@/store/search/songlist/action': actions, '@/store/hotSearch/action': {},
  })
  await assert.rejects(ui.load('@/core/hotSearch').getList('all', true), /All sources failed/)
  for (const name of ['music', 'songlist']) {
    const core = ui.load('@/core/search/' + name)
    failed = true
    await assert.rejects(core.search('a', 1, 'all', true), /All sources failed/)
    await assert.rejects(core.search('a', 2, 'kw', true), /offline/)
    failed = false
    assert.deepEqual(await core.search('a', 2, 'kw', true), ['new'])
  }
})

test('library selection tracks single-item lists and resets the range anchor on select-all', async t => {
  const previous = [global.state_event, global.app_event, global.lx]
  const listeners = {}
  global.state_event = global.app_event = { on: (name, fn) => { listeners[name] = fn }, off: noop }
  global.lx = {}
  t.after(() => { [global.state_event, global.app_event, global.lx] = previous })
  let data = [{ id: 'one' }]
  const ui = fixture({
    'react-native': {
      NativeModules: { LXRoom: {} }, StyleSheet: { create: id },
      FlatList: React.forwardRef(({ data, renderItem }, ref) => {
        React.useImperativeHandle(ref, () => ({ scrollToOffset: noop }))
        return h('Rows', null, data.map((item, index) => React.cloneElement(renderItem({ item, index }), { key: item.id })))
      }),
    },
    '@/core/player/player': { playList: noop }, '@/store/player/state': {},
    '@/store/list/state': { activeListId: 'a' },
    '@/store/list/hook': { useActiveListId: () => 'a' },
    '@/store/player/hook': { usePlayInfo: () => ({}), usePlayMusicInfo: () => ({}) },
    '@/screens/Home/Views/Mylist/MusicList/ListItem': 'Row',
    '@/core/list': { getListMusics: async() => data },
    '@/utils/data': { getListPrevSelectId: async() => 'a', getListPosition: async() => 0 },
  })
  const List = ui.load('@/screens/Home/Views/Mylist/MusicList/List').default
  const ref = React.createRef()
  let all
  await ui.render(h(List, { ref, onSelectAll: value => { all = value } }))
  await act(async() => { ref.current.setIsMultiSelectMode(true) })
  const press = index => act(async() => { ui.find('Row')[index].props.onPress(data[index], index) })
  await press(0)
  assert.equal(all, true)
  data = [...data, { id: 'two' }, { id: 'three' }]
  await act(async() => { listeners.myListMusicUpdate(['a']) })
  assert.equal(all, false)
  await act(async() => { ref.current.selectAll(true); ref.current.setSelectMode('range') })
  await press(1)
  assert.deepEqual(ref.current.getSelectedList(), [data[1]])
  await ui.unmount()
})

test('in-list search covers the library rows through loading, results, failure and empty states', async t => {
  const previous = [global.state_event, global.app_event]
  global.state_event = global.app_event = { on: noop, off: noop }
  t.after(() => { [global.state_event, global.app_event] = previous })
  let pending
  const selected = []
  const mockControl = (name, methods = {}) => React.forwardRef((props, ref) => {
    React.useImperativeHandle(ref, () => methods)
    return h(name, props)
  })
  const folder = '@/screens/Home/Views/Mylist/MusicList/'
  const ui = fixture({
    '@/store/list/state': { activeListId: 'a' },
    '@/core/list': { getListMusics: () => new Promise((resolve, reject) => { pending = { resolve, reject } }) },
    [folder + 'listAction']: { searchListMusic: (rows, keyword) => rows.filter(row => row.name.includes(keyword)) },
    [folder + 'List']: mockControl('LibraryRows', { scrollToInfo: item => selected.push(item) }),
    [folder + 'ListSearchBar']: mockControl('LibrarySearchBar', { hide: () => selected.push('closed') }),
    [folder + 'ActiveList']: mockControl('LibraryHeader', { setVisibleBar: noop }),
    [folder + 'MultipleModeBar']: mockControl('MultipleModeBar'),
    [folder + 'ListMenu']: mockControl('ListMenu'),
    [folder + 'MusicPositionModal']: mockControl('MusicPositionModal'),
    [folder + 'MusicToggleModal']: mockControl('MusicToggleModal'),
    '@/components/MusicAddModal': mockControl('MusicAddModal'),
    '@/components/MusicMultiAddModal': mockControl('MusicMultiAddModal'),
    '@/components/MetadataEditModal': mockControl('MetadataEditModal'),
    '@/components/common/Button': 'Button',
    '@/components/SearchTipList': () => assert.fail('XR uses the full list area'),
  })
  const wanted = { id: '1', name: 'wanted', singer: 'Artist', meta: {}, source: 'kw' }
  const unrelated = { ...wanted, id: '2', name: 'unrelated' }
  await ui.render(h(ui.load(folder.slice(0, -1)).default))
  const search = keyword => act(async() => { ui.one('LibrarySearchBar').onSearch(keyword) })
  const library = () => ui.find('LibraryRows')[0].parent.parent.props
  const hasText = text => ui.find('Text').some(node => node.props.children === text)
  const assertCovered = () => {
    assert.equal(library().pointerEvents, 'none')
    assert.equal(library().importantForAccessibility, 'no-hide-descendants')
    assert.equal(library().style[1].opacity, 0)
    assert.equal(ui.find('LibrarySearchBar').length, 1)
  }

  await search('wanted')
  assertCovered()
  assert(hasText('list_loading'))
  await wait(240)
  await act(async() => { pending.resolve([wanted, unrelated]) })
  assertCovered()
  assert(ui.button('wanted'))
  assert.equal(ui.button('unrelated'), undefined)
  assert.equal(ui.one('Grid').keyboardShouldPersistTaps, 'handled')

  await search('unrelated')
  assert.equal(ui.button('wanted'), undefined)
  assert(hasText('list_loading'))
  await wait(240)
  const stale = pending
  await search('wanted')
  await act(async() => { stale.resolve([unrelated]) })
  assert.equal(ui.button('wanted'), undefined)
  assert.equal(ui.button('unrelated'), undefined)
  await wait(240)
  await act(async() => { pending.reject(Error('offline')) })
  assertCovered()
  assert(hasText('xr_load_failure'))
  await ui.press('version_btn_failed')
  assert(hasText('list_loading'))
  await wait(240)
  await act(async() => { pending.resolve([]) })
  assertCovered()
  assert(hasText('xr_results_empty'))

  await search('')
  assert.equal(library().pointerEvents, 'auto')
  assert.equal(ui.find('Text').length, 0)
  await search('wanted')
  await wait(240)
  await act(async() => { pending.resolve([wanted]) })
  await ui.press('wanted')
  assert.deepEqual(selected, [wanted, 'closed'])
  assert.equal(library().pointerEvents, 'auto')
  await search('wanted')
  await wait(240)
  await act(async() => { ui.one('LibrarySearchBar').onExitSearch() })
  await act(async() => { pending.resolve([wanted]) })
  assert.equal(ui.find('Grid').length, 0)
  assert.equal(library().pointerEvents, 'auto')
  await ui.unmount()
})

test('search handles source races, paging, suggestion choice, privacy and theme changes', async() => {
  const state = { searchText: '', historyList: [], temp_source: 'kw' }
  const pages = []
  let settle
  const options = { sources: ['kw', 'all'], listInfos: { kw: { maxPage: 2 }, all: { maxPage: 1 } } }
  const ui = fixture({
    '@/store/search/state': state,
    '@/store/search/music/state': options,
    '@/store/search/songlist/state': { ...options, maxPages: {} },
    '@/utils/data': { getSearchSetting: async() => ({ source: 'all', type: 'music' }), saveSearchSetting: noop },
    '@/core/search/search': {
      addHistoryWord: noop, setSearchText: value => { state.searchText = value }, setSearchType: noop,
      getSearchHistory: () => assert.fail('History disabled'),
    },
    '@/core/search/music': {
      clearListInfo: noop,
      search: async(text, page, source) => {
        pages.push([text, page, source])
        if (source === 'all') return new Promise(resolve => { settle = resolve })
        return Array.from({ length: page }, (_, i) => text + i)
      },
    },
    '@/core/search/songlist': { search: async() => [] },
    '@/core/hotSearch': { getList: () => assert.fail('Hot search disabled') },
    '@/utils/musicSdk': { kw: { tipSearch: { search: async() => ['Coast', 'Coast'] } } },
  })
  const Search = ui.load('@/xr/SearchPanel').default
  await ui.render(h(Search))
  await ui.press('xr_preferences')
  assert.equal(ui.find('Preferences').length, 1)
  await act(async() => { ui.events.emit('LXRoomCommand', { action: 'dismissSheet' }) })
  assert.equal(ui.find('Preferences').length, 0)
  const edit = text => act(async() => { ui.one('TextInput').onChangeText(text) })
  await act(async() => { ui.one('TextInput').onFocus() })
  await edit('Co')
  ui.theme.isDark = false
  await ui.render(h(Search))
  assert.equal(ui.one('TextInput').value, 'Co')
  await act(async() => { await wait(320) })
  assert(ui.find('View').some(n => n.props.pointerEvents === 'none'))
  await act(async() => { ui.events.emit('LXRoomCommand', { action: 'dismissSheet' }) })
  assert.equal(ui.button('Coast'), undefined)
  assert.equal(ui.one('TextInput').value, 'Co')
  await act(async() => { ui.one('TextInput').onFocus() })
  await act(async() => { await wait(320) })
  await ui.press('Coast')
  assert.equal(ui.one('Tracks').fitRows, 4)
  await ui.press('source_real_kw')
  assert.equal(ui.one('Tracks').fitRows, 4)
  await act(async() => { settle(['stale']) })
  assert.deepEqual(ui.one('Tracks').list, ['Coast0'])
  await act(async() => { ui.one('Tracks').onLoadMore(); ui.one('Tracks').onLoadMore() })
  assert.deepEqual(ui.one('Tracks').list, ['Coast0', 'Coast1'])
  assert.deepEqual(pages, [['Coast', 1, 'all'], ['Coast', 1, 'kw'], ['Coast', 2, 'kw']])
  await ui.press('search_type_songlist')
  assert(ui.button('version_btn_failed'))
  await ui.press('xr_clear')
  assert.equal(ui.one('TextInput').value, '')
  await ui.unmount()
})

test('playlist tags, playlist links and chart selection survive changing source data', async() => {
  const original = { source: 'kw', sortId: 'new', tagId: '', tagName: '' }
  const selected = { source: 'kw', boardId: 'missing' }
  let fail = true
  const ui = fixture({
    '@/utils/data': {
      getSongListSetting: async() => original, saveSongListSetting: value => Object.assign(original, value),
      getLeaderboardSetting: async() => selected, saveLeaderboardSetting: value => Object.assign(selected, value),
    },
    '@/store/songlist/state': { sources: ['kw'], sortList: { kw: [{ id: 'new', tid: 'new' }] } },
    '@/store/leaderboard/state': { sources: ['kw'] },
    '@/core/songlist': {
      getTags: async() => ({ hotTag: [{ id: 'jazz', name: 'Jazz' }], tags: [] }),
      getList: async(source, tag) => {
        if (fail) throw Error('offline')
        return { list: [{ source, name: tag || 'All music', id: '1' }], limit: 10, total: 1 }
      },
    },
    '@/core/leaderboard': {
      getBoardsList: async() => [{ id: 'kw__1', name: 'One' }, { id: 'kw__2', name: 'Two' }],
      getListDetail: async id => ({ list: [id], total: 1, limit: 10 }),
    },
    '@/screens/Home/Views/Leaderboard/listAction': {},
  })
  const { PlaylistPanel, LeaderboardPanel } = ui.load('@/xr/DiscoverPanels')
  await ui.render(h(PlaylistPanel))
  fail = false
  await ui.press('version_btn_failed')
  await ui.press('All music')
  assert.equal(ui.calls[0][2].id, '1')
  await ui.press('songlist_tags')
  await ui.press('Jazz')
  assert.equal(original.tagId, 'jazz')
  assert(ui.button('jazz'))
  assert.equal(ui.button('songlist_new'), undefined)
  await ui.press('xr_playlist_open')
  assert(ui.find('View').some(n => n.props.importantForAccessibility === 'no-hide-descendants'))
  await act(async() => { ui.events.emit('LXRoomCommand', { action: 'dismissSheet' }) })
  assert.equal(ui.find('TextInput').length, 0)
  assert(ui.button('jazz'))
  await ui.press('xr_playlist_open')
  await act(async() => { ui.one('TextInput').onChangeText('  42 ') })
  await ui.press('songlist_open')
  assert.equal(ui.calls.findLast(call => call[0] === 'open')[2].id, '42')
  assert.equal(ui.find('TextInput').length, 0)
  await ui.press('xr_all')
  assert.equal(original.tagId, '')
  assert.equal(ui.button('songlist_new').accessibilityState.selected, true)
  await ui.render(h(LeaderboardPanel))
  assert.deepEqual(ui.one('Tracks').list, ['kw__1'])
  const second = ui.find('Pressable').find(n => n.findAllByType('Text').some(t => t.props.children === 'Two'))
  await act(async() => { second.props.onPress() })
  assert.equal(selected.boardId, 'kw__2')
  assert.deepEqual(ui.one('Tracks').list, ['kw__2'])
  await ui.unmount()
})

test('playlist discovery keeps the first card for each source and ID across pages and refresh', async() => {
  const item = (id, name, source = 'kw') => ({ id, name, source })
  const first = item('1', 'First')
  const second = item('2', 'Second')
  const sameId = item('1', 'Other source', 'kg')
  const third = item('3', 'Third')
  const fourth = item('4', 'Fourth')
  const fifth = item('5', 'Fifth')
  const next = item('6', 'Next')
  const refreshed = item('1', 'Refreshed')
  const pages = [
    [first, item('1', 'Same-page duplicate'), second, sameId, third, fourth],
    [item('1', 'Overlap'), fifth, next, item('6', 'New duplicate')],
    [item('2', 'Duplicate-only page'), sameId, first, third, fourth, next],
  ]
  const requests = []
  const ui = fixture({
    '@/utils/data': {
      getSongListSetting: async() => ({ source: 'kw', sortId: 'new', tagId: '', tagName: '' }),
    },
    '@/store/songlist/state': { sources: ['kw'], sortList: { kw: [{ id: 'new', tid: 'new' }] } },
    '@/store/leaderboard/state': { sources: [] },
    '@/core/songlist': {
      getList: async(source, tag, sort, page, refresh) => {
        requests.push([page, refresh])
        return { list: pages[page - 1] ?? [], limit: 6, total: 24 }
      },
    },
    '@/core/leaderboard': {},
    '@/screens/Home/Views/Leaderboard/listAction': {},
  })
  const { PlaylistPanel } = ui.load('@/xr/DiscoverPanels')
  const cards = () => ui.find('Grid')[0].findAllByType('Pressable').map(node => node.props.accessibilityLabel)
  const reachEnd = async() => { await act(async() => { ui.one('Grid').onEndReached({ distanceFromEnd: 0 }) }) }
  const firstPageCards = ['First', 'Second', 'Other source', 'Third', 'Fourth']
  const secondPageCards = [...firstPageCards, 'Fifth', 'Next']

  await ui.render(h(PlaylistPanel))
  assert.deepEqual(cards(), firstPageCards)
  await reachEnd()
  assert.deepEqual(cards(), secondPageCards)
  await reachEnd()
  assert.deepEqual(cards(), secondPageCards)
  await reachEnd()
  assert.deepEqual(requests, [[1, false], [2, false], [3, false]])

  pages[0] = [refreshed, item('1', 'Refresh duplicate'), sameId]
  pages[1] = [next]
  await act(async() => { ui.one('Grid').onRefresh() })
  assert.deepEqual(cards(), ['Refreshed', 'Other source'])
  await reachEnd()
  assert.deepEqual(cards(), ['Refreshed', 'Other source', 'Next'])
  assert.deepEqual(requests, [[1, false], [2, false], [3, false], [1, true], [2, false]])
  await ui.unmount()
})

test('sync leaves the address editable until valid, handles missing codes and does not cache codes', async() => {
  const status = { status: false, message: '' }
  const history = []
  const log = []
  const ui = fixture({
    '@/plugins/sync/data': {
      getSyncHost: async() => '',
      setSyncHost: async address => { log.push(address) },
      getSyncHostHistory: async() => history,
      addSyncHostHistory: async address => { if (!history.includes(address)) history.push(address) },
      removeSyncHostHistory: async index => history.splice(index, 1),
    },
    '@/store/sync/hook': { useStatus: () => status },
    '@/core/common': { updateSetting: options => { Object.assign(ui.settings, options) } },
    '@/utils/nativeModules/utils': { getWIFIIPV4Address: async() => '127.0.0.1' },
    '@/plugins/sync': {
      connectServer: async(address, code) => {
        if (!code) {
          status.message = 'Missing auth code'
          throw Error(status.message)
        }
        assert.equal(code, 'fixture')
        status.status = true
        status.message = ''
      },
      disconnectServer: async() => { status.status = false },
    },
  })
  const Sync = ui.load('@/xr/SyncPanel').default
  await ui.render(h(Sync))
  const edit = text => act(async() => { ui.one('TextInput').onChangeText(text) })
  for (const value of ['https://:9090', 'https://host:0', 'https://host:65536', 'https://host:abc']) {
    await edit(value)
    assert(ui.button('xr_sync_connect').disabled)
  }
  await edit('http://[::1]:65535')
  assert(!ui.button('xr_sync_connect').disabled)
  await edit('bad address')
  assert(ui.button('xr_sync_connect').disabled)
  await edit(' HTTPS://example.invalid/test ')
  await ui.press('xr_sync_connect')
  assert.equal(ui.settings['sync.enable'], true)
  assert(ui.button('xr_sync_auth').disabled)
  const codeField = ui.find('TextInput').find(n => n.props.secureTextEntry)
  await act(async() => { codeField.props.onChangeText('fixture') })
  await ui.press('xr_sync_auth')
  assert.equal(status.status, true)
  assert.deepEqual(history, ['https://example.invalid/test'])
  assert(log.every(address => address === history[0]))
  await ui.press('xr_sync_stop')
  await ui.render(h(Sync))
  assert.equal(ui.one('TextInput').editable, true)
  await ui.press('delete')
  assert.deepEqual(history, [])
  await ui.unmount()
})

test('source actions use explicit activation, save as a separate copy and export only to the chosen folder', async() => {
  let approved = false
  const original = '/* fixture */'
  const updated = '/* fixture copy */'
  const source = { id: 'fixture1', name: 'Test/../../name\\demo' }
  const activations = []
  const written = []
  const copies = []
  const ui = fixture({
    '@/store/userApi': { state: { list: [source] } },
    '@/core/apiSource': { setApiSource: id => activations.push(id) },
    '@/core/userApi': { importUserApi: async text => { copies.push(text) } },
    '@/utils/data': { getUserApiScript: async id => id === source.id ? original : '' },
    '@/utils/fs': { existsFile: async() => false, writeFile: async(file, text) => { written.push([file, text]) } },
    '@/utils/tools': { createStyle: id, confirmDialog: async() => approved },
    '@/components/common/ChoosePath': React.forwardRef(({ onConfirm }, ref) => {
      React.useImperativeHandle(ref, () => ({ show: () => { onConfirm('/fixture/export') } }))
      return null
    }),
  })
  const Controls = ui.load('@/screens/Home/Views/Setting/settings/Basic/UserApiEditModal/SourceActions').default
  const { SheetHost } = ui.load('@/xr/SheetHost')
  const render = active => ui.render(h(SheetHost, null, h(Controls, { item: source, active })))
  await render(false)
  await ui.press('xr_source_enable')
  assert.deepEqual(activations, [])
  await ui.press('xr_source_edit')
  assert.equal(ui.one('TextInput').value, original)
  assert(ui.button('xr_source_save').disabled)
  await act(async() => { ui.one('TextInput').onChangeText(updated) })
  await ui.press('xr_source_save')
  assert.deepEqual(copies, [updated])
  assert.deepEqual(activations, [])
  await ui.press('list_export')
  assert.equal(written.length, 1)
  assert.equal(path.posix.dirname(written[0][0]), '/fixture/export')
  assert.equal(written[0][1], original)
  approved = true
  await ui.press('xr_source_enable')
  await render(true)
  await ui.press('xr_source_disable')
  assert.deepEqual(activations, [source.id, ''])
  await ui.unmount()
})

test('all XR panel translations are present in every language and use matching placeholders', () => {
  const translations = ['zh-cn', 'zh-tw', 'en-us'].map(locale => require(path.join(src, 'lang', locale + '.json')))
  const keys = dict => Object.keys(dict).filter(key => key.startsWith('xr_')).sort()
  const names = text => (text.match(/\{\w+\}/g) || []).sort()
  for (const translation of translations) {
    assert.deepEqual(keys(translation), keys(translations[0]))
    for (const key of keys(translation)) {
      assert(translation[key].trim())
      assert.deepEqual(names(translation[key]), names(translations[0][key]))
    }
  }
})

test('a failed refresh retries the first page without discarding the displayed list', async() => {
  const ui = fixture()
  const { TrackResults } = ui.load('@/xr/PagedResults')
  const requests = []
  const load = async(page, refresh) => {
    requests.push([page, refresh])
    if (requests.length === 2) throw Error('offline')
    return { list: ['song-' + requests.length], hasMore: false }
  }
  await ui.render(h(TrackResults, { load }))
  await act(async() => { ui.one('Tracks').onRefresh() })
  assert.equal(ui.one('Tracks').status, 'error')
  assert.deepEqual(ui.one('Tracks').list, ['song-1'])
  await ui.press('version_btn_failed')
  assert.equal(ui.button('version_btn_failed'), undefined)
  assert.deepEqual(ui.one('Tracks').list, ['song-3'])
  assert.deepEqual(requests, [[1, false], [1, true], [1, true]])
  await ui.unmount()
})

function sourceChoicesFixture() {
  const ui = fixture()
  const SourceChoices = ui.load('@/xr/SourceChoices').default
  const original = { id: 'kw_original', name: 'Original song', singer: 'Artist', source: 'kw', meta: {} }
  const first = { ...original, id: 'kw_first', name: 'First match' }
  const second = { ...original, id: 'kw_second', name: 'Second match' }
  const other = { ...original, id: 'mg_other', name: 'Other source match', source: 'mg' }
  const actions = []
  const props = {
    original,
    sources: ['kw', 'mg'],
    lists: { kw: [{ ...original }, first, second], mg: [other] },
    source: 'kw',
    loading: false,
    error: false,
    onSource: source => actions.push(['source', source]),
    onReload: () => actions.push(['reload']),
    onPlay: item => actions.push(['play', item.id]),
    onOpen: item => actions.push(['open', item.id]),
    onConfirm: async item => { actions.push(['confirm', item.id]) },
  }
  const render = overrides => ui.render(h(SourceChoices, { ...props, ...overrides }))
  const candidate = item => {
    const matches = ui.find('Pressable').filter(node => node.props.accessibilityRole === 'radio' &&
      node.props.accessibilityLabel?.includes(item.name))
    assert.equal(matches.length, 1, 'Expected one candidate for ' + item.name)
    return matches[0].props
  }
  const select = async item => {
    const row = candidate(item)
    assert(!row.disabled)
    await act(async() => { row.onPress() })
  }
  return { ui, render, candidate, select, actions, original, first, second, other }
}

test('XR source choices require explicit confirmation of the selected candidate and reset on source change', async t => {
  const { ui, render, candidate, select, actions, original, first, second, other } = sourceChoicesFixture()
  const confirm = 'music_toggle__confirm'
  await render()
  t.after(ui.unmount)

  assert.equal(ui.button('source_real_kw').accessibilityState.selected, true)
  assert.equal(ui.button(confirm).disabled, true)
  assert.equal(candidate(original).disabled, true)
  assert.equal(candidate(first).accessibilityState.checked, false)

  await select(first)
  assert.equal(candidate(first).accessibilityState.checked, true)
  assert.equal(candidate(second).accessibilityState.checked, false)
  assert(!ui.button(confirm).disabled)
  await select(second)
  assert.equal(candidate(first).accessibilityState.checked, false)
  assert.equal(candidate(second).accessibilityState.checked, true)
  assert.deepEqual(actions, [])
  await ui.press(confirm)
  assert.deepEqual(actions, [['confirm', second.id]])

  await select(first)
  await ui.press('source_real_mg')
  assert.deepEqual(actions, [['confirm', second.id], ['source', 'mg']])
  await render({ source: 'mg' })
  assert.equal(ui.button('source_real_mg').accessibilityState.selected, true)
  assert.equal(candidate(other).accessibilityState.checked, false)
  assert.equal(ui.button(confirm).disabled, true)
  await render()
  assert.equal(candidate(first).accessibilityState.checked, false)
  assert.equal(ui.button(confirm).disabled, true)
})

test('XR source choices offer retry and ignore repeated confirmation while busy', async t => {
  const { ui, render, select, actions, first } = sourceChoicesFixture()
  const confirm = 'music_toggle__confirm'
  await render({ error: true, lists: {} })
  t.after(ui.unmount)

  await ui.press('version_btn_failed')
  assert.deepEqual(actions, [['reload']])

  let finish
  const pending = new Promise(resolve => { finish = resolve })
  await render({
    onConfirm: item => {
      actions.push(['confirm', item.id])
      return pending
    },
  })
  assert.equal(ui.button('version_btn_failed'), undefined)
  await select(first)
  const submit = ui.button(confirm).onPress
  await act(async() => {
    submit()
    submit()
  })
  assert.equal(ui.button(confirm).disabled, true)
  assert.deepEqual(actions, [['reload'], ['confirm', first.id]])
  await act(async() => { finish() })
  assert.deepEqual(actions, [['reload'], ['confirm', first.id]])
})

test('XR source modal retries the current song with a press event and ignores results from a previous song', async t => {
  const folder = '@/screens/Home/Views/Mylist/MusicList/'
  const requests = []
  const ui = fixture({
    '@/utils/musicSdk': {
      searchMusic: query => new Promise((resolve, reject) => { requests.push({ query, resolve, reject }) }),
    },
    '@/utils': { toNewMusicInfo: id },
    '@/theme': { BorderRadius: {}, BorderWidths: {} },
    '@/components/SourceSelector': { useSourceListI18n: () => [] },
    '@/components/common/Button': 'Button',
    '@/utils/hooks': {
      useUnmounted: () => React.useRef(false),
      useHorizontalMode: () => true,
      useKeyboard: () => ({ keyboardShown: false }),
      useWindowSize: () => ({ width: 1280, height: 522 }),
    },
    '@/store/player/state': {},
    '@/core/player/tempPlayList': { addTempPlayList: noop },
    '@/core/player/player': { playNext: noop },
    [folder + 'listAction']: { handleShowMusicSourceDetail: noop, handleToggleSource: noop },
  })
  const { SheetHost } = ui.load('@/xr/SheetHost')
  const MusicToggleModal = ui.load(folder + 'MusicToggleModal').default
  const modal = React.createRef()
  const first = { id: 'kw_first', name: 'First song', singer: 'First artist', source: 'kw', meta: {} }
  const second = { ...first, id: 'kw_second', name: 'Second song', singer: 'Second artist' }
  const oldMatch = { ...first, id: 'mg_old', name: 'Old match', source: 'mg' }
  const newMatch = { ...second, id: 'mg_new', name: 'New match', source: 'mg' }
  const show = musicInfo => act(async() => { modal.current.show({ listId: 'favorites', musicInfo }) })
  const currentCandidates = () => ui.find('Pressable')
    .filter(node => node.props.accessibilityRole === 'radio')
    .map(node => node.props.accessibilityLabel)

  await ui.render(h(SheetHost, null, h(MusicToggleModal, { ref: modal })))
  t.after(ui.unmount)
  await show(first)
  assert.deepEqual(requests[0].query, { name: first.name, singer: first.singer, source: '' })
  await act(async() => { requests[0].reject(Error('offline')) })
  const retry = ui.button('version_btn_failed')
  assert(retry && !retry.disabled)
  await act(async() => { retry.onPress({ nativeEvent: { pageX: 42, pageY: 80 } }) })
  assert.equal(requests.length, 2)
  assert.deepEqual(requests[1].query, requests[0].query)

  await act(async() => { ui.events.emit('LXRoomCommand', { action: 'dismissSheet' }) })
  await show(second)
  assert.equal(requests.length, 3)
  assert.deepEqual(requests[2].query, { name: second.name, singer: second.singer, source: '' })
  await act(async() => { requests[2].resolve([{ source: 'mg', list: [newMatch] }]) })
  assert.equal(currentCandidates().length, 1)
  assert(currentCandidates()[0].includes(newMatch.name))
  await act(async() => { requests[1].resolve([{ source: 'mg', list: [oldMatch] }]) })
  assert.equal(currentCandidates().length, 1)
  assert(currentCandidates()[0].includes(newMatch.name))
})

const selectionModal = React.forwardRef(() => null)
const selectionMocks = {
  '@/components/common/Button': 'Button',
  '@/components/MusicAddModal': selectionModal,
  '@/components/MusicMultiAddModal': selectionModal,
  '@/theme': { BorderWidths: { normal: 1 } },
}
const onlineSelectionMocks = {
  ...selectionMocks,
  '@/components/OnlineList': undefined,
  '@/components/OnlineList/ListMenu': selectionModal,
  '@/components/OnlineList/ListItem': { default: 'Track', ITEM_HEIGHT: 68, __esModule: true },
  '@/components/OnlineList/listAction': {},
  '@/store/setting/state': { setting: { 'list.isClickPlayList': true } },
  '@/utils/tools': { createStyle: id, getRowInfo: () => ({ rowWidth: '100%' }) },
}
const flatten = style => Object.assign({}, ...[style].flat(Infinity))
function parentView(node) {
  let parent = node.parent
  while (parent && parent.type !== 'View') parent = parent.parent
  return parent
}

test('XR track search fits four rows and keeps scroll offsets aligned after resizing', async() => {
  const ui = fixture({
    ...onlineSelectionMocks,
    '@/components/OnlineList/ListItem': undefined,
    '@/config/constant': { LIST_ITEM_HEIGHT: 54 },
    '@/utils/tools': { createStyle: id, getRowInfo: () => ({ rowWidth: '50%', rowNum: 2 }) },
  })
  const { TrackResults } = ui.load('@/xr/PagedResults')
  const list = Array.from({ length: 12 }, (_, id) => ({ id: String(id), name: 'Track', singer: 'Singer', meta: { _qualitys: {} } }))
  const load = async() => ({ list, hasMore: false })
  const saved = global.lx
  global.lx = { fontSize: 1 }
  try {
    await ui.render(h(TrackResults, { load, fitRows: 4 }))
    const grid = ui.find('Grid')[0]
    for (const [height, expected] of [[327, 81], [340, 85], [220, 90], [450, 90]]) {
      await act(async() => { grid.props.onLayout({ nativeEvent: { layout: { height } } }) })
      const cells = ui.find('View').filter(v => v.props.style?.width === '50%')
      assert.equal(cells.length, list.length)
      assert(cells.every(v => v.props.style.height === expected))
      assert.deepEqual(grid.props.getItemLayout(list, 3), { length: expected, offset: 3 * expected, index: 3 })
    }
    global.lx.fontSize = 1.3
    await ui.render(h(TrackResults, { load, fitRows: 4 }))
    assert.equal(grid.props.onLayout, undefined)
    global.lx.fontSize = 1
    await ui.render(h(TrackResults, { load, onPlayList: noop }))
    assert.equal(grid.props.onLayout, undefined)
  } finally {
    global.lx = saved
    await ui.unmount()
  }
})

test('XR online selection uses a separate bottom row and keeps the list tail and selection controls', async() => {
  const ui = fixture(onlineSelectionMocks)
  const { TrackResults } = ui.load('@/xr/PagedResults')
  const tracks = Array.from({ length: 10 }, (_, index) => ({ id: String(index) }))
  const load = async() => ({ list: tracks, hasMore: false })
  const node = h(TrackResults, { load, toolbar: (_, toggle) => h('EnterSelection', { onPress: toggle }) })
  await ui.render(node)
  const grid = ui.find('Grid')[0]
  const viewport = ui.find('View').findLast(view => flatten(view.props.style).overflow === 'hidden' && view.findAllByType('Grid').length === 1)
  assert.equal(ui.button('list_select_single'), undefined)
  await act(async() => { ui.one('EnterSelection').onPress() })
  const bar = ui.find('View').find(view => flatten(view.props.style).borderTopWidth === 1)
  assert.equal(flatten(bar.props.style).position, undefined)
  assert.equal(flatten(bar.props.style).flexShrink, 0)
  assert(parentView(bar) === parentView(viewport))
  assert.equal(viewport.findAllByType('Pressable').length, 0)
  for (const label of ['list_select_single', 'list_select_range', 'list_select_all', 'list_select_cancel']) {
    const chip = flatten(ui.button(label).style({ pressed: false }))
    assert(chip.minWidth >= 50 && chip.minHeight >= 50)
  }
  await ui.press('list_select_range')
  assert.equal(ui.button('list_select_range').accessibilityState.selected, true)
  await ui.press('list_select_all')
  assert.deepEqual(ui.find('Track').at(-1).props.selectedList, tracks)
  for (const [isDark, surface] of [[false, '#fff'], [true, '#171b21']]) {
    Object.assign(ui.theme, { isDark, 'c-content-background': surface })
    await ui.render(React.cloneElement(node))
    assert.equal(flatten(bar.props.style).backgroundColor, surface)
  }
  await act(async() => { ui.events.emit('LXRoomCommand', { action: 'dismissSheet' }) })
  assert.equal(ui.button('list_select_cancel'), undefined)
  assert(ui.find('Grid')[0] === grid)
  assert.deepEqual(ui.find('Track').at(-1).props.selectedList, [])
  await ui.unmount()
})

test('XR manage playlist selection replaces its normal top row and restores search after exit', async() => {
  const base = '@/screens/Home/Views/Mylist/MusicList/'
  const row = React.forwardRef((props, ref) => {
    React.useImperativeHandle(ref, () => ({ setIsMultiSelectMode: noop }))
    return h('LibraryTracks')
  })
  const ui = fixture({
    ...selectionMocks,
    '@/components/common/Input': React.forwardRef(() => h('SearchInput')),
    '@/components/common/Loading': 'Loading',
    '@/components/MetadataEditModal': selectionModal,
    '@/core/list': { setActiveList: noop },
    '@/config/constant': { LIST_IDS: {} },
    '@/store/list/state': { allList: [] },
    '@/store/list/hook': { useActiveListId: () => 'fixture', useListFetching: () => false, useMyList: () => [] },
    '@/store/player/hook': { usePlayMusicInfo: () => ({}) },
    '@/utils/data': { getListPrevSelectId: async() => 'fixture' },
    [base + 'List']: row,
    [base + 'ListMenu']: selectionModal,
    [base + 'ListMusicSearch']: React.forwardRef(() => null),
    [base + 'MusicPositionModal']: selectionModal,
    [base + 'MusicToggleModal']: selectionModal,
    [base + 'listAction']: {},
  })
  const savedEvents = global.state_event
  global.state_event = { on: noop, off: noop }
  try {
    const MusicList = ui.load(base + 'index').default
    await ui.render(h(MusicList))
    const tracks = ui.find('LibraryTracks')[0]
    await ui.press('xr_multi')
    const bar = ui.find('View').find(view => flatten(view.props.style).borderBottomWidth === 1)
    assert.equal(flatten(bar.props.style).position, undefined)
    assert.equal(bar.findAllByType('Pressable').length, 4)
    assert.equal(parentView(bar).findAllByType('LibraryTracks').length, 0)
    assert.equal(ui.button('xr_multi'), undefined)
    assert(ui.find('LibraryTracks')[0] === tracks)
    await ui.press('list_select_cancel')
    assert.equal(ui.button('list_select_cancel'), undefined)
    await ui.press('nav_search')
    assert.equal(ui.find('SearchInput').length, 1)
    await act(async() => { ui.events.emit('LXRoomCommand', { action: 'dismissSheet' }) })
    assert.equal(ui.find('SearchInput').length, 0)
    assert(ui.button('xr_multi'))
  } finally {
    await ui.unmount()
    global.state_event = savedEvents
  }
})

test('playlist detail counts the loaded selection and preserves playback, collection and back actions', async() => {
  const actions = []
  const tracks = ['A', 'B', 'C', 'D'].map(id => ({ id }))
  const ui = fixture({
    ...onlineSelectionMocks,
    '@/lang': { useI18n: () => (key, params = {}) => {
      if (key === 'xr_playlist_partial') return `${params.total} tracks · ${params.loaded} loaded`
      if (key === 'xr_selected_tracks') return `${params.n} selected`
      if (key === 'xr_playlist_size') return `${params.n} tracks`
      return key
    } },
    '@/core/songlist': { getListDetail: async(_id, _source, page) => ({ total: 4, limit: 2, list: tracks.slice(2 * (page - 1), 2 * page), info: { name: 'Example' } }) },
    '@/components/OnlineList/ListMenu': React.forwardRef(({ onPlayLater }, ref) => {
      React.useImperativeHandle(ref, () => ({ show: onPlayLater }))
      return null
    }),
    '@/components/OnlineList/listAction': {
      handlePlayLater: (_item, selected) => { actions.push(['later', selected]) },
    },
    '@/screens/SonglistDetail/listAction': {
      handlePlay: async(...args) => { actions.push(['play', ...args]) },
      handleCollect: async(...args) => { actions.push(['collect', ...args]) },
    },
    '@/navigation': { pop: async id => { actions.push(['back', id]) } },
  })
  const Detail = ui.load('@/screens/SonglistDetail/SpatialDetail').default
  await ui.render(h(Detail, { componentId: 'detail', info: { id: '73', source: 'kw', name: '' } }))
  assert(ui.find('Text').some(n => n.props.children === 'Example'))
  const row = index => ui.find('Track')[index].props
  const pressRow = index => act(async() => { row(index).onPress(tracks[index], index) })
  const holdRow = index => act(async() => { row(index).onLongPress(tracks[index], index) })
  await ui.press('xr_multi')
  assert.equal(ui.button('0 selected').accessibilityState.selected, true)
  assert(ui.find('Text').some(n => n.props.children === '4 tracks · 2 loaded'))
  assert.deepEqual(row(0).selectedList, [])
  await pressRow(0)
  assert(ui.button('1 selected'))
  await ui.press('list_select_all')
  assert(ui.button('2 selected'))
  await act(async() => { ui.one('Grid').onEndReached() })
  assert(ui.button('2 selected'))
  assert(ui.find('Text').some(n => n.props.children === '4 tracks'))
  assert(!ui.find('Text').some(n => n.props.children === '4 tracks · 2 loaded'))
  assert.deepEqual(row(3).selectedList, tracks.slice(0, 2))
  await ui.press('list_select_range')
  await pressRow(1)
  await pressRow(3)
  assert(ui.button('3 selected'))
  await ui.press('3 selected')
  assert.equal(ui.button('xr_multi').accessibilityState.selected, false)
  assert.equal(ui.button('list_select_cancel'), undefined)
  assert.deepEqual(row(3).selectedList, [])
  assert.deepEqual(actions, [])
  await holdRow(0)
  assert(ui.button('1 selected'))
  await act(async() => { ui.events.emit('LXRoomCommand', { action: 'dismissSheet' }) })
  assert(ui.button('xr_multi'))
  await holdRow(2)
  await pressRow(3)
  await act(async() => { row(3).onShowMenu(tracks[3], 3, {}) })
  assert(ui.button('xr_multi'))
  await ui.press('play_all')
  await pressRow(1)
  await ui.press('collect_songlist')
  await ui.press('back')
  assert.deepEqual(actions, [
    ['later', tracks.slice(2)],
    ['play', '73', 'kw', tracks, 0],
    ['play', '73', 'kw', tracks, 1],
    ['collect', '73', 'kw', 'Example'],
    ['back', 'detail'],
  ])
  await ui.unmount()
})

test('the first-run agreement retains its text, countdown and explicit decline action', async() => {
  const actions = []
  const ui = fixture({
    'react-native-navigation': { Navigation: { dismissOverlay: noop } },
    '@/components/common/Button': 'Button',
    '@/core/common': { updateSetting: () => assert.fail('No implicit consent') },
    '@/core/version': { checkUpdate: noop },
    '@/core/init/deeplink': { initDeeplink: noop },
    '@/utils/nativeModules/utils': { exitApp: () => actions.push('exit') },
    '@/store/setting/state': { setting: { 'common.isAgreePact': false } },
  })
  const Modal = ui.load('@/navigation/components/PactModal').default
  await ui.render(h(Modal, { componentId: 'pact' }))
  const lines = ui.find('Text').map(n => n.props.children).filter(item => typeof item === 'string')
  assert(lines.includes('许可协议'))
  assert(lines.some(text => text.includes('禁止在违反当地法律法规的情况下使用本项目')))
  const buttons = ui.find('Button')
  assert.equal(buttons.length, 2)
  assert.equal(buttons[1].props.disabled, true)
  assert.equal(buttons[1].findByType('Text').props.children, '接受（20）')
  await act(async() => { buttons[0].props.onPress() })
  assert.deepEqual(actions, ['exit'])
  await ui.unmount()
})

test('list editing preserves the correct name, clears it for create, and never commits a rejected duplicate', async() => {
  const source = { id: 'test', name: 'Original' }
  const writes = []
  const ui = fixture({
    '@/components/common/Button': 'Button',
    '@/components/common/Input': 'Input',
    '@/store/list/state': { userList: [source] },
    '@/utils/tools': { createStyle: id, confirmDialog: async() => false },
    '@/core/list': {
      updateUserList: async list => writes.push(['update', list]),
      createUserList: async(pos, list) => writes.push(['create', pos, list[0].name]),
    },
  })
  const NameEdit = ui.load('@/screens/Home/Views/Mylist/MyList/ListNameEdit').default
  const { SheetHost } = ui.load('@/xr/SheetHost')
  const editor = React.createRef()
  const save = () => act(async() => { ui.find('Button')[1].props.onPress() })
  const edit = name => act(async() => { ui.one('Input').onChangeText(name) })
  await ui.render(h(SheetHost, null, h(NameEdit, { ref: editor })))
  await act(async() => { editor.current.show(source) })
  assert.equal(ui.one('Input').value, 'Original')
  await edit('Renamed')
  await save()
  assert.deepEqual(writes, [['update', [{ id: 'test', name: 'Renamed' }]]])
  await act(async() => { editor.current.showCreate(1) })
  assert.equal(ui.one('Input').value, '')
  assert.equal(ui.find('Button')[1].props.disabled, true)
  await edit('Original')
  await save()
  assert.equal(writes.length, 1)
  assert.equal(ui.one('Input').value, 'Original')
  await edit('New item')
  await save()
  assert.deepEqual(writes.at(-1), ['create', 1, 'New item'])
  await ui.unmount()
})

test('online script import rejects malformed input and discards responses after cancel', async() => {
  const imported = []
  const fetches = []
  const url = 'https://example.invalid/source'
  const ui = fixture({
    '@/components/common/Button': 'Button',
    '@/components/common/Input': 'Input',
    '@/utils/tools': { createStyle: id, toast: noop },
    '@/utils/request': {
      httpFetch(address) {
        if (address.endsWith('/invalid')) throw Error('request setup failed')
        const request = { address, cancelHttp: () => { request.cancelled = true } }
        request.promise = new Promise(resolve => { request.complete = body => resolve({ body }) })
        fetches.push(request)
        return request
      },
    },
    '@/core/userApi': { importUserApi: async script => { imported.push(script) } },
  })
  const Dialog = ui.load('@/screens/Home/Views/Setting/settings/Basic/UserApiEditModal/ScriptImportOnline').default
  const { SheetHost } = ui.load('@/xr/SheetHost')
  const editor = React.createRef()
  const enter = text => act(async() => { ui.one('Input').onChangeText(text) })
  const submit = () => act(async() => { ui.find('Button')[1].props.onPress() })
  await ui.render(h(SheetHost, null, h(Dialog, { ref: editor })))
  await act(async() => { editor.current.show() })
  await enter('bad link')
  await submit()
  assert.equal(fetches.length, 0)
  assert.equal(ui.one('Input').value, 'bad link')
  await enter(url + '/invalid')
  await submit()
  assert.equal(ui.one('Input').editable, true)
  await enter(url)
  await submit()
  assert.equal(fetches[0].address, url)
  await act(async() => { ui.find('Button')[0].props.onPress() })
  assert.equal(fetches[0].cancelled, true)
  await act(async() => { fetches[0].complete('/* expired */') })
  assert.deepEqual(imported, [])
  await act(async() => { editor.current.show() })
  await enter(url)
  await submit()
  await act(async() => { fetches[1].complete({ malformed: true }) })
  assert.deepEqual(imported, [])
  await submit()
  await act(async() => { fetches[2].complete('/* fixture */') })
  assert.deepEqual(imported, ['/* fixture */'])
  await ui.unmount()
})

test('single and batch add sheets open on their first command without a frame callback', async() => {
  const writes = []
  const ui = fixture({
    '@/components/MusicAddModal/List': 'Destinations',
    '@/components/MusicMultiAddModal/List': 'Destinations',
    '@/core/list': { addListMusics: async(...args) => { writes.push(args) } },
    '@/store/setting/state': { setting: { 'list.addMusicLocationType': 'top' } },
    '@/utils/tools': { createStyle: id, toast: noop },
  })
  const { SheetHost } = ui.load('@/xr/SheetHost')
  const Single = ui.load('@/components/MusicAddModal').default
  const Multiple = ui.load('@/components/MusicMultiAddModal').default
  const single = React.createRef()
  const multiple = React.createRef()
  const track = { name: 'Song' }
  const other = { name: 'Other' }
  const raf = global.requestAnimationFrame
  global.requestAnimationFrame = () => { assert.fail('Unexpected animation-frame dependency') }
  try {
    await ui.render(h(SheetHost, null, h(Single, { ref: single }), h(Multiple, { ref: multiple })))
    await act(async() => { single.current.show({ musicInfo: track, listId: '', isMove: false }) })
    assert.equal(ui.one('Destinations').musicInfo, track)
    await act(async() => { ui.one('Destinations').onPress({ id: 'favorite' }) })
    await act(async() => { multiple.current.show({ selectedList: [track, other], listId: 'L', isMove: false }) })
    assert.equal(ui.one('Destinations').listId, 'L')
    await act(async() => { ui.one('Destinations').onPress({ id: 'playlist' }) })
    assert.deepEqual(writes, [['favorite', [track], 'top'], ['playlist', [track, other], 'top']])
    assert.equal(ui.find('Destinations').length, 0)
  } finally {
    global.requestAnimationFrame = raf
    await ui.unmount()
  }
})
