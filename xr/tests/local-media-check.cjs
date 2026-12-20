// node --test xr/tests/local-media-check.cjs
// Fake filesystem, native media module, and modal rendering. Files and URIs are fixtures.
const { test } = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const { compileFunction } = require('node:vm')
const ts = require('typescript')

const root = path.resolve(__dirname, '../..')
const filePath = '/fixtures/library/fixture.flac'
const missingPath = '/fixtures/library/missing.flac'
const deniedPath = 'content://fixture/denied.flac'
const tag = { name: 'Fixture title', singer: 'Fixture artist', albumName: 'Fixture album', interval: 83, ext: 'flac' }
const embedded = '[00:01.00] Embedded lyric'
const sidecar = '[00:02.00] Sidecar lyric'
const cover = '/fixtures/cache/embedded.png'
const tempCover = '/fixtures/temp/replacement.png'
const flush = () => new Promise(resolve => setImmediate(resolve))

function load(file, mocks, globals = {}) {
  const filename = path.join(root, file)
  const { outputText } = ts.transpileModule(fs.readFileSync(filename, 'utf8'), {
    fileName: filename,
    compilerOptions: {
      module: ts.ModuleKind.CommonJS,
      target: ts.ScriptTarget.ES2021,
      jsx: ts.JsxEmit.ReactJSX,
      esModuleInterop: true,
    },
  })
  const exports = {}
  const execute = compileFunction(outputText, ['exports', 'require', ...Object.keys(globals)], { filename })
  execute(exports, name => {
    assert.ok(Object.hasOwn(mocks, name), 'Unmocked dependency ' + name)
    return mocks[name]
  }, ...Object.values(globals))
  return exports
}

function fixture() {
  const calls = []
  const record = name => (...args) => { calls.push([name, ...args]) }
  const globals = { global: { i18n: { t: key => key } } }
  const data = { lyric: embedded, sidecar, cover, tag: { ...tag } }
  const checkFile = uri => {
    if (uri === deniedPath) throw Object.assign(new Error('Permission denied'), { code: 'EACCES' })
    if (uri !== filePath) throw Object.assign(new Error('File missing'), { code: 'ENOENT' })
  }
  const access = (name, fn) => async(uri, ...args) => {
    record(name)(uri, ...args)
    checkFile(uri)
    return fn(...args)
  }
  const native = {
    async readMetadata(uri) {
      record('readMetadata')(uri)
      // Android's ReadMetadata callable returns null when reading fails.
      return uri === filePath ? { ...data.tag } : null
    },
    readPic: access('readPic', () => data.cover),
    readLyric: access('readLyric', allowSidecar => (allowSidecar && data.sidecar) || data.lyric),
    writeMetadata: access('writeMetadata', value => Object.assign(data.tag, value)),
    writePic: access('writePic', value => { data.cover = value }),
    writeLyric: access('writeLyric', value => { data.lyric = value }),
  }
  const files = {
    temporaryDirectoryPath: '/fixtures/cache',
    unlink: async uri => record('unlink')(uri),
    existsFile: async uri => uri === filePath,
    stat: access('stat', () => ({ name: 'fixture.flac' })),
    extname: name => path.extname(name).slice(1),
    readDir: async uri => {
      record('readDir')(uri)
      if (uri === deniedPath) checkFile(uri)
      return [
        { path: filePath, name: 'fixture.flac', mimeType: 'audio/flac' },
        { path: missingPath, name: 'missing.ogg', mimeType: 'application/ogg' },
        { path: '/fixtures/library/note.txt', name: 'note.txt', mimeType: 'text/plain' },
      ]
    },
  }
  const library = load('node_modules/react-native-local-media-metadata/src/index.ts', {
    'react-native': { NativeModules: { LocalMediaMetadata: native } },
  })
  const metadata = load('src/utils/localMediaMetadata.ts', {
    '@/utils/fs': files,
    'react-native-local-media-metadata': library,
  })
  const unavailable = name => async() => {
    record(name)()
    throw new Error('Offline fixture')
  }
  const local = load('src/core/music/local.ts', {
    '@/utils/data': { saveLyric: record('saveLyric'), saveMusicUrl: record('saveMusicUrl') },
    '@/core/list': { updateListMusics: record('updateListMusics') },
    './utils': {
      buildLyricInfo: async value => ({ ...value, rawlrcInfo: value }),
      getCachedLyricInfo: async() => data.cachedLyric,
      getOnlineOtherSourceMusicUrlByLocal: unavailable('offlineUrl'),
      getOnlineOtherSourceLyricByLocal: unavailable('offlineLyric'),
      getOnlineOtherSourcePicByLocal: unavailable('offlinePic'),
      getOtherSource: async() => [],
    },
    '@/utils/music': load('src/utils/music.ts', { './fs': files }),
    '@/utils/localMediaMetadata': metadata,
    '@/utils/fs': files,
    '@/xr/audition': { auditionLyrics: new Map() },
  })
  const track = (uri = filePath, picUrl = '') => ({
    id: uri, name: tag.name, source: 'local', singer: tag.singer, meta: { filePath: uri, picUrl },
  })
  const tools = { createStyle: value => value, toast: record('toast'), TEMP_FILE_PATH: '/fixtures/temp/' }
  const log = { warn: record('warn'), error: record('error') }
  const common = load('src/utils/common.ts', {})
  return { calls, record, globals, data, native, files, metadata, local, track, tools, log, common }
}

