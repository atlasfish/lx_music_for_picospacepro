import { StyleSheet, View } from 'react-native'

import { useI18n } from '@/lang'
import { useTheme } from '@/store/theme/hook'
import { Chip, p } from './Panel'

export type SelectMode = 'single' | 'range'

interface SelectionBarProps {
  placement: 'top' | 'bottom'
  selectMode: SelectMode
  isSelectAll: boolean
  onSwitchMode: (mode: SelectMode) => void
  onSelectAll: () => void
  onExitSelectMode: () => void
}

export default function SelectionBar({ placement, selectMode, isSelectAll, onSwitchMode, onSelectAll, onExitSelectMode }: SelectionBarProps) {
  const t = useI18n()
  const theme = useTheme()

  return (
    <View style={[p.row, styles.bar, placement === 'top' ? styles.top : styles.bottom, {
      backgroundColor: theme['c-content-background'],
      borderColor: theme['c-border-background'],
    }]}>
      <Chip style={styles.chip} label={t('list_select_single')} selected={selectMode === 'single'} onPress={() => { onSwitchMode('single') }} />
      <Chip style={styles.chip} label={t('list_select_range')} selected={selectMode === 'range'} onPress={() => { onSwitchMode('range') }} />
      <Chip style={[styles.chip, styles.selectAll]} label={t(isSelectAll ? 'list_select_unall' : 'list_select_all')} onPress={onSelectAll} />
      <Chip style={styles.chip} label={t('list_select_cancel')} onPress={onExitSelectMode} />
    </View>
  )
}

const styles = StyleSheet.create({
  bar: { flexShrink: 0, paddingHorizontal: 12, paddingVertical: 8 },
  top: { borderBottomWidth: 1 },
  bottom: { borderTopWidth: 1 },
  chip: { flexShrink: 1, minWidth: 56 },
  selectAll: { marginLeft: 'auto' },
})
