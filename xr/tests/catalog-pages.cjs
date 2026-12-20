// Optional Windows host check. Only the local adapters execute code. No player,
// song resources, redirects, authentication, custom headers or retries.
const { readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const ts = require('typescript')

const kw = 'https://wapi.kuwo.cn/api/pc/classify/playlist/'
const mg = 'https://app.c.nf.migu.cn/pc/'
const report = { startedUTC: new Date().toISOString(), transport: 'Windows HTTPS GET', requests: 0, results: [] }

async function check(source, endpoints) {
  let row
  const script = readFileSync(resolve(__dirname, '../../src/utils/musicSdk', source, 'songList.js'), 'utf8')
  const { outputText } = ts.transpileModule(script, {
    compilerOptions: { target: ts.ScriptTarget.ES2020, module: ts.ModuleKind.CommonJS },
  })
  function httpFetch(raw) {
    const url = new URL(raw)
    row.adapterProtocol = url.protocol
    if (row.sent || report.requests >= 12 || url.protocol !== 'https:') throw Error('blocked')
    if (url.origin + url.pathname !== row.endpoint || url.username || url.password) throw Error('blocked')
    row.sent = true
    report.requests++
    const promise = fetch(url, { method: 'GET', redirect: 'manual', signal: AbortSignal.timeout(12000) })
      .then(async response => {
        row.status = response.status
        if (row.status !== 200) {
          await response.body?.cancel()
          throw Error('http')
        }
        const body = await response.json()
        if (/^\d{1,10}$/.test(body.code)) row.code = body.code
        if (body.code !== api.successCode) throw Error('provider')
        return { body }
      })
    return { promise, cancelHttp() {} }
  }
  const local = {}
  new Function('exports', 'require', outputText)(local, name => {
    if (name === '../../request') return { httpFetch }
    if (name === '../../index') return { formatPlayCount: count => count }
    return {}
  })
  const api = local.default
  let baseline
  async function probe(kind, page, load) {
    row = { source, kind, endpoint: endpoints[kind], page, status: null, available: false }
    report.results.push(row)
    try {
      const result = await load()
      if (kind === 'metadata') {
        row.available = Boolean(result.name)
        row.titleMatches = result.name === baseline[0].name
      } else {
        const items = result.list
        const ids = new Set(items.map(item => String(item.id)))
        row.entries = items.length
        row.unique = ids.size
        row.available = items.length > 0 && items.every(item => item.name && item.id && item.source === source)
        if (page) {
          row.adapterLimit = Number(result.limit)
          row.adapterPage = Number(result.page)
          if (row.adapterPage !== page || result.source !== source) row.available = false
          if (baseline) {
            const first = new Set(baseline.map(item => String(item.id)))
            row.sharedWithFirst = [...ids].filter(id => first.has(id)).length
            row.added = ids.size - row.sharedWithFirst
            if (page === 2 && !row.added) process.exitCode = 1
          }
        }
        if (row.available) return items
      }
      if (!row.available || row.titleMatches === false) process.exitCode = 1
    } catch (error) {
      row.failure = ['blocked', 'http', 'provider'].includes(error.message)
        ? error.message : error.cause?.code ?? error.name
      process.exitCode = 1
    }
  }
  const sort = api.sortList[0].id
  const kind = source === 'kw' ? 'new' : 'recommend'
  baseline = await probe(kind, 1, () => api.getList(sort, '', 1))
  if (!baseline) return
  await probe(kind, 2, () => api.getList(sort, '', 2))
  if (source === 'kw') {
    await probe('hot', 1, () => api.getList('hot', '', 1))
    await probe('hotTags', null, async () => ({ list: await api.getHotTag() }))
  }
  const tags = await probe('tags', null, async () => {
    const groups = await api.getTag()
    return { list: (groups.tags ?? groups).flatMap(group => group.list) }
  })
  const pattern = source === 'kw' ? /^\d+-10000$/ : /^\d+$/
  const tag = tags?.find(item => pattern.test(item.id))
  if (tag) await probe('category', 1, () => api.getList(sort, String(tag.id), 1))
  if (source === 'mg' && /^\d+$/.test(baseline[0].id)) {
    await probe('metadata', null, () => api.getListDetailInfo(baseline[0].id))
  }
}

async function run() {
  await check('kw', {
    new: kw + 'getRcmPlayList', hot: kw + 'getRcmPlayList',
    tags: kw + 'getTagList', hotTags: kw + 'getRcmTagList', category: kw + 'getTagPlayList',
  })
  await check('mg', {
    recommend: mg + 'bmw/page-data/playlist-square-recommend/v1.0',
    tags: mg + 'v1.0/template/musiclistplaza-taglist/release',
    category: mg + 'v1.0/template/musiclistplaza-listbytag/release',
    metadata: 'https://c.musicapp.migu.cn/MIGUM3.0/resource/playlist/v2.0',
  })
  console.log(JSON.stringify(report, null, 2))
}
void run()
