// node xr/tests/roomAppearance.cjs
// Exercise actual TS palette / settings logic without a running player or RN bridge.
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const { createRequire } = require('node:module')
const { compileFunction } = require('node:vm')
const ts = require('typescript')
const root = path.resolve(__dirname, '../..')
const palette = require('../../android/app/src/main/assets/room-colors.json')

function load(name, mocks = {}) {
  const file = path.join(root, name)
  const { outputText } = ts.transpileModule(fs.readFileSync(file, 'utf8'), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2021, esModuleInterop: true },
  })
  const exports = {}
  const local = createRequire(file)
  const resolve = (id) => Object.hasOwn(mocks, id) ? mocks[id] : local(id)
  // Only modules in this checkout are transpiled. No global loader changes.
  const run = compileFunction(outputText, ['exports', 'require'], { filename: file })
  run(exports, resolve)
  return exports
}

const room = load('src/theme/themes/room.ts')
const defaults = load('src/config/defaultSetting.ts').default
const themes = load('src/theme/themes/themes.ts').default
const state = { setting: { ...defaults } }
const active = { shouldUseDarkColors: null, theme: {} }
const local = { ...themes[0], id: 'user-day', isCustom: true }
const source = load('src/theme/themes/index.ts', {
  '@/utils/data': { getUserTheme: async() => [local] },
  '@/theme/themes/themes': themes,
  '@/store/setting/state': state,
  '@/store/theme/state': active,
  '@/utils': { isUrl: () => false },
  '@/utils/fs': { privateStorageDirectoryPath: '/test' },
  'react-native': { NativeModules: { LXRoom: {} } },
  './room': room,
  ...Object.fromEntries(['china_ink.jpg', 'jqbg.jpg', 'landingMoon2.png', 'myzcbg.jpg', 'xnkl.png']
    .map(name => ['./images/' + name, name])),
})
const ops = load('src/core/theme.ts', {
  '@/store/setting/state': state,
  '@/store/theme/state': active,
  '@/store/theme/action': { setTheme: theme => { active.theme = source.buildActiveThemeColors(theme) } },
  '@/theme/themes': source,
  '@/theme/themes/room': room,
  './common': { updateSetting: changes => { Object.assign(state.setting, changes) } },
})

const rgb = hex => [1, 3, 5].map(i => parseInt(hex.slice(i, i + 2), 16))
function composite(argb, bg) {
  const alpha = parseInt(argb.slice(1, 3), 16) / 255
  const back = rgb(bg)
  return '#' + rgb('#' + argb.slice(3)).map((n, i) =>
    Math.round(n * alpha + back[i] * (1 - alpha)).toString(16).padStart(2, '0')).join('')
}
const lum = hex => rgb(hex).map(n => n / 255).map(n => n <= 0.04045 ? n / 12.92 : ((n + 0.055) / 1.055) ** 2.4)
  .reduce((sum, v, i) => sum + v * [0.2126, 0.7152, 0.0722][i], 0) + 0.05
let worst = Infinity
let checks = 0
function contrast(a, b) {
  const value = Math.max(lum(a), lum(b)) / Math.min(lum(a), lum(b))
  assert.ok(value >= 4.5, `${a} / ${b} = ${value}`)
  worst = Math.min(worst, value)
  checks++
}

async function check() {
  await ops.refreshTheme()
  assert.equal(active.theme.id, 'black')
  assert.equal(active.theme['c-primary'], palette.night.accent)
  await ops.setRoomTheme('day')
  assert.equal(active.theme.id, 'xr_day')
  assert.equal(active.theme['c-primary'], palette.day.accent)
  state.setting['theme.lightId'] = 'user-day'
  await ops.setRoomTheme('night')
  assert.equal(state.setting['theme.lightId'], 'user-day')
  assert.equal(state.setting['common.isAutoTheme'], false)
  await ops.setRoomTheme('auto')
  assert.equal(active.theme.id, 'black')
  active.shouldUseDarkColors = false
  await ops.refreshTheme()
  assert.equal(active.theme.id, 'user-day')
  assert.equal(state.setting['theme.id'], 'user-day')
  active.shouldUseDarkColors = null
  await ops.refreshTheme()
  assert.equal(active.theme.id, 'user-day')
  active.shouldUseDarkColors = true
  await ops.refreshTheme()
  assert.equal(active.theme.id, 'black')
  active.shouldUseDarkColors = false
  state.setting['theme.lightId'] = 'missing'
  await ops.refreshTheme()
  assert.equal(active.theme.id, 'xr_day')
  state.setting['theme.lightId'] = 'black'
  await ops.refreshTheme()
  assert.equal(active.theme.id, 'xr_day')
  ops.setTheme('blue', false)
  await ops.refreshTheme()
  assert.equal(active.theme.id, 'blue')
  assert.equal(state.setting['common.isAutoTheme'], false)
  await Promise.all([ops.setRoomTheme('auto'), ops.setRoomTheme('day'), ops.setRoomTheme('night')])
  assert.equal(active.theme.id, 'black')
  assert.equal(state.setting['theme.lightId'], 'blue')
  const custom = structuredClone(local)
  custom.config.extInfo['bg-image'] = 'photo.png'
  for (let i = 0; i < 2; i++) {
    const image = source.buildActiveThemeColors(custom)['bg-image']
    assert.equal(image.uri, 'file:///test/theme_images/photo.png')
    assert.equal(custom.config.extInfo['bg-image'], 'photo.png')
  }
  state.setting['theme.hideBgDark'] = true
  assert.equal(source.buildActiveThemeColors(themes.find(t => t.id === 'black'))['bg-image'], undefined)
  for (const t of themes) {
    const p = t.isDark ? palette.night : palette.day
    const result = source.buildActiveThemeColors(t)
    assert.equal(result['c-content-background'], p.surface)
    for (const bg of [p.surface, p.input, result['c-button-background-selected'], result['c-button-background-hover'], p.card]) {
      for (const fg of [result['c-primary'], result['c-font'], result['c-font-label'], p.muted]) contrast(fg, bg)
    }
    contrast(result['c-000'], result['c-primary'])
    // Both ends of the bright/dark room range, including a frosted control.
    const layers = [...p.paneArgb, ...p.transportArgb]
    for (const layer of layers) {
      for (const background of ['#000000', '#FFFFFF']) {
        const panel = composite(layer, background)
        const control = composite(p.frostArgb, panel)
        for (const fg of [p.text, p.subtle, p.muted, result['c-primary']]) {
          contrast(fg, panel)
          contrast(fg, control)
        }
      }
    }
  }
  for (const isDark of [true, false]) {
    for (const value of ['#fff', '#000', '#FFFF00', 'rgba(0, 0, 0, 1)', 'invalid']) {
      const result = room.roomColors({ isDark, id: 'user' }, value, false)
      contrast(result['c-primary'], result['c-button-background-selected'])
      contrast(result['c-primary'], result['c-button-background-hover'])
    }
  }
  console.log(`PASS · ${themes.length} themes · ${checks} contrast pairs · minimum ${worst.toFixed(2)}:1`)
  console.log('PASS · default, presets, pair retention, auto/device, null signal, invalid backup, rapid switching, custom images')
}
check().catch(err => { console.error(err); process.exitCode = 1 })
