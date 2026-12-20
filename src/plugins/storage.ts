// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import AsyncStorage from '@react-native-async-storage/async-storage'
import { log } from '@/utils/log'

const partKeyPrefix = '@___PART___'
const partKeyArrPrefix = '@___PART_A___'
const partKeyPrefixRxp = /^@___PART___/
const partKeyArrPrefixRxp = /^@___PART_A___/
const keySplit = ','
const limit = 500000

// 同一键的读头、读分片和写后回收不能交错。一次登记整批键，其他键仍可并行。
const pending = new Map<string, Promise<void>>()
const withKeys = async<T>(keys: readonly string[], run: () => Promise<T>) => {
  const touched = new Set(keys)
  const waiting = new Set<Promise<void>>()
  for (const key of touched) {
    const previous = pending.get(key)
    if (previous) waiting.add(previous)
  }
  const result = waiting.size ? Promise.all(waiting).then(run) : run()
  const release = () => {
    for (const key of touched) {
      if (pending.get(key) === done) pending.delete(key)
    }
  }
  const done = result.then(release, release)
  for (const key of touched) pending.set(key, done)
  return result
}

// 旧名直接拼接数字时，list1 的第 0 片和 list 的第 10 片会重名。
const partName = (key: string, index: number) => {
  const suffix = index >= 10 || /[1-9]\d*$/.test(key) ? `[${index}]` : String(index)
  return partKeyArrPrefix + key + suffix
}

const buildData = (key: string, value: any, datas: Array<[string, string]>) => {
  let valueStr = JSON.stringify(value)
  if (valueStr.length <= limit) {
    datas.push([key, valueStr])
    return
  }

  const partKeys = []
  for (let i = 0, len = Math.floor(valueStr.length / limit); i <= len; i++) {
    const partKey = partName(key, i)
    partKeys.push(partKey)
    datas.push([partKey, valueStr.substring(i * limit, (i + 1) * limit)])
  }
  datas.push([key, partKeyArrPrefix + JSON.stringify(partKeys)])
}

// 1.4.0 之前的数据分片存储方式，存在key的内容与分隔符冲突的问题
// 1.4.0 开始改用数组存储，不再使用分隔符的方式
const getPartKeys = (value: string | null): string[] => {
  if (value?.startsWith(partKeyPrefix)) return value.slice(partKeyPrefix.length).split(keySplit)
  if (value?.startsWith(partKeyArrPrefix)) return JSON.parse(value.slice(partKeyArrPrefix.length))
  return []
}

const handleGetData = async<T>(partKeys: string): Promise<T> => {
  return AsyncStorage.multiGet(getPartKeys(partKeys)).then(datas => {
    return JSON.parse(datas.map(data => data[1]).join(''))
  })
}

type Heads = ReadonlyArray<readonly [string, string | null]>
const readHeads = async(keys: string[]): Promise<Heads> => {
  if (keys.length === 1) return [[keys[0], await AsyncStorage.getItem(keys[0])]]
  return AsyncStorage.multiGet(keys)
}

const retiredParts = async(heads: Heads, retained: Set<string>) => {
  const retired = new Set<string>()
  const aliases = new Set<string>()
  for (const [key, value] of heads) {
    const prefix = value?.startsWith(partKeyPrefix) ? partKeyPrefix : partKeyArrPrefix
    for (const [i, part] of getPartKeys(value).entries()) {
      if (retained.has(part)) continue
      // 只回收本键生成的分片，不能将损坏的头部当作任意键的删除列表。
      if (part === prefix + key + i) {
        const name = part.slice(prefix.length)
        for (let j = name.length - 1; j > 0 && /\d/.test(name[j]); j--) {
          if (name[j] === '0' && j !== name.length - 1) continue
          const candidate = name.slice(0, j)
          if (!retained.has(candidate)) aliases.add(candidate)
        }
      } else if (part !== partName(key, i)) continue
      retired.add(part)
    }
  }
  // 仅在遇到旧式重名时查询可能的另一个头部，仍被引用的片必须保留。
  if (aliases.size) {
    for (const [, value] of await AsyncStorage.multiGet([...aliases])) {
      for (const part of getPartKeys(value)) retired.delete(part)
    }
  }
  return [...retired]
}

