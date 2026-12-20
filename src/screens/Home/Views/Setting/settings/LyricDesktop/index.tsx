// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { memo } from 'react'

import Section from '../../components/Section'
import SubTitle from '../../components/SubTitle'
import IsShowLyric, { CompactLyric } from './IsShowLyric'
import IsLockLyric from './IsLockLyric'
import IsShowToggleAnima from './IsShowToggleAnima'
import IsSingleLine from './IsSingleLine'
import TextSize from './TextSize'
import ViewWidth from './ViewWidth'
import MaxLineNum from './MaxLineNum'
import TextOpacity from './TextOpacity'
import TextPositionX from './TextPositionX'
import TextPositionY from './TextPositionY'
import { useI18n } from '@/lang'
import { isSpatial } from '@/xr/platform'
import Theme from './Theme'
// import { useTranslation } from '@/plugins/i18n'

export default memo(() => {
  const t = useI18n()

  const overlaySettings = (
    <>
      <IsShowLyric spatial={isSpatial} />
      <IsLockLyric />
      <IsShowToggleAnima />
      <IsSingleLine />
      <Theme />
      <TextSize />
      <ViewWidth />
      <MaxLineNum />
      <TextOpacity />
      <TextPositionX />
      <TextPositionY />
    </>
  )

  return (
    <Section title={t('setting_lyric_desktop')}>
      {isSpatial
        ? <>
            <CompactLyric />
            <SubTitle title={t('xr_overlay_lyrics_settings')}>{overlaySettings}</SubTitle>
          </>
        : overlaySettings}
    </Section>
  )
})