test('local playback keeps the file path and reads embedded artwork into the image cache', async() => {
  const { calls, local, track } = fixture()
  const request = { musicInfo: track(), isRefresh: false }
  assert.equal(await local.getMusicUrl(request), filePath)
  assert.equal(await local.getPicUrl(request), 'file://' + cover)
  assert.equal(await local.getPicUrl(request), 'file://' + cover)
  assert.deepEqual(calls, [
    ['unlink', '/fixtures/cache/local-media-metadata'],
    ['readPic', filePath, '/fixtures/cache/local-media-metadata'],
    ['readPic', filePath, '/fixtures/cache/local-media-metadata'],
  ])
})

test('playback requests sidecar lyrics and parses embedded timed and translated lyrics when no sidecar exists', async() => {
  const { calls, data, local, track } = fixture()
  const request = { musicInfo: track(), isRefresh: false }
  assert.equal((await local.getLyricInfo(request)).lyric, sidecar)
  const translated = '[00:01.00] Translated lyric'
  const timed = '[00:01.00]<0,200>Embedded lyric'
  const encode = value => Buffer.from(value).toString('base64')
  data.sidecar = ''
  data.lyric = embedded + '\n[awlrc:tlrc:' + encode(translated) + ',awlrc:' + encode(timed) + ']'
  const info = { lyric: embedded, tlyric: translated, lxlyric: timed }
  assert.deepEqual(await local.getLyricInfo(request), { ...info, rawlrcInfo: info })
  assert.deepEqual(calls, [['readLyric', filePath, true], ['readLyric', filePath, true]])
})

test('unavailable files fail playback cleanly and denied native reads can use existing local cache entries', async() => {
  const { calls, data, local, track, metadata } = fixture()
  await assert.rejects(
    local.getMusicUrl({ musicInfo: track(missingPath), isRefresh: false, allowToggleSource: false }),
    /failed/,
  )
  assert.deepEqual(calls, [['offlineUrl']])
  data.cachedLyric = { lyric: embedded }
  const request = { musicInfo: track(deniedPath, 'file:///fixtures/cached-cover.png'), isRefresh: false }
  assert.equal(await local.getPicUrl(request), request.musicInfo.meta.picUrl)
  assert.equal((await local.getLyricInfo(request)).lyric, embedded)
  assert.ok(!calls.some(([name]) => name === 'offlineLyric' || name === 'offlinePic'))
  assert.equal(await metadata.readMetadata(missingPath), null)
  await assert.rejects(metadata.scanAudioFiles(deniedPath), { code: 'EACCES' })
})

