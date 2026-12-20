import { createContext, useContext, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { BackHandler, DeviceEventEmitter, NativeModules, StyleSheet, View } from 'react-native'
import { isSpatial } from './platform'

// An Android Dialog is a second Android window, outside the spatial surface.
// Keep transient controls on their owner's surface even inside a clipped list.
interface Registry {
  put: (id: number, node: ReactNode) => void
  remove: (id: number) => void
}
const RegistryContext = createContext<Registry | null>(null)
const dismissers = new Set<() => void>()
let nextId = 0
const bridge = NativeModules.LXRoom as { sheet?: (open: boolean) => void } | undefined

function Surface({ children }: { children: ReactNode }) {
  const [layers, setLayers] = useState(() => new Map<number, ReactNode>())
  const registry = useMemo<Registry>(() => ({
    put: (id, node) => { setLayers(layers => new Map(layers).set(id, node)) },
    remove: (id) => {
      setLayers(layers => {
        const rest = new Map(layers)
        rest.delete(id)
        return rest
      })
    },
  }), [])
  const entries = [...layers.entries()]
  return (
    <RegistryContext.Provider value={registry}>
      <View style={styles.root}>
        {children}
        {entries.map(([id, node], index) => {
          // The parent owns the nested sheet. Keep it mounted so its state and
          // the child registration survive, but draw only one scrim and panel.
          const top = index === entries.length - 1
          return (
            <View key={id} style={top ? styles.sheet : styles.covered}
              pointerEvents={top ? 'auto' : 'none'}
              accessibilityViewIsModal={top}
              accessibilityElementsHidden={!top}
              importantForAccessibility={top ? 'auto' : 'no-hide-descendants'}>
              {node}
            </View>
          )
        })}
      </View>
    </RegistryContext.Provider>
  )
}

export function SheetHost({ children }: { children: ReactNode }) {
  return isSpatial ? <Surface>{children}</Surface> : <>{children}</>
}

export function useSheetHost() {
  return useContext(RegistryContext)
}

// Modals and in-place editors share one back stack. Keep onClose fresh
// without reordering it on every input, progress or theme change.
export function useSheetBack(visible: boolean, onClose: () => void) {
  const close = useRef(onClose)
  close.current = onClose
  useEffect(() => {
    if (!isSpatial || !visible) return
    const dismiss = () => { close.current() }
    dismissers.add(dismiss)
    if (dismissers.size === 1) bridge?.sheet?.(true)
    const isTop = () => Array.from(dismissers).pop() === dismiss
    const command = DeviceEventEmitter.addListener('LXRoomCommand', ({ action }: { action: string }) => {
      if (action === 'dismissSheet' && isTop()) close.current()
    })
    const back = BackHandler.addEventListener('hardwareBackPress', () => {
      if (!isTop()) return false
      close.current()
      return true
    })
    return () => {
      command.remove()
      back.remove()
      dismissers.delete(dismiss)
      if (!dismissers.size) bridge?.sheet?.(false)
    }
  }, [visible])
}

export function Sheet({ host, children, onClose }: { host: Registry, children: ReactNode, onClose: () => void }) {
  const [id] = useState(() => ++nextId)
  useLayoutEffect(() => { host.put(id, children) }, [host, id, children])
  useLayoutEffect(() => () => { host.remove(id) }, [host, id])
  useSheetBack(true, onClose)
  return null
}

const styles = StyleSheet.create({
  root: { flex: 1 },
  sheet: { ...StyleSheet.absoluteFillObject, zIndex: 100, elevation: 8 },
  covered: { ...StyleSheet.absoluteFillObject, opacity: 0 },
})
