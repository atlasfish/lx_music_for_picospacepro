// node --test xr/tests/catalog-files-check.cjs
const { test } = require('node:test')
const assert = require('node:assert/strict')
const { gzipSync, gunzipSync } = require('node:zlib')
const { prepare } = require('./catalog-files')

const applicationId = 'cn.toside.music.mobile.xr.catalog.r0123456789'
const root = '/data/user/0/' + applicationId + '/files'
const dir = root + '/catalog-files-v1'

function fixture() {
  const files = new Map()
  const logs = []
  const write = (path, value) => {
    assert.ok(path === dir || path.startsWith(dir + '/'))
    assert.ok(!files.has(path))
    files.set(path, value)
  }
  const fs = {
    privateStorageDirectoryPath: root,
    existsFile: path => files.has(path),
    mkdir: path => write(path, null),
    copyFile: (source, path) => {
      assert.equal(source, root + '/listening-v1/coast.ogg')
      write(path, {})
    },
    writeFile: write,
  }
  const media = {
    writeMetadata: (path, tags) => { files.get(path).tags = { ...tags, interval: 100 } },
    readMetadata: path => files.get(path).tags,
    writeLyric: (path, lyric) => { files.get(path).lyric = lyric },
    readLyric: (path, external) => external ? files.get(dir + '/probe.lrc') : files.get(path).lyric,
  }
  const backup = {
    handleSaveFile: (path, document) => write(path, gzipSync(JSON.stringify(document))),
    handleReadFile: path => JSON.parse(path.endsWith('.json') ? files.get(path) : gunzipSync(files.get(path)).toString()),
  }
  const room = { applicationId, lab: true, installSamples: () => root + '/listening-v1' }
  return { room, fs, media, backup, report: message => logs.push(message), logs, files }
}

test('only the isolated lab and its exact app-private paths are accepted', async() => {
  for (const mutate of [
    f => { f.room.lab = false },
    f => { f.room.applicationId = 'cn.toside.music.mobile.xr' },
    f => { f.fs.privateStorageDirectoryPath = '/sdcard/' + applicationId + '/files' },
    f => { f.room.installSamples = () => '/sdcard' },
  ]) {
    const f = fixture()
    mutate(f)
    await assert.rejects(prepare(f), /unexpected/)
    assert.equal(f.files.size, 0)
  }
})

test('two distinct part backups and private audio are read back without rewriting on restart', async() => {
  const f = fixture()
  await prepare(f)
  assert.match(f.logs.at(-1), /failed=none/)
  const docs = ['json', 'lxmc'].map(ext => f.backup.handleReadFile(dir + '/part.' + ext))
  assert.notEqual(docs[0].data.id, docs[1].data.id)
  for (const doc of docs) {
    assert.equal(doc.type, 'playListPart_v2')
    assert.equal(doc.data.list.length, 1)
    assert.ok(doc.data.list[0].meta.filePath.startsWith(root + '/listening-v1/'))
  }
  assert.equal(f.files.get(dir + '/probe.ogg').tags.name, '雾灯试音')
  f.media.writeLyric = f.media.writeMetadata = () => assert.fail('unexpected rewrite')
  await prepare(f)
  assert.match(f.logs.at(-1), /failed=none/)
})

test('unsupported tag writes do not block either backup or external lyrics', async() => {
  const f = fixture()
  f.media.writeMetadata = f.media.writeLyric = async() => { throw new Error('unsupported') }
  await prepare(f)
  assert.match(f.logs.at(-1), /failed=metadata,embedded$/)
  for (const stage of ['json', 'lxmc', 'sidecar']) assert.ok(f.logs.includes(stage + ' ok'))
})

test('existing damaged documents are reported and left untouched', async() => {
  const f = fixture()
  const path = dir + '/part.json'
  f.files.set(path, '{}')
  await prepare(f)
  assert.match(f.logs.at(-1), /failed=json$/)
  assert.equal(f.files.get(path), '{}')
})
