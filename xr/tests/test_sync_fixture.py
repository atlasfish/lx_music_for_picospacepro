"""Safety checks of the local fixture controller. Never run ADB or Gradle."""
import concurrent.futures
import http.client
import http.server
import json
from pathlib import Path
from types import SimpleNamespace
import runpy
import sys
import threading
import unittest
from unittest.mock import patch

from sync_extended import Observation, TRACKS, hold, same
from sync_audit import audit_hold


class HoldTests(unittest.TestCase):
    def setUp(self):
        self.names=[f't{i:04d}' for i in range(2048)]+['after-restart']
        self.watch=Observation(self.names,['r1','r2'],0)
        for role in 'ab':
            self.watch.observe(role,self.row(role,0))

    def row(self,role,t):
        at=t%248
        idx=int(at>=100)+int(at>=184)
        return dict(launch=1 if role=='a' else 2,connected=True,enabled=True,
                    playlist='XR renamed',songs=self.names.copy(),order=['main'],crate=[],
                    love=['favorite'],rules=['r1','r2'],stamp=t,tick=t//5,pings=t//30,closes=0,
                    playing=role=='a',track=TRACKS[idx] if role=='a' else None,
                    time=at-(0,100,184)[idx] if role=='a' else 0)

    def test_twenty_minutes_and_audit(self):
        rows=[dict(a=self.row('a',0))]
        clock=0
        def record(phase,watch):
            rows.append(dict(phase=phase,hold=watch.summary(),**watch.last))
        api=SimpleNamespace(ARGS=SimpleNamespace(hold_seconds=1200),START=0,ERRORS=[],
                            STATS=self.watch.last.copy(),ACTIONS={'b':'dedupB'},
                            HOLDING=threading.Event(),mark=record,foreground_a=lambda:None)
        def simulate(seconds):
            nonlocal clock
            self.assertTrue(api.HOLDING.is_set())
            self.assertEqual(api.ACTIONS,dict(a='',b=''))
            clock=round(clock+seconds,2)
            if clock%5==0:
                api.STATS.update({r:self.row(r,int(clock)) for r in 'ab'})
        with patch('sync_extended.time',SimpleNamespace(monotonic=lambda:clock,sleep=simulate)), patch('builtins.print') as output:
            hold(api,self.names,['r1','r2'])
        self.assertFalse(api.HOLDING.is_set())
        self.assertEqual(output.call_count,20)
        result=audit_hold(rows,1200)
        self.assertEqual(result['pings'],dict(a=40,b=40))
        self.assertEqual(result['playbackSeconds'],1200)
        self.assertEqual(result['transitions'],14)
        rows[-1]['b']['pings']=0
        with self.assertRaises(ValueError): audit_hold(rows,1200)

    def test_reject_bad_samples(self):
        for change in (dict(tick=0),dict(tick=2),dict(closes=1),dict(connected=False),
                       dict(songs=[*self.names,self.names[0]]),dict(rules=['r2','r1'])):
            with self.subTest(change=list(change)), self.assertRaises(RuntimeError):
                self.watch.observe('a',{**self.row('a',5),**change})
        with self.assertRaisesRegex(RuntimeError,'silent'):
            self.watch.observe('b',{**self.row('b',5),'playing':True})
        with self.assertRaisesRegex(RuntimeError,'stalled'):
            self.watch.observe('a',{**self.row('a',5),'time':0})

    def test_missing_reports_or_ping(self):
        with self.assertRaisesRegex(RuntimeError,'reporting'): self.watch.check(16)
        for t in range(5,51,5):
            for role in 'ab':
                self.watch.observe(role,{**self.row(role,t),'pings':0})
        with self.assertRaisesRegex(RuntimeError,'ping'): self.watch.check(50)

    def test_track_handoff(self):
        for t in range(5,100,5):
            self.watch.observe('a',self.row('a',t))
        self.watch.observe('a',{**self.row('a',100),'playing':False})
        self.watch.observe('a',self.row('a',105))
        self.assertEqual(self.watch.transitions,1)