function loadImporter(f, actions = {}, initialList = []) {
  const fetchingListStatus = {}
  const lists = load('src/utils/listManage.ts', {
    '@/utils/data': { getListMusics: async() => initialList },
    '@/utils/common': f.common,
    '@/config/constant': {},
  })
  return load('src/screens/Home/Views/Mylist/MyList/listAction.ts', {
    '@/core/list': {
      async addListMusics(...args) {
        f.record('add')(...args)
        await lists.listMusicAdd(...args)
      },
      getListMusics: lists.getListMusics,
      async removeListMusics(...args) {
        f.record('remove')(...args)
        await lists.listMusicRemove(...args)
      },
      setFetchingListStatus(id, status) {
        fetchingListStatus[id] = status
        f.record('fetching')(id, status)
      },
      async updateListMusics(...args) {
        f.record('update')(...args)
        await lists.listMusicUpdateInfo(...args)
      },
      ...actions,
    },
    '@/core/syncSourceList': {},
    '@/screens/Home/Views/Setting/settings/Backup/actions': {},
    '@/store/setting/state': { setting: { 'list.addMusicLocationType': 'bottom' } },
    '@/store/list/state': { fetchingListStatus },
    '@/utils/tools': f.tools,
    '@/utils/log': { log: f.log },
    '@/utils': f.common,
    '@/utils/localMediaMetadata': f.metadata,
  }, f.globals).handleImportMediaFile
}

test('folder import filters entries, adds filename placeholders, and applies the native tag read result', async() => {
  const f = fixture()
  const handleImportMediaFile = loadImporter(f)
  await handleImportMediaFile({ id: 'fixture-list' }, '/fixtures/library')
  const findCall = name => f.calls.find(call => call[0] === name)
  const [, listId, added, position] = findCall('add')
  assert.equal(listId, 'fixture-list')
  assert.equal(position, 'bottom')
  assert.deepEqual(added.map(({ id, name }) => ({ id, name })), [
    { id: filePath, name: 'fixture' }, { id: missingPath, name: 'missing' },
  ])
  const { id, musicInfo } = findCall('update')[1][0]
  assert.equal(id, listId)
  assert.deepEqual(musicInfo, {
    ...f.track(),
    interval: '01:23',
    meta: { filePath, songId: filePath, albumName: tag.albumName, ext: 'flac', picUrl: '' },
  })
  assert.deepEqual(findCall('remove'), ['remove', listId, [missingPath]])
  assert.deepEqual(f.calls.filter(([name]) => name === 'fetching'), [
    ['fetching', listId, true], ['fetching', listId, false],
  ])
})

test('folder import deduplicates path IDs and cleans up only the newly inserted unreadable entry', async() => {
  const f = fixture()
  const newUnreadablePath = '/fixtures/library/new.ogg'
  f.files.readDir = async() => [
    { path: missingPath, name: 'existing.ogg', mimeType: 'audio/ogg' },
    { path: newUnreadablePath, name: 'new.ogg', mimeType: 'audio/ogg' },
    { path: filePath, name: 'fixture.flac', mimeType: 'audio/flac' },
    { path: filePath, name: 'different-name.flac', mimeType: 'audio/flac' },
    { path: missingPath, name: 'existing-copy.ogg', mimeType: 'audio/ogg' },
  ]
  const original = { ...f.track(missingPath, cover), name: 'User title', singer: 'User artist', interval: '02:36' }
  const before = f.track('/fixtures/library/before.flac')
  const after = f.track('/fixtures/library/after.flac')
  const list = { id: 'fixture-list' }
  const remaining = [before, original, after]
  const handleImportMediaFile = loadImporter(f, {}, remaining)
  await handleImportMediaFile(list, '/fixtures/library')
  const add = f.calls.find(([name]) => name === 'add')
  assert.deepEqual(add[2].map(music => [music.id, music.name]), [
    [missingPath, 'existing'], [newUnreadablePath, 'new'], [filePath, 'fixture'],
  ])
  assert.deepEqual(f.calls.filter(([name]) => name === 'readMetadata').map(([, id]) => id), [
    missingPath, newUnreadablePath, filePath,
  ])
  assert.deepEqual(f.calls.find(([name]) => name === 'remove'), ['remove', list.id, [newUnreadablePath]])
  assert.deepEqual(remaining.map(music => music.id), [before.id, original.id, after.id, filePath])
  assert.equal(remaining[1], original)
  assert.equal(remaining[1].name, 'User title')
  assert.equal(remaining[1].meta.picUrl, cover)
})

