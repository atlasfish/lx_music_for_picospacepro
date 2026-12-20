// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { memo, useCallback, useRef } from 'react'

import { TouchableOpacity, View } from 'react-native'
import { useTheme } from '@/store/theme/hook'
import Text from '@/components/common/Text'
import { createStyle } from '@/utils/tools'
import Image from '@/components/common/Image'
import FileSelect, { type FileSelectType } from '@/components/common/FileSelect'
import { BorderWidths } from '@/theme'
import { isSpatial } from '@/xr/platform'
import SpatialActions from './SpatialActions'


export interface PicItemProps {
  value: string
  label: string
  onOnlineMatch: () => void
  onChanged: (text: string) => void
}

export default memo(({ value, label, onOnlineMatch, onChanged }: PicItemProps) => {
  const theme = useTheme()
  const fileSelectRef = useRef<FileSelectType>(null)
  const handleRemoveFile = useCallback(() => {
    onChanged('')
  }, [onChanged])
  const handleShowSelectFile = useCallback(() => {
    fileSelectRef.current?.show({
      title: global.i18n.t('metadata_edit_modal_form_select_pic_title'),
      dirOnly: false,
      filter: ['jpg', 'jpeg', 'png'],
    }, (path) => {
      onChanged(path)
    })
  }, [onChanged])
  if (isSpatial) {
    return (
      <View>
        <SpatialActions label={label} actions={[
          { label: global.i18n.t('metadata_edit_modal_form_remove_pic'), onPress: handleRemoveFile, disabled: !value },
          { label: global.i18n.t('metadata_edit_modal_form_match_pic'), onPress: onOnlineMatch },
          { label: global.i18n.t('metadata_edit_modal_form_select_pic'), onPress: handleShowSelectFile },
        ]} />
        {!!value && <Image url={value} cache={false} resizeMode="contain"
          style={{ width: 160, height: 160, alignSelf: 'center', marginBottom: 12, borderRadius: 14 }} />}
        <FileSelect ref={fileSelectRef} />
      </View>
    )
  }
  return (
    <View style={styles.container}>
      <View style={styles.header}>
        <Text style={styles.label} size={14}>{label}</Text>
        <View style={styles.btns}>
          <TouchableOpacity onPress={handleRemoveFile}>
            <Text size={13} color={theme['c-button-font']}>{global.i18n.t('metadata_edit_modal_form_remove_pic')}</Text>
          </TouchableOpacity>
          <TouchableOpacity onPress={onOnlineMatch}>
            <Text size={13} color={theme['c-button-font']}>{global.i18n.t('metadata_edit_modal_form_match_pic')}</Text>
          </TouchableOpacity>
          <TouchableOpacity onPress={handleShowSelectFile}>
            <Text size={13} color={theme['c-button-font']}>{global.i18n.t('metadata_edit_modal_form_select_pic')}</Text>
          </TouchableOpacity>
        </View>
      </View>
      <View style={styles.picContent}>
        <Image
          url={value}
          cache={false}
          style={{ ...styles.pic, borderColor: theme['c-border-background'] }}
        />
      </View>
      <FileSelect ref={fileSelectRef} />
    </View>
  )
})

const styles = createStyle({
  container: {
    // paddingLeft: 25,
    marginBottom: 15,
  },
  header: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    gap: 30,
  },
  label: {
    marginBottom: 2,
  },
  btns: {
    flexDirection: 'row',
    gap: 15,
  },
  picContent: {
    // backgroundColor: 'rgba(0,0,0,0.2)',
    marginTop: 5,
    position: 'relative',
  },
  pic: {
    width: 180,
    height: 180,
    borderWidth: BorderWidths.normal,
    borderStyle: 'dashed',
  },
})
