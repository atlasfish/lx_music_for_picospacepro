import { Pressable, StyleSheet, View } from 'react-native'
import Text from '@/components/common/Text'
import { useI18n } from '@/lang'
import { useTheme } from '@/store/theme/hook'
import { openUrl } from '@/utils/tools'
import { Chip } from './Panel'

const models = [
  {
    name: 'MK2 1210 Turntable - Old',
    author: 'GRIP420',
    source: 'https://sketchfab.com/3d-models/mk2-1210-turntable-old-201817db6b0d45c29ead1b3b65b33b94',
    notes: 'xr_credits_tonearm',
  },
  {
    name: '国鉄キハ32形気動車 KIHA 32 Diesel',
    author: 'own.guest',
    source: 'https://sketchfab.com/3d-models/32-kiha-32-diesel-95c5d6515ff04092987d698ab2c8442a',
    notes: 'xr_credits_train',
  },
] as const

const modelLicense = 'https://creativecommons.org/licenses/by/4.0/'
const polyHavenLicense = 'https://polyhaven.com/license'
const polyHavenAssets = [
  {
    name: 'The Sky Is On Fire',
    slug: 'the_sky_is_on_fire',
    credit: 'xr_credits_sunset',
  },
  {
    name: 'Kloofendal 48d Partly Cloudy (Pure Sky)',
    slug: 'kloofendal_48d_partly_cloudy_puresky',
    credit: 'xr_credits_blue',
  },
  {
    name: 'Poly Wool Herringbone',
    slug: 'poly_wool_herringbone',
    credit: 'xr_credits_seat',
  },
  {
    name: 'White Maple Veneer',
    slug: 'white_maple_veneer',
    credit: 'xr_credits_maple',
  },
] as const

export default function SceneCredits() {
  const t = useI18n()
  const theme = useTheme()
  const cardStyle = [styles.card, { backgroundColor: theme['c-button-background'] }]

  return (
    <View style={styles.credits}>
      <Text size={20} style={styles.heading}>{t('xr_credits_title')}</Text>
      {models.map(model => (
        <View key={model.source} style={cardStyle}>
          <Text size={18} style={styles.heading}>{model.name}</Text>
          <Text size={16} color={theme['c-font-label']}>{t('xr_credits_author', { name: model.author })}</Text>
          <Text size={17}>{t(model.notes)}</Text>
          <View style={styles.links}>
            <Chip flat label={t('xr_credits_original')} onPress={() => { void openUrl(model.source) }} />
            <Chip flat label="CC BY 4.0" onPress={() => { void openUrl(modelLicense) }} />
          </View>
        </View>
      ))}
      <View style={cardStyle}>
        <Text size={17}>{t('xr_credits_polyhaven')}</Text>
        <Chip flat style={styles.link} label="Poly Haven · CC0 1.0" onPress={() => { void openUrl(polyHavenLicense) }} />
        {polyHavenAssets.map(({ name, slug, credit }) => (
          <Pressable key={slug} accessibilityRole="link"
            onPress={() => { void openUrl('https://polyhaven.com/a/' + slug) }}
            style={({ pressed }) => [
              styles.assetLink,
              { backgroundColor: pressed ? theme['c-button-background-selected'] : 'transparent' },
            ]}>
            <Text size={16} style={styles.assetName} color={theme['c-primary-font']}>{name}</Text>
            <Text size={16} color={theme['c-font-label']}>{t(credit)}</Text>
          </Pressable>
        ))}
      </View>
      <Text size={17}>{t('xr_credits_audition')}</Text>
    </View>
  )
}

const styles = StyleSheet.create({
  credits: {
    gap: 10,
    marginVertical: 8,
  },
  heading: {
    fontWeight: '700',
  },
  card: {
    gap: 6,
    padding: 12,
    borderRadius: 16,
  },
  links: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 6,
  },
  link: {
    alignSelf: 'flex-start',
  },
  assetLink: {
    minHeight: 56,
    justifyContent: 'center',
    paddingVertical: 6,
    gap: 2,
  },
  assetName: {
    textDecorationLine: 'underline',
  },
})