test('folder cancellation and concurrent confirmations do not start a second import; denied scans can be retried', async() => {
  const f = fixture()
  const handleImportMediaFile = loadImporter(f)
  const list = { id: 'fixture-list' }
  await handleImportMediaFile(list, '')
  assert.deepEqual(f.calls, [])
  const denied = handleImportMediaFile(list, deniedPath)
  await handleImportMediaFile(list, '/fixtures/library')
  await denied
  assert.deepEqual(f.calls.filter(([name]) => name !== 'error'), [
    ['fetching', list.id, true],
    ['readDir', deniedPath],
    ['toast', 'list_import_tip__failed', 'long'],
    ['fetching', list.id, false],
  ])
  assert.equal(f.calls.find(([name]) => name === 'error')[2].code, 'EACCES')
  await handleImportMediaFile(list, '/fixtures/library')
  assert.equal(f.calls.filter(([name]) => name === 'add').length, 1)
})

test('native metadata rejection is counted per file and storage update failure resets import state', async() => {
  const f = fixture()
  const readMetadata = f.native.readMetadata
  f.native.readMetadata = async uri => {
    if (uri === missingPath) throw new Error('Tag reading failed')
    return readMetadata(uri)
  }
  const list = { id: 'fixture-list' }
  const handleImportMediaFile = loadImporter(f)
  await handleImportMediaFile(list, '/fixtures/library')
  assert.equal(f.calls.find(([name]) => name === 'update')[1][0].musicInfo.id, filePath)
  assert.deepEqual(f.calls.find(([name]) => name === 'remove'), ['remove', list.id, [missingPath]])
  assert.deepEqual(f.calls.filter(([name]) => name === 'toast').at(-1), [
    'toast', 'list_select_local_file_result_failed_tip', 'long',
  ])

  f.calls.length = 0
  const importWithFailedUpdate = loadImporter(f, {
    async updateListMusics() { throw new Error('List update failed') },
  })
  await importWithFailedUpdate(list, '/fixtures/library')
  assert.deepEqual(f.calls.filter(([name]) => name === 'toast').map(([, key]) => key), [
    'list_select_local_file_temp_add_tip', 'list_import_tip__failed',
  ])
  assert.deepEqual(f.calls.at(-1), ['fetching', list.id, false])
})

test('successful import keeps the list busy until the metadata update commits', async() => {
  const f = fixture()
  f.native.readMetadata = async() => ({ ...tag })
  let finishUpdate
  const handleImportMediaFile = loadImporter(f, {
    updateListMusics: () => new Promise(resolve => { finishUpdate = resolve }),
  })
  const list = { id: 'fixture-list' }
  const importing = handleImportMediaFile(list, '/fixtures/library')
  await flush()
  await handleImportMediaFile(list, '/fixtures/library')
  assert.equal(f.calls.filter(([name]) => name === 'readDir').length, 1)
  assert.deepEqual(f.calls.at(-1), ['toast', 'list_select_local_file_temp_add_tip', 'long'])
  finishUpdate()
  await importing
  assert.deepEqual(f.calls.slice(-2), [
    ['toast', 'list_select_local_file_result_tip', 'long'],
    ['fetching', list.id, false],
  ])
})

