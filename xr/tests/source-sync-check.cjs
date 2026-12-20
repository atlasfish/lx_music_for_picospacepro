// node xr/tests/source-sync-check.cjs
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const path = require('node:path')
const { test } = require('node:test')
const { compileFunction } = require('node:vm')
const ts = require('typescript')

const filename = path.resolve(__dirname, '../../src/core/syncSourceList.ts')
const { outputText } = ts.transpileModule(readFileSync(filename, 'utf8'), {
  fileName: filename,
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2021 },
})
const load = compileFunction(outputText, ['exports', 'require', 'Date'], { filename })
const savedList = { id: 'saved', name: 'My list', source: 'kw', sourceListId: 'digest-8__123' }
const originalSongs = [{ id: 'original' }]
const remoteSongs = [{ id: 'remote' }]

function fixture({ fetchList = async() => remoteSongs, overwrite = async() => {} } = {}) {
  const calls = { fetch: [], busy: [], overwrite: [], updateTime: [] }
  const state = { songs: originalSongs, updatedAt: 10 }
  const fetch = kind => (...args) => {
    assert.deepEqual(calls.busy, [['saved', true]])
    calls.fetch.push([kind, ...args])
    return fetchList()
  }
  const dependencies = {
    '@/core/songlist': { getListDetailAll: fetch('songlist') },
    '@/core/leaderboard': { getListDetailAll: fetch('board') },
    './list': {
      setFetchingListStatus: (...args) => calls.busy.push(args),
      overwriteListMusics: async(id, songs) => {
        calls.overwrite.push([id, songs])
        await overwrite()
        state.songs = songs
      },
    },
    '@/utils/data': {
      setListUpdateTime: async(id, time) => {
        calls.updateTime.push([id, time])
        state.updatedAt = time
      },
    },
  }
  const exports = {}
  load(exports, name => {
    assert(Object.hasOwn(dependencies, name), 'Unexpected dependency ' + name)
    return dependencies[name]
  }, { now: () => 20 })
  return { calls, state, sync: exports.default }
}

test('rejected and empty source results leave the saved songs and timestamp intact', async() => {
  const failure = new Error('source offline')
  const rejectFetch = async() => { throw failure }
  for (const [fetchList, expected] of [[rejectFetch, failure], [async() => [], Error]]) {
    const { calls, state, sync } = fixture({ fetchList })
    await assert.rejects(sync(savedList), expected)
    assert.deepEqual(calls.busy, [['saved', true], ['saved', false]])
    assert.deepEqual(calls.overwrite, [])
    assert.deepEqual(calls.updateTime, [])
    assert.deepEqual(state, { songs: originalSongs, updatedAt: 10 })
  }
})

test('songlists and leaderboards use their own route and update time after the songs are stored', async() => {
  for (const [sourceListId, fetchCall] of [
    [savedList.sourceListId, ['songlist', 'kw', savedList.sourceListId, true]],
    ['kw__digest-8__123', ['songlist', 'kw', 'digest-8__123', true]],
    ['board__123', ['board', '123', true]],
  ]) {
    let startWrite
    let finishWrite
    const writeStarted = new Promise(resolve => { startWrite = resolve })
    const writePending = new Promise(resolve => { finishWrite = resolve })
    const { calls, state, sync } = fixture({
      overwrite: () => {
        startWrite()
        return writePending
      },
    })

    const syncing = sync({ ...savedList, sourceListId })
    await Promise.race([writeStarted, syncing])
    await assert.rejects(sync({ ...savedList, sourceListId }), /already in progress/)
    assert.deepEqual(calls.fetch, [fetchCall])
    assert.deepEqual(calls.overwrite, [['saved', remoteSongs]])
    assert.deepEqual(calls.updateTime, [])
    assert.deepEqual(state, { songs: originalSongs, updatedAt: 10 })

    finishWrite()
    await syncing
    assert.deepEqual(calls.updateTime, [['saved', 20]])
    assert.deepEqual(state, { songs: remoteSongs, updatedAt: 20 })
    assert.deepEqual(calls.busy, [['saved', true], ['saved', false]])
  }
})

test('failed song writes reject the sync and leave the timestamp untouched', async() => {
  const failure = new Error('write failed')
  const { calls, state, sync } = fixture({ overwrite: async() => { throw failure } })
  await assert.rejects(sync(savedList), failure)
  assert.deepEqual(calls.overwrite, [['saved', remoteSongs]])
  assert.deepEqual(calls.updateTime, [])
  assert.deepEqual(state, { songs: originalSongs, updatedAt: 10 })
  assert.deepEqual(calls.busy, [['saved', true], ['saved', false]])
})
