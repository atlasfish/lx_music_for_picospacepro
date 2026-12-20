// node xr/tests/list-overwrite-check.cjs
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const { test } = require('node:test')
const { compileFunction } = require('node:vm')
const ts = require('typescript')

function compile(file) {
  const filename = resolve(__dirname, '../../src', file)
  const { outputText } = ts.transpileModule(readFileSync(filename, 'utf8'), {
    fileName: filename,
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2021 },
  })
  return compileFunction(outputText, ['exports', 'require', 'global'], { filename })
}

const loadManage = compile('utils/listManage.ts')
const loadEvent = compile('event/listEvent.ts')
const id = 'love'
const original = [{ id: 'first' }, { id: 'kw_saved' }, { id: 'last' }]
const replacement = [original[0], { id: 'wy_saved' }, original[2]]
const writeError = new Error('write failed')

function fixture(save = async() => {}) {
  const calls = []
  const manage = {}
  const events = {}
  const app = { myListMusicUpdate: ids => calls.push(['update', ids]) }
  const dependencies = {
    './Event': { default: class { emit(...args) { calls.push(args) } } },
    '@/utils/data': {
      saveListMusics: data => {
        calls.push(['save', data])
        return save(data)
      },
      getListMusics: async() => original,
    },
    '@/utils/common': {
      arrPush: (list, items) => list.push(...items),
      arrPushByPosition: (list, items, index) => list.splice(index, 0, ...items),
    },
    '@/utils/listManage': manage,
    '@/config/constant': {},
    '@/core/list': {},
    '@/store/list/state': {},
  }
  const dependency = name => {
    assert(Object.hasOwn(dependencies, name), 'Unexpected dependency ' + name)
    return dependencies[name]
  }
  loadManage(manage, dependency)
  loadEvent(events, dependency, { app_event: app })
  manage.setMusicList(id, original)
  return { manage, hub: events.createListEventHub(), app, calls }
}

test('failed overwrite restores the cached favorites in order without announcing an update', async() => {
  const { manage, hub, calls } = fixture(async() => { throw writeError })
  await assert.rejects(hub.list_music_overwrite(id, replacement), error => error === writeError)
  assert.equal(manage.getListMusicSync(id), original)
  assert.deepEqual(manage.getListMusicSync(id).map(song => song.id), ['first', 'kw_saved', 'last'])
  assert.deepEqual(calls, [['save', [{ id, musics: replacement }]]])
})

test('failed overwrite on a cold list allows the next read to use storage', async() => {
  const { manage, hub } = fixture(async() => { throw writeError })
  manage.removeMusicList(id)
  await assert.rejects(hub.list_music_overwrite(id, replacement), writeError)
  assert.equal(manage.allMusicList.has(id), false)
  assert.equal(await manage.getListMusics(id), original)
})

test('a late failure leaves a newer overwrite, addition or reorder intact', async() => {
  const latest = [{ id: 'latest' }]
  for (const [edit, expected] of [
    [hub => hub.list_music_overwrite(id, latest), latest],
    [hub => hub.list_music_add(id, latest, 'bottom'), [...replacement, ...latest]],
    [hub => hub.list_music_update_position(id, 0, ['last']), [replacement[2], replacement[0], replacement[1]]],
  ]) {
    let fail
    const pending = new Promise((resolve, reject) => { fail = reject })
    let first = true
    const { manage, hub } = fixture(async() => {
      if (!first) return
      first = false
      await pending
    })
    const earlier = hub.list_music_overwrite(id, [...replacement])
    await edit(hub)
    fail(writeError)
    await assert.rejects(earlier, writeError)
    assert.deepEqual(manage.getListMusicSync(id), expected)
  }
})

test('a throwing update listener cannot undo a completed save', async() => {
  const { manage, hub, app } = fixture()
  const error = new Error('listener failed')
  app.myListMusicUpdate = () => { throw error }
  await assert.rejects(hub.list_music_overwrite(id, replacement), error)
  assert.equal(manage.getListMusicSync(id), replacement)
})

test('successful overwrite saves once, then updates and emits with the remote flag', async() => {
  const { manage, hub, calls } = fixture()
  await hub.list_music_overwrite(id, replacement, true)
  assert.equal(manage.getListMusicSync(id), replacement)
  assert.deepEqual(calls, [
    ['save', [{ id, musics: replacement }]],
    ['update', [id]],
    ['list_music_overwrite', id, replacement, true],
  ])
})