function editModal(f) {
  const hooks = []
  const frames = []
  const states = []
  const modalRef = {}
  let index = 0
  let form
  const react = {
    forwardRef: render => render,
    useRef: initial => hooks[index++] ??= { current: initial },
    useImperativeHandle: (ref, getHandle) => { ref.current = getHandle() },
    useState: initial => {
      const slot = index++
      hooks[slot] ??= initial
      return [hooks[slot], value => {
        hooks[slot] = value
        states.push(value)
      }]
    },
  }
  const ConfirmAlert = Symbol('ConfirmAlert')
  const MetadataForm = Symbol('MetadataForm')
  const jsx = (type, props) => {
    if (type === ConfirmAlert) props.ref.current = { setVisible: f.record('visible') }
    if (type === MetadataForm) {
      props.ref.current = {
        setForm(uri, value) { assert.equal(uri, filePath); form = { ...value } },
        getForm: () => ({ ...form }),
      }
    }
    return props
  }
  const Edit = load('src/components/MetadataEditModal/index.tsx', {
    react,
    'react/jsx-runtime': { jsx, jsxs: jsx },
    'react-native': {},
    '@/components/common/ConfirmAlert': ConfirmAlert,
    '@/components/common/Text': {},
    '@/utils/tools': f.tools,
    '@/utils/localMediaMetadata': f.metadata,
    '@/utils/hooks': { useUnmounted: () => ({ current: false }) },
    './MetadataForm': { default: MetadataForm, defaultData: {}, __esModule: true },
    '@/utils/log': { log: f.log },
    '@/utils': f.common,
    '@/utils/fs': f.files,
    '@/xr/platform': { isSpatial: true },
  }, { ...f.globals, requestAnimationFrame: fn => frames.push(fn) }).default
  const render = () => {
    index = 0
    return Edit({ onUpdate: f.record('onUpdate') }, modalRef)
  }
  return {
    async show() {
      render()
      modalRef.current.show(filePath)
      const modal = render()
      frames.shift()?.()
      await flush()
      frames.shift()()
      states.length = 0
      return modal.onConfirm
    },
    readForm: () => ({ ...form }),
    assignForm: value => Object.assign(form, value),
    states,
  }
}

test('metadata editor loads embedded values, validates the title, and writes changed fields only', async() => {
  const f = fixture()
  const modal = editModal(f)
  const save = await modal.show()
  const initial = {
    name: tag.name, singer: tag.singer, albumName: tag.albumName, interval: '01:23', pic: cover, lyric: embedded,
  }
  assert.deepEqual(modal.readForm(), initial)
  assert.deepEqual(f.calls.find(([name]) => name === 'readLyric'), ['readLyric', filePath, false])
  f.calls.length = 0
  modal.assignForm({ name: '' })
  await save()
  assert.deepEqual(f.calls, [['toast', 'metadata_edit_modal_tip', 'long']])
  f.calls.length = 0
  const edits = { name: 'Edited track', pic: tempCover, lyric: '[00:05.00] Edited lyric' }
  modal.assignForm(edits)
  await save()
  assert.deepEqual(f.calls, [
    ['writeMetadata', filePath, { name: edits.name, singer: initial.singer, albumName: initial.albumName }, false],
    ['writePic', filePath, tempCover],
    ['unlink', tempCover],
    ['writeLyric', filePath, edits.lyric],
    ['toast', 'metadata_edit_modal_success', 'long'],
    ['visible', false],
    ['onUpdate', { ...initial, ...edits }],
  ])
  assert.deepEqual(modal.states, [true, false])
  assert.equal((await f.metadata.readMetadata(filePath)).name, edits.name)
  assert.equal(await f.metadata.readLyric(filePath, false), edits.lyric)
  assert.equal(await f.metadata.readLyric(filePath), sidecar)
})

test('metadata editor saves an unchanged form without touching the file and keeps a failed edit open', async() => {
  const f = fixture()
  const modal = editModal(f)
  let save = await modal.show()
  f.calls.length = 0
  await save()
  assert.deepEqual(f.calls, [['visible', false], ['onUpdate', modal.readForm()]])
  save = await modal.show()
  modal.assignForm({ name: 'Write denied', lyric: 'Unsaved' })
  f.native.writeMetadata = async uri => {
    f.record('denyWrite')(uri)
    throw new Error('Permission denied')
  }
  f.calls.length = 0
  await save()
  assert.deepEqual(f.calls, [
    ['denyWrite', filePath],
    ['error', 'save (' + filePath + ') metadata failed: \nPermission denied'],
    ['toast', 'metadata_edit_modal_failed', 'long'],
  ])
  assert.deepEqual(modal.states, [true, false])
  assert.equal(modal.readForm().name, 'Write denied')
  assert.equal(f.data.tag.name, tag.name)
})
