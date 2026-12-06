#!/usr/bin/env python3
"""Explicitly isolated local registry/Compose deployment and rollback verification."""
import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import time
import urllib.request

ROOT=Path(__file__).resolve().parents[1]
def port():
    with socket.socket() as s:
        s.bind(('127.0.0.1',0))
        return str(s.getsockname()[1])

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--allow-isolated-deployment',action='store_true')
    args=parser.parse_args()
    if not args.allow_isolated_deployment:
        parser.error('Explicit --allow-isolated-deployment is required')
    name='flowhook-deploy-'+secrets.token_hex(4)
    report_directory=ROOT/'docs/experiments'/name
    report_directory.mkdir(exist_ok=False)
    registry=name+'-registry'
    address='127.0.0.1:'+port()
    env=dict(os.environ,DEMO_PROJECT=name,POSTGRES_PASSWORD=secrets.token_urlsafe(32),
             FLOWHOOK_ADMIN_PASSWORD=secrets.token_urlsafe(32),APP_PORT=port(),POSTGRES_PORT=port(),
             DEMO_STATE_DIR=str(report_directory/'deploy-state'))
    compose=['docker','compose','--env-file','/dev/null','--project-name',name,'--profile','app',
             '-f','compose.yaml','-f','infra/compose.images.yaml']
    refs=[]
    report={'recordedAt':datetime.now(timezone.utc).isoformat(),'project':name,'scope':'isolated local registry and Compose; no remote deployment','assertions':'FAIL'}
    def run(command,check=True):
        result=subprocess.run(command,cwd=ROOT,env=env,text=True,capture_output=True,timeout=240)
        if check and result.returncode:
            raise RuntimeError(f'{command[0]} {command[1]} failed, exit {result.returncode}; details withheld to avoid leaking runtime values')
        return result
    def dc(*args):return run(compose+list(args)).stdout.strip()
    def deploy(app,receiver):
        return run(['bash','scripts/deploy-demo.sh',app,receiver],check=False)
    def publish(local,kind):
        tag=f'{address}/{name}/{kind}:test'
        run(['docker','tag',local,tag]);refs.append(tag)
        run(['docker','push',tag])
        digests=json.loads(run(['docker','image','inspect',tag,'--format','{{json .RepoDigests}}']).stdout)
        ref=next(d for d in digests if d.startswith(address+'/'+name+'/'))
        refs.append(ref)
        return ref
    def ready():
        url='http://127.0.0.1:'+env['APP_PORT']+'/actuator/health/readiness'
        client=urllib.request.build_opener(urllib.request.ProxyHandler({}))
        with client.open(url,timeout=8) as response:
            assert response.status==200 and json.load(response)['status']=='UP'
    try:
        print('Starting isolated deployment verification',name,flush=True)
        run(['docker','run','--detach','--name',registry,'--publish',address+':5000','registry:2'])
        client=urllib.request.build_opener(urllib.request.ProxyHandler({}))
        for _ in range(30):
            try:
                with client.open('http://'+address+'/v2/',timeout=2) as response:
                    if response.status==200:break
            except OSError:pass
            time.sleep(1)
        else:raise AssertionError('Local registry did not start')
        base_app=name+':base-app';base_receiver=name+':base-receiver'
        refs.extend([base_app,base_receiver])
        run(['docker','build','--file','backend/Dockerfile','--target','app','--tag',base_app,'.'])
        run(['docker','build','--file','backend/Dockerfile','--target','receiver','--tag',base_receiver,'.'])
        report['baseAppImageId']=run(['docker','image','inspect',base_app,'--format','{{.Id}}']).stdout.strip()
        report['receiverImageId']=run(['docker','image','inspect',base_receiver,'--format','{{.Id}}']).stdout.strip()
        good=base_app
        with tempfile.TemporaryDirectory(prefix=name) as folder:
            folder=Path(folder)
            (folder/'Dockerfile').write_text('FROM '+good+'\nENTRYPOINT ["/bin/false"]\n')
            bad=name+':bad';refs.append(bad)
            run(['docker','build','--tag',bad,str(folder)])
        good_ref=publish(good,'app-good')
        bad_ref=publish(bad,'app-bad')
        receiver_ref=publish(base_receiver,'receiver')
        with tempfile.TemporaryDirectory(prefix=name+'-legacy-') as folder:
            folder=Path(folder)
            (folder/'Dockerfile').write_text('FROM '+good+'\nLABEL dev.flowhook.signing-keys="0"\n')
            legacy=name+':legacy';refs.append(legacy)
            run(['docker','build','--tag',legacy,str(folder)])
            legacy_ref=publish(legacy,'legacy')
        env.update(FLOWHOOK_APP_IMAGE=good_ref,FLOWHOOK_RECEIVER_IMAGE=receiver_ref)
        started=time.monotonic()
        result=deploy(good_ref,receiver_ref)
        assert result.returncode==0,result.stderr[-500:]
        ready()
        report['initialDeploymentSeconds']=round(time.monotonic()-started,3)
        before_id=dc('ps','--quiet','app')
        def volumes():
            return json.loads(run(['docker','inspect',before_id,'--format','{{json .Mounts}}']).stdout)
        original_volumes=[v['Name'] for v in volumes() if v['Type']=='volume']
        dc('exec','-T','postgres','psql','-U','flowhook','-d','flowhook','-v','ON_ERROR_STOP=1','-c',
           'CREATE TABLE public.deployment_probe(value integer); INSERT INTO public.deployment_probe VALUES(42)')
        print('PASS initial digest deployment; injecting a crashing app image',flush=True)
        started=time.monotonic()
        failed=deploy(bad_ref,receiver_ref)
        assert failed.returncode==1
        assert 'restored the previous local images' in failed.stderr,failed.stderr[-500:]
        ready()
        report['failedUpdateAndRecoverySeconds']=round(time.monotonic()-started,3)
        after_id=dc('ps','--quiet','app')
        assert after_id and after_id!=before_id
        actual=run(['docker','inspect',after_id,'--format','{{.Config.Image}}']).stdout.strip()
        assert actual==good_ref
        current_mounts=json.loads(run(['docker','inspect',after_id,'--format','{{json .Mounts}}']).stdout)
        assert sorted(original_volumes)==sorted(v['Name'] for v in current_mounts if v['Type']=='volume')
        assert dc('exec','-T','postgres','psql','-U','flowhook','-d','flowhook','-Atc',
                  'SELECT value FROM public.deployment_probe')=='42'
        assert dc('exec','-T','app','stat','-c','%a','/app/.local/webhook-signing.key')=='600'
        rejected=deploy(legacy_ref,receiver_ref)
        assert rejected.returncode==2
        assert dc('ps','--quiet','app')==after_id, 'Downgrade must be rejected before container replacement'
        assert (Path(env['DEMO_STATE_DIR'])/name/'endpoint-signing-compatible').is_file()
        report.update(legacyDowngradeBlocked=True,compatibilityFloorPreserved=True)
        print('PASS incompatible downgrade rejected before changing the running app',flush=True)
        report.update(assertions='PASS',initialDigestDeployment=True,crashingUpdateRejected=True,
                      previousImageRestored=True,readinessRecovered=True,appRecreated=True,
                      databaseMarkerPreserved=True,signingVolumePreserved=True,signingFileMode='600')
        print('PASS actual rollback, readiness recovery and DB/signing-volume preservation',flush=True)
    finally:
        if 'FLOWHOOK_APP_IMAGE' in env:
            cleanup=run(compose+['down','--volumes','--remove-orphans'],check=False)
            report['composeCleanupSucceeded']=cleanup.returncode==0
        result=run(['docker','rm','--force','--volumes',registry],check=False)
        report['registryCleanupSucceeded']=result.returncode==0
        for ref in reversed(refs):run(['docker','image','rm',ref],check=False)
        (report_directory/'deployment.json').write_text(json.dumps(report,indent=2)+'\n')
    print('Deployment report:',report_directory/'deployment.json',flush=True)
    assert report['composeCleanupSucceeded'] and report['registryCleanupSucceeded']

if __name__=='__main__':main()
