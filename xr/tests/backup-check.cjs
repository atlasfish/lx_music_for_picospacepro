// Run with node xr/tests/backup-check.cjs. Only application source is read
// from disk. Playlist state, picker paths, gzip buffers and writes stay in RAM.
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const { gzipSync, gunzipSync } = require('node:zlib')
const ts = require('typescript')
global.i18n = { t: key => key }
const settle = () => new Promise(resolve => setImmediate(resolve))
const compiled = new Map()
function load(file, mocks) {
  if (!compiled.has(file)) {
    const source = readFileSync(resolve(__dirname, '../../src', file + '.ts'), 'utf8')
    const js = ts.transpileModule(source, {
      compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020, esModuleInterop: true },
    }).outputText
    compiled.set(file, new Function('exports', 'require', js))
  }
  const exports = {}
  compiled.get(file)(exports, name => {
    assert.ok(Object.hasOwn(mocks, name), 'Unmocked service ' + name)
    return mocks[name]
  })
  return exports
}
const utils = load('utils/index', {
  './common': load('utils/common', {}), he: {}, '@/utils/simplify-chinese-main': {},
})
const track = { id: 'fixture', name: '测试', singer: '', source: 'local', meta: { filePath: '/fixture/song.mp3' } }
const part = { id: 'new', name: '新歌单', list: [track] }
const success = 'setting_backup_part_import_list_tip_success'
const failed = 'setting_backup_part_import_list_tip_error'
function fixture({ confirm = true, deny = false, reject = false } = {}) {
  const files = new Map()
  const messages = []
  const prompts = []
  const writes = []
  const state = { defaultList: { id: 'default', name: '试听' }, loveList: { id: 'love', name: '收藏' },
    userList: [{ id: 'existing', name: '原名', locationUpdateTime: null }] }
  state.allList = [state.defaultList, state.loveList, ...state.userList]
  const io = {
    temporaryDirectoryPath: 'memory',
    writeFile: async (key, data) => files.set(key, data),
    readFile: async key => {
      if (!files.has(key)) throw new Error('ENOENT')
      return files.get(key)
    },
    unlink: async key => files.delete(key),
    gzipFile: async (input, output) => {
      if (deny) throw new Error('EACCES')
      files.set(output, gzipSync(files.get(input)))
    },
    unGzipFile: async (input, output) => files.set(output, gunzipSync(files.get(input)).toString()),
  }
  const tools = load('utils/tools', {
    'react-native': { Platform: { constants: {} }, NativeModules: { LXRoom: {
      message: msg => messages.push(msg), longMessage: msg => messages.push(['long', msg]),
    } }, AppState: { currentState: 'active' } },
    '@/utils/fs': io, './index': utils, '@/xr/platform': { isSpatial: true },
    '@/xr/notice': { showNotice: async info => {
      prompts.push(info)
      if (confirm === 'copy') { info.never.onPress(); return false }
      return confirm
    } },
    '@react-native-clipboard/clipboard': {}, '@/config/constant': {}, '@/utils/nativeModules/utils': {},
    '@/utils/musicSdk': {}, '@/plugins/storage': {}, 'react-native-background-timer': {}, './pixelRatio': {},
    'react-native-quick-md5': {}, '@/utils/windowSizeTools': {},
  })
  const core = { getListMusics: async id => id === 'love' ? [] : [track] }
  for (const method of ['overwriteList', 'overwriteListFull', 'overwriteListMusics', 'createList']) {
    core[method] = async (...args) => {
      if (reject) throw new Error('Write rejected')
      writes.push([method, ...args])
    }
  }
  const actions = load('screens/Home/Views/Setting/settings/Backup/actions', {
    '@/xr/platform': { isSpatial: true },
    '@/utils': utils, '@/utils/tools': tools, '@/store/list/state': state, '@/core/list': core,
    '@/config/constant': { LIST_IDS: { DEFAULT: 'default' } }, '@/utils/log': { log: { error() {} } },
  })
  const menu = load('screens/Home/Views/Mylist/MyList/listAction', {
    '@/screens/Home/Views/Setting/settings/Backup/actions': actions, '@/utils': utils, '@/utils/tools': tools,
    '@/core/list': core, '@/core/syncSourceList': {}, '@/utils/log': {}, '@/utils/localMediaMetadata': {},
    '@/store/setting/state': {}, '@/store/list/state': state,
  })
  async function restore(value, position) {
    files.set('data.json', JSON.stringify(value))
    if (position === undefined) actions.handleImportList('data.json')
    else menu.handleImport('data.json', position)
    await settle()
  }
  return { files, actions, state, messages, prompts, writes, tools, menu, restore }
}

test('foreground spatial import notices share one surface, including multiline and extended hints', () => {
  const { tools, messages } = fixture()
  tools.toast('Reading file\nThis can take a while')
  tools.toast('Import complete')
  tools.toast('Long status', 'long')
  tools.toast('a'.repeat(80))
  assert.deepEqual(messages, ['Reading file\nThis can take a while', 'Import complete', ['long', 'Long status'], 'a'.repeat(80)])
})