class FixtureSafety(unittest.TestCase):
    def setUp(self):
        path = str(Path(__file__).with_name('sync_check.py'))
        with patch.object(sys, 'argv', [path, '--scope', 'c2d10f96b1', '--extended', '--merge-choices']):
            self.ctx = runpy.run_path(path,run_name='fixture_preflight')['begin'].__globals__
        # No test below can spawn a device or server process.
        self.ctx['run'] = lambda *args, **kw: self.fail('unexpected subprocess')
        self.ctx['adb'] = lambda *args, **kw: self.fail('unexpected device action')

    def test_reject_unrecognized_instance(self):
        c=self.ctx
        c['run']=lambda *args, **kw: 'QEMU 42 GPU nvidia ADB 5037 emulator-5554'
        with self.assertRaisesRegex(RuntimeError,'status mismatch'): c['begin']()
        c['cleanup_device']()

    def test_refuse_reusing_installed_profile(self):
        c=self.ctx
        c['instance']=lambda: '42'
        c['run']=lambda *a, **kw: f"package: name='{c['PACKAGES']['a']}'\nnative-code: 'arm64-v8a'"
        calls=[]
        def device(*args,**kw):
            calls.append(args)
            return 'package:/app/base.apk'
        c['adb']=device
        with self.assertRaisesRegex(RuntimeError,'already exists'): c['begin']()
        c['cleanup_device']()
        self.assertEqual(calls,[('shell','pm','path',c['PACKAGES']['a'])])

    def test_remove_only_owned_resources(self):
        c=self.ctx
        c['INSTANCE']='42'
        c['instance']=lambda: '42'
        c['REVERSE'].extend([('tcp:29651','tcp:45611'),('tcp:29652','tcp:47355')])
        c['INSTALLED'].add('b')
        calls=[]
        def device(*args,**kw):
            calls.append(args)
            if args==('reverse','--list'):
                return 'host tcp:29651 tcp:45611\nhost tcp:29652 tcp:47666'
            if args[0]=='uninstall': return 'Success'
            return ''
        c['adb']=device
        c['cleanup_device']()
        self.assertEqual(calls,[('reverse','--list'),('reverse','--remove','tcp:29651'),
                                ('shell','pidof',c['PACKAGES']['b']),('uninstall',c['PACKAGES']['b'])])

    def test_scope_concurrent_edits_and_cold_launch(self):
        c=self.ctx
        httpd=http.server.ThreadingHTTPServer(('127.0.0.1',0),c['Fixture'])
        threading.Thread(target=httpd.serve_forever,daemon=True).start()
        self.addCleanup(httpd.server_close)
        self.addCleanup(httpd.shutdown)
        def send(data,expected=200):
            client=http.client.HTTPConnection('127.0.0.1',httpd.server_port,timeout=6)
            try:
                body=json.dumps({'scope':c['RUN'],**data}).encode()
                client.request('POST','/fixture',body)
                response=client.getresponse()
                self.assertEqual(response.status,expected)
                if expected==200: return json.loads(response.read())
            finally: client.close()
        send(dict(role='a',scope='unrelated',boot=True),403)
        send(dict(role='a',boot=True),409)
        c['LAUNCH_ALLOWED'].update('ab')
        for role in 'ab':
            result=send(dict(role=role,boot=True))
            self.assertTrue(result['extended'] and result['mergeChoices'] and result['code'])
            c['ACTIONS'][role]='duet'
            answer=send(dict(role=role,launch=1,connected=True,songs=['t0001']*2048))
            self.assertEqual(answer['action'],'duet')
        with concurrent.futures.ThreadPoolExecutor(2) as pool:
            replies=pool.map(send,[dict(role=role,launch=1,barrier='duet') for role in 'ab'])
            self.assertTrue(all(reply['go'] for reply in replies))
        send(dict(role='b',boot=True),409)
        c['STOPPED'].add('b')
        c['STATS']['b']={}
        send(dict(role='b',launch=1),409)
        c['LAUNCH_ALLOWED'].add('b')
        reply=send(dict(role='b',boot=True))
        self.assertTrue(reply['restore'] and reply['launch']==2)
        self.assertNotIn('code',reply)
        send(dict(role='b',launch=1),409)
        send(dict(role='b',launch=2,connected=True))

    def test_detect_duplicates_and_wrong_order(self):
        row=dict(playlist='XR renamed',songs=['s1','s2'],order=['main'],crate=[],love=['favorite'],rules=['d1'])
        self.assertTrue(same(row,['s1','s2'],['d1']))
        self.assertFalse(same(row,['s2','s1'],['d1']))
        self.assertFalse(same(row,['s1','s1','s2'],['d1']))
        self.assertFalse(same(row,['s1','s2'],['d1','d1']))


if __name__=='__main__':
    unittest.main()
