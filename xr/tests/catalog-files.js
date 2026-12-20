// Catalog lab only. No picker, permission requests, playlists or playback here.
const tags = { name: '雾灯试音', singer: 'Catalog QA', albumName: '私有试听' }
const embedded = '[00:00.00]雾灯亮起\n[00:04.00]潮声渐远'
const external = '[00:00.00]外置歌词测试\n[00:04.00]海岸微光'

function check(ok, message) {
  if (!ok) throw new Error(message)
}

async function prepare({ room, fs, media, backup, report }) {
  const { applicationId, lab } = room
  const root = fs.privateStorageDirectoryPath
  const suffix = '/' + applicationId + '/files'
  check(lab === true && /^cn\.toside\.music\.mobile\.xr\.catalog\.r[a-f0-9]{10}$/.test(applicationId) &&
    root.endsWith(suffix) && /^\/data\/(?:user\/\d+|data)$/.test(root.slice(0, -suffix.length)), 'unexpected catalog sandbox')
  const samples = await room.installSamples()
  check(samples === root + '/listening-v1', 'unexpected sample directory')
  const dir = root + '/catalog-files-v1'
  if (!await fs.existsFile(dir)) await fs.mkdir(dir)
  const failed = []
  async function probe(stage, run) {
    try {
      await run()
      report(stage + ' ok')
    } catch (error) {
      failed.push(stage)
      report(stage + ' failed ' + (error?.message ?? String(error)))
    }
  }

  // Backups refer to an untouched original, independent of native tag support.
  for (const ext of ['json', 'lxmc']) {
    await probe(ext, async() => {
      const path = samples + (ext === 'json' ? '/orbit.ogg' : '/egret.ogg')
      const file = dir + '/part.' + ext
      const data = {
        id: 'userlist_' + applicationId.slice(-10) + '_' + ext,
        name: '私有备份 ' + ext.toUpperCase(),
        list: [{
          id: path, name: '轨道试音 ' + ext.toUpperCase(), singer: tags.singer, source: 'local', interval: null,
          meta: { albumName: tags.albumName, filePath: path, songId: path, picUrl: '', ext: 'ogg' },
        }],
      }
      const document = { type: 'playListPart_v2', data }
      if (!await fs.existsFile(file)) {
        if (ext === 'json') await fs.writeFile(file, JSON.stringify(document))
        else await backup.handleSaveFile(file, document)
      }
      const restored = await backup.handleReadFile(file)
      check(JSON.stringify(restored) === JSON.stringify(document), 'backup mismatch')
    })
  }

  const audio = dir + '/probe.ogg'
  const sidecar = dir + '/probe.lrc'
  const fresh = !await fs.existsFile(audio)
  if (fresh) await fs.copyFile(samples + '/coast.ogg', audio)
  await probe('metadata', async() => {
    if (fresh) await media.writeMetadata(audio, tags, false)
    const actual = await media.readMetadata(audio)
    check(actual?.interval > 0 && Object.keys(tags).every(key => actual[key] === tags[key]), 'tag mismatch')
  })
  await probe('embedded', async() => {
    if (fresh) await media.writeLyric(audio, embedded)
    check(await media.readLyric(audio, false) === embedded, 'embedded lyric mismatch')
  })
  await probe('sidecar', async() => {
    if (!await fs.existsFile(sidecar)) await fs.writeFile(sidecar, external)
    check(await media.readLyric(audio, true) === external, 'external lyric mismatch')
  })
  report('done ' + dir + ' failed=' + (failed.join(',') || 'none'))
}

module.exports = { prepare }
