// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { useEffect } from 'react'
import { useHorizontalMode } from '@/utils/hooks'
import PageContent from '@/components/PageContent'
import { setComponentId } from '@/core/common'
import { COMPONENT_IDS } from '@/config/constant'
import Vertical from './Vertical'
import Horizontal from './Horizontal'
import { navigations } from '@/navigation'
import settingState from '@/store/setting/state'
import { room } from '@/xr/audition'
import { useListeningRoom } from '@/xr/useListeningRoom'
import { View } from 'react-native'
import { useTheme } from '@/store/theme/hook'
import SearchPanel from '@/xr/SearchPanel'
import { LeaderboardPanel, PlaylistPanel } from '@/xr/DiscoverPanels'
import Setting from './Views/Setting/SpatialSettings'
import Mylist from './Views/Mylist'
import SyncPanel from '@/xr/SyncPanel'


interface Props {
  componentId: string
}

// Keep the navigator mounted across space changes. Only the selected detailed
// panel renders here. The spatial rail and transport stay outside this view.
const SpatialPanel = ({ componentId }: Props) => {
  const { ready, panel } = useListeningRoom(componentId)
  const theme = useTheme()
  if (!ready || !panel) return <View style={{ flex: 1, backgroundColor: theme['c-main-background'] }} />
  // The native host also serves the larger detail screen. Do not let it
  // reflow thumbnails or clamp the underlying list's last scroll position.
  return (
    <View style={{ width: room.panelWidth, height: room.panelHeight }}>
      <PageContent>
        {panel === 'sync' ? <SyncPanel />
          : panel === 'nav_setting' ? <Setting />
            : panel === 'nav_love' ? <Mylist />
              : panel === 'nav_top' ? <LeaderboardPanel />
                : panel === 'nav_songlist' ? <PlaylistPanel />
                  : <SearchPanel />}
      </PageContent>
    </View>
  )
}

export default ({ componentId }: Props) => {
  const isHorizontalMode = useHorizontalMode()
  useEffect(() => {
    setComponentId(COMPONENT_IDS.home, componentId)
    // eslint-disable-next-line react-hooks/exhaustive-deps

    if (settingState.setting['player.startupPushPlayDetailScreen']) {
      navigations.pushPlayDetailScreen(componentId, true)
    }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  if (room) return <SpatialPanel componentId={componentId} />
  return (
    <PageContent>
      {
        isHorizontalMode
          ? <Horizontal />
          : <Vertical />
      }
    </PageContent>
  )
}
