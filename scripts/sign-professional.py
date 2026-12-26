#!/usr/bin/env python3
"""Sign an audited unsigned candidate locally. Never uploads or prints key material."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

PACKAGE='com.dmagro.operacional'
PIN=Path(__file__).with_name('android-signing.sha256').read_text().strip()

def check_candidate(apk,receipt):
    apk=Path(apk);data=json.loads(Path(receipt).read_text())
    if data.get('package')!=PACKAGE or data.get('signed') is not False or not re.fullmatch(r'[0-9a-f]{40}',data.get('sourceCommit','')):
        raise ValueError('Comprovante de candidato inválido')
    if not apk.is_file() or apk.stat().st_size!=data.get('size') or hashlib.sha256(apk.read_bytes()).hexdigest()!=data.get('sha256'):
        raise ValueError('O candidato não corresponde ao hash da compilação auditada')
    return data

def sign(apk,receipt,private_directory,build_tools,output):
    candidate=check_candidate(apk,receipt)
    apk,private_directory,build_tools,output=map(Path,[apk,private_directory,build_tools,output])
    if output.exists():raise ValueError('O APK de saída já existe; não sobrescrever')
    badging=subprocess.check_output([str(build_tools/'aapt'),'dump','badging',str(apk)],text=True)
    if f"package: name='{PACKAGE}'" not in badging or 'application-debuggable' in badging:
        raise ValueError('Somente um release do novo aplicativo pode ser assinado')
    access_path=private_directory/'acesso-assinatura.json'
    key=private_directory/'dm-agro-professional.p12'
    if access_path.stat().st_mode&0o077 or key.stat().st_mode&0o077 or private_directory.stat().st_mode&0o077:
        raise ValueError('A pasta e os arquivos privados precisam de acesso restrito ao proprietário')
    access=json.loads(access_path.read_text())
    if access.get('applicationId')!=PACKAGE or access.get('certificateSha256')!=PIN or access.get('alias')!='dm_agro_professional' or access.get('storeType')!='PKCS12':
        raise ValueError('O backup não é da assinatura permanente Professional esperada')
    if not all(isinstance(access.get(k),str) and access[k] and '\n' not in access[k] for k in ['storePassword','keyPassword']):
        raise ValueError('Comprovante privado incompleto')
    output.parent.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(dir=private_directory) as tmp:
        private=Path(tmp);os.chmod(private,0o700)
        for field in ['storePassword','keyPassword']:
            path=private/field
            descriptor=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
            with os.fdopen(descriptor,'w') as stream:stream.write(access[field]+'\n')
        aligned=private/'aligned.apk';signed=private/'signed.apk'
        subprocess.run([str(build_tools/'zipalign'),'-p','4',str(apk),str(aligned)],check=True,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
        subprocess.run([str(build_tools/'apksigner'),'sign','--ks',str(key),'--ks-key-alias',access['alias'],
            '--ks-pass','file:'+str(private/'storePassword'),'--key-pass','file:'+str(private/'keyPassword'),
            '--v4-signing-enabled','false','--out',str(signed),str(aligned)],check=True,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
        verified=subprocess.check_output([str(build_tools/'apksigner'),'verify','--verbose','--print-certs',str(signed)],text=True,stderr=subprocess.PIPE)
        certs=re.findall(r'Signer #[0-9]+ certificate SHA-256 digest: ([a-fA-F0-9]+)',verified)
        if [c.lower() for c in certs]!=[PIN]:raise ValueError('Certificado do APK assinado diferente; nada será distribuído')
        subprocess.run([str(build_tools/'zipalign'),'-c','-p','4',str(signed)],check=True,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
        # Do not put any password file, key or private receipt alongside a release package.
        with signed.open('rb') as source,output.open('xb') as dest:
            import shutil
            shutil.copyfileobj(source,dest)
    return {'sourceCommit':candidate['sourceCommit'],'certificateSha256':PIN,'sha256':hashlib.sha256(output.read_bytes()).hexdigest(),'size':output.stat().st_size}

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    for name in ['apk','receipt','private-directory','build-tools','output']:parser.add_argument('--'+name,required=True)
    args=parser.parse_args()
    try:
        result=sign(args.apk,args.receipt,args.private_directory,args.build_tools,args.output)
        print('APK assinado e verificado com a chave permanente Professional. SHA-256 público:',result['sha256'])
    except (OSError,ValueError,subprocess.CalledProcessError):
        raise SystemExit('Assinatura não concluída. Confira candidato, identidade, backup privado e ferramentas; nenhum segredo foi exibido.')
