"""A fast receiver must not appear to wait for the entire submission batch."""
import http.server
import json
import os
from pathlib import Path
import subprocess
import tempfile
import threading
import time
import unittest

ROOT=Path(__file__).resolve().parents[2]

class ObserverTest(unittest.TestCase):
    def test_completion_is_observed_while_requests_are_still_submitting(self):
        rows=[]
        lock=threading.Lock()
        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self,*args):pass
            def reply(self,body,status=200):
                data=json.dumps(body).encode();self.send_response(status);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(data)));self.end_headers();self.wfile.write(data)
            def do_GET(self):
                if self.path.startswith('/api/auth/csrf'):return self.reply({'headerName':'X-CSRF-TOKEN','token':'synthetic'})
                with lock:current=list(rows)
                if self.path.startswith('/actuator/metrics/'):return self.reply({'measurements':[{'value':len(current)}]})
                return self.reply({'content':current})
            def do_POST(self):
                self.rfile.read(int(self.headers.get('Content-Length',0)))
                if self.path=='/v1/events':
                    time.sleep(0.08)
                    with lock:
                        ident=len(rows)+1;rows.append({'id':ident,'eventId':ident,'status':'SUCCEEDED'})
                    return self.reply({'id':ident,'matchedDeliveryCount':1},202)
                if self.path.endswith('/api-keys'):return self.reply({'id':1,'key':'synthetic-test-only-key'},201)
                if self.path=='/api/auth/login':return self.reply({'username':'admin'})
                return self.reply({'id':1},201)
            def do_PATCH(self):
                self.rfile.read(int(self.headers.get('Content-Length',0)));self.reply({})
            def do_DELETE(self):self.reply({})
        server=http.server.ThreadingHTTPServer(('127.0.0.1',0),Handler)
        thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
        try:
            with tempfile.TemporaryDirectory() as folder:
                report=Path(folder)/'observed.json';base=f'http://127.0.0.1:{server.server_port}'
                env=dict(os.environ,LOAD_BASE_URL=base,LOAD_METRIC_BASE_URLS=base,LOAD_ADMIN_PASSWORD='synthetic-test-password',LOAD_RECEIVER_URL='http://receiver:9090/webhooks')
                result=subprocess.run(['python3',str(ROOT/'scripts/load-check.py'),'--allow-isolated-load','--events','20','--report',str(report)],env=env,text=True,capture_output=True,timeout=15)
                self.assertEqual(0,result.returncode,result.stderr)
                observed=json.loads(report.read_text())
                self.assertEqual('PASS',observed['assertions'])
                self.assertLess(observed['observedCompletionLatencyMs']['p95'],800,observed)
        finally:server.shutdown();server.server_close();thread.join()

if __name__=='__main__':unittest.main()
