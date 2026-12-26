#!/usr/bin/env python3
"""Exercise the actual signed release on an isolated Android emulator, never production user data."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import uuid

ROOT=Path('.qa');REPORTS=ROOT/'reports';REPORTS.mkdir(parents=True,exist_ok=True)
TOOLS=Path(os.environ['ANDROID_HOME'])/'build-tools/35.0.0'
PIN=Path('scripts/android-signing.sha256').read_text().strip()
PACKAGE='com.dmagro.operacional'

def run(*args,ok=True):
    result=subprocess.run([str(a) for a in args],text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=240)
    with (REPORTS/'commands.txt').open('a') as log:log.write(' '.join(str(a) for a in args)+'\n'+result.stdout+'\n')
    if ok and result.returncode:raise RuntimeError('Command failed: '+str(args[0])+' '+result.stdout[-1500:])
    return result

def signer(path):
    text=run(TOOLS/'apksigner','verify','--print-certs',path).stdout
    certs=re.findall(r'Signer #[0-9]+ certificate SHA-256 digest: ([a-fA-F0-9]+)',text)
    if [s.lower() for s in certs]!=[PIN]:raise ValueError('Unexpected permanent certificate')

def main():
    meta=json.loads(Path('professional-release/publication.json').read_text());version=meta['version']
    apk=Path('professional-release')/f'DM-AGRO-Professional-{version}.apk'
    if hashlib.sha256(apk.read_bytes()).hexdigest()!=meta['files'][apk.name]['sha256']:raise ValueError('Release hash differs')
    qa=Path('professional-qa');runner=qa/'DM-AGRO-ReleaseProbe.apk';field_tests=qa/'DM-AGRO-FieldTests.apk'
    predecessor=qa/'DM-AGRO-UpgradeFixture.apk'
    for path in [apk,runner,field_tests,predecessor]:signer(path)
    run('adb','install','-r',apk);run('adb','install','-r','-t',runner);run('adb','install','-r','-t',field_tests)
    run('adb','shell','pm','grant',PACKAGE,'android.permission.ACCESS_COARSE_LOCATION')
    run('adb','shell','pm','grant',PACKAGE,'android.permission.ACCESS_FINE_LOCATION')
    run('adb','shell','cmd','connectivity','airplane-mode','enable')
    run('adb','shell','svc','wifi','disable');run('adb','shell','svc','data','disable')
    if run('adb','shell','settings','get','global','airplane_mode_on').stdout.strip()!='1':raise AssertionError('Airplane mode was not enabled')
    run('adb','shell','cmd','location','set-location-enabled','true')
    nonce=str(uuid.uuid4())
    def probe(mode):
        text=run('adb','shell','am','instrument','-w','-e','mode',mode,'-e','nonce',nonce,'com.dmagro.operacional.qa/com.dmagro.operacional.qa.ReleaseSmoke').stdout
        if 'dm_agro_result=PASS' not in text and 'dm_agro_result: PASS' not in text:raise AssertionError('Signed release probe did not pass: '+text)
    probe('seed')
    run('adb','install','-r',apk);probe('verify')
    # Emulator-only version-code-0 fixture: otherwise identical app payloads, same permanent key.
    # The exact public version-code-1 APK must upgrade it without losing local data.
    run('adb','uninstall',PACKAGE)
    run('adb','install',predecessor);probe('seed')
    run('adb','install','-r',apk);probe('verify')
    installed=run('adb','shell','dumpsys','package',PACKAGE).stdout
    if not re.search(r'\bversionCode=1\b',installed):raise AssertionError('The first release did not replace the predecessor')
    run('adb','shell','pm','grant',PACKAGE,'android.permission.ACCESS_COARSE_LOCATION')
    run('adb','shell','pm','grant',PACKAGE,'android.permission.ACCESS_FINE_LOCATION')
    native=run('adb','shell','am','instrument','-w',PACKAGE+'.test/androidx.test.runner.AndroidJUnitRunner').stdout
    match=re.search(r'OK \(([0-9]+) tests?\)',native)
    if not match or int(match[1])<4:raise AssertionError('Field workflow tests did not all pass: '+native)
    # A runner-only disposable key is used solely to prove that Android rejects a foreign signature.
    temporary=ROOT/'temporary';temporary.mkdir(exist_ok=True);key=temporary/'wrong-key.p12'
    run('keytool','-genkeypair','-alias','qa-only','-keystore',key,'-storetype','PKCS12','-storepass','ephemeral-test-only','-keypass','ephemeral-test-only','-keyalg','RSA','-keysize','2048','-validity','2','-dname','CN=Disposable negative test')
    wrong=temporary/'wrong-signature.apk'
    run(TOOLS/'apksigner','sign','--ks',key,'--ks-pass','pass:ephemeral-test-only','--v4-signing-enabled','false','--out',wrong,apk)
    rejected=run('adb','install','-r',wrong,ok=False)
    if rejected.returncode==0 or 'INSTALL_FAILED_UPDATE_INCOMPATIBLE' not in rejected.stdout:raise AssertionError('Foreign signature was not rejected')
    probe('verify')
    run('adb','shell','am','start','-W','-n',PACKAGE+'/com.colheitagps.app.LoginActivity')
    run('adb','shell','uiautomator','dump','/sdcard/dm-agro-window.xml')
    run('adb','pull','/sdcard/dm-agro-window.xml',REPORTS/'welcome.xml')
    xml=(REPORTS/'welcome.xml').read_text()
    if 'DM AGRO' not in xml:raise AssertionError('The new app did not display its welcome screen')
    screenshot=subprocess.check_output(['adb','exec-out','screencap','-p'],timeout=30);(REPORTS/'welcome.png').write_bytes(screenshot)
    result={'result':'PASS','package':PACKAGE,'permanentCertificate':PIN,'nativeFieldTests':int(match[1]),'freshInstall':True,'sameVersionReinstallPreservesPreferencesAndFile':True,'foreignSigningKeyRejected':True,'welcomeScreen':True,'airplaneModeEnabledForFieldTests':True,'crossVersionUpgrade':'internal version-code-0 fixture to exact public version-code-1 APK; preferences and file preserved'}
    (REPORTS/'result.json').write_text(json.dumps(result,indent=2)+'\n');print(json.dumps(result))

if __name__=='__main__':main()
