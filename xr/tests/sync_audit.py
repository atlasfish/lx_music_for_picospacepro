"""Offline audit of an extended test's own generated records, excluding login files."""
from pathlib import Path
import json
import re
import sys
from sync_extended import same, MAX_REPORT_GAP, TRACKS


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def audit_hold(rows, duration):
    samples=[row for row in rows if 'hold' in row]
    expected=['hold start'] + (['hold midpoint'] if duration>=60 else []) + ['hold complete']
    require([row['phase'] for row in samples]==expected, 'Incomplete hold checkpoints')
    first,last=samples[0],samples[-1]
    base=rows[rows.index(first)-1]['a']
    require('after-restart' in base['songs'], 'Hold before cold recovery')
    for row in samples:
        for role in 'ab':
            view,initial=row[role],first[role]
            stats=row['hold']
            require(view['connected'] and view['enabled'] and view['launch']==(1 if role=='a' else 2)
                    and same(view,base['songs'],base['rules']) and view['rules']==base['rules'],
                    'Hold connection or data changed')
            require(view['closes']==initial['closes'] and view['tick']-initial['tick']+1==stats['reports'][role]
                    and view['pings']-initial['pings']==stats['pings'][role]
                    and stats['maxGap']<=MAX_REPORT_GAP, 'Hold counters inconsistent')
        require(row['b']['playing'] is False,'B played audio')
    for role in 'ab':
        require(last[role]['stamp']-first[role]['stamp']>=duration-.02
                and last['hold']['pings'][role]>=max(0,(duration-5)//30),
                'Insufficient hold duration or mobile server pings')
    require(last['a']['playing'] and last['a']['track'] in TRACKS
            and last['hold']['playbackSeconds']>=duration*.90
            and last['hold']['transitions']>=int(duration*.90/100), 'Insufficient audition progress')
    return dict(seconds=duration,**last['hold'])


def audit(folder):
    root = (Path(__file__).resolve().parents[1] / 'build/sync').resolve()
    folder = Path(folder).resolve()
    require(folder.parent == root and re.fullmatch(r'[0-9a-f]{10}(-retry-[0-9a-f]{6})?', folder.name),
            'Expected one disposable run directory')
    run = folder.name[:10]
    fixture = json.loads((folder / 'fixture.json').read_bytes())
    require(fixture['mode']=='extended' and fixture['endpoint']=='loopback' and fixture['packages']=={
        role: f'cn.toside.music.mobile.xr.probe{role}.r{run}' for role in 'ab'}, 'Not an isolated probe')
    prefix = 'xr-fixture-'+run
    rows = json.loads((folder/'evidence.json').read_bytes())
    require(rows and rows[-1]['phase']=='PASS', 'Missing completed controller trace')
    for phase in rows:
        for role in 'ab':
            data=phase[role]
            require('code' not in data and not data.get('failure'), 'Unexpected credential field or failure')
            for key in ('songs','crate','rules','order','love'):
                values=data.get(key,[])
                require(len(values)==len(set(values)), 'Duplicate reported by a probe')
    require(rows[-1]['a']['launch']==1 and rows[-1]['b']['launch']==2, 'Cold restart not observed')
    if fixture['mergeChoices']:
        require(any(set(row['b'].get('choices',[]))=={'list:merge_local_remote','dislike:merge_remote_local'}
                    for row in rows), 'Missing explicit merge choices')
    require(max(len(row['a'].get('songs',[])) for row in rows)>=fixture['count']+2,'Bulk add not observed')
    require(any(row['b'].get('launch')==2 and row['b'].get('connected') and
                row['b'].get('songs')==row['a'].get('songs') and 'cold-edit' in row['b']['songs']
                for row in rows), 'Missing cold recovery')
    terminal=rows[-2]
    require(not terminal['b']['connected'] and not terminal['b']['enabled'] and
            terminal['a']['songs']==[*terminal['b']['songs'],'isolated'], 'Missing disabled-client check')

    users=folder/'data/users'
    accounts=list(users.iterdir())
    require(len(accounts)==1 and accounts[0].name.startswith('isolated_') and not accounts[0].is_symlink(),
            'Expected a single temporary server account')
    titles=0
    counts={}
    for kind in ('list','dislike'):
        files=list((accounts[0]/kind/'snapshot').glob('snapshot_*'))
        require(files,'No generated snapshots found for '+kind)
        counts[kind]=len(files)
        for path in files:
            require(path.resolve().is_relative_to(folder),'Unexpected external snapshot')
            if kind=='dislike':
                rules=path.read_text(encoding='utf8').splitlines()
                require(len(set(rules))==len(rules) and all(r.startswith('xr-'+run+'-') for r in rules),
                        'Unexpected or repeated dislike entry')
                continue
            saved=json.loads(path.read_bytes())
            require(not saved.get('defaultList'), 'Unexpected default playlist')
            for entry in saved['userList']:
                require(entry['id'] in (prefix,prefix+'-crate'), 'Unexpected playlist')
            for playlist in [saved['loveList'], *(entry['list'] for entry in saved['userList'])]:
                require(len({song['id'] for song in playlist})==len(playlist), 'Duplicate song in server snapshot')
                for song in playlist:
                    require(song['id']==prefix+'-'+song['name'] and song['singer']=='XR Fixture'
                            and song['source']=='local' and song['meta']['filePath']=='/fixture/'+song['name']+'.ogg',
                            'Unexpected song outside fixture')
                    titles+=1
    observation={'hold':audit_hold(rows,fixture['holdSeconds'])} if fixture.get('holdSeconds') else {}
    return dict(**observation,server=fixture['server'],version=fixture['version'],bulkSongCount=fixture['count'],
                mergeChoices=fixture['mergeChoices'],checkpoints=len(rows),elapsed=rows[-1]['elapsed'],
                snapshots=counts,snapshotSongRecords=titles,isolated=True,duplicates=0,
                coldRecovery=True,manualDisableIsolated=True)


if __name__=='__main__':
    print(json.dumps(audit(sys.argv[1]),indent=2))
