// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import { memo, useState } from 'react'
import { StyleSheet, View } from 'react-native'
import { BorderWidths } from '@/theme'
import { Icon } from '@/components/common/Icon'
import { createStyle } from '@/utils/tools'
import { useTheme } from '@/store/theme/hook'
import { type Comment } from '../utils'
import Text from '@/components/common/Text'
import { scaleSizeW } from '@/utils/pixelRatio'
import { useLayout } from '@/utils/hooks'
import { useI18n } from '@/lang'
import Image from '@/components/common/Image'
import CommentImage from './CommentImage'
import CommentText from './CommentText'
// eslint-disable-next-line @typescript-eslint/no-var-requires
const defaultUser = require('@/resources/images/defaultUser.jpg')

const GAP = 12
const avatarWidth = scaleSizeW(36)

const CommentFloor = memo(({ comment, isLast, spatial = false }: {
  comment: Comment
  isLast?: boolean
  spatial?: boolean
}) => {
  const theme = useTheme()
  const [failedAvatar, setFailedAvatar] = useState<string | number>()
  const { onLayout, width } = useLayout()
  const t = useI18n()
  const avatar = comment.avatar && comment.avatar !== failedAvatar ? comment.avatar : undefined
  const time = spatial ? comment.timeStr?.trim() : comment.timeStr
  const location = spatial ? comment.location?.trim() : comment.location
  const hasTime = Boolean(time)
  const hasMetadata = hasTime || Boolean(location)
  const detailColor = spatial ? theme['c-font-label'] : theme['c-450']

  return (
    <View style={[styles.container, spatial ? stylesRaw.spatialContainer : undefined, { borderBottomColor: theme['c-list-header-border-bottom'], borderBottomWidth: isLast ? 0 : BorderWidths.normal, paddingBottom: isLast ? 0 : GAP }]}>
      <View style={styles.comment}>
        <View>
          {spatial && !avatar ? (
            <View style={[stylesRaw.spatialAvatar, stylesRaw.avatarFallback, { backgroundColor: theme['c-button-background-selected'] }]} importantForAccessibility="no-hide-descendants">
              <Text size={17} color={theme['c-primary-font']}>{Array.from(comment.userName.trim())[0]}</Text>
            </View>
          ) : (
            <Image url={avatar ?? defaultUser} onError={setFailedAvatar} style={spatial ? stylesRaw.spatialAvatar : stylesRaw.avatar} />
          )}
        </View>
        <View style={styles.right}>
          <View style={[styles.info, spatial ? stylesRaw.spatialInfo : undefined]}>
            <View style={spatial ? stylesRaw.spatialAuthor : undefined}>
              <Text selectable numberOfLines={1} size={spatial ? 18 : 14} style={spatial ? stylesRaw.authorName : undefined}>
                {comment.userName}
              </Text>
              {!spatial || hasMetadata ? (
                <View style={styles.metaInfo}>
                  {!spatial || hasTime ? <Text numberOfLines={1} size={spatial ? 15 : 12} color={detailColor}>{time}</Text> : null}
                  {location ? <Text numberOfLines={1} style={!spatial || hasTime ? styles.location : undefined} size={spatial ? 15 : 12} color={detailColor}>{t('location', { location })}</Text> : null}
                </View>
              ) : null}
            </View>
            {comment.likedCount == null ? null : (
              <View style={styles.like}>
                <Icon name="thumbs-up" color={detailColor} size={12} rawSize={spatial ? 15 : undefined} />
                <Text style={styles.likedCount} size={spatial ? 15 : 12} color={detailColor}>{comment.likedCount}</Text>
              </View>
            )}
          </View>
          <CommentText text={comment.text} />
          {
            comment.images?.length
              ? (
                  <View style={styles.images} onLayout={onLayout}>
                    {
                      comment.images.map((url, index) => <CommentImage key={String(index)} url={url} maxWidth={width} />)
                    }
                  </View>
                )
              : null
          }
        </View>
      </View>
      {comment.reply?.length ? (
        <View style={spatial
          ? [stylesRaw.spatialReplies, { backgroundColor: theme['c-button-background'] }]
          : [styles.replyFloor, { borderTopColor: theme['c-list-header-border-bottom'] }]}>
          {comment.reply.map((reply, index) => (
            <CommentFloor comment={reply} spatial={spatial} isLast={index === comment.reply.length - 1} key={`${comment.id}_${reply.id}`} />
          ))}
        </View>
      ) : null}
    </View>
  )
})

const styles = createStyle({
  container: {
    flex: 1,
    // backgroundColor: 'rgba(0,0,0,0.1)',
    marginTop: GAP,
    paddingBottom: GAP,
    borderBottomWidth: BorderWidths.normal,
    borderStyle: 'dashed',
  },
  comment: {
    flex: 1,
    // backgroundColor: 'rgba(0,0,0,0.1)',
    flexDirection: 'row',
  },
  right: {
    flex: 1,
    paddingLeft: 10,
  },
  info: {
    flex: 1,
    flexDirection: 'row',
    // backgroundColor: 'rgba(0,0,0,0.1)',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  metaInfo: {
    marginTop: 2,
    flexDirection: 'row',
  },
  location: {
    marginLeft: 10,
  },
  like: {
    flexDirection: 'row',
    alignItems: 'center',
  },
  likedCount: {
    marginLeft: 2,
  },
  images: {
    paddingTop: 5,
    width: '100%',
    flexDirection: 'row',
  },
  replyFloor: {
    marginTop: GAP,
    marginLeft: 20,
    borderTopWidth: BorderWidths.normal,
    // backgroundColor: 'rgba(0,0,0,0.1)',
    borderStyle: 'dashed',
  },
})

const stylesRaw = StyleSheet.create({
  avatar: {
    height: avatarWidth,
    width: avatarWidth,
    borderRadius: 4,
  },
  spatialContainer: {
    borderStyle: 'solid',
  },
  spatialAvatar: {
    width: 40,
    height: 40,
    borderRadius: 20,
  },
  avatarFallback: {
    alignItems: 'center',
    justifyContent: 'center',
  },
  spatialInfo: {
    flex: 0,
    gap: 12,
  },
  spatialAuthor: {
    flex: 1,
  },
  authorName: {
    fontWeight: '600',
  },
  spatialReplies: {
    marginTop: GAP,
    marginLeft: 24,
    paddingHorizontal: 12,
    paddingBottom: GAP,
    borderRadius: 14,
  },
})

export default CommentFloor
