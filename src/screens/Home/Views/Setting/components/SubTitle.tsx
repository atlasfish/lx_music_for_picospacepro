// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { memo } from 'react'

import { View, type StyleProp, type ViewStyle } from 'react-native'
import { createStyle } from '@/utils/tools'
import Text from '@/components/common/Text'
import { isSpatial } from '@/xr/platform'

export default memo(({ title, detail, detailStyle, children }: {
  title: string
  detail?: React.ReactNode
  detailStyle?: StyleProp<ViewStyle>
  children: React.ReactNode | React.ReactNode[]
}) => {
  const inline = isSpatial && global.lx.fontSize > 1 && detail != null
  return (
    <View style={isSpatial ? { marginTop: 14, marginBottom: 18 } : styles.container}>
      {inline
        ? <View style={{ flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', columnGap: 20, rowGap: 6, marginBottom: 12 }}>
            <Text style={{ fontWeight: '600' }} size={16}>{title}</Text>
            {detail}
          </View>
        : <>
            <Text style={isSpatial ? { fontWeight: '600', marginBottom: 12 } : styles.title} size={isSpatial ? 16 : 15}>{title}</Text>
            {detail != null ? <View style={detailStyle}>{detail}</View> : null}
          </>}
      {children}
    </View>
  )
})


const styles = createStyle({
  container: {
    paddingLeft: 25,
    marginBottom: 18,
  },
  title: {
    marginLeft: -10,
    marginBottom: 10,
    // lineHeight: 16,
  },
})
