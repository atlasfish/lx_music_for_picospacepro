// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { memo } from 'react'
import { View, StyleSheet } from 'react-native'
import Button from '@/components/common/Button'
import Text from '@/components/common/Text'
import { useTheme } from '@/store/theme/hook'
import { useI18n } from '@/lang'
import { isSpatial } from '@/xr/platform'
import { Chip, p } from '@/xr/Panel'

export default memo(({ onConfirm, onHide, dirOnly, disabled }: {
  onConfirm: () => void
  onHide: () => void
  dirOnly: boolean
  disabled: boolean
}) => {
  const t = useI18n()
  const theme = useTheme()

  if (isSpatial) {
    return (
      <View style={[p.row, { justifyContent: 'flex-end', paddingVertical: 10, paddingHorizontal: 18, borderTopWidth: 1, borderColor: theme['c-border-background'] }]}>
        <Chip label={t('cancel')} onPress={onHide} />
        {dirOnly ? <Chip label={t('confirm')} primary onPress={onConfirm} disabled={disabled} /> : null}
      </View>
    )
  }

  return (
    <View style={{ ...styles.footer, backgroundColor: theme['c-content-background'] }}>
      <Button style={{ ...styles.footerBtn, width: dirOnly ? '50%' : '100%' }} onPress={onHide}>
        <Text color={theme['c-button-font']}>{t('cancel')}</Text>
      </Button>
      {dirOnly
        ? <Button style={styles.footerBtn} onPress={onConfirm}>
            <Text color={theme['c-button-font']}>{t('confirm')}</Text>
          </Button>
        : null
      }
    </View>
  )
})

const styles = StyleSheet.create({
  footer: {
    flexGrow: 0,
    flexShrink: 0,
    flexDirection: 'row',
    // borderTopWidth: BorderWidths.normal,
    elevation: 8,
  },
  footerBtn: {
    width: '50%',
    paddingTop: 16,
    paddingBottom: 16,
    alignItems: 'center',
  },
})
