// node xr/tests/toggle-track-check.cjs
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { resolve: resolvePath } = require('node:path')
const { test } = require('node:test')
const { compileFunction } = require('node:vm')
const ts = require('typescript')

const filename = resolvePath(__dirname, '../../src/screens/Home/Views/Mylist/MusicList/listAction.ts')
const { outputText } = ts.transpileModule(readFileSync(filename, 'utf8'), {
  fileName: filename,
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2021, esModuleInterop: true },
})
const load = compileFunction(outputText, ['exports', 'require', 'global'], { filename })

const listId = 'saved'
const original = { id: 'kw_pitch', source: 'kw', name: 'Pitch' }
const replacement = { id: 'wy_pitch', source: 'wy', name: 'Pitch' }
const first = { id: 'kw_first' }
const middle = { id: 'kw_middle' }
const last = { id: 'kw_last' }

function fixture(initial, { confirm = true, playing = false, commit = async() => {} } = {}) {
  const state = { songs: Object.freeze([...initial]) }
  const calls = []
  const dependencies = {
    '@/core/list': {
      addListMusics: async(id, songs, location) => {
        calls.push(['add', id, songs, location])
        state.songs = location === 'top' ? [...songs, ...state.songs] : [...state.songs, ...songs]
      },
      overwriteListMusics: async(id, songs) => {
        calls.push(['overwrite', id, songs])
        await commit()
        state.songs = songs
      },
      removeListMusics: async(...args) => { calls.push(['remove', ...args]) },
      updateListMusicPosition: async(...args) => { calls.push(['move', ...args]) },
    },
    '@/core/player/player': {
      playListById: async(...args) => { calls.push(['play', ...args]) },
    },
    '@/core/player/tempPlayList': {},
    '@/store/setting/state': { setting: { 'list.addMusicLocationType': 'top' } },
    '@/utils': {},
    '@/utils/tools': {
      confirmDialog: async({ message }) => {
        calls.push(['confirm', message])
        return confirm
      },
    },
    '@/core/dislikeList': {},
    '@/store/player/state': { playMusicInfo: playing ? { listId, musicInfo: original } : {} },
    '@/utils/musicSdk': {},
    '@/utils/listManage': {
      getListMusicSync: id => {
        assert.equal(id, listId)
        return state.songs
      },
    },
    '@/utils/data': {},
  }
  const exports = {}
  load(exports, name => {
    assert(Object.hasOwn(dependencies, name), 'Unexpected dependency ' + name)
    return dependencies[name]
  }, { i18n: { t: key => key } })
  return { calls, state, toggle: (target = replacement) => exports.handleToggleSource(listId, original, target) }
}

test('switching to the same track returns false without writing', async() => {
  const { calls, state, toggle } = fixture([first, original, last])
  assert.equal(await toggle({ ...original }), false)
  assert.deepEqual(calls, [])
  assert.deepEqual(state.songs, [first, original, last])
})

test('switching sources replaces the saved track with one write and preserves the surrounding order', async() => {
  const { calls, state, toggle } = fixture([first, original, last])
  assert.equal(await toggle(), true)
  const expected = [first, replacement, last]
  assert.deepEqual(calls, [['overwrite', listId, expected]])
  assert.deepEqual(state.songs, expected)
})

test('confirming a duplicate removes the earlier copy and retains the original track position among the remaining songs', async() => {
  const initial = [first, replacement, middle, original, last]
  const { calls, state, toggle } = fixture(initial)
  assert.equal(await toggle(), true)
  const expected = [first, middle, replacement, last]
  assert.deepEqual(calls, [['confirm', 'music_toggle__duplicate_tip'], ['overwrite', listId, expected]])
  assert.deepEqual(state.songs, expected)
})

test('cancelling a duplicate leaves the list untouched', async() => {
  const initial = [original, middle, replacement]
  const { calls, state, toggle } = fixture(initial, { confirm: false })
  assert.equal(await toggle(), false)
  assert.deepEqual(calls, [['confirm', 'music_toggle__duplicate_tip']])
  assert.deepEqual(state.songs, initial)
})

test('if the original is gone, only a new target is added using the list insertion setting', async() => {
  const absent = fixture([first, last])
  assert.equal(await absent.toggle(), true)
  assert.deepEqual(absent.calls, [['add', listId, [replacement], 'top']])
  assert.deepEqual(absent.state.songs, [replacement, first, last])

  const duplicate = fixture([first, replacement, last])
  assert.equal(await duplicate.toggle(), false)
  assert.deepEqual(duplicate.calls, [])
  assert.deepEqual(duplicate.state.songs, [first, replacement, last])
})

test('a failed commit rejects the switch and leaves the playing track alone', async() => {
  const initial = [first, original, last]
  const error = new Error('write failed')
  const { calls, state, toggle } = fixture(initial, { playing: true, commit: async() => { throw error } })
  await assert.rejects(toggle(), reason => reason === error)
  assert.deepEqual(calls, [['overwrite', listId, [first, replacement, last]]])
  assert.deepEqual(state.songs, initial)
})

test('the playing track switches only after the list overwrite succeeds', async() => {
  let finishCommit
  const pendingCommit = new Promise(resolve => { finishCommit = resolve })
  const initial = [first, original, last]
  const { calls, state, toggle } = fixture(initial, { playing: true, commit: () => pendingCommit })
  const switching = toggle()
  const expected = [first, replacement, last]
  await new Promise(resolve => setImmediate(resolve))
  assert.deepEqual(calls, [['overwrite', listId, expected]])
  assert.deepEqual(state.songs, initial)

  finishCommit()
  assert.equal(await switching, true)
  assert.deepEqual(calls, [['overwrite', listId, expected], ['play', listId, replacement.id]])
  assert.deepEqual(state.songs, expected)
})
