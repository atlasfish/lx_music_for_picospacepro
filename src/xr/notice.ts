import { Navigation } from 'react-native-navigation'
import { NOTICE_MODAL } from '@/navigation/screenNames'

interface Notice {
  title: string
  message: string
  confirm: string
  cancel?: string
  never?: { label: string, onPress: () => void }
  bgClose: boolean
}
interface Pending extends Notice {
  finish: (result: boolean | null) => void
}

let serial = 0
const notices = new Map<string, Pending>()
export const getNotice = (id: string) => notices.get(id)

// Keep callbacks and message text in the process. A failed overlay requests
// the original platform prompt. Dismissal never counts as confirmation.
export const showNotice = async(info: Notice) => new Promise<boolean | null>(resolve => {
  const id = 'room_notice_' + ++serial
  const finish = (result: boolean | null) => {
    if (notices.delete(id)) resolve(result)
  }
  notices.set(id, { ...info, finish })
  try {
    void Navigation.showOverlay({
      component: {
        id,
        name: NOTICE_MODAL,
        options: {
          layout: { componentBackgroundColor: 'transparent' },
          overlay: { interceptTouchOutside: true },
        },
      },
    }).catch(() => { finish(null) })
  } catch {
    finish(null)
  }
})
