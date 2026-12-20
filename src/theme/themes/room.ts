import colors from '../../../android/app/src/main/assets/room-colors.json'

type Appearance = Pick<LX.AppSetting, 'common.isAutoTheme' | 'theme.id' | 'theme.lightId' | 'theme.darkId'>
type Color = [number, number, number]

// A missing OS signal must not force a day transition during startup or resume.
export const resolveRoomTheme = (setting: Appearance, dark: boolean | null) => {
  if (!setting['common.isAutoTheme'] || dark == null) return setting['theme.id']
  return dark ? setting['theme.darkId'] : setting['theme.lightId']
}

export const roomPreset = (mode: 'day' | 'night' | 'auto'): Partial<Appearance> => {
  if (mode === 'auto') return { 'common.isAutoTheme': true }
  // The quick toggle never overwrites a user's paired LX themes.
  return { 'common.isAutoTheme': false, 'theme.id': mode === 'night' ? 'black' : 'xr_day' }
}

const hex = (rgb: Color) => '#' + rgb.map(n => n.toString(16).padStart(2, '0')).join('').toUpperCase()
const read = (s: string): Color | null => {
  const rgb = /^rgba?\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})\s*[,)]/i.exec(s)
  if (rgb) return rgb.slice(1, 4).map(n => Math.min(255, Number(n))) as Color
  if (/^#[\da-f]{6}([\da-f]{2})?$/i.test(s)) {
    return [1, 3, 5].map(i => parseInt(s.slice(i, i + 2), 16)) as Color
  }
  if (/^#[\da-f]{3}$/i.test(s)) return read('#' + s.slice(1).split('').map(v => v + v).join(''))
  return null
}
const luminance = (color: Color) => {
  const [r, g, b] = color.map(n => n / 255).map(n => n <= 0.04045 ? n / 12.92 : ((n + 0.055) / 1.055) ** 2.4)
  return r * 0.2126 + g * 0.7152 + b * 0.0722
}

// Adapt the accent of imported LX themes to a readable tone while keeping hue.
// The worst case is a selected or hovered row rather than the panel itself.
const readable = (source: Color, background: Color, dark: boolean) => {
  const bg = luminance(background) + 0.05
  const end = dark ? 255 : 0
  for (let i = 0; i < 32; i++) {
    const next = source.map(n => Math.round(n + (end - n) * i / 32)) as Color
    const fg = luminance(next) + 0.05
    if ((dark ? fg / bg : bg / fg) >= 4.8) return next
  }
  return [end, end, end] as Color
}

export const roomColors = (theme: Pick<LX.Theme, 'id' | 'isDark'>, primary: string, hasImage: boolean) => {
  const dark = theme.isDark
  const p = dark ? colors.night : colors.day
  const stock = theme.id === 'black' || theme.id === 'xr_day'
  const source = stock ? null : read(primary)
  const rgb = source ? readable(source, read(dark ? p.active : p.hover)!, dark) : read(p.accent)!
  const accent = hex(rgb)
  const neutral = read(p.surface)!
  const tint = (alpha: number) => hex(neutral.map((v, i) => Math.round(v + (rgb[i] - v) * alpha)) as Color)
  const active = accent === p.accent ? p.active : tint(0.12)
  const hover = accent === p.accent ? p.hover : tint(0.08)
  const shades: Partial<LX.ThemeColors> = {}
  for (let i = 1; i <= 9; i++) {
    shades[`c-primary-alpha-${100 * i}` as keyof LX.ThemeColors] = `rgba(${rgb.join(',')}, ${(10 - i) / 10})`
  }
  // Retain the backdrop options for image-based themes with a stable scrim.
  const base = hasImage ? `rgba(${neutral.join(',')}, 0.94)` : p.surface
  return {
    ...shades,
    'c-000': p.onAccent,
    'c-250': p.muted,
    'c-450': p.subtle,
    'c-500': p.subtle,
    'c-850': p.text,
    'c-app-background': p.surface,
    'c-main-background': base,
    'c-content-background': p.surface,
    'c-font': p.text,
    'c-font-label': p.subtle,
    'c-primary': accent,
    'c-primary-font': accent,
    'c-primary-font-active': accent,
    'c-primary-font-hover': accent,
    'c-primary-background': p.card,
    'c-primary-background-hover': hover,
    'c-primary-background-active': active,
    'c-primary-input-background': p.input,
    'c-button-font': accent,
    'c-button-font-selected': accent,
    'c-button-background': p.card,
    'c-button-background-selected': active,
    'c-button-background-hover': hover,
    'c-button-background-active': active,
    'c-border-background': p.border,
    'c-list-header-border-bottom': p.border,
  } satisfies Partial<LX.ActiveTheme>
}
