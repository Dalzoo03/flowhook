"""Managed-DB deployment checks using fake external commands; never access a cloud account."""
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from test_deploy_demo import FAKE, ROOT

APP = 'example/app@sha256:' + 'a' * 64
RECEIVER = 'example/receiver@sha256:' + 'b' * 64

class DeployAzureTest(unittest.TestCase):
    def case(self, mode, image=APP, protected=False):
        with tempfile.TemporaryDirectory() as folder:
            d=Path(folder)
            for name in ['docker','curl','sleep','flock']:
                p=d/name
                p.write_text('#!'+sys.executable+'\n'+FAKE.replace("if name=='sleep':", "if name in ['sleep','flock']:"))
                p.chmod(0o700)
            (d/'compose.yaml').write_text('services: old\n')
            (d/'next.yaml').write_text('services: candidate\n')
            (d/'.env').write_text('previous-images\n')
            if protected: (d/'.endpoint-signing-compatible').touch()
            env=dict(os.environ,PATH=str(d)+os.pathsep+os.environ['PATH'],DEPLOY_DIR=str(d),APP_PORT='54321',
                     TEST_STATE=str(d/'state'),TEST_TRACE=str(d/'trace'),TEST_MODE=mode)
            r=subprocess.run(['bash',str(ROOT/'scripts/deploy-azure.sh'),image,RECEIVER,str(d/'next.yaml')],env=env,text=True,capture_output=True,timeout=15)
            r.compatibility_floor=(d/'.endpoint-signing-compatible').exists()
            events=[json.loads(x) for x in (d/'trace').read_text().splitlines()] if (d/'trace').exists() else []
            return r,events,(d/'compose.yaml').read_text(),(d/'.env').read_text()

    def test_legacy_candidate_cannot_cross_compatibility_floor(self):
        r,events,_,_=self.case('legacy-candidate',protected=True)
        self.assertEqual(2,r.returncode)
        self.assertFalse(any('up' in e[1] for e in events))

    def test_success_persists_compatibility_floor(self):
        r,_,_,_=self.case('success')
        self.assertEqual(0,r.returncode,r.stderr)
        self.assertTrue(r.compatibility_floor)

    def test_incompatible_previous_image_is_not_used_for_rollback(self):
        r,events,_,_=self.case('incompatible-rollback',protected=True)
        self.assertEqual(2,r.returncode)
        self.assertEqual(1,sum(e[0]=='docker' and 'up' in e[1] for e in events))

    def test_success_commits_manifest_and_immutable_images(self):
        r,_,manifest,images=self.case('success')
        self.assertEqual(0,r.returncode,r.stderr)
        self.assertEqual('services: candidate\n',manifest)
        self.assertIn(APP,images)

    def test_pull_failure_preserves_active_files_and_containers(self):
        r,events,manifest,images=self.case('pull-failed')
        self.assertNotEqual(0,r.returncode)
        self.assertEqual('services: old\n',manifest)
        self.assertEqual('previous-images\n',images)
        self.assertFalse(any('up' in e[1] for e in events))

    def test_crashed_candidate_restores_previous_images_and_manifest(self):
        r,events,manifest,images=self.case('crashed')
        self.assertEqual(1,r.returncode,r.stderr)
        self.assertIn('restored',r.stderr)
        self.assertEqual('services: old\n',manifest)
        self.assertEqual('previous-images\n',images)
        ups=[e for e in events if e[0]=='docker' and 'up' in e[1]]
        self.assertEqual(['old-app','old-receiver'],ups[-1][2:])
        self.assertIn('--pull',ups[-1][1])

    def test_receiver_failure_also_rolls_back(self):
        r,_,_,_=self.case('receiver-crashed')
        self.assertEqual(1,r.returncode)
        self.assertIn('restored',r.stderr)

    def test_rollback_failure_has_distinct_exit_code(self):
        r,_,_,_=self.case('rollback-failed')
        self.assertEqual(2,r.returncode)
        self.assertIn('Rollback also failed',r.stderr)

    def test_first_deployment_failure_is_reported_without_fake_restore(self):
        r,_,_,_=self.case('first-failed')
        self.assertEqual(1,r.returncode)
        self.assertIn('no previous',r.stderr)

    def test_wrong_port_does_not_approve_unrelated_http_listener(self):
        r,events,_,_=self.case('wrong-port')
        self.assertEqual(2,r.returncode)
        self.assertFalse(any(e[0]=='curl' for e in events))

    def test_non_digest_input_rejected_before_docker(self):
        r,events,_,_=self.case('success',image='example/app:latest')
        self.assertEqual(2,r.returncode)
        self.assertEqual([],events)

if __name__=='__main__':unittest.main()
