import { View } from 'react-native'
import Text from '@/components/common/Text'
import { Chip } from '@/xr/Panel'

interface Props {
  label: string
  actions: Array<{ label: string, onPress: () => void, disabled?: boolean }>
}

export default function SpatialActions({ label, actions }: Props) {
  return (
    <View style={{ flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: 12, marginBottom: 10 }}>
      <Text size={14} style={{ flexGrow: 1 }}>{label}</Text>
      {actions.map(action => <Chip key={action.label} {...action} />)}
    </View>
  )
}
