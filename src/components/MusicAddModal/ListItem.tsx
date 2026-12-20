// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { View } from 'react-native'
import Button from '@/components/common/Button'
import Text from '@/components/common/Text'
import { BorderWidths } from '@/theme'
import { createStyle, toast } from '@/utils/tools'
import { useTheme } from '@/store/theme/hook'
import { isSpatial } from '@/xr/platform'
import { Icon } from '@/components/common/Icon'
import { useMusicExistsList } from '@/store/list/hook'

export default ({ listInfo, onPress, musicInfo, width }: {
  listInfo: LX.List.MyListInfo
  onPress: (listInfo: LX.List.MyListInfo) => void
  musicInfo: LX.Music.MusicInfo
  width: number
}) => {
  const theme = useTheme()
  const isExists = useMusicExistsList(listInfo, musicInfo)

  const handlePress = () => {
    if (isExists) {
      toast(global.i18n.t('list_add_tip_exists'))
      return
    }
    onPress(listInfo)
  }

  return (
    <View style={{ ...styles.listItem, width: isSpatial ? '33.33%' : width }}>
      <Button
        style={[styles.button, {
          backgroundColor: theme[isExists && isSpatial ? 'c-button-background-selected' : 'c-button-background'],
          borderColor: theme[isSpatial ? 'c-border-background' : 'c-primary-light-400-alpha-300'],
          opacity: isExists && !isSpatial ? 0.4 : 1,
        }, isSpatial && { flexDirection: 'row', gap: 10 }]}
        accessibilityState={{ selected: isExists }}
        onPress={handlePress}
      >
        {isSpatial && isExists ? <Icon name="checkbox-marked" color={theme['c-primary-font']} rawSize={21} /> : null}
        <Text numberOfLines={1} style={{ flexShrink: 1 }} size={isSpatial ? 16 : 14} color={theme['c-button-font']}>{listInfo.name}</Text>
      </Button>
    </View>
  )
}

export const styles = createStyle({
  listItem: {
    // width: '50%',
    paddingRight: 13,
    // backgroundColor: 'rgba(0,0,0,0.2)',
  },
  button: {
    height: isSpatial ? 48 : 36,
    paddingLeft: 10,
    paddingRight: 10,
    marginRight: 10,
    marginBottom: 10,
    borderRadius: isSpatial ? 19 : 4,
    width: '100%',
    alignItems: 'center',
    justifyContent: 'center',
    borderWidth: BorderWidths.normal1,
  },
})
