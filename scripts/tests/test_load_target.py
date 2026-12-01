import importlib.util
from pathlib import Path
import unittest
spec=importlib.util.spec_from_file_location('load_check',Path(__file__).resolve().parents[1]/'load-check.py')
module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
class TargetTest(unittest.TestCase):
    def test_only_explicit_isolated_normal_or_delay_receivers(self):
        for url in ['http://receiver:9090/webhooks','http://receiver:9090/webhooks?mode=delay','http://127.0.0.1:9099/webhooks?mode=delay']:
            with self.subTest(url=url):self.assertTrue(module.receiver_target_allowed(url))
    def test_external_targets_and_ambiguous_parameters_rejected(self):
        for url in ['http://example.com:9090/webhooks','https://receiver:9090/webhooks','http://receiver:9091/webhooks','http://receiver:9090/webhooks?mode=failure','http://receiver:9090/webhooks?mode=delay&x=1','http://:secret@receiver:9090/webhooks','http://receiver:invalid/webhooks','http://receiver:9090/webhooks#fragment']:
            with self.subTest(url=url):self.assertFalse(module.receiver_target_allowed(url))
if __name__=='__main__':unittest.main()
