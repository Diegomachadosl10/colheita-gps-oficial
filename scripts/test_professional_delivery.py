import copy
import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

def module(name):
    spec=importlib.util.spec_from_file_location(name,Path(__file__).with_name(name+'.py'))
    result=importlib.util.module_from_spec(spec);spec.loader.exec_module(result);return result

prepare=module('prepare-professional')
firebase=module('validate-professional-firebase')
publisher=module('publish-professional')
signer=module('sign-professional')

class ProfessionalDeliveryTests(unittest.TestCase):
    def test_signer_refuses_changed_or_already_signed_candidates_before_opening_the_key(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp);apk=root/'candidate.apk';apk.write_bytes(b'fictional unsigned candidate')
            data={'sourceCommit':'a'*40,'package':'com.dmagro.operacional','signed':False,'sha256':hashlib.sha256(apk.read_bytes()).hexdigest(),'size':apk.stat().st_size}
            receipt=root/'candidate.json';receipt.write_text(json.dumps(data))
            self.assertEqual(data,signer.check_candidate(apk,receipt))
            for field,value in [('package','com.colheitagps.app'),('signed',True),('sha256','b'*64),('size',1),('sourceCommit','../unsafe')]:
                receipt.write_text(json.dumps({**data,field:value}))
                with self.assertRaises(ValueError):signer.sign(apk,receipt,root/'missing-private',root,root/'signed.apk')
            self.assertFalse((root/'signed.apk').exists())
    def fake_tools(self,args,**kwargs):
        if 'aapt' in args[0]:
            return "package: name='com.dmagro.operacional' versionCode='1' versionName='1.0.0-beta.1'\nsdkVersion:'26'\n"
        return 'Signer #1 certificate SHA-256 digest: '+Path(__file__).with_name('android-signing.sha256').read_text().strip()+'\n'
    def test_new_app_uses_its_own_tag_and_manifest_and_packages_only_verified_public_files(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp);apk=root/'app.apk';apk.write_bytes(b'fictional apk')
            with patch.object(prepare.base.subprocess,'check_output',side_effect=self.fake_tools):
                meta=prepare.prepare(apk,root/'out',root,'Beta gratuita, texto livre e mapas.','a'*40)
            manifest=json.loads((root/'out'/prepare.MANIFEST).read_text())
            self.assertEqual('professional-channel',meta['channel'])
            self.assertEqual('professional-v1.0.0-beta.1',meta['tag'])
            self.assertEqual('com.dmagro.operacional',manifest['packageName'])
            self.assertIn('/professional-v1.0.0-beta.1/DM-AGRO-Professional-1.0.0-beta.1.apk',manifest['apkUrl'])
            self.assertNotIn('dm-agro-update.json',{p.name for p in (root/'out').iterdir()})
            self.assertEqual({'DM-AGRO-Professional-1.0.0-beta.1.apk',prepare.MANIFEST,'SHA256.txt','release-notes.md'},set(meta['files']))
            self.assertEqual(hashlib.sha256(apk.read_bytes()).hexdigest(),manifest['sha256'])
            self.assertEqual(meta,publisher.checked_files(root/'out'))
            (root/'out'/'private.p12').write_bytes(b'not a real key')
            with self.assertRaises(ValueError):publisher.checked_files(root/'out')
            (root/'out'/'private.p12').unlink()
            (root/'out'/f"DM-AGRO-Professional-{meta['version']}.apk").write_bytes(b'changed')
            with self.assertRaises(ValueError):publisher.checked_files(root/'out')
    def test_never_overwrites_or_packages_an_existing_private_backup_directory(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp);(root/'private.p12').write_bytes(b'not a real key')
            with self.assertRaises(ValueError):prepare.prepare(root/'app.apk',root,root,'','a'*40)
            self.assertEqual(b'not a real key',(root/'private.p12').read_bytes())
            with self.assertRaises(ValueError):prepare.prepare(root/'app.apk',root/'out',root,'','not-a-commit')
    def test_debug_apks_cannot_be_used_as_a_release_even_with_a_valid_signing_key(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp)
            with patch.object(prepare.subprocess,'check_output',return_value='application-debuggable'):
                with self.assertRaises(ValueError):prepare.prepare(root/'app.apk',root/'out',root,'','a'*40)
            self.assertFalse((root/'out').exists())
    def test_channel_rollback_other_apps_and_a_different_tested_source_are_refused(self):
        candidate={'packageName':'com.dmagro.operacional','versionCode':2,'versionName':'1.0.0-beta.2'}
        publisher.check_channel(None,candidate)
        publisher.check_channel({**candidate,'versionCode':1},candidate)
        for current in [candidate,{**candidate,'versionCode':3},{**candidate,'versionCode':1,'packageName':'com.colheitagps.app'}]:
            with self.assertRaises(ValueError):publisher.check_channel(current,candidate)
        source='applicationId="com.dmagro.operacional"\nversionCode=2\nversionName="1.0.0-beta.2"'
        publisher.check_source(source,candidate)
        with self.assertRaises(ValueError):publisher.check_source(source,{**candidate,'versionCode':3})
        with self.assertRaises(ValueError):publisher.check_source(source,{**candidate,'packageName':'com.colheitagps.app'})
    def test_mismatched_uploaded_assets_do_not_pass_release_confirmation(self):
        meta={'files':{'one.apk':{'size':12,'sha256':'a'*64}}}
        good={'assets':[{'name':'one.apk','size':12,'digest':'sha256:'+'a'*64}]}
        publisher.verify_assets(good,meta)
        for assets in [[],[{'name':'one.apk','size':12,'digest':'sha256:'+'b'*64}],good['assets']+[{'name':'private.zip'}]]:
            with self.assertRaises(ValueError):publisher.verify_assets({'assets':assets},meta)
    def configuration(self):
        return {'project_info':{'project_id':'dm-agro-c0e04','project_number':'452186413375'},'client':[{
            'client_info':{'mobilesdk_app_id':'1:452186413375:android:'+'a'*20,'android_client_info':{'package_name':'com.dmagro.operacional'}},
            'api_key':[{'current_key':'AIza'+'X'*35}]}]}
    def test_demo_config_old_package_and_incomplete_registrations_are_rejected(self):
        good=self.configuration();cases=[]
        for field,value in [('project_id','demo-dm-agro'),('project_number','123')]:
            data=copy.deepcopy(good);data['project_info'][field]=value;cases.append(data)
        for value in ['com.colheitagps.app','other.app']:
            data=copy.deepcopy(good);data['client'][0]['client_info']['android_client_info']['package_name']=value;cases.append(data)
        data=copy.deepcopy(good);data['client'][0]['api_key']=[];cases.append(data)
        data=copy.deepcopy(good);data['client']*=2;cases.append(data)
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/'config.json'
            for data in cases:
                path.write_text(json.dumps(data))
                with self.assertRaises(ValueError):firebase.validate(path)
            path.write_text(json.dumps(good))
            self.assertTrue(firebase.validate(path).startswith('1:452186413375:android:'))

if __name__=='__main__':unittest.main()
