// node --test --test-concurrency=1 xr/tests/catalog-check.cjs
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { createRequire } = require('node:module')
const { resolve } = require('node:path')
const { compileFunction } = require('node:vm')
const ts = require('typescript')

const deps = createRequire(resolve(__dirname, '../build/panel-tests/package.json'))
const React = deps('react')
const { act, create } = deps('react-test-renderer')
const h = React.createElement
const t = (key, values) => values ? [key, values] : key
const track = { id: 'wy_track', source: 'wy', name: 'Fixture track', singer: 'Fixture artist' }
const secondTrack = { ...track, id: 'wy_second' }
const oldTrack = { songmid: 'fixture-provider-id' }

function load(file, dependencies, globals = {}) {
  const filename = resolve(__dirname, '../../src', file)
  const { outputText } = ts.transpileModule(readFileSync(filename, 'utf8'), {
    compilerOptions: {
      module: ts.ModuleKind.CommonJS,
      target: ts.ScriptTarget.ES2021,
      jsx: ts.JsxEmit.ReactJSX,
      esModuleInterop: true,
    },
  })
  const mocks = { react: React, 'react/jsx-runtime': deps('react/jsx-runtime'), ...dependencies }
  const findDependency = name => {
    assert.ok(Object.hasOwn(mocks, name), 'Unexpected dependency ' + name)
    return mocks[name]
  }
  const execute = compileFunction(outputText, ['exports', 'require', 'global', 'console', 'setTimeout'], { filename })
  const exports = {}
  execute(exports, findDependency, { i18n: { t } }, { log() {} }, globals.setTimeout ?? setTimeout)
  return exports
}

const onlineActions = 'components/OnlineList/listAction.ts'
const savedActions = 'screens/Home/Views/Mylist/MusicList/listAction.ts'

test('A03 refreshing discovery discards later cached and in-flight pages only for the same filter', async () => {
  const requests = []
  let release
  const api = { getList: async (sort, tag, page) => {
    requests.push([sort, tag, page])
    if (page === 3 && !release) return new Promise(resolve => { release = resolve })
    return { list: [requests.length] }
  } }
  const { getList } = load('core/songlist.ts', {
    '@/store/songlist/state': {}, '@/store/songlist/action': {}, '@/utils': {},
    './trackPages': { createTrackPages: () => assert.fail.bind(null, 'Unexpected detail lookup') },
    '@/utils/musicSdk': { kw: { songList: api }, mg: { songList: api } },
  })
  const page = (n, refresh = false) => getList('kw', '', 'new', n, refresh)
  await page(1)
  const old = await page(2)
  assert.equal(await page(2), old)
  const pending = page(3)
  const others = () => Promise.all([
    getList('mg', '', 'new', 2), getList('kw', '', 'hot', 2), getList('kw', 'jazz', 'new', 2),
  ])
  const original = await others()
  await page(1, true)
  assert.notEqual(await page(2), old)
  const current = await page(3)
  release({ list: ['obsolete'] })
  await pending
  assert.equal(await page(3), current)
  assert.deepEqual(await others(), original)
  assert.deepEqual(requests.map(r => r[2]), [1, 2, 3, 2, 2, 2, 1, 2, 3])
})

function catalog(overrides = {}, file = onlineActions) {
  return load(file, {
    '@/config/constant': { LIST_IDS: { DEFAULT: 'fixture-default' } },
    '@/core/list': {},
    '@/core/player/player': {},
    '@/core/player/tempPlayList': {},
    '@/store/setting/state': { setting: {} },
    '@/utils/listManage': {},
    '@/utils/tools': {},
    '@/core/dislikeList': {},
    '@/store/player/state': {},
    '@/utils/musicSdk': {},
    '@/utils': { toOldMusicInfo: () => oldTrack },
    '@/utils/data': {},
    ...overrides,
  })
}

test('A06 single and selected online tracks go to the temporary queue in selection order', () => {
  const events = []
  const { handlePlayLater } = catalog({
    '@/core/player/tempPlayList': { addTempPlayList: entries => events.push(entries) },
  })
  const exitSelect = () => events.push('exit')
  handlePlayLater(track, [], exitSelect)
  handlePlayLater(track, [secondTrack, track], exitSelect)
  assert.deepEqual(events, [
    [{ listId: '', musicInfo: track }],
    [{ listId: '', musicInfo: secondTrack }, { listId: '', musicInfo: track }],
    'exit',
  ])
})

