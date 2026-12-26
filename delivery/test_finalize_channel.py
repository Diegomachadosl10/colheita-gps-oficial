import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location('finalizer', Path(__file__).with_name('finalize-professional-channel.py'))
finalizer = importlib.util.module_from_spec(spec)
spec.loader.exec_module(finalizer)


class ValidationGateTest(unittest.TestCase):
    def good(self):
        return [{'name': name, 'conclusion': 'success'} for name in finalizer.QA_JOBS]

    def test_all_required_checks_accept_even_if_release_creation_failed(self):
        finalizer.verify_jobs(self.good()+[{'name': 'publish', 'conclusion': 'failure'}])

    def test_failed_signed_install_refuses_publication(self):
        jobs = self.good()
        next(row for row in jobs if row['name'] == 'smoke / signed-install')['conclusion'] = 'failure'
        with self.assertRaises(ValueError):
            finalizer.verify_jobs(jobs)

    def test_missing_native_result_cannot_be_replaced_with_an_unrelated_success(self):
        jobs = [row for row in self.good() if 'Keystore' not in row['name']]
        with self.assertRaises(ValueError):
            finalizer.verify_jobs(jobs+[{'name': 'other job', 'conclusion': 'success'}])

    def test_cancelled_and_incomplete_checks_refuse_publication(self):
        for state in ('cancelled', None, 'skipped'):
            jobs = self.good()
            jobs[0]['conclusion'] = state
            with self.assertRaises(ValueError):
                finalizer.verify_jobs(jobs)


if __name__ == '__main__':
    unittest.main()
