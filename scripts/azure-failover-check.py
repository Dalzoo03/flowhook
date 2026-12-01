#!/usr/bin/env python3
"""Controlled lab only: kill one app while work is in flight, verify its peer recovers the lease."""
import argparse
import collections
import http.cookiejar
import ipaddress
import json
import os
from pathlib import Path
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

ROOT=Path(__file__).resolve().parents[1]


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--allow-controlled-outage',action='store_true',required=True)
    parser.add_argument('--report',default='docs/experiments/azure-app-failover.json')
    args=parser.parse_args()
    expected=os.environ['LAB_EXPECTED_IMAGE']
    hosts=[os.environ.get('LAB_PRIMARY_HOST','20.48.36.202'),os.environ.get('LAB_SECONDARY_HOST','52.140.197.81')]
    for host in hosts:ipaddress.ip_address(host)
    def ssh(host,command):
        return subprocess.check_output(['ssh','-o','BatchMode=yes','-o','ConnectTimeout=10','-i',str(ROOT/'flowhook-dev-key.pem'),'flowhookadmin@'+host,command],text=True)
    for host in hosts:
        assert ssh(host,"sudo docker inspect --format '{{.Config.Image}}' flowhook-azure-app-1").strip()==expected
    base='http://127.0.0.1:18082'
    client=urllib.request.build_opener(urllib.request.ProxyHandler({}),urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    csrf={}
    def request(method,path,body=None,key=None,form=False):
        headers={}
        if key:headers['Authorization']='Bearer '+key
        elif method!='GET':headers[csrf['headerName']]=csrf['token']
        if body is not None:
            headers['Content-Type']='application/x-www-form-urlencoded' if form else 'application/json'
            data=urllib.parse.urlencode(body).encode() if form else json.dumps(body).encode()
        else:data=None
        try:
            with client.open(urllib.request.Request(base+path,data=data,headers=headers,method=method),timeout=10) as response:
                raw=response.read();return response.status,json.loads(raw) if raw else None,response.headers.get('X-FlowHook-Backend','')
        except urllib.error.HTTPError as error:raise RuntimeError(f'HTTP {error.code} at {method} {path}') from None
    csrf=request('GET','/api/auth/csrf')[1]
    request('POST','/api/auth/login',{'username':'admin','password':os.environ['LOAD_ADMIN_PASSWORD']},form=True)
    csrf=request('GET','/api/auth/csrf')[1]
    report={'scenario':'forced app-1 exit with two workers, 3s receiver delay, shared DB and signing key','requestedEvents':20,'cleanup':{}}
    project=endpoint=key=None;primary_changed=False;fixture_hosts=[];began=time.monotonic()
    try:
        for host in hosts:
            fixture='services:\n  receiver:\n    command: ["9090", "3000"]\n'
            subprocess.run(['ssh','-o','BatchMode=yes','-i',str(ROOT/'flowhook-dev-key.pem'),'flowhookadmin@'+host,'cat > /opt/flowhook/.fault-receiver.yaml'],input=fixture,text=True,check=True)
            fixture_hosts.append(host)
            ssh(host,'cd /opt/flowhook && sudo docker compose -p flowhook-azure -f compose.yaml -f .fault-receiver.yaml up -d --no-deps receiver')
        time.sleep(2)
        project=request('POST','/api/projects',{'name':'fault-'+uuid.uuid4().hex[:10]})[1]['id'];prefix=f'/api/projects/{project}'
        report['projectId']=project
        endpoint=request('POST',prefix+'/endpoints',{'name':'controlled-fault-receiver','url':'http://receiver:9090/webhooks?mode=delay','eventType':'fault.synthetic'})[1]
        key=request('POST',prefix+'/api-keys',{'name':'controlled-fault-test'})[1]
        run=uuid.uuid4().hex[:10]
        for n in range(20):
            status,receipt,_=request('POST','/v1/events',{'eventId':f'fault-{run}-{n}','type':'fault.synthetic','data':{'synthetic':True,'sequence':n}},key=key['key'])
            assert status==202 and receipt['matchedDeliveryCount']==1
        deadline=time.monotonic()+15
        while True:
            rows=request('GET',prefix+'/deliveries?size=100')[1]['content']
            if sum(row['status']=='PROCESSING' for row in rows)==2:break
            if time.monotonic()>deadline:raise RuntimeError('Two in-flight jobs were not observed before the controlled kill')
            time.sleep(.1)
        report['inFlightBeforeKill']=2;primary_changed=True;kill_at=time.monotonic()
        ssh(hosts[0],'sudo docker update --restart=no flowhook-azure-app-1 >/dev/null && sudo docker kill --signal KILL flowhook-azure-app-1 >/dev/null')
        statuses=collections.Counter();backends=collections.Counter()
        for _ in range(20):
            status,health,backend=request('GET','/actuator/health/readiness');assert health['status']=='UP';statuses[str(status)]+=1;backends[backend]+=1
        assert statuses=={'200':20}
        assert all(backend.endswith('10.30.0.5:8080') for backend in backends)
        report['readinessDuringPrimaryOutage']=dict(statuses);report['backendsDuringOutage']=dict(backends)
        deadline=time.monotonic()+150
        while time.monotonic()<deadline:
            rows=request('GET',prefix+'/deliveries?size=100')[1]['content']
            if len(rows)==20 and all(row['status']=='SUCCEEDED' for row in rows):break
            time.sleep(1)
        else:raise RuntimeError('Surviving worker did not finish all deliveries')
        recovered=0
        for row in rows:
            if row['attemptCount']>1:
                detail=request('GET',prefix+'/deliveries/'+str(row['id']))[1]
                recovered+=sum(a['outcome']=='UNKNOWN' and a['recoveryReason']=='LEASE_EXPIRED' for a in detail['attempts'])
        assert recovered>=1,'The controlled kill did not exercise lease recovery'
        report.update({'deliveryStatusCounts':dict(collections.Counter(row['status'] for row in rows)),'leaseExpiryAttempts':recovered,'deliveryIds':[row['id'] for row in rows],'secondsFromKillToAllSucceeded':round(time.monotonic()-kill_at,3),'assertions':'PASS'})
    except Exception as failure:
        report['assertions']='FAIL';report['error']=str(failure)
    finally:
        if primary_changed:
            try:ssh(hosts[0],'sudo docker update --restart=unless-stopped flowhook-azure-app-1 >/dev/null && cd /opt/flowhook && sudo docker compose -p flowhook-azure start app');report['cleanup']['primaryRestored']=True
            except Exception:report['cleanup']['primaryRestored']=False
        if endpoint:
            try:request('PATCH',f'/api/projects/{project}/endpoints/{endpoint["id"]}',{'name':'controlled-fault-receiver','url':'http://receiver:9090/webhooks?mode=delay','eventType':'fault.synthetic','active':False});report['cleanup']['endpointDisabled']=True
            except Exception:report['cleanup']['endpointDisabled']=False
        if key:
            try:request('DELETE',f'/api/projects/{project}/api-keys/{key["id"]}');report['cleanup']['apiKeyRevoked']=True
            except Exception:report['cleanup']['apiKeyRevoked']=False
        for host in fixture_hosts:
            try:ssh(host,'cd /opt/flowhook && sudo docker compose -p flowhook-azure up -d --no-deps receiver && rm -f .fault-receiver.yaml');report['cleanup']['fixtureRestored-'+host]=True
            except Exception:report['cleanup']['fixtureRestored-'+host]=False
    report['elapsedSeconds']=round(time.monotonic()-began,3)
    if not all(report['cleanup'].values()):report['assertions']='FAIL'
    Path(args.report).write_text(json.dumps(report,indent=2)+'\n');print(json.dumps(report,indent=2))
    return 0 if report['assertions']=='PASS' else 1

if __name__=='__main__':raise SystemExit(main())
