// Modified by atlasfish for LX Music XR on PICO OS 6. See NOTICE.
import hotSearchState, { type Source } from '@/store/hotSearch/state'
import hotSearchActions, { type Lists } from '@/store/hotSearch/action'
import musicSdk from '@/utils/musicSdk'

export const getList = async(source: Source, reportFailure = false): Promise<string[]> => {
  if (source == 'all') {
    let failed = 0
    let task = []
    for (const source of hotSearchState.sources) {
      if (source == 'all') continue
      task.push(
        hotSearchState.sourceList[source]?.length
          ? Promise.resolve({ source, list: hotSearchState.sourceList[source] })
          : ((musicSdk[source]?.hotSearch.getList() as Promise<Lists[number]>) ?? Promise.reject(new Error('source not found: ' + source))).catch((err: any) => {
              failed++
              if (!reportFailure) console.log(err)
              return { source, list: [] }
            }),
      )
    }
    return Promise.all(task).then((results: Lists) => {
      if (reportFailure && failed && failed === results.length) throw new Error('All sources failed')
      return hotSearchActions.setList(source, results)
    })
  } else {
    if (hotSearchState.sourceList[source]?.length) return hotSearchState.sourceList[source]
    if (!musicSdk[source]?.hotSearch) {
      hotSearchActions.setList(source, [])
      return []
    }
    return musicSdk[source]?.hotSearch.getList().catch((err: any) => {
      if (reportFailure) throw err
      console.log(err)
      return { source, list: [] }
    // eslint-disable-next-line @typescript-eslint/no-unsafe-argument
    }).then(data => hotSearchActions.setList(source, data.list))
  }
}


