// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { AppState, NativeEventEmitter, NativeModules } from 'react-native'

const { UtilsModule } = NativeModules

export const exitApp = UtilsModule.exitApp

export const getSupportedAbis = UtilsModule.getSupportedAbis

export const installApk = (filePath: string, fileProviderAuthority: string) => UtilsModule.installApk(filePath, fileProviderAuthority)


export const screenkeepAwake = () => {
  if (global.lx.isScreenKeepAwake) return
  global.lx.isScreenKeepAwake = true
  UtilsModule.screenkeepAwake()
}
export const screenUnkeepAwake = () => {
  // console.log('screenUnkeepAwake')
  if (!global.lx.isScreenKeepAwake) return
  global.lx.isScreenKeepAwake = false
  UtilsModule.screenUnkeepAwake()
}

export const getWIFIIPV4Address = UtilsModule.getWIFIIPV4Address as () => Promise<string>

export const getDeviceName = async(): Promise<string> => {
  return UtilsModule.getDeviceName().then((deviceName: string) => deviceName || 'Unknown')
}

export const isNotificationsEnabled = UtilsModule.isNotificationsEnabled as () => Promise<boolean>

// A settings panel may open beside the player without an activity change. A
// successful launch only means that Settings opened, never that the user agreed.
const checkAfterSettings = async(open: () => Promise<boolean>, read: () => Promise<boolean>) => {
  return new Promise<boolean>(resolve => {
    let done = false
    let settle: ReturnType<typeof setTimeout> | undefined
    const finish = (enabled: boolean) => {
      if (done) return
      done = true
      subscription.remove()
      clearTimeout(deadline)
      clearTimeout(settle)
      clearInterval(poll)
      resolve(enabled)
    }
    const subscription = AppState.addEventListener('change', state => {
      if (state !== 'active' || done) return
      clearTimeout(settle)
      settle = setTimeout(() => { void read().then(finish, () => { finish(false) }) }, 650)
    })
    const poll = setInterval(() => {
      if (AppState.currentState !== 'active') return
      void read().then(enabled => { if (enabled) finish(true) }, () => { finish(false) })
    }, 1500)
    const deadline = setTimeout(() => { finish(false) }, 30000)
    void open().then(opened => { if (!opened) finish(false) }, () => { finish(false) })
  })
}

export const requestNotificationPermission = async() => checkAfterSettings(
  async() => UtilsModule.openNotificationPermissionActivity() as Promise<boolean>,
  isNotificationsEnabled,
)

export const shareText = async(shareTitle: string, title: string, text: string): Promise<void> => {
  UtilsModule.shareText(shareTitle, title, text)
}

export const getSystemLocales = async(): Promise<string> => {
  return UtilsModule.getSystemLocales()
}

export const onScreenStateChange = (handler: (state: 'ON' | 'OFF') => void): () => void => {
  // eslint-disable-next-line @typescript-eslint/no-unsafe-argument
  const eventEmitter = new NativeEventEmitter(UtilsModule)
  const eventListener = eventEmitter.addListener('screen-state', event => {
    handler(event.state as 'ON' | 'OFF')
  })

  return () => {
    eventListener.remove()
  }
}

export const getWindowSize = async(): Promise<{ width: number, height: number }> => {
  return UtilsModule.getWindowSize()
}

export const onWindowSizeChange = (handler: (size: { width: number, height: number }) => void): () => void => {
  UtilsModule.listenWindowSizeChanged()
  // eslint-disable-next-line @typescript-eslint/no-unsafe-argument
  const eventEmitter = new NativeEventEmitter(UtilsModule)
  const eventListener = eventEmitter.addListener('screen-size-changed', event => {
    handler(event as { width: number, height: number })
  })

  return () => {
    eventListener.remove()
  }
}

export const isIgnoringBatteryOptimization = async(): Promise<boolean> => {
  return UtilsModule.isIgnoringBatteryOptimization()
}

export const requestIgnoreBatteryOptimization = async() => checkAfterSettings(
  async() => UtilsModule.requestIgnoreBatteryOptimization() as Promise<boolean>,
  isIgnoringBatteryOptimization,
)
