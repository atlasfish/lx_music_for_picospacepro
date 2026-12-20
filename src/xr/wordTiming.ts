export interface WordTiming {
  start: number
  end: number
  from: number
  to: number
}

interface Verse {
  time: number
  text: string
}

// lrc-file-parser keeps line times raw and adds the file offset to playback.
export const lyricOffset = (lrc: string | null | undefined) => {
  const offset = parseInt(lrc?.match(/\[offset:([^\]]*)\]/i)?.[1] ?? '')
  return Number.isSafeInteger(offset) ? offset : 0
}

export const verseIndex = (lines: ReadonlyArray<{ time: number }>, ms: number) => {
  let low = 0
  let high = lines.length
  while (low < high) {
    const mid = (high + low) >>> 1
    if (lines[mid].time <= ms) low = mid + 1
    else high = mid
  }
  return low - 1
}

// The parser's animation frames can stop while position samples keep arriving.
// playProgress polls every 1000 / rate ms, one media second at any speed.
export const activeVerse = (lines: readonly Verse[], seconds: number, playing: boolean, active: { line: number, text: string }) => {
  const ms = Math.round(seconds * 1000)
  const sampled = verseIndex(lines, ms)
  // The parser emits line zero even during the intro.
  if (!playing || active.line <= 0 || active.line <= sampled || !active.text) return sampled
  const cue = lines[active.line]
  return cue?.text === active.text && cue.time <= ms + 1000 ? active.line : sampled
}

// Each LX marker applies to the text up to the next marker. JS and Kotlin
// both index strings by UTF-16 code units, including spaces within a line.
const parseWords = (body: string) => {
  const tokens = body.split(/<(\d+),(\d+)>/)
  if (tokens.length === 1) return
  let text = tokens[0]
  const words: WordTiming[] = []
  for (let i = 1; i < tokens.length; i += 3) {
    const start = Number(tokens[i])
    const end = start + Number(tokens[i + 1])
    const from = text.length
    text += tokens[i + 2]
    if (!Number.isSafeInteger(end) || end > 0x7fffffff) return
    if (from < text.length && end > start) words.push({ start, end, from, to: text.length })
  }
  const leading = text.length - text.trimStart().length
  text = text.trim()
  const ranges: WordTiming[] = []
  for (const word of words) {
    word.from = Math.max(0, word.from - leading)
    word.to = Math.min(text.length, word.to - leading)
    if (word.to > word.from) ranges.push(word)
  }
  return { text, ranges }
}

export const wordTimings = (lxlrc: string | null | undefined, lines: readonly Verse[]): WordTiming[][] => {
  const result: WordTiming[][] = lines.map(() => [])
  if (!lxlrc || !lines.length) return result
  const indices = new Map(lines.map((line, index) => [line.time, index]))
  // Match the parser's file-wide centisecond vs millisecond mode.
  const scale = /\[\d{1,3}(:\d{1,3}){0,2}\.\d{3}\]/.test(lxlrc) ? 1 : 10
  for (const row of lxlrc.split(/\r\n?|\n/)) {
    const match = /^((?:\[[\d:.]+\])+)(.*)$/.exec(row.trim())
    if (!match) continue
    const parsed = parseWords(match[2])
    if (!parsed?.ranges.length) continue
    const stamp = /\[(?:(?:(\d+):)?(\d+):)?(\d+)\.(\d{1,3})\]/g
    let time
    while ((time = stamp.exec(match[1]))) {
      const seconds = Number(time[1] ?? 0) * 3600 + Number(time[2] ?? 0) * 60 + Number(time[3])
      const index = indices.get(seconds * 1000 + Number(time[4]) * scale)
      if (index != null && lines[index].text === parsed.text) result[index] = parsed.ranges
    }
  }
  return result
}
