// node --test xr/tests/track-pages-check.cjs
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { dirname, resolve } = require('node:path')
const { test } = require('node:test')
const { compileFunction } = require('node:vm')
const ts = require('typescript')

const root = resolve(__dirname, '../../src')
const ids = (start, end) => Array.from({ length: end - start + 1 }, (_, index) => String(start + index))
const trackIds = list => list.map(track => track.id)
const reply = (page, limit, total, pageIds) => ({
  id: 'fixture', source: 'kw', key: null, info: { name: 'Fixture' },
  page, limit, total, maxPage: Math.ceil(total / limit),
  list: pageIds.map(id => ({ id, source: 'kw', name: `Track ${id}` })),
})

function deferred() {
  let resolve
  const promise = new Promise(done => { resolve = done })
  return { promise, resolve }
}

function fixture(core, readPage) {
  const requests = []
  const upstream = async(id, page) => {
    assert.equal(id, 'fixture')
    requests.push(page)
    return readPage(page)
  }
  const modules = new Map([
    [resolve(root, 'utils/musicSdk'), { kw: { songList: { getListDetail: upstream }, leaderboard: { getList: upstream } } }],
    [resolve(root, 'utils'), {
      toNewMusicInfo: track => track,
      deduplicationList: list => {
        const seen = new Set()
        return list.filter(track => {
          if (seen.has(track.id)) return false
          seen.add(track.id)
          return true
        })
      },
    }],
    [resolve(root, `store/${core}/state`), {}],
    [resolve(root, `store/${core}/action`), {}],
  ])
  function load(path, from = root) {
    const file = path.startsWith('@/') ? resolve(root, path.slice(2)) : resolve(from, path)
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
  const { getListDetail, getListDetailAll } = load(`core/${core}`)
  return core === 'songlist'
    ? { requests, page: (page, refresh) => getListDetail('fixture', 'kw', page, refresh), all: refresh => getListDetailAll('kw', 'fixture', refresh) }
    : { requests, page: (page, refresh) => getListDetail('kw__fixture', page, refresh), all: refresh => getListDetailAll('kw__fixture', refresh) }
}

for (const core of ['songlist', 'leaderboard']) {
  test(`${core} combines short upstream pages and shares concurrent detail requests`, async() => {
    const replies = [reply(1, 20, 42, ids(1, 20)), reply(2, 20, 42, ids(21, 40)), reply(3, 20, 42, ids(41, 42))]
    const originalReplies = structuredClone(replies)
    const pending = deferred()
    const api = fixture(core, page => page === 1 ? pending.promise : replies[page - 1])
    const first = api.page(1)
    const all = api.all()
    const concurrentAll = api.all()
    pending.resolve(replies[0])

    const [firstPage, firstAll, secondAll] = await Promise.all([first, all, concurrentAll])
    const secondPage = await api.page(2)
    assert.deepEqual(trackIds(firstPage.list), ids(1, 30))
    assert.deepEqual(trackIds(secondPage.list), ids(31, 42))
    assert.deepEqual([secondPage.page, secondPage.limit, secondPage.total, secondPage.maxPage], [2, 30, 42, 2])
    assert.deepEqual(trackIds(firstAll), ids(1, 42))
    assert.deepEqual(trackIds(secondAll), ids(1, 42))
    assert.deepEqual(api.requests, [1, 2, 3])
    assert.deepEqual(replies, originalReplies)
  })

  test(`${core} deduplicates within and across upstream pages and corrects the final count`, async() => {
    const replies = [
      reply(1, 30, 69, [...ids(1, 25), ...ids(1, 5)]),
      reply(2, 30, 69, ids(16, 45)),
      reply(3, 30, 69, ids(41, 49)),
    ]
    const api = fixture(core, page => replies[page - 1])
    assert.deepEqual(trackIds((await api.page(1)).list), ids(1, 30))
    const final = await api.page(2)
    assert.deepEqual(trackIds(final.list), ids(31, 49))
    assert.deepEqual([final.total, final.maxPage], [49, 2])
    const first = await api.page(1)
    assert.deepEqual([first.total, first.maxPage], [49, 2])
    assert.deepEqual(trackIds(await api.all()), ids(1, 49))
    assert.deepEqual(api.requests, [1, 2, 3])
  })

  test(`${core} keeps the first upstream page when the second fails`, async() => {
    const error = new Error('second source page unavailable')
    let failSecond = true
    const api = fixture(core, page => {
      if (page === 1) return reply(1, 20, 32, ids(1, 20))
      assert.equal(page, 2)
      if (failSecond) {
        failSecond = false
        throw error
      }
      return reply(2, 20, 32, ids(21, 32))
    })
    await assert.rejects(api.page(1), error)
    const first = await api.page(1)
    assert.deepEqual(trackIds(first.list), ids(1, 30))
    assert.deepEqual(trackIds(await api.all()), ids(1, 32))
    assert.deepEqual(api.requests, [1, 2, 2])
  })

  test(`${core} refresh isolates its cache from an older in-flight detail request`, async() => {
    const staleStarted = deferred()
    const staleResponse = deferred()
    let first = true
    const api = fixture(core, page => {
      assert.equal(page, 1)
      if (first) {
        first = false
        staleStarted.resolve()
        return staleResponse.promise
      }
      return reply(1, 30, 1, ['fresh'])
    })
    const stale = assert.rejects(api.all())
    await staleStarted.promise
    assert.deepEqual(trackIds((await api.page(1, true)).list), ['fresh'])
    staleResponse.resolve(reply(1, 30, 1, ['stale']))
    await stale
    assert.deepEqual(trackIds((await api.page(1)).list), ['fresh'])
    assert.deepEqual(trackIds(await api.all()), ['fresh'])
    assert.deepEqual(api.requests, [1, 1])
  })

  for (const [description, middle] of [['a duplicate page', ids(1, 30)], ['an empty page', []]]) {
    test(`${core} continues after ${description} in a finite upstream result`, async() => {
      const pages = [ids(1, 30), middle, ids(31, 60)]
      const readPage = page => reply(page, 30, 90, pages[page - 1])
      const fullRead = fixture(core, readPage)
      assert.deepEqual(trackIds(await fullRead.all()), ids(1, 60))
      assert.deepEqual(fullRead.requests, [1, 2, 3])

      const pagedRead = fixture(core, readPage)
      assert.deepEqual(trackIds((await pagedRead.page(1)).list), ids(1, 30))
      const final = await pagedRead.page(2)
      assert.deepEqual(trackIds(final.list), ids(31, 60))
      assert.deepEqual([final.total, final.maxPage], [60, 2])
      assert.deepEqual(pagedRead.requests, [1, 2, 3])
    })
  }

  test(`${core} rejects repeated stalls instead of returning a truncated list`, async() => {
    const api = fixture(core, page => {
      assert.ok(page <= 3, `unexpected upstream page ${page}`)
      return reply(page, 30, 99999, ids(1, 30))
    })
    await assert.rejects(api.all(), /No new tracks/)
    assert.deepEqual(trackIds((await api.page(1)).list), ids(1, 30))
    assert.deepEqual(api.requests, [1, 2, 3])
  })

  test(`${core} a missing final page cannot overwrite a saved list with the first page`, async() => {
    for (const last of [[], ids(1, 30)]) {
      const api = fixture(core, page => reply(page, 30, 60, page === 1 ? ids(1, 30) : last))
      await assert.rejects(api.all(true), /No new tracks/)
      assert.deepEqual(api.requests, [1, 2])
    }
    const empty = fixture(core, page => reply(page, 30, 0, []))
    assert.deepEqual((await empty.page(1)).list, [])
  })

  test(`${core} a separate full sync cannot swap the remaining pages of an open list`, async() => {
    let sync = false
    const api = fixture(core, page => {
      if (page === 1 && !sync) {
        sync = true
        return reply(1, 60, 60, ids(1, 60))
      }
      return reply(1, 60, 60, ids(0, 59))
    })
    assert.deepEqual(trackIds((await api.page(1)).list), ids(1, 30))
    assert.deepEqual(trackIds(await api.all(true)), ids(0, 59))
    assert.deepEqual(trackIds((await api.page(2)).list), ids(31, 60))
    assert.deepEqual(trackIds((await api.page(1, true)).list), ids(0, 29))
    assert.deepEqual(api.requests, [1, 1, 1])
  })

  test(`${core} invalid pagination cannot turn into a successful partial read`, async() => {
    for (const [total, limit] of [[50, 0], [100, undefined], [NaN, 30], [-1, 30], [Infinity, 20]]) {
      const api = fixture(core, page => reply(page, limit, total, ['1']))
      await assert.rejects(api.all(), /Invalid source/)
      assert.deepEqual(api.requests, [1])
    }
    const api = fixture(core, page => reply(page, '100', '48', ids(1, 48)))
    assert.deepEqual(trackIds(await api.all()), ids(1, 48))
    assert.deepEqual(api.requests, [1])
  })
}