test('A06 play waits for insertion and locates the track in the default list', async () => {
  const events = []
  const { handlePlay } = catalog({
    '@/core/list': { addListMusics: async (...args) => { events.push(['add', ...args]) } },
    '@/core/player/player': { playList: (...args) => events.push(['play', ...args]) },
    '@/store/setting/state': { setting: { 'list.addMusicLocationType': 'bottom' } },
    '@/utils/listManage': { getListMusicSync: () => [secondTrack, track] },
  })
  handlePlay(track)
  await Promise.resolve()
  handlePlay({ ...track, id: 'not-in-list' })
  await Promise.resolve()
  assert.deepEqual(events, [
    ['add', 'fixture-default', [track], 'bottom'],
    ['play', 'fixture-default', 1],
    ['add', 'fixture-default', [{ ...track, id: 'not-in-list' }], 'bottom'],
  ])
})

test('A06/L04 opens available source detail links and skips unavailable ones', async () => {
  const calls = []
  const url = 'https://example.invalid/track/fixture'
  for (const file of [onlineActions, savedActions]) {
    const { handleShowMusicSourceDetail } = catalog({
      '@/utils/musicSdk': { wy: { getMusicDetailPageUrl: item => {
        assert.equal(item, oldTrack)
        return url
      } } },
      '@/utils/tools': { openUrl: value => calls.push(value) },
    }, file)
    await handleShowMusicSourceDetail(track)
    await handleShowMusicSourceDetail({ ...track, source: 'local' })
  }
  assert.deepEqual(calls, [url, url])
})

test('L04 clears the selected track URL cache at every quality and reports storage errors', async () => {
  const keys = ['128k', '320k', 'flac', 'flac24bit'].map(quality => `music-url:${track.id}_${quality}`)
  const unrelated = [
    [`music-url:${secondTrack.id}_128k`, 'another-track'],
    [`lyrics:${track.id}`, 'lyrics'],
  ]
  for (const file of [onlineActions, savedActions]) {
    const storage = new Map([...keys.map(key => [key, 'fixture-url']), ...unrelated])
    const removed = []
    const toasts = []
    let failure
    const data = load('utils/data.ts', {
      '@/config/constant': { storageDataPrefix: { musicUrl: 'music-url:' } },
      './common': { throttle: callback => callback },
      '@/plugins/storage': {
        getDataMultiple: async lookups => lookups.map(key => [key, storage.get(key)]),
        removeDataMultiple: async lookups => {
          if (failure) throw failure
          removed.push(lookups)
          for (const key of lookups) storage.delete(key)
        },
      },
    })
    const { clearMusicUrl } = catalog({
      '@/utils/data': data,
      '@/utils/tools': { toast: message => toasts.push(message) },
    }, file)

    assert.equal(await data.hasMusicUrlByMusic(track), true)
    await clearMusicUrl(track)
    assert.deepEqual(removed, [keys])
    assert.deepEqual([...storage], unrelated)
    assert.equal(await data.hasMusicUrlByMusic(track), false)
    assert.equal(await data.hasMusicUrlByMusic(secondTrack), true)

    failure = new Error('fixture storage failure')
    await clearMusicUrl(secondTrack)
    assert.deepEqual([...storage], unrelated)
    assert.deepEqual(toasts, [
      'list_remove_cache_success_tip',
      ['list_remove_cache_fail_tip', { msg: failure.message }],
    ])
  }
})

const commentRoot = 'screens/Comment/'

function commentRuntime(provider) {
  const sdk = { wy: { comment: provider } }
  const utils = load(commentRoot + 'utils.ts', {
    '@/utils': { toOldMusicInfo: () => oldTrack },
    '@/utils/musicSdk': sdk,
  })
  return { sdk, utils }
}

test('A07 hot/new comment requests retry transient failures at most twice and skip cancelled retries', async () => {
  const offline = new Error('fixture offline')
  const cancelled = new Error('取消请求')
  const response = { comments: [], page: 2, limit: 15, total: 0, maxPage: 1 }
  const calls = []
  let latestFailures = [offline, offline]
  let hotError = offline
  const { utils } = commentRuntime({
    getComment: async (...args) => {
      calls.push(['new', ...args])
      if (latestFailures.length) throw latestFailures.shift()
      return response
    },
    getHotComment: async (...args) => {
      calls.push(['hot', ...args])
      throw hotError
    },
  })
  assert.equal(await utils.getNewComment(track, 2, 15), response)
  await assert.rejects(utils.getHotComment(track, 1, 15), error => error === offline)
  hotError = cancelled
  await assert.rejects(utils.getHotComment(track, 3, 15), error => error === cancelled)
  assert.deepEqual(calls, [
    ...Array.from({ length: 3 }, () => ['new', oldTrack, 2, 15]),
    ...Array.from({ length: 3 }, () => ['hot', oldTrack, 1, 15]),
    ['hot', oldTrack, 3, 15],
  ])
})