export const saveData = async(key: string, value: any) => saveDataMultiple([[key, value]])

export const getData = async<T = unknown>(key: string): Promise<T | null> => withKeys([key], async() => {
  let value: string | null
  try {
    value = await AsyncStorage.getItem(key)
  } catch (e: any) {
    // error reading value
    log.error('storage error[getData]:', key, e.message)
    throw e
  }
  if (value && (partKeyPrefixRxp.test(value) || partKeyArrPrefixRxp.test(value))) {
    return handleGetData<T>(value)
  } else if (value == null) return value
  return JSON.parse(value)
})

export const removeData = async(key: string) => removeDataMultiple([key])

export const getAllKeys = async() => {
  let keys
  try {
    keys = await AsyncStorage.getAllKeys()
  } catch (e: any) {
    // read key error
    log.error('storage error[getAllKeys]:', e.message)
    throw e
  }

  return keys
}


export const getDataMultiple = async<T extends readonly string[]>(keys: T) => withKeys(keys, async() => {
  type RawData = { [K in keyof T]: [T[K], string | null] }
  let datas: RawData
  try {
    datas = await AsyncStorage.multiGet(keys) as RawData
  } catch (e: any) {
    // read error
    log.error('storage error[getDataMultiple]:', e.message)
    throw e
  }
  const promises: Array<Promise<ReadonlyArray<[unknown | null]>>> = []
  for (const [, value] of datas) {
    if (value && (partKeyPrefixRxp.test(value) || partKeyArrPrefixRxp.test(value))) {
      promises.push(handleGetData(value))
    } else {
      // eslint-disable-next-line @typescript-eslint/no-unsafe-argument
      promises.push(Promise.resolve(value ? JSON.parse(value) : value))
    }
  }
  return Promise.all(promises).then(values => {
    return datas.map(([key], index) => ([key, values[index]])) as { [K in keyof T]: [T[K], unknown] }
  })
})

export const saveDataMultiple = async(datas: Array<[string, any]>) => {
  if (!datas.length) return
  const values = new Map(datas)
  const keys = [...values.keys()]
  const allData: Array<[string, string]> = []
  for (const [key, value] of values) {
    buildData(key, value, allData)
  }
  await withKeys(keys, async() => {
    let heads: Heads
    try {
      heads = await readHeads(keys)
      // Android Next Storage 的 Room 事务一次提交头部和所有新分片。
      await AsyncStorage.multiSet(allData)
    } catch (e) {
      log.error('storage error[saveDataMultiple]:', e)
      throw e
    }
    try {
      const retired = await retiredParts(heads, new Set(allData.map(([key]) => key)))
      if (retired.length) await AsyncStorage.multiRemove(retired)
    } catch (e) {
      // 提交已成功，回收失败只能遗留旧片，不能触发调用方回滚。
      log.warn('storage cleanup[saveDataMultiple]:', e)
    }
  })
}


export const removeDataMultiple = async(keys: string[]) => withKeys(keys, async() => {
  if (!keys.length) return
  try {
    const parts = await retiredParts(await readHeads(keys), new Set(keys))
    await AsyncStorage.multiRemove([...keys, ...parts])
  } catch (e: any) {
    // remove error
    log.error('storage error[removeDataMultiple]:', e.message)
    throw e
  }
})

export const clearAll = async() => {
  try {
    await AsyncStorage.clear()
  } catch (e: any) {
    // clear error
    log.error('storage error[clearAll]:', e.message)
    throw e
  }
}

export { useAsyncStorage } from '@react-native-async-storage/async-storage'
