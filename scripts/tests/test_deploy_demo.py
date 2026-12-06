"""Deployment control-flow checks; fake processes never contact Docker or a registry."""
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
FAKE = r'''
import json, os, pathlib, sys
name=pathlib.Path(sys.argv[0]).name
args=sys.argv[1:]
state=pathlib.Path(os.environ['TEST_STATE'])
n=int(state.read_text()) if state.exists() else 0
mode=os.environ['TEST_MODE']
with open(os.environ['TEST_TRACE'],'a') as f:
 f.write(json.dumps([name,args,os.environ.get('FLOWHOOK_APP_IMAGE'),os.environ.get('FLOWHOOK_RECEIVER_IMAGE')])+'\n')
if name=='sleep': sys.exit(0)
if name=='curl':
 counter=state.with_suffix('.curl')
 calls=int(counter.read_text()) if counter.exists() else 0
 counter.write_text(str(calls+1))
 print('{"status":"DOWN"}' if mode=='warming' and calls==0 else '{"status":"UP"}')
 sys.exit(0)
if args[0]=='inspect':
 if 'Config.Labels' in args[2]: print('0' if mode=='legacy-candidate' or mode=='incompatible-rollback' and args[-1].startswith('old-') else '1')
 elif 'Config.Image' in args[2]: print('old-app' if args[-1]=='app-id' else 'old-receiver')
 elif 'State.Running' in args[2]: print('false' if n==1 and mode in ['crashed','rollback-failed','first-failed','incompatible-rollback'] or n==2 and mode=='rollback-failed' or n==1 and mode=='receiver-crashed' and args[-1]=='receiver-id' else 'true')
 sys.exit(0)
for command in ['config','ps','pull','up','port']:
 if command not in args: continue
 if command=='ps':
  if mode!='first-failed' or n: print('app-id' if args[-1]=='app' else 'receiver-id')
 elif command=='pull' and mode=='pull-failed': sys.exit(1)
 elif command=='up': state.write_text(str(n+1))
 elif command=='port': print('127.0.0.1:54321' if mode!='wrong-port' else '127.0.0.1:54322')
 sys.exit(0)
sys.exit(2)
'''

class DeployDemoTest(unittest.TestCase):
    def run_case(self, mode, protected=False):
        with tempfile.TemporaryDirectory(prefix='flowhook-deploy-test-') as folder:
            temp=Path(folder)
            for name in ['docker','curl','sleep']:
                p=temp/name
                p.write_text('#!'+sys.executable+'\n'+FAKE)
                p.chmod(0o700)
            floor=temp/'deploy-state'/'isolated-test'/'endpoint-signing-compatible'
            if protected:
                floor.parent.mkdir(parents=True); floor.touch()
            trace=temp/'trace'
            env=dict(os.environ, PATH=str(temp)+os.pathsep+os.environ['PATH'],
                     TEST_STATE=str(temp/'state'), TEST_TRACE=str(trace), TEST_MODE=mode,
                     DEMO_STATE_DIR=str(temp/'deploy-state'), POSTGRES_PASSWORD='synthetic-test-password', DEMO_PROJECT='isolated-test', APP_PORT='54321')
            result=subprocess.run(['bash',str(ROOT/'scripts/deploy-demo.sh'),
                                   'example/app@sha256:'+'a'*64,'example/receiver@sha256:'+'b'*64],
                                  env=env,text=True,capture_output=True,timeout=10)
            result.compatibility_floor=floor.exists()
            events=[json.loads(line) for line in trace.read_text().splitlines()]
            return result,events

    def test_legacy_candidate_cannot_cross_compatibility_floor(self):
        result,events=self.run_case('legacy-candidate',protected=True)
        self.assertEqual(2,result.returncode)
        self.assertFalse(any('up' in e[1] for e in events))

    def test_success_persists_compatibility_floor(self):
        result,_=self.run_case('success')
        self.assertEqual(0,result.returncode,result.stderr)
        self.assertTrue(result.compatibility_floor)

    def test_incompatible_rollback_is_blocked(self):
        result,events=self.run_case('incompatible-rollback',protected=True)
        self.assertEqual(2,result.returncode)
        self.assertEqual(1,sum(e[0]=='docker' and 'up' in e[1] for e in events))

    def test_success(self):
        result,events=self.run_case('success')
        self.assertEqual(0,result.returncode,result.stderr)
        self.assertEqual(1,sum(e[0]=='docker' and 'up' in e[1] for e in events))

    def test_crashed_app_cannot_be_approved_by_unrelated_http_server(self):
        result,events=self.run_case('crashed')
        self.assertEqual(1,result.returncode,result.stdout)
        ups=[e for e in events if e[0]=='docker' and 'up' in e[1]]
        self.assertEqual(2,len(ups))
        self.assertEqual(['old-app','old-receiver'],ups[-1][2:])
        self.assertIn('--pull',ups[-1][1])
        self.assertIn('restored',result.stderr)

    def test_receiver_crash_triggers_rollback(self):
        result,events=self.run_case('receiver-crashed')
        self.assertEqual(1,result.returncode)
        self.assertIn('restored',result.stderr)
        self.assertEqual(2,sum(e[0]=='docker' and 'up' in e[1] for e in events))

    def test_http_200_down_is_retried_until_up(self):
        result,events=self.run_case('warming')
        self.assertEqual(0,result.returncode,result.stderr)
        self.assertEqual(2,sum(e[0]=='curl' for e in events))

    def test_pull_failure_keeps_running_version(self):
        result,events=self.run_case('pull-failed')
        self.assertNotEqual(0,result.returncode)
        self.assertFalse(any(e[0]=='docker' and 'up' in e[1] for e in events))

    def test_failed_rollback_is_reported(self):
        result,_=self.run_case('rollback-failed')
        self.assertEqual(1,result.returncode)
        self.assertIn('Rollback also failed',result.stderr)

    def test_first_deploy_has_no_rollback(self):
        result,events=self.run_case('first-failed')
        self.assertEqual(1,result.returncode)
        self.assertIn('no previous image pair',result.stderr)
        self.assertEqual(1,sum(e[0]=='docker' and 'up' in e[1] for e in events))

    def test_wrong_port_cannot_approve_deployment(self):
        result,events=self.run_case('wrong-port')
        self.assertEqual(1,result.returncode)
        self.assertFalse(any(e[0]=='curl' for e in events))

if __name__=='__main__': unittest.main()