const commentViewMocks = {
  '@/lang': { useI18n: () => key => key },
  '@/store/theme/hook': { useTheme: () => ({}) },
  '@/utils/tools': { createStyle: value => value },
}

test('A07 the spatial comment screen switches from hot to latest and returns to its parent', async () => {
  const popped = []
  const registered = []
  const Comment = load(commentRoot + 'index.tsx', {
    ...commentViewMocks,
    'react-native': { View: 'View', TouchableOpacity: 'TouchableOpacity' },
    'react-native-pager-view': 'PagerView',
    './components/Header': 'Header',
    '@/components/common/Icon': { Icon: 'Icon' },
    './CommentHot': 'HotPage',
    './CommentNew': 'NewPage',
    '@/components/common/Text': 'Text',
    '@/config/constant': { COMPONENT_IDS: { comment: 'comment' } },
    '@/core/common': { setComponentId: (...args) => registered.push(args) },
    '@/components/PageContent': 'PageContent',
    '@/store/player/state': { playMusicInfo: { musicInfo: track } },
    '@/utils/pixelRatio': { scaleSizeH: value => value },
    '@/theme': { BorderWidths: { normal: 1 } },
    '@/xr/platform': { isSpatial: true },
    '@/xr/Panel': { Chip: 'Chip', Feedback: 'Feedback', p: {} },
    '@/navigation': { pop: id => popped.push(id) },
  }).default
  let view
  act(() => { view = create(h(Comment, { componentId: 'fixture-comment-screen' })) })
  const chip = label => view.root.findByProps({ label }).props
  assert.equal(chip('comment_tab_hot').selected, true)
  assert.equal(chip('comment_tab_new').selected, false)
  assert.equal(view.root.findByType('HotPage').props.musicInfo, track)
  assert.equal(view.root.findAllByType('NewPage').length, 0)
  act(() => { chip('comment_tab_new').onPress() })
  assert.equal(chip('comment_tab_hot').selected, false)
  assert.equal(chip('comment_tab_new').selected, true)
  assert.equal(view.root.findByType('NewPage').props.musicInfo, track)
  act(() => { chip('back').onPress() })
  assert.deepEqual(popped, ['fixture-comment-screen'])
  assert.deepEqual(registered, [['comment', 'fixture-comment-screen']])
  act(() => view.unmount())
})

test('A07 nested replies render their text in the comment floor', () => {
  const native = { View: 'View', TouchableOpacity: 'TouchableOpacity', StyleSheet: { create: value => value } }
  const dependencies = {
    ...commentViewMocks,
    'react-native': native,
    '@/components/common/Text': 'Text',
  }
  const CommentText = load(commentRoot + 'components/CommentText.tsx', {
    ...dependencies,
    '@/xr/platform': { isSpatial: true },
  }).default
  const CommentFloor = load(commentRoot + 'components/CommentFloor.tsx', {
    ...dependencies,
    '@/theme': { BorderWidths: { normal: 1 } },
    '@/components/common/Icon': { Icon: 'Icon' },
    '@/utils/pixelRatio': { scaleSizeW: value => value },
    '@/utils/hooks': { useLayout: () => ({}) },
    '@/components/common/Image': 'Image',
    '@/resources/images/defaultUser.jpg': 'fixture-avatar',
    './CommentText': CommentText,
    './CommentImage': 'CommentImage',
  }).default
  const comment = {
    id: 'root', userName: 'author', text: 'original text',
    reply: [{ id: 'reply', userName: 'replier', text: 'reply text', reply: [] }],
  }
  let view
  act(() => { view = create(h(CommentFloor, { comment })) })
  const renderedText = view.root.findAllByType('Text').map(node => node.props.children)
  assert.ok(renderedText.includes('original text'))
  assert.ok(renderedText.includes('replier'))
  assert.ok(renderedText.includes('reply text'))
  act(() => view.unmount())
})

