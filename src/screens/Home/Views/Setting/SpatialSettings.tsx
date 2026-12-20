import { useState, useRef } from 'react'
import { Pressable, ScrollView, StyleSheet, View } from 'react-native'
import Text from '@/components/common/Text'
import { Icon } from '@/components/common/Icon'
import { useTheme } from '@/store/theme/hook'
import { useI18n } from '@/lang'
import { p } from '@/xr/Panel'
import SyncPanel from '@/xr/SyncPanel'
import Section from './components/Section'
import { SETTING_SCREENS, type SettingScreenIds, SettingsContent } from './Main'
import Theme from './settings/Theme'
import Source from './settings/Basic/Source'
import SourceName from './settings/Basic/SourceName'

type Category = SettingScreenIds | 'theme' | 'source'
const categories: Category[] = ['basic', 'theme', 'source', ...SETTING_SCREENS.filter(id => id !== 'basic')]
let lastCategory: Category | undefined

export default function SpatialSettings() {
  const theme = useTheme()
  const t = useI18n()
  const [active, setActive] = useState<Category>(lastCategory ?? global.lx.settingActiveId)
  const initialOffset = useRef({ x: 0, y: Math.max(0, categories.indexOf(active) - 2) * ROW })
  const label = (id: Category) => id === 'source' ? t('setting_basic_source') : t(`setting_${id}`)
  const content = () => {
    switch (active) {
      case 'theme': return <Section title={label(active)}><Theme /></Section>
      case 'source': return <Section title={label(active)}><Source /><SourceName /></Section>
      default: return <SettingsContent id={active} />
    }
  }
  return (
    <View style={styles.panel}>
      <ScrollView style={[styles.rail, { borderColor: theme['c-border-background'] }]}
        contentOffset={initialOffset.current}
        keyboardShouldPersistTaps="handled">
        {categories.map(id => {
          const selected = active === id
          return (
            <Pressable key={id} accessibilityRole="button" accessibilityLabel={label(id)} accessibilityState={{ selected }}
              onPress={() => {
                if (id !== 'theme' && id !== 'source') global.lx.settingActiveId = id
                lastCategory = id
                setActive(id)
              }}
              style={({ pressed }) => [styles.item, {
                backgroundColor: selected || pressed ? theme['c-button-background-selected'] : 'transparent',
              }]}>
              <Text style={[p.fill, selected && p.title]} numberOfLines={2} size={16} color={theme[selected ? 'c-primary-font' : 'c-font']}>{label(id)}</Text>
              {selected ? <Icon name="chevron-right" color={theme['c-primary']} rawSize={19} /> : null}
            </Pressable>
          )
        })}
      </ScrollView>
      {active === 'sync'
        ? <SyncPanel />
        : <ScrollView key={active} style={p.fill} keyboardShouldPersistTaps="handled" contentContainerStyle={styles.content}>
            {content()}
          </ScrollView>}
    </View>
  )
}

const ROW = 70
const styles = StyleSheet.create({
  panel: { flex: 1, flexDirection: 'row', padding: 14 },
  rail: { width: '23%', paddingRight: 14, flexGrow: 0, flexShrink: 0, borderRightWidth: 1 },
  item: { ...p.row, height: ROW - 4, marginBottom: 4, borderRadius: 18, paddingHorizontal: 18 },
  content: { paddingHorizontal: 26, paddingTop: 6, paddingBottom: 30 },
})
