// node --test --test-concurrency=1 xr/tests/queue-check.cjs
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { compileFunction } = require('node:vm')
const fs = require('node:fs')
const path = require('node:path')
const ts = require('typescript')

const filename = path.resolve(__dirname, '../../src/store/player/action.ts')
const { outputText } = ts.transpileModule(fs.readFileSync(filename, 'utf8'), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2021, esModuleInterop: true },
})
const execute = compileFunction(outputText, ['exports', 'require', 'global'], { filename })

function runtime() {
  const state = { musicInfo: {}, progress: {}, tempPlayList: [], playedList: [] }
  const events = { progress: [], queue: [], history: [] }
  const catalog = new Map(['A', 'B', 'C', 'D', 'E'].map(id => [id, { id, name: id, source: 'local' }]))
  const dependencies = {
    './state': state,
    '@/utils': {
      arrPush: (list, newList) => list.push(...newList),
      arrUnshift: (list, newList) => list.unshift(...newList),
      formatPlayTime2: time => `formatted ${time}`,
    },
  }
  const dependency = name => {
    assert.ok(Object.hasOwn(dependencies, name), 'Unmocked dependency ' + name)
    return dependencies[name]
  }
  const exports = {}
  execute(exports, dependency, {
    state_event: {
      playProgressChanged: progress => events.progress.push(progress),
      playTempPlayListChanged: queue => events.queue.push(Object.values(queue)),
      playPlayedListChanged: history => events.history.push(Object.values(history)),
    },
  })
  const item = (id, isTop = false) => ({ listId: 'fixture', musicInfo: catalog.get(id), isTop })
  return { action: exports.default, state, events, item }
}

const trackIds = list => list.map(entry => entry.musicInfo.id)

test('setProgress publishes current time divided by duration, clamped to full progress', () => {
  const { action, state, events } = runtime()
  const cases = [
    [0, 80, 0],
    [30, 80, 0.375],
    [100, 80, 1],
    [30, 0, 0],
  ]
  const expected = cases.map(([current, total, progress]) => ({
    nowPlayTime: current,
    nowPlayTimeStr: `formatted ${current}`,
    maxPlayTime: total,
    maxPlayTimeStr: `formatted ${total}`,
    progress,
  }))
  for (const [index, [current, total]] of cases.entries()) {
    action.setProgress(current, total)
    assert.deepEqual(state.progress, expected[index])
  }
  assert.deepEqual(events.progress, expected)
})

test('temporary queue appends tracks and prepends play-next tracks in input order', () => {
  const { action, state, events, item } = runtime()
  action.addTempPlayList([item('A'), item('B')])
  action.addTempPlayList([item('C', true), item('D'), item('E', true)])

  assert.deepEqual(state.tempPlayList, ['C', 'E', 'A', 'B', 'D'].map(id => {
    const { listId, musicInfo } = item(id)
    return { listId, musicInfo, isTempPlay: true }
  }))
  assert.deepEqual(events.queue.map(trackIds), [['A', 'B'], ['C', 'E', 'A', 'B', 'D']])
})

test('temporary queue moves tracks up, down and to first, ignores invalid moves and removes by index', () => {
  const { action, state, events, item } = runtime()
  action.addTempPlayList(['A', 'B', 'C', 'D'].map(id => item(id)))
  action.moveTempPlayList(2, 1)
  action.moveTempPlayList(1, 2)
  action.moveTempPlayList(3, 0)
  assert.deepEqual(trackIds(state.tempPlayList), ['D', 'A', 'B', 'C'])

  for (const [from, to] of [[-1, 0], [0, -1], [4, 0], [0, 4], [0.5, 1], [0, 1.5], [1, 1]]) {
    action.moveTempPlayList(from, to)
    assert.deepEqual(trackIds(state.tempPlayList), ['D', 'A', 'B', 'C'])
  }
  assert.equal(events.queue.length, 4)

  action.removeTempPlayList(2)
  assert.deepEqual(trackIds(state.tempPlayList), ['D', 'A', 'C'])
  assert.deepEqual(events.queue.map(trackIds), [
    ['A', 'B', 'C', 'D'], ['A', 'C', 'B', 'D'], ['A', 'B', 'C', 'D'], ['D', 'A', 'B', 'C'], ['D', 'A', 'C'],
  ])
})

test('played history deduplicates track IDs across list entries', () => {
  const { action, state, events, item } = runtime()
  const first = { listId: 'fixture', musicInfo: item('A').musicInfo, isTempPlay: false }
  const second = { listId: 'fixture', musicInfo: item('B').musicInfo, isTempPlay: false }
  action.addPlayedList(first)
  action.addPlayedList(second)
  action.addPlayedList({ listId: 'another', musicInfo: { ...first.musicInfo }, isTempPlay: true })
  assert.deepEqual(state.playedList, [first, second])
  assert.deepEqual(events.history, [[first], [first, second]])
})
