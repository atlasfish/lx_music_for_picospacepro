// node --test xr/tests/catalog-fixture-check.cjs
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { dirname, resolve } = require('node:path')
const { compileFunction } = require('node:vm')
const ts = require('typescript')

const sources = ['kw', 'kg', 'tx', 'wy', 'mg'].map(id => ({ id }))
const sdk = { sources, supportQuality: {} }
for (const { id } of sources) sdk[id] = { songList: { sortList: [{ id: 'new', tid: 'new' }, { id: 'hot', tid: 'hot' }] } }
require('./catalog-fixture').install(sdk, ['asset:///listening/coast.png', 'asset:///listening/egret.png'], async () => '/audition')

// Use the actual TypeScript converters, stores and page caches without RN.
const root = resolve(__dirname, '../../src')
const modules = new Map([
  [resolve(root, 'utils/musicSdk'), { __esModule: true, default: sdk }],
  [resolve(root, 'utils/simplify-chinese-main'), {}],
])
function load(path, from = root) {
  if (path === 'he') return require('he')
  let file = path.startsWith('@/') ? resolve(root, path.slice(2)) : resolve(from, path)
  if (file === resolve(root, 'utils')) file = resolve(file, 'index')
  if (modules.has(file)) return modules.get(file)
  const filename = file + '.ts'
  const { outputText } = ts.transpileModule(readFileSync(filename, 'utf8'), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2021, esModuleInterop: true },
  })
  const exports = {}
  modules.set(file, exports)
  compileFunction(outputText, ['exports', 'require'], { filename })(exports, dep => load(dep, dirname(file)))
  return exports
}

test('catalog pages, original detail and board caches, search and comments', async () => {
  const lists = load('core/songlist')
  const boards = load('core/leaderboard')
  const music = load('core/search/music')
  const playlists = load('core/search/songlist')
  const comments = load('screens/Comment/utils')
  const { toOldMusicInfo } = load('@/utils')
  for (const { id } of sources) {
    const grid = await lists.getList(id, '', 'new', 1)
    assert.equal(grid.total, 42)
    assert.equal(grid.maxPage, 3)
    const tag = (await lists.getTags(id)).hotTag[0]
    assert.equal((await lists.getList(id, tag.id, 'hot', 1)).total, 7)
    const entry = grid.list[0]
    const detail = await lists.getListDetail(entry.id, id, 1)
    assert.equal(detail.info.name, entry.name)
    assert.equal(detail.list.length, 30)
    assert.equal((await lists.getListDetailAll(id, entry.id)).length, 42)
    const board = (await boards.getBoardsList(id))[0]
    assert.equal(board.id, id + '__16')
    assert.equal((await boards.getListDetailAll(board.id)).length, 42)
    const track = (await music.search('海', 1, id, true))[0]
    const mixed = await music.search('platform', 1, id, true)
    assert.equal(mixed.length, 2)
    assert.ok(mixed.every(item => item.name.includes('Platform 7')))
    assert.ok(track.meta.picUrl.startsWith('asset:///'))
    const url = await sdk[id].getMusicUrl(toOldMusicInfo(track)).promise
    assert.equal(url.url, 'file:///audition/coast.ogg')
    assert.ok((await playlists.search('海', 1, id, true)).length > 0)
    const hot = await comments.getHotComment(track, 1, 15)
    assert.equal(hot.total, 19)
    assert.equal(hot.comments[0].reply.length, 1)
    assert.equal((await comments.getNewComment(track, 3, 15)).comments.length, 4)
  }
  assert.equal((await music.search('lx', 1, 'all', true)).length, 150)
  assert.equal((await playlists.search('lx', 1, 'all', true)).length, 75)
  assert.equal((await music.search('no-match', 1, 'kw', true)).length, 0)
})
