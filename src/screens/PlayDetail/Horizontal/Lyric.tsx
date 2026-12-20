// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { memo, useMemo, useEffect, useRef, useCallback, useState } from 'react'
import { Animated, Easing, Pressable, View, FlatList, type FlatListProps, type NativeSyntheticEvent, type NativeScrollEvent, type LayoutChangeEvent } from 'react-native'
// import { useLayout } from '@/utils/hooks'
import { type Line, useLrcPlay, useLrcSet } from '@/plugins/lyric'
import { createStyle } from '@/utils/tools'
// import { useComponentIds } from '@/store/common/hook'
import { useTheme } from '@/store/theme/hook'
import { useSettingValue } from '@/store/setting/hook'
import { AnimatedColorText } from '@/components/common/Text'
import { setSpText } from '@/utils/pixelRatio'
import playerState from '@/store/player/state'
import { scrollTo } from '@/utils/scroll'
import { useIsPlay, usePlayerMusicInfo, useProgress } from '@/store/player/hook'
import { lyricOffset, activeVerse, wordTimings, type WordTiming } from '@/xr/wordTiming'
import { isSpatial } from '@/xr/platform'
import PlayLine, { type PlayLineType } from '../components/PlayLine'
// import { screenkeepAwake } from '@/utils/nativeModules/utils'
// import { log } from '@/utils/log'
// import { toast } from '@/utils/tools'

type FlatListType = FlatListProps<Line>

// Only the active line owns an animation. LX progress updates, including
// paused seeks, always replace the animation's position.
const SungWords = ({ line, words }: { line: Line, words: WordTiming[] }) => {
  const theme = useTheme()
  const playing = useIsPlay()
  const rate = useSettingValue('player.playbackRate')
  const { nowPlayTime } = useProgress()
  const elapsed = Math.round(nowPlayTime * 1000) - line.time
  const position = useMemo(() => new Animated.Value(0), [])
  useEffect(() => {
    // A line callback may precede the next one-second player sample.
    const start = Math.max(0, elapsed)
    position.setValue(start)
    const end = words.reduce((last, word) => Math.max(last, word.end), 0)
    if (!playing || end <= start || rate <= 0) return
    const animation = Animated.timing(position, {
      toValue: end,
      duration: (end - start) / rate,
      easing: Easing.linear,
      useNativeDriver: false,
    })
    animation.start()
    return () => { animation.stop() }
  }, [position, words, elapsed, playing, rate, line])

  return useMemo(() => {
    let cursor = 0
    const parts = words.map(({ start, end, from, to }) => {
      const prefix = line.text.slice(cursor, from)
      cursor = to
      const color = position.interpolate({
        inputRange: [start, end],
        outputRange: [theme['c-font'], theme['c-primary']],
        extrapolate: 'clamp',
      })
      return <Animated.Text key={from}>{prefix}<Animated.Text style={{ color }}>{line.text.slice(from, to)}</Animated.Text></Animated.Text>
    })
    return <>{parts}{line.text.slice(cursor)}</>
  }, [line, theme, position, words])
}

