// Run the local playlist adapters against a finite queue of synthetic responses.
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const test = require('node:test')
const ts = require('typescript')

function adapter(source, responses) {
  const script = readFileSync(resolve(__dirname, '../../src/utils/musicSdk', source, 'songList.js'), 'utf8')
  const { outputText } = ts.transpileModule(script, {
    compilerOptions: { target: ts.ScriptTarget.ES2020, module: ts.ModuleKind.CommonJS },
  })
  const calls = []
  function httpFetch(raw) {
    const response = responses[calls.length]
    assert.ok(response, 'unexpected extra request')
    calls.push(new URL(raw))
    return { promise: Promise.resolve({ statusCode: 200, ...response }), cancelHttp() {} }
  }
  const local = {}
  new Function('exports', 'require', outputText)(local, name => {
    if (name === '../../request') return { httpFetch }
    if (name === '../../index') return { formatPlayCount: count => count }
    return {}
  })
  return { api: local.default, calls }
}

test('Kuwo public directory uses HTTPS for both tag groups, recommendations and category pages', async() => {
  const tags = { body: { code: 200, data: [{ name: 'Group', data: [{ name: 'Test', id: 12, digest: 10000 }] }] } }
  const page = { body: { code: 200, data: { pn: 2, rn: 36, total: 72, data: [] } } }
  const { api, calls } = adapter('kw', [tags, tags, page, page])
  const { hotTag, tags: groups } = await api.getTags()
  assert.equal(hotTag[0].id, '12-10000')
  assert.equal(groups[0].list[0].id, hotTag[0].id)
  await api.getList('hot', '', 2)
  await api.getList('new', hotTag[0].id, 2)
  const base = 'https://wapi.kuwo.cn/api/pc/classify/playlist/'
  assert.deepEqual(calls.map(url => url.origin + url.pathname), [
    base + 'getTagList', base + 'getRcmTagList', base + 'getRcmPlayList', base + 'getTagPlayList',
  ])
  assert.equal(calls[2].searchParams.get('order'), 'hot')
  assert.equal(calls[3].searchParams.get('id'), '12')
  for (const url of calls.slice(2)) {
    assert.equal(url.searchParams.get('pn'), '2')
    assert.equal(url.searchParams.get('rn'), '36')
  }
})

const failure = { statusCode: 503, body: { code: 'error' } }
for (const [source, method, param] of [['kw', 'getListDetailDigest5Info', 'node'], ['mg', 'getListDetailInfo', 'playlistId']]) {
  test(source + ' metadata retries stay on the original ID and stop after three attempts', async() => {
    const { api, calls } = adapter(source, [failure, failure, failure])
    await assert.rejects(api[method]('123'), /try max num/)
    assert.equal(calls.length, 3)
    assert.equal(calls[0].searchParams.get(param), '123')
    assert.ok(calls.every(url => url.href === calls[0].href))
  })
}

test('Kuwo resolves digest 5 after a failed lookup and preserves the requested page', async() => {
  const { api, calls } = adapter('kw', [
    { body: {} }, { body: { child: [{ sourceid: '456' }] } },
    { body: { result: 'ok', musiclist: [], rn: 1000, total: 3000 } },
  ])
  const result = await api.getListDetail('digest-5__123', 3)
  assert.equal(result.page, 3)
  assert.equal(calls.length, 3)
  assert.equal(calls[0].href, calls[1].href)
  assert.equal(calls[2].searchParams.get('pid'), '456')
  assert.equal(calls[2].searchParams.get('pn'), '2')
})

test('Migu metadata recovery returns and caches the playlist information', async() => {
  const { api, calls } = adapter('mg', [
    failure, { body: { code: '000000', data: { title: 'Test', imgItem: {}, opNumItem: { playNum: 1 } } } },
  ])
  const info = await api.getListDetailInfo('123')
  assert.equal(info.name, 'Test')
  assert.equal(await api.getListDetailInfo('123'), info)
  assert.equal(calls.length, 2)
  assert.equal(calls[0].href, calls[1].href)
})
