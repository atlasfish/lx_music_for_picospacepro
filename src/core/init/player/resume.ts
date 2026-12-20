// A track's duration is useful before the real audio stream is opened, even if
// the user has opted out of remembering the playback position.
export const intervalSeconds = (track: LX.Player.PlayMusic) => {
  const label = ('progress' in track ? track.metadata.musicInfo : track).interval
  if (!label || !/^(?:\d+:)?\d+:[0-5]\d$/.test(label)) return 0
  const parts = label.split(':').map(Number)
  if (parts.length === 3 && parts[1] >= 60) return 0
  const seconds = parts.reduce((value, n) => value * 60 + n, 0)
  return Number.isSafeInteger(seconds) ? seconds : 0
}

export const resumePoint = (info: LX.Player.SavedPlayInfo, list: LX.Player.PlayMusic[], remember: boolean) => {
  // Prefer identity over position if the list has been reordered or synced.
  const index = info.musicId ? list.findIndex(m => m.id === info.musicId) : info.index
  if (!Number.isInteger(index) || index < 0 || !list[index]) return null
  const track = list[index]
  const maxTime = Number.isFinite(info.maxTime) && info.maxTime > 0 ? info.maxTime : intervalSeconds(track)
  const saved = remember && Number.isFinite(info.time) && info.time > 0 ? info.time : 0
  return {
    listId: info.listId,
    index,
    musicId: track.id,
    maxTime,
    time: maxTime ? Math.min(saved, maxTime) : saved,
  }
}
