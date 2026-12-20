// node --test xr/tests/storage-write-check.cjs
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const { test } = require('node:test')
const { compileFunction } = require('node:vm')
const ts = require('typescript')

const filename = resolve(__dirname, '../../src/plugins/storage.ts')
const { outputText } = ts.transpileModule(readFileSync(filename, 'utf8'), {
  fileName: filename,
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2021 },
})
const load = compileFunction(outputText, ['exports', 'require'], { filename })
const prefix = '@___PART_A___'
const legacy = '@___PART___'
const large = 'a'.repeat(1100000)
const medium = 'b'.repeat(600000)

function fixture() {
  const store = new Map()
  const calls = []
  const warnings = []
  const db = {
    async getItem(key) {
      calls.push(['get', key])
      return store.get(key) ?? null
    },
    async multiGet(keys) {
      calls.push(['read', ...keys])
      return keys.map(key => [key, store.get(key) ?? null])
    },
    async multiSet(entries) {
      calls.push(['write', ...entries.map(([key]) => key)])
      // Model the Android Room transaction, with no side effects until it commits.
      for (const [key, value] of entries) store.set(key, value)
    },
    async multiRemove(keys) {
      calls.push(['remove', ...keys])
      for (const key of keys) store.delete(key)
    },
  }
  const api = {}
  load(api, name => {
    if (name === '@react-native-async-storage/async-storage') return { default: db }
    if (name === '@/utils/log') return { log: { error() {}, warn: (...args) => warnings.push(args) } }
    assert.fail('Unexpected dependency ' + name)
  })
  return { api, db, store, calls, warnings }
}

function pause(db, method) {
  let enter, resume
  const entered = new Promise(resolve => { enter = resolve })
  const blocked = new Promise(resolve => { resume = resolve })
  const original = db[method]
  db[method] = async arg => {
    db[method] = original
    enter()
    await blocked
    return original(arg)
  }
  return { entered, resume }
}

test('failed single and batch transactions preserve every head and part and release the keys', async() => {
  const { api, db, calls, store } = fixture()
  await api.saveDataMultiple([['a', large], ['b', [1, 2]]])
  const before = new Map(store)
  const write = db.multiSet
  const error = new Error('database full')
  db.multiSet = async() => { throw error }
  await assert.rejects(api.saveData('a', medium), error)
  await assert.rejects(api.saveDataMultiple([['a', []], ['b', large]]), error)
  assert.deepEqual(store, before)
  assert.deepEqual(await api.getDataMultiple(['a', 'b']), [['a', large], ['b', [1, 2]]])
  assert(!calls.some(([method]) => method === 'remove'))
  db.multiSet = write
  await api.saveData('a', 'retry')
  assert.equal(await api.getData('a'), 'retry')
})

test('single and batch writes retire only unused parts, after commit, and skip empty work', async() => {
  const { api, calls, store } = fixture()
  await api.saveDataMultiple([])
  await api.saveData('x', 'old')
  await api.saveData('x', 'new')
  assert.deepEqual(calls, [['get', 'x'], ['write', 'x'], ['get', 'x'], ['write', 'x']])
  const parts = [0, 1, 2].map(i => prefix + 'a' + i)
  await api.saveData('a', large)
  calls.length = 0
  await api.saveData('a', large)
  assert.deepEqual(calls, [['get', 'a'], ['write', ...parts, 'a']])
  calls.length = 0
  await api.saveDataMultiple([['a', medium], ['b', large], ['b', false]])
  assert.deepEqual(calls, [
    ['read', 'a', 'b'], ['write', parts[0], parts[1], 'a', 'b'], ['remove', parts[2]],
  ])
  assert.equal(await api.getData('a'), medium)
  await api.saveData('a', [])
  assert.deepEqual(store, new Map([['x', '"new"'], ['a', '[]'], ['b', 'false']]))
})

test('legacy comma and JSON heads remain readable and unrelated keys cannot be retired', async() => {
  const { api, store } = fixture()
  const old = [legacy + 'a0', legacy + 'a1']
  store.set('a', legacy + old.join(','))
  store.set(old[0], '[1,')
  store.set(old[1], '2]')
  const current = prefix + 'b,c0'
  store.set('b,c', prefix + JSON.stringify([current]))
  store.set(current, 'true')
  assert.deepEqual(await api.getDataMultiple(['a', 'b,c']), [['a', [1, 2]], ['b,c', true]])
  store.set('bad', prefix + JSON.stringify(['a', 'other', prefix + 'other0']))
  store.set('other', '42')
  store.set(prefix + 'other0', 'preserve')
  await api.saveDataMultiple([['a', 3], ['b,c', 4], ['bad', 5]])
  assert.deepEqual(store, new Map([
    ['a', '3'], ['b,c', '4'], ['bad', '5'], ['other', '42'], [prefix + 'other0', 'preserve'],
  ]))
})

test('cleanup failure reports a warning and leaves the committed value readable', async() => {
  const { api, db, warnings } = fixture()
  await api.saveData('x', large)
  db.multiRemove = async() => { throw new Error('cleanup failed') }
  await api.saveData('x', medium)
  assert.equal(warnings.length, 1)
  assert.equal(await api.getData('x'), medium)
})

test('pending retirement blocks reuse by an overlapping batch but unrelated saves can finish', async() => {
  const { api, db, store } = fixture()
  await api.saveData('a', large)
  const gate = pause(db, 'multiRemove')
  const shrink = api.saveData('a', 1)
  await gate.entered
  const grow = api.saveDataMultiple([['b', true], ['a', large]])
  await api.saveData('c', 2)
  assert.equal(store.get('a'), '1')
  assert(!store.has('b'))
  gate.resume()
  await Promise.all([shrink, grow])
  assert.deepEqual(await api.getDataMultiple(['a', 'b', 'c']), [['a', large], ['b', true], ['c', 2]])
})

test('a read across two native calls sees a complete value during an overlapping write', async() => {
  const { api, db } = fixture()
  await api.saveData('a', large)
  const gate = pause(db, 'multiGet')
  const read = api.getData('a')
  await gate.entered
  const save = api.saveDataMultiple([['a', medium], ['b', 2]])
  await api.saveData('c', 3)
  gate.resume()
  assert.equal(await read, large)
  await save
  assert.equal(await api.getData('a'), medium)
})

test('numeric suffixes cannot overwrite or retire another list’s part 10', async() => {
  const { api, store } = fixture()
  const parts = Array.from({ length: 11 }, (_, i) => prefix + 'a' + i)
  store.set('a', prefix + JSON.stringify(parts))
  for (const key of parts) store.set(key, ' ')
  store.set(parts[10], '123')
  store.set('a1', prefix + JSON.stringify([parts[10]]))
  const original = new Map(store)
  await api.saveData('a1', medium)
  assert.equal(await api.getData('a'), 123)
  assert.equal(await api.getData('a1'), medium)
  await api.removeData('a')
  assert.equal(await api.getData('a1'), medium)
  await api.removeDataMultiple(['a1'])
  assert.equal(store.size, 0)
  for (const [key, value] of original) store.set(key, value)
  await api.removeDataMultiple(['a', 'a1'])
  assert.equal(store.size, 0)
})