function mountComments(component, provider, onUpdateTotal) {
  const { sdk, utils } = commentRuntime(provider)
  const FlatList = React.forwardRef((props, ref) => h('FlatList', { ...props, ref }, props.ListFooterComponent))
  const panel = load('xr/Panel.tsx', {
    ...commentViewMocks,
    'react-native': { Pressable: 'Pressable', ScrollView: 'ScrollView', View: 'View', StyleSheet: { create: value => value } },
    '@/components/common/Text': 'Text',
    '@/components/common/Icon': { Icon: 'Icon' },
    '@/store/setting/hook': {},
  })
  const List = load(commentRoot + 'components/List.tsx', {
    ...commentViewMocks,
    'react-native': { FlatList, RefreshControl: 'RefreshControl', View: 'View' },
    './CommentFloor': 'CommentFloor',
    '@/components/common/Text': 'Text',
    '@/xr/platform': { isSpatial: true },
    '@/xr/Panel': panel,
  }).default
  const Comment = load(commentRoot + component + '.tsx', {
    './utils': utils,
    '@/utils/musicSdk': sdk,
    './components/List': List,
  }, { setTimeout: queueMicrotask }).default
  return create(h(Comment, { musicInfo: track, onUpdateTotal }))
}

test('A07 initial and next-page errors offer a spatial retry and preserve pagination', async () => {
  for (const [component, method] of [['CommentHot', 'getHotComment'], ['CommentNew', 'getComment']]) {
    const calls = []
    const totals = []
    const first = { id: '1', text: 'page one' }
    const second = { id: '2', text: 'page two' }
    let fail = true
    const provider = {
      [method]: async (item, page, limit) => {
        calls.push([item, page, limit])
        if (fail) throw new Error('fixture offline')
        return { comments: [page === 1 ? first : second], page, limit, total: 2, maxPage: 2 }
      },
    }
    let view
    await act(async () => { view = mountComments(component, provider, total => totals.push(total)) })
    const list = () => view.root.findByType('FlatList').props
    const retry = () => view.root.findByType('Pressable').props
    assert.deepEqual(list().data, [])
    assert.equal(list().ListFooterComponent.props.label, 'list_error')
    assert.equal(retry().accessibilityLabel, 'version_btn_failed')
    assert.equal(retry().style({ pressed: false })[0].minHeight, 56)
    assert.deepEqual(calls.map(([, page]) => page), [1, 1, 1])

    fail = false
    await act(async () => { retry().onPress() })
    assert.deepEqual(list().data, [first])
    assert.deepEqual(totals, [2])

    fail = true
    await act(async () => { list().onEndReached() })
    assert.deepEqual(list().data, [first])
    assert.equal(list().ListFooterComponent.props.label, 'list_error')
    fail = false
    await act(async () => { retry().onPress() })
    assert.deepEqual(list().data, [first, second])
    assert.equal(list().ListFooterComponent.props.label, 'list_end')
    assert.deepEqual(calls.map(([, page]) => page), [1, 1, 1, 1, 2, 2, 2, 2])
    act(() => view.unmount())
  }
})

test('A07 latest comments page forward, deduplicate IDs, and stop at the final page', async () => {
  const initial = { id: 1, text: 'first' }
  const final = { id: '2', text: 'second' }
  const calls = []
  const totals = []
  const provider = {
    getComment: async (item, page, limit) => {
      calls.push([item, page, limit])
      const comments = page === 1 ? [initial] : [{ id: '1', text: 'duplicate' }, final]
      return { comments, page, limit, total: 2, maxPage: 2 }
    },
  }
  let view
  await act(async () => { view = mountComments('CommentNew', provider, total => totals.push(total)) })
  const list = () => view.root.findByType('FlatList').props
  assert.deepEqual(list().data, [initial])
  await act(async () => { list().onEndReached() })
  assert.deepEqual(list().data, [initial, final])
  assert.equal(list().ListFooterComponent.props.label, 'list_end')
  await act(async () => { list().onEndReached() })
  assert.deepEqual(calls, [[oldTrack, 1, 15], [oldTrack, 2, 15]])
  assert.deepEqual(totals, [2])
  act(() => view.unmount())
})

test('A07 an empty hot list reaches the footer and refresh still requests page one', async () => {
  const calls = []
  const totals = []
  const provider = {
    getHotComment: async (item, page, limit) => {
      calls.push([item, page, limit])
      return { comments: [], page, limit, total: 0, maxPage: 1 }
    },
  }
  let view
  await act(async () => { view = mountComments('CommentHot', provider, total => totals.push(total)) })
  const list = () => view.root.findByType('FlatList').props
  assert.deepEqual(list().data, [])
  assert.equal(list().ListFooterComponent.props.label, 'list_end')
  await act(async () => { list().onEndReached() })
  assert.deepEqual(calls, [[oldTrack, 1, 15]])
  await act(async () => { list().refreshControl.props.onRefresh() })
  assert.deepEqual(calls, [[oldTrack, 1, 15], [oldTrack, 1, 15]])
  assert.deepEqual(totals, [0, 0])
  assert.equal(list().ListFooterComponent.props.label, 'list_end')
  act(() => view.unmount())
})