interface LineProps {
  line: Line
  lineNum: number
  onSeek: (time: number) => void
  active: boolean
  words: WordTiming[]
  onLayout: (lineNum: number, height: number, width: number) => void
}
const LrcLine = memo(({ line, lineNum, active, words, onSeek, onLayout }: LineProps) => {
  const theme = useTheme()
  const [focused, setFocused] = useState(false)
  const lrcFontSize = useSettingValue('playDetail.horizontal.style.lrcFontSize')
  const textAlign = useSettingValue('playDetail.style.align')
  const size = lrcFontSize / 10 * (isSpatial ? 1.14 : 1)
  const lineHeight = setSpText(size) * 1.3

  const colors = useMemo(() => {
    return active ? [
      theme['c-primary'],
      isSpatial ? theme['c-primary-font'] : theme['c-primary-alpha-200'],
      1,
    ] as const : [
      isSpatial ? theme['c-font'] : theme['c-350'],
      isSpatial ? theme['c-font-label'] : theme['c-300'],
      isSpatial ? 0.85 : 0.6,
    ] as const
  }, [active, theme])

  const handleLayout = ({ nativeEvent }: LayoutChangeEvent) => {
    onLayout(lineNum, nativeEvent.layout.height, nativeEvent.layout.width)
  }

  // textBreakStrategy="simple" 用于解决某些设备上字体被截断的问题
  // https://stackoverflow.com/a/72822360
  return (
    <Pressable disabled={!isSpatial} onPress={() => { onSeek(line.time / 1000) }}
      accessibilityRole={isSpatial ? 'button' : undefined}
      accessibilityLabel={isSpatial ? [line.text, ...line.extendedLyrics].join(' ') : undefined}
      accessibilityState={isSpatial ? { selected: active } : undefined}
      onHoverIn={() => { setFocused(true) }} onHoverOut={() => { setFocused(false) }}
      onFocus={() => { setFocused(true) }} onBlur={() => { setFocused(false) }}
      style={({ pressed }) => [styles.line, isSpatial && {
        paddingHorizontal: 20,
        borderRadius: 18,
        overflow: 'hidden',
        backgroundColor: pressed || focused ? theme['c-button-background-selected'] : 'transparent',
      }]}
      onLayout={handleLayout}>
      {isSpatial && active
        ? <View pointerEvents="none" style={styles.markSlot}>
            <View style={[styles.currentMark, { backgroundColor: theme['c-primary'] }]} />
          </View>
        : null}
      <AnimatedColorText style={{
        ...styles.lineText,
        textAlign,
        lineHeight,
      }} textBreakStrategy="simple" color={colors[0]} opacity={colors[2]} size={size}>
        {active && words.length ? <SungWords line={line} words={words} /> : line.text}
      </AnimatedColorText>
      {
        line.extendedLyrics.map((lrc, index) => {
          return (<AnimatedColorText style={{
            ...styles.lineTranslationText,
            textAlign,
            lineHeight: lineHeight * 0.8,
          }} textBreakStrategy="simple" key={index} color={colors[1]} opacity={colors[2]} size={size * 0.8}>{lrc}</AnimatedColorText>)
        })
      }
    </Pressable>
  )
})

export default () => {
  const raw = useLrcSet()
  const active = useLrcPlay()
  const { lrc, lxlrc } = usePlayerMusicInfo()
  const playing = useIsPlay()
  const { nowPlayTime } = useProgress()
  const manual = useSettingValue('playDetail.lyricOffset') ?? 0
  const offset = useMemo(() => lyricOffset(lrc), [lrc]) + manual
  const words = useMemo(() => wordTimings(lxlrc, raw), [lxlrc, raw])
  const lines = useMemo(() => {
    if (!lrc) return []
    return offset ? raw.map(item => ({ ...item, time: item.time - offset })) : raw
  }, [lrc, raw, offset])
  const line = activeVerse(lines, nowPlayTime, playing, active)
  return <LyricList lyricLines={lines} line={line} words={words} />
}

