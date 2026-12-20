// Optional host-only smoke test. Runs the app's two public playlist adapters.
// No account, music URL, playback request, images or user library involved.
const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { resolve } = require('node:path')
const ts = require('typescript')

async function check(source, host, path) {
  const script = readFileSync(resolve(__dirname, '../../src/utils/musicSdk', source, 'songList.js'), 'utf8')
  const { outputText } = ts.transpileModule(script, {
    compilerOptions: { target: ts.ScriptTarget.ES2020, module: ts.ModuleKind.CommonJS },
  })
  let responses = 0
  function httpFetch(raw) {
    const url = new URL(raw)
    assert.equal(url.host, host)
    assert.equal(url.pathname, path)
    assert.equal(url.protocol, 'https:')
    const promise = fetch(url, { redirect: 'error', signal: AbortSignal.timeout(12000) }).then(async response => {
      assert.equal(response.status, 200)
      const body = await response.json()
      responses++
      return { body }
    })
    return { promise, cancelHttp() {} }
  }
  const api = {}
  const dependencies = name => name === '../../request' ? { httpFetch } : {}
  // Only trusted local source is evaluated here. Provider data stays JSON.
  new Function('exports', 'require', outputText)(api, dependencies)
  const data = await api.default.getList('new', '', 1)
  assert.equal(data.source, source)
  assert.ok(data.list.length > 0)
  assert.ok(data.list.every(item => item.name && item.id && item.source === source))
  return { host, responses, entries: data.list.length, unique: new Set(data.list.map(item => item.id)).size }
}

async function run() {
  const outcomes = []
  for (const [source, host, path] of [
    ['kw', 'wapi.kuwo.cn', '/api/pc/classify/playlist/getRcmPlayList'],
    ['mg', 'app.c.nf.migu.cn', '/pc/bmw/page-data/playlist-square-recommend/v1.0'],
  ]) {
    try { outcomes.push(await check(source, host, path)) } catch (error) {
      outcomes.push({ host, error: error.message, reason: error.cause?.code })
      process.exitCode = 1
    }
  }
  console.log(JSON.stringify({ transport: 'Windows HTTPS, not headset networking', outcomes }, null, 2))
}
void run()