test('full backup and playlist menu gzip round trips stay independent', async () => {
  const f = fixture()
  f.actions.handleExportList('mem')
  f.menu.handleExport(f.state.userList[0], 'mem')
  await settle()
  assert.deepEqual([...f.files.keys()].sort(), ['mem/lx_list.lxmc', 'mem/lx_list_part_原名.lxmc'])
  assert.equal(f.messages.filter(m => m.endsWith('export_list_tip_success')).length, 2)
  f.actions.handleImportList('mem/lx_list.lxmc')
  f.menu.handleImport('mem/lx_list_part_原名.lxmc', 0)
  await settle()
  const full = f.writes.find(([key]) => key === 'overwriteListFull')[1]
  assert.deepEqual(full.defaultList, [track])
  assert.deepEqual(full.loveList, [])
  assert.deepEqual(full.userList[0].list, [track])
  assert.equal(f.writes.find(([key]) => key === 'overwriteList')[1].name, '原名')
  assert.equal(f.messages.filter(m => m === success).length, 2)
  assert.equal(f.files.size, 2)
})

test('cancel full restore or single overwrite without creating a copy', async () => {
  const f = fixture({ confirm: false })
  await f.restore({ type: 'playList_v2', data: [part] })
  await f.restore({ type: 'playListPart_v2', data: { ...part, id: 'existing' } }, 0)
  assert.equal(f.prompts.length, 2)
  assert.deepEqual(f.prompts.map(p => [p.title, p.cancel, p.confirm]), [
    ['setting_backup_part_import_list', 'cancel', 'setting_backup_all_import'],
    ['setting_backup_part_import_list', 'cancel', 'sync__mode_overwrite_label'],
  ])
  assert.deepEqual(f.writes, [])
  assert.ok(!f.messages.includes(success))
  assert.ok(!f.messages.includes(failed))
})

test('only the explicit new-list choice creates a copy with a fresh id', async () => {
  const f = fixture({ confirm: 'copy' })
  await f.restore({ type: 'playListPart_v2', data: { ...part, id: 'existing' } }, 0)
  assert.equal(f.prompts[0].never.label, 'list_create')
  assert.equal(f.writes.length, 1)
  assert.equal(f.writes[0][0], 'createList')
  assert.equal(f.writes[0][1].id, undefined)
  assert.equal(f.writes[0][1].name, part.name)
  assert.equal(f.messages.at(-1), success)
})

test('invalid, incomplete and ambiguous backups never overwrite even the first valid list', async () => {
  const f = fixture()
  const existing = { ...part, id: 'existing', list: [] }
  for (const invalid of [null, {}, existing, { ...part, list: 'bad' }, { ...part, list: [{}] }, { ...part, list: [{ ...track, meta: {} }] }]) {
    await f.restore({ type: 'playList_v2', data: [existing, invalid] })
    assert.equal(f.messages.at(-1), failed)
  }
  f.files.set('bad.lxmc', 'broken')
  f.files.set('bad.json', '{')
  for (const name of ['bad.lxmc', 'bad.json', 'missing.json']) {
    f.actions.handleImportList(name)
    await settle()
    assert.equal(f.messages.at(-1), failed)
  }
  assert.equal(f.prompts.length, 0)
  assert.deepEqual(f.writes, [])
  assert.ok(!f.messages.includes(success))
})

test('unsupported type and full file in single menu show only the appropriate failure dialog', async () => {
  const f = fixture()
  await f.restore({ type: 'setting_v2' })
  await f.restore({ type: 'playList_v2', data: [part] }, 0)
  assert.deepEqual(f.prompts.map(p => p.message), ['list_import_tip__setting', 'list_import_tip__playlist'])
  assert.deepEqual(f.writes, [])
  assert.ok(!f.messages.includes(success))
})

test('permission denial cleans temporary data and rejected library writes never announce success', async () => {
  const f = fixture({ deny: true, reject: true })
  f.actions.handleExportList('denied')
  f.menu.handleExport(f.state.userList[0], 'denied')
  await settle()
  assert.equal(f.files.size, 0)
  assert.equal(f.messages.filter(m => m.endsWith('export_list_tip_failed: EACCES')).length, 2)
  await f.restore({ type: 'playListPart_v2', data: part })
  await f.restore({ type: 'playList_v2', data: [part] })
  assert.equal(f.messages.filter(m => m === failed).length, 2)
  assert.ok(!f.messages.some(m => m.endsWith('_success')))
})

test('legacy, double-encoded JSON, content URI, deduplication and insertion position', async () => {
  const f = fixture()
  const old = { name: 'Song', source: 'kw', songmid: 42, types: [], _types: {} }
  f.files.set('content://fixture', JSON.stringify(JSON.stringify({ type: 'defautlList', data: { list: [old, old] } })))
  f.actions.handleImportList('content://fixture', 'Lx.JSON')
  await settle()
  const [key, id, tracks] = f.writes[0]
  assert.equal(key, 'overwriteListMusics')
  assert.equal(id, 'default')
  assert.deepEqual(tracks.map(t => t.id), ['kw_42'])
  await f.restore({ type: 'playListPart', data: { ...part, list: [old] } }, 0)
  assert.equal(f.writes[1][1].position, 0)
  await f.restore({ type: 'allData_v2', playList: [part] })
  assert.deepEqual(f.writes[2][1].userList.map(l => l.id), ['existing', 'new'])
})