const LyricList = memo(({ lyricLines, line, words }: { lyricLines: Line[], line: number, words: WordTiming[][] }) => {
  const [viewportHeight, setViewportHeight] = useState(0)
  const single = isSpatial && lyricLines.length <= 1
  const flatListRef = useRef<FlatList>(null)
  const playLineRef = useRef<PlayLineType>(null)
  const isPauseScrollRef = useRef(true)
  const scrollTimoutRef = useRef<NodeJS.Timeout | null>(null)
  const delayScrollTimeout = useRef<NodeJS.Timeout | null>(null)
  const scrollRetry = useRef<NodeJS.Timeout | null>(null)
  const layoutFrame = useRef<number | null>(null)
  const lineRef = useRef({ line: 0, prevLine: 0 })
  const scrollInfoRef = useRef<NativeSyntheticEvent<NativeScrollEvent>['nativeEvent'] | null>(null)
  const listLayoutInfoRef = useRef<{ spaceHeight: number, lineHeights: number[] }>({ spaceHeight: 0, lineHeights: [] })
  const scrollCancelRef = useRef<(() => void) | null>(null)
  const isShowLyricProgressSetting = useSettingValue('playDetail.isShowLyricProgressSetting')
  // useLock()
  // const [imgUrl, setImgUrl] = useState(null)
  // const theme = useGetter('common', 'theme')
  // const { onLayout, ...layout } = useLayout()

  // useEffect(() => {
  //   const url = playMusicInfo ? playMusicInfo.musicInfo.img : null
  //   if (imgUrl == url) return
  //   setImgUrl(url)
  // // eslint-disable-next-line react-hooks/exhaustive-deps
  // }, [playMusicInfo])

  // const imgWidth = useMemo(() => layout.width * 0.75, [layout.width])
  const handleScrollToActive = (index = lineRef.current.line) => {
    if (index < 0 || single) return
    if (flatListRef.current) {
      // console.log('handleScrollToActive', index)
      if (!isSpatial && playerState.isPlay && scrollInfoRef.current && lineRef.current.line - lineRef.current.prevLine == 1) {
        let offset = listLayoutInfoRef.current.spaceHeight
        for (let line = 0; line < index; line++) {
          offset += listLayoutInfoRef.current.lineHeights[line]
        }
        offset += (listLayoutInfoRef.current.lineHeights[line] ?? 0) / 2
        try {
          scrollCancelRef.current = scrollTo(flatListRef.current, scrollInfoRef.current, offset - scrollInfoRef.current.layoutMeasurement.height * 0.42, 600, () => {
            scrollCancelRef.current = null
          })
        } catch {}
      } else {
        if (scrollCancelRef.current) {
          scrollCancelRef.current()
          scrollCancelRef.current = null
        }
        try {
          flatListRef.current.scrollToIndex({
            index,
            animated: playerState.isPlay,
            viewPosition: isSpatial ? 0.5 : 0.42,
          })
        } catch {}
      }
    }
  }

  const handleScroll = ({ nativeEvent }: NativeSyntheticEvent<NativeScrollEvent>) => {
    scrollInfoRef.current = nativeEvent
    if (isPauseScrollRef.current) {
      playLineRef.current?.updateScrollInfo(nativeEvent)
    }
  }
  const handleScrollBeginDrag = () => {
    isPauseScrollRef.current = true
    playLineRef.current?.setVisible(true)
    if (delayScrollTimeout.current) {
      clearTimeout(delayScrollTimeout.current)
      delayScrollTimeout.current = null
    }
    if (scrollTimoutRef.current) {
      clearTimeout(scrollTimoutRef.current)
      scrollTimoutRef.current = null
    }
    if (scrollCancelRef.current) {
      scrollCancelRef.current()
      scrollCancelRef.current = null
    }
  }

  const onScrollEndDrag = () => {
    if (!isPauseScrollRef.current) return
    if (scrollTimoutRef.current) clearTimeout(scrollTimoutRef.current)
    scrollTimoutRef.current = setTimeout(() => {
      playLineRef.current?.setVisible(false)
      scrollTimoutRef.current = null
      isPauseScrollRef.current = false
      if (!playerState.isPlay) return
      handleScrollToActive()
    }, 3000)
  }


  useEffect(() => {
    return () => {
      if (delayScrollTimeout.current) {
        clearTimeout(delayScrollTimeout.current)
        delayScrollTimeout.current = null
      }
      if (scrollTimoutRef.current) {
        clearTimeout(scrollTimoutRef.current)
        scrollTimoutRef.current = null
      }
    }
  }, [])

  useEffect(() => {
    listLayoutInfoRef.current.lineHeights = []
    isPauseScrollRef.current = true
    if (scrollTimoutRef.current) clearTimeout(scrollTimoutRef.current)
    scrollCancelRef.current?.()
    playLineRef.current?.setVisible(false)
    playLineRef.current?.updateLyricLines(lyricLines)
    flatListRef.current?.scrollToOffset({ offset: 0, animated: false })
    const frame = requestAnimationFrame(() => {
      isPauseScrollRef.current = false
      handleScrollToActive()
    })
    return () => {
      if (scrollRetry.current) clearTimeout(scrollRetry.current)
      if (layoutFrame.current != null) cancelAnimationFrame(layoutFrame.current)
      cancelAnimationFrame(frame)
      scrollCancelRef.current?.()
    }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [lyricLines, viewportHeight])

  useEffect(() => {
    if (delayScrollTimeout.current) clearTimeout(delayScrollTimeout.current)
    if (scrollRetry.current) clearTimeout(scrollRetry.current)
    scrollRetry.current = null
    lineRef.current.prevLine = lineRef.current.line
    lineRef.current.line = line
    if (!flatListRef.current || isPauseScrollRef.current) return

    if (line < 0) {
      scrollCancelRef.current?.()
      flatListRef.current.scrollToOffset({ offset: 0, animated: false })
      return
    }
    if (isSpatial || !playerState.isPlay || line - lineRef.current.prevLine != 1) {
      handleScrollToActive()
      return
    }

    delayScrollTimeout.current = setTimeout(() => {
      delayScrollTimeout.current = null
      handleScrollToActive()
    }, 600)
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [line, lyricLines])

  useEffect(() => {
    requestAnimationFrame(() => {
      playLineRef.current?.updateLayoutInfo(listLayoutInfoRef.current)
      playLineRef.current?.updateLyricLines(lyricLines)
    })
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [isShowLyricProgressSetting])

  const handleScrollToIndexFailed: FlatListType['onScrollToIndexFailed'] = (info) => {
    // Bring unmeasured rows into the window, then retry centering once.
    if (scrollRetry.current != null || info.index !== lineRef.current.line) return
    flatListRef.current?.scrollToOffset({ offset: info.averageItemLength * info.index, animated: false })
    scrollRetry.current = setTimeout(() => {
      if (!isPauseScrollRef.current && info.index === lineRef.current.line) handleScrollToActive(info.index)
      scrollRetry.current = null
    }, 100)
  }

  const handleLineLayout = useCallback<LineProps['onLayout']>((lineNum, height) => {
    listLayoutInfoRef.current.lineHeights[lineNum] = height
    playLineRef.current?.updateLayoutInfo(listLayoutInfoRef.current)
  }, [])

  const handleSpaceLayout = useCallback(({ nativeEvent }: LayoutChangeEvent) => {
    listLayoutInfoRef.current.spaceHeight = nativeEvent.layout.height
    playLineRef.current?.updateLayoutInfo(listLayoutInfoRef.current)
  }, [])

  const handlePlayLine = useCallback((time: number) => {
    playLineRef.current?.setVisible(false)
    isPauseScrollRef.current = false
    global.app_event.setProgress(Math.max(0, time))
  }, [])

  const renderItem: FlatListType['renderItem'] = ({ item, index }) => {
    return (
      <LrcLine line={item} lineNum={index} active={index === line} words={words[index]} onSeek={handlePlayLine} onLayout={handleLineLayout} />
    )
  }
  const getkey: FlatListType['keyExtractor'] = (item, index) => `${index}${item.text}`

  // Percentage top padding measures the width. On a wide XR panel it can
  // push the first (or only) lyric completely below the visible viewport.
  const spaceComponent = useMemo(() => single ? null : (
    <View style={isSpatial ? { height: viewportHeight / 2 } : styles.space} onLayout={handleSpaceLayout} />
  ), [single, viewportHeight, handleSpaceLayout])
  const measureViewport = useCallback(({ nativeEvent }: LayoutChangeEvent) => {
    setViewportHeight(nativeEvent.layout.height)
  }, [])
  // The list can report an initial scroll before the native header and rows
  // have been measured. The first pause could then leave the active line near
  // the bottom until the next lyric callback. Re-align after the layout pass.
  const alignMeasuredRows = () => {
    if (!viewportHeight || single) return
    if (layoutFrame.current != null) cancelAnimationFrame(layoutFrame.current)
    layoutFrame.current = requestAnimationFrame(() => {
      layoutFrame.current = null
      if (!isPauseScrollRef.current) handleScrollToActive()
    })
  }

  return (
    <>
      <FlatList
        data={lyricLines}
        renderItem={renderItem}
        keyExtractor={getkey}
        style={styles.container}
        onLayout={isSpatial ? measureViewport : undefined}
        onContentSizeChange={isSpatial ? alignMeasuredRows : undefined}
        contentContainerStyle={single ? styles.single : undefined}
        ref={flatListRef}
        showsVerticalScrollIndicator={false}
        ListHeaderComponent={spaceComponent}
        ListFooterComponent={isSpatial && !single ? <View style={{ height: viewportHeight / 2 }} /> : spaceComponent}
        onScrollBeginDrag={handleScrollBeginDrag}
        onScrollEndDrag={onScrollEndDrag}
        fadingEdgeLength={100}
        initialNumToRender={Math.max(line + 10, 10)}
        onScrollToIndexFailed={handleScrollToIndexFailed}
        onScroll={handleScroll}
      />
      { isShowLyricProgressSetting && !single ? <PlayLine ref={playLineRef} onPlayLine={handlePlayLine} centered={isSpatial} /> : null }
    </>
  )
})

const styles = createStyle({
  container: {
    flex: 1,
    paddingLeft: 20,
    paddingRight: 20,
    // backgroundColor: 'rgba(0,0,0,0.1)',
  },
  space: {
    paddingTop: '100%',
  },
  single: {
    flexGrow: 1,
    justifyContent: 'center',
  },
  line: {
    paddingTop: 10,
    paddingBottom: 10,
    // opacity: 0,
  },
  // Centre the whole marker in the measured row, inside the rounded press
  // target. Percentage offsets and negative scaled margins clipped its tip.
  markSlot: {
    position: 'absolute',
    left: 4,
    top: 0,
    bottom: 0,
    justifyContent: 'center',
  },
  currentMark: {
    width: 4,
    height: 20,
    borderRadius: 3,
  },
  lineText: {
    textAlign: 'center',
    // fontSize: 16,
    // lineHeight: 20,
    // paddingTop: 5,
    // paddingBottom: 5,
    // opacity: 0,
  },
  lineTranslationText: {
    textAlign: 'center',
    // fontSize: 13,
    // lineHeight: 17,
    paddingTop: 5,
    // paddingBottom: 5,
  },
})
