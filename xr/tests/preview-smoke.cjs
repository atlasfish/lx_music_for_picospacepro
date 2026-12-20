// Run from the LX repository with Node 18+ and a local Edge / Chromium.
// Only a newly created, temporary profile and a local HTML page are used.
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const { pathToFileURL } = require('node:url')
const { spawn } = require('node:child_process')
const { once } = require('node:events')
const { setTimeout: wait } = require('node:timers/promises')
// Also run against an extracted viewing-only pack, where an accidental
// reference to a developer-only asset would otherwise go unnoticed.
const shared = process.argv[2] === '--shared'
const dir = path.resolve(__dirname, shared ? '../build/tests/preview-share' : '../build/tests/preview')
const page = shared ? path.join(dir, 'extracted', 'Preview.html')
  : path.resolve(__dirname, '../../../Builds/LX-Music-XR/v0.4/Preview.html')
const executable = [process.env.LX_CHROMIUM,
  'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  '/usr/bin/chromium', '/usr/bin/google-chrome',
].find(p => p && fs.existsSync(p))
assert(executable, 'Set LX_CHROMIUM to the browser executable')
assert(fs.existsSync(page), 'Generate the local Preview.html first')
fs.mkdirSync(dir, { recursive: true })
const user = fs.mkdtempSync(path.join(dir, 'profile-'))
const browser = spawn(executable, [
  '--headless=new', '--disable-background-networking', '--disable-extensions',
  '--disable-sync', '--disable-gpu', '--no-first-run', '--no-default-browser-check',
  '--mute-audio', '--remote-debugging-pipe', '--user-data-dir=' + user, 'about:blank',
], { windowsHide: true, stdio: ['ignore', 'ignore', 'pipe', 'pipe', 'pipe'] })
let sequence = 0, sessionId, previous = '', tail = ''
const errors = []
const pending = new Map()
browser.stderr.setEncoding('utf8')
browser.stderr.on('data', data => { tail = (tail + data).slice(-1000) })
browser.stdio[4].setEncoding('utf8')
browser.stdio[4].on('data', chunk => {
  const packets = (previous + chunk).split('\0')
  previous = packets.pop()
  for (const packet of packets) {
    const { id, method, error, result, params } = JSON.parse(packet)
    if (method === 'Runtime.exceptionThrown') errors.push(params.exceptionDetails.exception?.description || 'Script exception')
    if (!pending.has(id)) continue
    const { resolve, reject, timer } = pending.get(id)
    pending.delete(id)
    clearTimeout(timer)
    if (error) reject(new Error(error.message))
    else resolve(result)
  }
})
function failPending(error) {
  for (const request of pending.values()) { clearTimeout(request.timer); request.reject(error) }
  pending.clear()
}
browser.on('exit', code => failPending(new Error('Browser exit ' + code + ' ' + tail)))
browser.on('error', failPending)
browser.stdio[3].on('error', failPending)
function send(method, params = {}, target = sessionId) {
  return new Promise((resolve, reject) => {
    const id = ++sequence
    const timer = setTimeout(() => { pending.delete(id); reject(new Error('Timeout: ' + method + ' ' + tail)) }, 22000)
    pending.set(id, { resolve, reject, timer })
    browser.stdio[3].write(JSON.stringify({ id, method, params, sessionId: target || undefined }) + '\0')
  })
}
async function evaluate(fn) {
  const reply = await send('Runtime.evaluate', { expression: '(' + fn + ')()', awaitPromise: true, returnByValue: true, userGesture: true })
  if (reply.exceptionDetails) throw new Error(reply.exceptionDetails.exception?.description || reply.exceptionDetails.text)
  return reply.result.value
}
async function snap(label) {
  const { data } = await send('Page.captureScreenshot', { format: 'png', fromSurface: true })
  fs.writeFileSync(path.join(dir, label + '.png'), Buffer.from(data, 'base64'))
}
async function mediaAndControls() {
  const byId = id => document.getElementById(id)
  const video = byId('player'), beats = byId('beats')
  const until = async(predicate, desc) => {
    const start = Date.now()
    while (!predicate()) {
      if (Date.now() - start > 3500) throw new Error('Timed out waiting for ' + desc)
      await new Promise(resolve => setTimeout(resolve, 30))
    }
  }
  for (const el of document.images) if (el.src) el.loading = 'eager'
  const images = [...document.images].filter(el => el.src)
  await Promise.all(images.map(im => im.decode()))
  for (const v of [video, beats]) {
    const poster = new Image()
    poster.src = v.poster
    await poster.decode()
    if (v.error) throw new Error(v.error.message)
    await until(() => v.readyState >= 1, 'media metadata')
  }
  const chapters = [...document.querySelectorAll('[data-at]')]
  const modes = [...document.querySelectorAll('[data-scene]')]
  const counts = []
  const timestamp = []
  for (const item of chapters) {
    item.click()
    await until(() => !video.seeking && !video.paused && video.readyState >= 2 &&
      item.getAttribute('aria-current') === 'true', item.textContent)
    timestamp.push(+video.currentTime.toFixed(3))
  }
  for (const mode of modes) {
    mode.click()
    await until(() => !beats.seeking && !beats.paused && beats.readyState >= 2 && video.paused &&
      mode.getAttribute('aria-pressed') === 'true', mode.textContent)
    const values = [...document.querySelectorAll('.total')].map(el => Number(el.textContent))
    counts.push(values)
  }
  beats.pause()
  byId('beatRange').value = '2810'
  byId('beatRange').dispatchEvent(new Event('input'))
  await until(() => !beats.seeking, 'beat scrub')
  const beatPosition = +beats.currentTime.toFixed(3)
  const pairs = [...document.querySelectorAll('[data-pair]')]
  const sizes = []
  for (const btn of pairs) {
    btn.click()
    await Promise.all(['night','day'].map(n => byId(n).decode()))
    sizes.push([byId('night').naturalWidth, byId('day').naturalWidth])
  }
  byId('allDay').click()
  if (byId('slider').value !== '0') throw new Error('Day split')
  byId('allNight').click()
  if (byId('slider').value !== '100') throw new Error('Night split')
  pairs[0].click()
  const cards = [...document.querySelectorAll('button.card')]
  for (const card of cards) {
    card.click()
    await byId('zoom').decode()
    if (!byId('viewer').open || byId('zoom').src !== card.querySelector('img').src) throw new Error('Wrong card')
    byId('close').click()
    if (byId('viewer').open) throw new Error('Dialog did not close')
  }
  const clips = [video,beats].map(v => ({ width: v.videoWidth, height: v.videoHeight, seconds: v.duration }))
  video.pause()
  video.currentTime = 0
  beats.currentTime = 0

  window.scrollTo(0,0)
  return { title: document.title, clips, timestamp, counts, beatPosition, sizes, cards: cards.length }
}
async function run() {
  const version = await send('Browser.getVersion')
  const created = await send('Target.createTarget', { url: 'about:blank' })
  const attached = await send('Target.attachToTarget', { targetId: created.targetId, flatten: true })
  sessionId = attached.sessionId
  await send('Runtime.enable')
  await send('Page.enable')
  const report = { browser: version.product, shared, views: [], errors }
  for (const [width, height] of [[1320,900],[390,844],[320,720]]) {
    await send('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 1, mobile: width < 600 })
    await send('Page.navigate', { url: pathToFileURL(page).href + '?viewport=' + width })
    await wait(850)
    const layout = await evaluate(() => ({
      width: innerWidth, viewport: document.documentElement.clientWidth, content: document.documentElement.scrollWidth,
      heading: document.querySelector('h1')?.textContent,
      downloads: document.querySelectorAll('a[download]').length,
      overflow: [...document.querySelectorAll('button,.seg,.track,.lead,nav,.hero')].filter(el =>
        el.clientWidth && el.scrollWidth > el.clientWidth + 2).map(el => el.className || el.textContent.slice(0,24)),
    }))
    report.views.push(layout)
    assert.equal(layout.width, width)
    assert.equal(layout.content, layout.viewport)
    assert(layout.heading)
    assert.equal(layout.downloads, shared ? 0 : 1)
    assert.deepEqual(layout.overflow, [])
    await snap('hero-' + width)
    {
      const result = await evaluate(mediaAndControls)
      assert.equal(result.clips.length,2)
      assert(result.clips.every(clip => clip.width > 0 && clip.height > 0 && clip.seconds >= 18))
      assert.equal(result.timestamp.length,7)
      assert.equal(result.counts.length,3)
      assert(result.counts.every(row => row.length === 5 && row[0] > 0 && row[1] === 0 && row.slice(2).every(n => n > 0)))
      assert(Math.abs(result.beatPosition - 18.81) < 0.1)
      assert(result.sizes.length === 4 && result.sizes.flat().every(n => n > 0))
      assert(result.cards >= 6)
      layout.controls = result
      await evaluate(() => document.getElementById('ruler').scrollIntoView({block:'end'}))
      await wait(120)
      await snap('rhythm-' + width)
      await evaluate(() => document.getElementById('themes').scrollIntoView({block:'start'}))
      await snap('themes-' + width)
      await evaluate(() => document.getElementById('compact').scrollIntoView({block:'start'}))
      await snap('compact-' + width)
    }
  }
  assert.deepEqual(errors,[])
  fs.writeFileSync(path.join(dir,'report.json'),JSON.stringify(report,null,2)+'\n')
  console.log('PASS local Preview.html, 1320 / 390 / 320 px, 2 videos, 7 transitions, 3 scenes, 4 theme pairs, gallery')
}
run().catch(error => { console.error(error,errors); process.exitCode=1 }).finally(async () => {
  if (browser.exitCode === null && !browser.killed) {
    const ended = once(browser, 'exit')
    await send('Browser.close', {}, null).catch(() => {})
    await ended
  }
  const full = fs.realpathSync(user)
  if (path.dirname(full) === fs.realpathSync(dir) && /^profile-[a-zA-Z0-9]+$/.test(path.basename(full))) {
    try { fs.rmSync(full, {recursive:true,maxRetries:4,retryDelay:250}) } catch { console.warn('Profile still in use',full) }
  }
})
