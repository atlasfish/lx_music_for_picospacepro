// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { View } from 'react-native'
import { useTheme } from '@/store/theme/hook'
import { createStyle } from '@/utils/tools'
import { isSpatial } from '@/xr/platform'
// import { useWindowSize } from '@/utils/hooks'
const HEADER_HEIGHT = 20

interface Props {
  children: React.ReactNode
}


export default ({ children }: Props) => {
  const theme = useTheme()

  if (isSpatial) {
    return (
      <View style={[styles.centeredView, { backgroundColor: 'rgba(7,10,14,0.52)' }]}>
        <View style={{
          width: '86%',
          maxHeight: '92%',
          borderWidth: 1,
          borderRadius: 32,
          paddingHorizontal: 24,
          paddingVertical: 10,
          borderColor: theme['c-border-background'],
          backgroundColor: theme['c-content-background'],
          overflow: 'hidden',
        }}>
          {children}
        </View>
      </View>
    )
  }

  return (
    <View style={{ ...styles.centeredView, backgroundColor: 'rgba(50,50,50,.3)' }}>
      <View style={{ ...styles.modalView, backgroundColor: theme['c-content-background'] }}>
        <View style={{ ...styles.header, backgroundColor: theme['c-primary-light-100-alpha-100'] }}></View>
        {children}
      </View>
    </View>
  )
}


const styles = createStyle({
  centeredView: {
    flex: 1,
    justifyContent: 'center',
    alignItems: 'center',
  },
  modalView: {
    maxWidth: '90%',
    minWidth: '60%',
    maxHeight: '78%',
    // backgroundColor: 'white',
    borderRadius: 4,
    // shadowColor: '#000',
    // shadowOffset: {
    //   width: 0,
    //   height: 2,
    // },
    // shadowOpacity: 0.25,
    // shadowRadius: 4,
    elevation: 3,
  },
  header: {
    flexGrow: 0,
    flexShrink: 0,
    flexDirection: 'row',
    borderTopLeftRadius: 4,
    borderTopRightRadius: 4,
    height: HEADER_HEIGHT,
  },
})
