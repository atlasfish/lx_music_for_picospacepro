// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { Linking } from 'react-native'
import { errorDialog } from './utils'
import { handleMusicAction } from './musicAction'
import { handlePlayerAction, type PlayerAction } from './playerAction'
import { handleSonglistAction } from './songlistAction'
import { extname, stat } from '@/utils/fs'
import { handleFileMusicAction, handleFileJSAction, handleFileLXMCAction } from './fileAction'

const handleLinkAction = async(link: string) => {
  // Decode each field once. Embedded playlist URLs may include encoded "?",
  // "=" or "&" and must remain one path element.
  const url = link.slice('lxmusic://'.length).split('#', 1)[0]
  const separator = url.indexOf('?')
  const [type, action, ...raw] = (separator < 0 ? url : url.slice(0, separator)).split('/')
  const search = separator < 0 ? '' : url.slice(separator + 1)
  const encoded = search.split('&').find(pair => pair.startsWith('data='))?.slice(5)
  const paths = raw.map(value => decodeURIComponent(value))
  if (paths.at(-1) === '') paths.pop()
  const data: unknown = encoded ? JSON.parse(decodeURIComponent(encoded)) : undefined
  switch (type) {
    case 'music':
      await handleMusicAction(action, { paths, data })
      break
    case 'songlist':
      await handleSonglistAction(action, { paths, data })
      break
    case 'player':
      await handlePlayerAction(action as PlayerAction)
      break
  }
}

const handleFileAction = async(link: string) => {
  const file = await stat(link)
  if (!file || file.isDirectory || !file.path) throw new Error('Cannot read file')
  const name = file.name || (file.path.split('/').at(-1) ?? 'file')
  const mime = file.mimeType?.split(';', 1)[0].toLowerCase()
  const ext = extname(name).toLowerCase()
  const input = { ...file, name }
  if (ext === 'json' || ext === 'lxmc') {
    await handleFileLXMCAction(input)
  } else if (ext === 'js') {
    await handleFileJSAction(input)
  } else if (mime === 'application/json') {
    await handleFileLXMCAction(input, true)
  } else if (mime === 'text/javascript' || mime === 'application/javascript' || mime === 'application/x-javascript') {
    await handleFileJSAction(input)
  } else if (mime?.startsWith('audio/') || mime === 'application/ogg' || mime === 'application/x-ogg' ||
    ['mp3', 'flac', 'ogg', 'wav', 'm4a', 'opus', 'aac'].includes(ext)) {
    await handleFileMusicAction(input)
  } else throw new Error('Unknown file type')
}

const runLinkAction = async(link: string) => {
  try {
    if (link.startsWith('lxmusic://')) await handleLinkAction(link)
    else if (link.startsWith('file://') || link.startsWith('content://')) await handleFileAction(link)
  } catch (err: unknown) {
    errorDialog(err instanceof Error ? err.message : String(err))
  }
}

let registered = false
export const initDeeplink = async() => {
  if (registered) return
  registered = true
  let receivedIntent = false
  Linking.addEventListener('url', ({ url }) => {
    receivedIntent = true
    void runLinkAction(url)
  })
  const initialUrl = await Linking.getInitialURL().catch(() => null)
  // A warm intent delivered while resolving the launch URL already supersedes it.
  if (initialUrl && !receivedIntent) await runLinkAction(initialUrl)
}
