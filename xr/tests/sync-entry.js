// Test entry selected only with -PlxSyncRole=a or b. No remote commands or
// fixture endpoints are present in index.js, the actual preview entry.
import '../../shim'
import '../../src/app'
import { DeviceEventEmitter, NativeModules } from 'react-native'
import { Navigation } from 'react-native-navigation'
import BackgroundTimer from 'react-native-background-timer'

const wait = ms => new Promise(resolve => BackgroundTimer.setTimeout(resolve, ms))
let started = false
console.log('LX test entry active', NativeModules.LXRoom.applicationId)
DeviceEventEmitter.addListener('LXRoomLabReady', () => {
  console.log('LX test mounted', NativeModules.LXRoom.applicationId)
  if (started) return
  const { applicationId, lab } = NativeModules.LXRoom
  const probeId = /^cn\.toside\.music\.mobile\.xr\.probe([ab])(?:\.r([0-9a-f]{10}))?$/.exec(applicationId)
  if (!lab || !probeId) return
  started = true
  probe(probeId[1], probeId[2]).catch(e => console.error('XR PROBE failed', e.message))
})

async function probe(role, scope) {
  const { connectServer, disconnectServer, getStatus } = require('../../src/plugins/sync')
  const { getLocalListData } = require('../../src/plugins/sync/listEvent')
  const { getLocalDislikeData } = require('../../src/plugins/sync/dislikeEvent')
  const {
    createList, addListMusics, updateUserList, removeListMusics, moveListMusics,
    updateListMusicPosition, updateUserListPosition, removeUserList,
  } = require('../../src/core/list')
  const { addDislikeInfo, overwirteDislikeInfo } = require('../../src/core/dislikeList')
  const { updateSetting } = require('../../src/core/common')
  const { getSyncHost, setSyncHost } = require('../../src/plugins/sync/data')
  const { default: settings } = require('../../src/store/setting/state')
  const { playListById, pause } = require('../../src/core/player/player')
  const { default: player } = require('../../src/store/player/state')
  const { default: sync } = require('../../src/store/sync/state')
  const { SYNC_MODE_MODAL } = require('../../src/navigation/screenNames')
  const { AUDITION } = require('../../src/xr/audition')
  const { getListMusicSync } = require('../../src/utils/listManage')
  const base = 'http://127.0.0.1:29651'
  let launch = 0
  const report = async(data) => {
    const res = await fetch('http://127.0.0.1:29652/fixture', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ role, scope, launch, ...data }),
    })
    if (!res.ok) throw new Error('Fixture service unavailable')
    return res.json()
  }
  let permit = false
  const choices = []
  const onAppear = Navigation.events().registerComponentDidAppearListener(({ componentName }) => {
    if (permit && componentName === SYNC_MODE_MODAL) {
      const type = sync.type
      BackgroundTimer.setTimeout(() => {
        const mode = config.mergeChoices && type === 'dislike' ? 'merge_remote_local' : 'merge_local_remote'
        choices.push(type + ':' + mode)
        global.app_event.selectSyncMode({ type, mode })
      }, 250)
    }
  })
  console.log('LX test reporting', role)
  const config = await report({ boot: true })
  launch = config.launch
  if (scope && config.run !== scope) throw new Error('Fixture scope mismatch')
  if (config.extended && !scope) throw new Error('Extended tests require a new probe package')
  console.log('LX fixture ready', role)
  const id = 'xr-fixture-' + config.run
  const crateId = id + '-crate'
  const item = i => 't' + String(i).padStart(4, '0')
  const song = name => ({
    id: id + '-' + name,
    name,
    singer: 'XR Fixture',
    source: 'local',
    interval: '00:30',
    meta: { songId: name, albumName: 'Integration', ext: 'ogg', filePath: '/fixture/' + name + '.ogg' },
  })
  const tag = 'xr-' + config.run
  const done = new Set()
  // Android RN emits native WebSocket events through DeviceEventEmitter.
  // Count the official mobile server's 30s text pings without recording
  // message bodies, socket URLs or device identifiers.
  let pings = 0
  let closes = 0
  const monitors = config.holdSeconds ? [
    DeviceEventEmitter.addListener('websocketMessage', event => {
      if (event.type === 'text' && event.data === 'ping') pings++
    }),
    DeviceEventEmitter.addListener('websocketClosed', () => { closes++ }),
  ] : []
  const inspect = (data, rules, firstLaunch) => {
    if (scope && firstLaunch && (data.userList.length || data.loveList.length || data.defaultList.length || rules)) {
      throw new Error('New probe profile must be empty')
    }
    const foreignSong = entry => scope
      ? (entry.id !== id + '-' + entry.name || entry.singer !== 'XR Fixture')
      : !entry.id.startsWith('xr-fixture-')
    const foreignList = entry => scope ? entry.id !== id && entry.id !== crateId : !entry.id.startsWith('xr-fixture-')
    if (data.defaultList.length || data.loveList.some(foreignSong) ||
        data.userList.some(entry => foreignList(entry) || entry.list.some(foreignSong)) ||
        rules.split('\n').some(rule => rule && (scope ? !rule.startsWith(tag + '-') : !/^xr-[0-9a-f]{10}-/.test(rule)))) {
      throw new Error('Unexpected data in disposable profile')
    }
  }
  try {
    const before = await getLocalListData()
    inspect(before, await getLocalDislikeData(), !config.restore)
    const host = await getSyncHost()
    if (host && host !== base) throw new Error('Unexpected server in disposable profile')
    permit = true
    if (config.restore) {
      // Exercise the normal initSync path. The controller does not provide
      // another login code on the second launch.
      if (!settings.setting['sync.enable'] || host !== base || !before.userList.some(l => l.id === id)) {
        throw new Error('Cold start lost sync settings or local playlist')
      }
    } else {
      if (config.mergeChoices) {
        await createList({
          id: role === 'a' ? id : crateId,
          name: 'Fixture ' + role,
          list: [song('setup-' + role)],
        })
        await addDislikeInfo([{ name: tag + '-setup-' + role, singer: 'QA' }])
      }
      if (config.extended) {
        await setSyncHost(base)
        updateSetting({ 'sync.enable': true })
      }
      await connectServer(base, config.code)
    }
    const tickLimit = (config.extended ? 1500 : 350) + 3 * (config.holdSeconds || 0)
    for (let tick = 0; tick < tickLimit; tick++) {
      const status = getStatus()
      const data = await getLocalListData()
      const user = data.userList.find(item => item.id === id)
      const crate = data.userList.find(item => item.id === crateId)
      const rules = await getLocalDislikeData()
      inspect(data, rules, false)
      const { action, holding } = await report({
        connected: status.status,
        status: status.message,
        done: [...done],
        playlist: user?.name ?? '',
        songs: user?.list.map(item => item.name) ?? [],
        love: data.loveList.filter(item => item.id.startsWith(id)).map(item => item.name),
        rules: rules.split('\n').filter(rule => rule.includes(tag)),
        ...(config.extended ? {
          enabled: settings.setting['sync.enable'],
          choices,
          order: data.userList.map(l => l.id === id ? 'main' : 'crate'),
          crate: crate?.list.map(m => m.name) ?? [],
        } : {}),
        ...(config.holdSeconds ? { tick, pings, closes } : {}),
        time: player.progress.nowPlayTime,
        playing: player.isPlay,
        track: player.musicInfo.id,
      })
      if (action === 'finish') break
      if (action && !done.has(action)) {
        if (action === 'resetMerge' && config.mergeChoices && role === 'b') {
          await removeUserList([id, crateId])
          await overwirteDislikeInfo('')
        } else if (action === 'seed' && role === 'a') {
          await playListById(AUDITION, getListMusicSync(AUDITION)[0].id)
          await createList({ id, name: 'XR fixture', list: [song('first')] })
          await addListMusics('love', [song('favorite')], 'bottom')
          await addDislikeInfo([{ name: tag + '-a', singer: 'QA' }])
        } else if (action === 'modify' && role === 'b') {
          await updateUserList([{ id, name: 'XR renamed', locationUpdateTime: null }])
          await addListMusics(id, [song('second')], 'bottom')
          await addDislikeInfo([{ name: tag + '-b', singer: 'QA' }])
        } else if (action === 'offline' && role === 'a') {
          await addListMusics(id, [song('offline')], 'bottom')
        } else if (action === 'remove' && role === 'b') {
          await removeListMusics(id, [song('first').id])
        } else if (action === 'unlink' && role === 'b') {
          if (config.extended) updateSetting({ 'sync.enable': false })
          await disconnectServer()
        } else if (action === 'local' && role === 'a') {
          await addListMusics(id, [song('isolated')], 'bottom')
        } else if (config.extended && action === 'bulk' && role === 'a') {
          const tracks = Array.from({ length: config.songs }, (_, i) => song(item(i)))
          await createList({ id: crateId, name: 'XR crate', list: [] })
          // Duplicate within this request, then duplicate across requests.
          await addListMusics(id, [...tracks, tracks[0], song('first')], 'bottom')
          await addListMusics(id, [tracks[1]], 'top')
        } else if (config.extended && action === 'sortB' && role === 'b') {
          await updateUserListPosition(0, [crateId])
          await updateListMusicPosition(id, 0, [config.songs - 1, config.songs - 2].map(i => song(item(i)).id))
        } else if (config.extended && action === 'sortA' && role === 'a') {
          await updateUserListPosition(0, [id])
          await updateListMusicPosition(id, config.songs, [config.songs - 2, config.songs - 1].map(i => song(item(i)).id))
        } else if (config.extended && action === 'moveA' && role === 'a') {
          await moveListMusics(id, crateId, [0, 1, 2].map(i => song(item(i))), 'bottom')
        } else if (config.extended && action === 'moveB' && role === 'b') {
          await moveListMusics(crateId, id, [song(item(1))], 'top')
        } else if (config.extended && action === 'pruneA' && role === 'a') {
          await removeListMusics(crateId, [song(item(0)).id])
          await overwirteDislikeInfo(rules.split('\n').filter(rule => !rule.startsWith(tag + '-b@')).join('\n'))
        } else if (config.extended && action === 'pruneB' && role === 'b') {
          await removeListMusics(id, [song(item(3)).id])
          await removeUserList([crateId])
          await removeListMusics('love', [song('favorite').id])
          await overwirteDislikeInfo(rules.split('\n').filter(rule => !rule.startsWith(tag + '-a@')).join('\n'))
        } else if (config.extended && action === 'restoreA' && role === 'a') {
          await addListMusics('love', [song('favorite'), song('favorite')], 'top')
          await addDislikeInfo([{ name: tag + '-a', singer: 'QA' }, { name: tag + '-a', singer: 'QA' }])
        } else if (config.extended && action === 'duet') {
          const gate = await report({ barrier: 'duet' })
          if (gate.go !== true) throw new Error('Concurrent edit barrier failed')
          await addListMusics(id, [song('live-' + role)], role === 'a' ? 'bottom' : 'top')
        } else if (config.extended && action === 'split') {
          await addListMusics(id, [song('offline-' + role), song('shared')], 'bottom')
          await addDislikeInfo([{ name: tag + '-offline-' + role, singer: 'QA' }])
        } else if (config.extended && action === 'postA' && role === 'a') {
          await removeListMusics(id, [song('offline-b').id])
        } else if (config.extended && action === 'postB' && role === 'b') {
          await removeListMusics(id, [song('offline-a').id])
        } else if (config.extended && action === 'whileStopped' && role === 'a') {
          await addListMusics(id, [song('cold-edit')], 'top')
        } else if (config.extended && action === 'dedupB' && role === 'b') {
          await addListMusics(id, [song('shared'), song('cold-edit'), song('first')], 'top')
          await addListMusics('love', [song('favorite')], 'bottom')
          await addListMusics(id, [song('after-restart')], 'bottom')
        } else {
          throw new Error('Unexpected fixture operation')
        }
        done.add(action)
      }
      await wait(holding && config.holdSeconds ? 4500 : 480)
    }
  } catch (error) {
    await report({ failure: String(error.message).slice(0, 120) })
  } finally {
    for (const monitor of monitors) monitor.remove()
    onAppear.remove()
    if (permit) {
      if (player.isPlay) await pause()
      if (config.extended) updateSetting({ 'sync.enable': false })
      await disconnectServer()
    }
    await report({ stopped: true })
  }
}
