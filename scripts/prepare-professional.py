#!/usr/bin/env python3
"""Verify a pre-signed new-app APK and prepare its independent prerelease channel."""
import argparse
import hashlib
import importlib.util
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile

spec = importlib.util.spec_from_file_location('prepare_update', Path(__file__).with_name('prepare-update.py'))
base = importlib.util.module_from_spec(spec)
spec.loader.exec_module(base)
REPO = base.REPO
MANIFEST = 'dm-agro-professional-update.json'
CHANNEL = 'professional-channel'

def prepare(apk, output, build_tools, notes, source):
    if not re.fullmatch(r'[0-9a-f]{40}', source):
        raise ValueError('Commit de origem inválido')
    output = Path(output)
    if output.exists() and any(output.iterdir()):
        raise ValueError('Use uma pasta vazia para não misturar versões ou arquivos privados')
    badging=subprocess.check_output([str(Path(build_tools)/'aapt'),'dump','badging',str(apk)],text=True)
    if 'application-debuggable' in badging:
        raise ValueError('APK de depuração não pode ser distribuído pelo canal Professional')
    with tempfile.TemporaryDirectory() as temporary:
        verified = base.prepare(apk, Path(temporary)/'verified', build_tools, notes)
    version = verified['versionName']
    tag = 'professional-v' + version
    name = f'DM-AGRO-Professional-{version}.apk'
    verified['apkUrl'] = f'https://github.com/{REPO}/releases/download/{tag}/{name}'
    output.mkdir(parents=True, exist_ok=True)
    shutil.copy2(apk, output/name)
    (output/MANIFEST).write_text(json.dumps(verified, ensure_ascii=False, indent=2)+'\n')
    (output/'SHA256.txt').write_text(f"{verified['sha256']}  {name}\n")
    (output/'release-notes.md').write_text(notes.strip()+'\n')
    meta = {'schema': 1, 'sourceCommit': source, 'version': version, 'versionCode': verified['versionCode'], 'tag': tag,
            'channel': CHANNEL, 'files': {}}
    for file in output.iterdir():
        meta['files'][file.name] = {'size': file.stat().st_size, 'sha256': hashlib.sha256(file.read_bytes()).hexdigest()}
    (output/'publication.json').write_text(json.dumps(meta, ensure_ascii=False, indent=2)+'\n')
    return meta

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    for argument in ['apk','output','build-tools','notes-file','source']:
        parser.add_argument('--'+argument, required=True)
    args = parser.parse_args()
    result = prepare(args.apk,args.output,args.build_tools,Path(args.notes_file).read_text(),args.source)
    print('Pacote Professional conferido:',result['version'],'• canal independente • nenhuma publicação efetuada')
