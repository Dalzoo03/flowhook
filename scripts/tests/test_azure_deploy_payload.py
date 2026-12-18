import importlib.util
from pathlib import Path
import unittest

ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('azure_deploy',ROOT/'scripts/azure-deploy.py')
module=importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

class PayloadTest(unittest.TestCase):
    registry='ghcr.io/dalzoo03'
    def test_registry_secret_is_only_in_protected_parameters(self):
        p=module.payload(self.registry+'/flowhook-app@sha256:'+'a'*64,self.registry+'/flowhook-receiver@sha256:'+'b'*64,self.registry,'japaneast','synthetic-private-token','dalzoo03')
        self.assertNotIn('synthetic-private-token',p['properties']['source']['script'])
        self.assertNotIn('synthetic-private-token',str(p['properties']['parameters']))
        self.assertEqual('synthetic-private-token',p['properties']['protectedParameters'][0]['value'])
        self.assertIn('unset REGISTRY_PASSWORD',p['properties']['source']['script'])
        self.assertIn('login --username dalzoo03 --password-stdin ghcr.io',p['properties']['source']['script'])
    def test_registry_and_username_cannot_inject_remote_shell_commands(self):
        bad=self.registry+"; echo unsafe"
        with self.assertRaises(ValueError):module.payload(bad+'/flowhook-app@sha256:'+'a'*64,bad+'/flowhook-receiver@sha256:'+'b'*64,bad,'japaneast','')
        with self.assertRaises(ValueError):module.payload(self.registry+'/flowhook-app@sha256:'+'a'*64,self.registry+'/flowhook-receiver@sha256:'+'b'*64,self.registry,'japaneast','','user;id')
    def test_wrong_repository_or_mutable_tag_rejected(self):
        for app in ['other/flowhook-app@sha256:'+'a'*64,self.registry+'/flowhook-app:latest']:
            with self.assertRaises(ValueError):module.payload(app,self.registry+'/flowhook-receiver@sha256:'+'b'*64,self.registry,'japaneast','')

if __name__=='__main__':unittest.main()
