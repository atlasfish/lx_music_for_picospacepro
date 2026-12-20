import { NativeModules } from 'react-native'

// Shared primitives can check the host without importing the player or RN screens.
export const isSpatial = !!NativeModules.LXRoom
export const XR_PROJECT_URL = 'https://github.com/atlasfish/lx_music_for_picospacepro'
