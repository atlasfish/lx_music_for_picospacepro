// node xr/tests/collect-check.cjs
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const path = require('node:path')
const { test } = require('node:test')
const { compileFunction } = require('node:vm')
const ts = require('typescript')

function fixture(file, state, confirm, syncError) {
  const calls = []
  const getListDetailAll = async(...args) => {
    calls.push(['fetch', ...args])
    return []
  }
  const dependencies = {
    '@/core/list': {
      createList: async list => {
        calls.push(['create', list])
        state.push(list)
      },
    },
    '@/core/player/player': {},
    '@/core/songlist': { getListDetailAll },
    '@/core/leaderboard': { getListDetailAll },
    '@/config/constant': {},
    '@/store/list/state': { userList: state },
    '@/core/syncSourceList': async list => {
      calls.push(['sync', list])
      if (syncError) throw syncError
    },
    '@/utils/tools': {
      confirmDialog: async({ message }) => {
        calls.push(['confirm', message])
        return confirm
      },
      toMD5: value => value,
      toast: message => calls.push(['toast', message]),
    },
  }
  const filename = path.resolve(__dirname, '../../src/screens', file, 'listAction.ts')
  const { outputText } = ts.transpileModule(readFileSync(filename, 'utf8'), {
    fileName: filename,
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2021, esModuleInterop: true },
  })
  const exports = {}
  compileFunction(outputText, ['exports', 'require', 'global'], { filename })(
    exports,
    name => {
      assert(Object.hasOwn(dependencies, name), 'Unexpected dependency ' + name)
      return dependencies[name]
    },
    { i18n: { t: (key, values) => values ? key + ' ' + values.name : key } },
  )
  return { calls, handleCollect: exports.handleCollect }
}

test('recollecting a songlist and cancelling leaves the original list untouched', async() => {
  const state = [{ id: 'wy-saved', source: 'wy', sourceListId: '123', name: 'Other source' }]
  const { calls, handleCollect } = fixture('SonglistDetail', state, false)
  await handleCollect('123', 'kw', 'Saved list')
  const created = { id: 'kw_kw__123', source: 'kw', sourceListId: '123', name: 'Saved list', list: [] }
  assert.deepEqual(state[1], created)
  assert.deepEqual(calls.splice(0), [['fetch', 'kw', '123'], ['create', created], ['toast', 'collect_success']])

  await handleCollect(123, 'kw', 'Renamed online')
  assert.deepEqual(calls, [['confirm', 'list_sync_confirm_tip Saved list']])
  assert.equal(state.length, 2)
  assert.deepEqual(state[1], created)
})

test('confirming a duplicate passes the saved list to source sync and propagates failures', async() => {
  const originalId = 'digest-8__123'
  const error = new Error('sync failed')
  for (const sourceListId of [originalId, 'kw__' + originalId]) {
    const saved = { id: 'saved', source: 'kw', sourceListId, name: 'Saved list' }
    const { calls, handleCollect } = fixture('SonglistDetail', [saved], true, error)
    await assert.rejects(handleCollect(originalId, 'kw', 'Online list'), error)
    assert.deepEqual(calls, [
      ['confirm', 'list_sync_confirm_tip Saved list'],
      ['sync', saved],
    ])
    assert.equal(saved.sourceListId, sourceListId)
  }
})

test('leaderboard collections match their own source and retain the board prefix', async() => {
  const saved = { id: 'saved', source: 'kw', sourceListId: 'board__123', name: 'Saved board' }
  const state = [saved]
  const error = new Error('sync failed')
  const { calls, handleCollect } = fixture('Home/Views/Leaderboard', state, true, error)
  await handleCollect('123', 'Other source', 'wy')
  const created = { id: 'wy_board__123', source: 'wy', sourceListId: 'board__123', name: 'Other source', list: [] }
  assert.deepEqual(calls.splice(0), [['fetch', '123'], ['create', created], ['toast', 'collect_success']])
  await assert.rejects(handleCollect('123', 'Online board', 'kw'), error)
  assert.deepEqual(calls, [['confirm', 'list_sync_confirm_tip Saved board'], ['sync', saved]])
  assert.deepEqual(state, [saved, created])
})
