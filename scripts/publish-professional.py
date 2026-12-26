#!/usr/bin/env python3
"""Publish only an audited, permanently signed NEW app. Never changes the old latest release."""
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

spec=importlib.util.spec_from_file_location('prepare_professional',Path(__file__).with_name('prepare-professional.py'))
preparer=importlib.util.module_from_spec(spec);spec.loader.exec_module(preparer)
REPO=preparer.REPO

def checked_files(folder):
    folder=Path(folder)
    meta=json.loads((folder/'publication.json').read_text())
    version=meta['version']
    if meta.get('schema')!=1 or not re.fullmatch(r'[0-9]+\.[0-9]+\.[0-9]+(?:-beta\.[0-9]+)?',version):
        raise ValueError('Pacote Professional inválido')
    if not re.fullmatch(r'[0-9a-f]{40}',meta['sourceCommit']) or meta.get('channel')!=preparer.CHANNEL or meta.get('tag')!='professional-v'+version:
        raise ValueError('Origem ou canal inválido')
    expected={f'DM-AGRO-Professional-{version}.apk',preparer.MANIFEST,'SHA256.txt','release-notes.md'}
    if set(meta['files'])!=expected or {p.name for p in folder.iterdir()}!=expected|{'publication.json'}:
        raise ValueError('O pacote contém arquivos ausentes ou não autorizados')
    for name,info in meta['files'].items():
        path=folder/name
        if path.is_symlink() or not path.is_file() or not 0<path.stat().st_size<=250*1024*1024 or path.stat().st_size!=info['size'] or hashlib.sha256(path.read_bytes()).hexdigest()!=info['sha256']:
            raise ValueError('Arquivo alterado ou inválido: '+name)
    manifest=json.loads((folder/preparer.MANIFEST).read_text())
    if manifest['packageName']!=preparer.base.PACKAGE or manifest['versionName']!=version or manifest['versionCode']!=meta['versionCode']:
        raise ValueError('Manifesto de outro aplicativo ou versão')
    return meta

def check_channel(current,candidate):
    if current is None:return
    if current.get('packageName')!=preparer.base.PACKAGE:
        raise ValueError('Canal de outro aplicativo')
    if current.get('versionCode',0)>=candidate['versionCode']:
        raise ValueError('Versão igual ou anterior à já disponibilizada; não substituir o canal')

def check_source(source,manifest):
    fields={'applicationId':manifest['packageName'],'versionName':manifest['versionName'],'versionCode':str(manifest['versionCode'])}
    for name,value in fields.items():
        found=re.search(r'\b'+name+r'\s*=\s*(?:"([^"]+)"|([0-9]+))',source)
        if not found or (found[1] or found[2])!=value:raise ValueError('APK não corresponde à identidade/versão do código testado')

def command(*args):
    return subprocess.run(list(args),check=True,stdout=subprocess.PIPE,text=True).stdout

def api(endpoint):
    return json.loads(command('gh','api',f'repos/{REPO}/'+endpoint))

def release(tag):
    # Use the public list rather than hiding authorization/network errors as 'not found'.
    releases=json.loads(command('gh','api','--paginate','--slurp',f'repos/{REPO}/releases?per_page=100'))
    return next((r for page in releases for r in page if r['tag_name']==tag),None)

def verify_assets(data,meta):
    assets={a['name']:a for a in data.get('assets',[])}
    if set(assets)!=set(meta['files']):raise ValueError('Anexos da versão incompletos ou inesperados')
    for name,info in meta['files'].items():
        if assets[name]['size']!=info['size'] or assets[name].get('digest')!='sha256:'+info['sha256']:
            raise ValueError('Falha ao conferir o anexo enviado: '+name)

def main():
    if os.environ.get('GITHUB_REPOSITORY')!=REPO or os.environ.get('GITHUB_REF')!='refs/heads/dm-agro-professional-novo' or os.environ.get('GITHUB_EVENT_NAME') not in ('push','workflow_dispatch'):
        raise SystemExit('Somente a branch nova pode publicar seu próprio canal')
    folder=Path('professional-release');meta=checked_files(folder)
    source=meta['sourceCommit'];command('git','merge-base','--is-ancestor',source,'HEAD')
    command('git','diff','--exit-code',source,'HEAD','--','app','backend','firebase','build.gradle.kts','settings.gradle.kts','gradle.properties','scripts/android-signing.sha256')
    before=api('releases/latest')['id']
    with tempfile.TemporaryDirectory() as temp:
        regenerated=preparer.prepare(folder/f"DM-AGRO-Professional-{meta['version']}.apk",Path(temp)/'verified',Path(os.environ['ANDROID_HOME'])/'build-tools/35.0.0',(folder/'release-notes.md').read_text(),source)
        if regenerated!=meta:raise ValueError('O APK, certificado, manifesto ou notas não correspondem ao pacote preparado')
        candidate=json.loads((folder/preparer.MANIFEST).read_text())
        check_source(Path('app/build.gradle.kts').read_text(),candidate)
        channel=release(preparer.CHANNEL)
        if channel:
            if channel['draft'] or not channel['prerelease']:raise ValueError('Canal Professional não é uma pré-versão isolada')
            command('gh','release','download',preparer.CHANNEL,'--repo',REPO,'--pattern',preparer.MANIFEST,'--dir',temp)
            check_channel(json.loads((Path(temp)/preparer.MANIFEST).read_text()),candidate)
        published=release(meta['tag'])
        if published is None:
            command('gh','release','create',meta['tag'],'--repo',REPO,'--draft','--prerelease','--latest=false','--target',source,'--title','DM AGRO Professional '+meta['version'],'--notes-file',str(folder/'release-notes.md'))
            published=release(meta['tag'])
        if not published or published['target_commitish']!=source or not published['prerelease']:
            raise ValueError('A versão existente pertence a outra origem')
        existing={a['name']:a for a in published.get('assets',[])}
        if set(existing)-set(meta['files']):raise ValueError('Anexo inesperado no rascunho')
        for name,info in meta['files'].items():
            if name in existing:
                if existing[name]['size']!=info['size'] or existing[name].get('digest')!='sha256:'+info['sha256']:raise ValueError('Anexo diferente; não sobrescrever')
            elif published['draft']:
                command('gh','release','upload',meta['tag'],str(folder/name),'--repo',REPO)
            else:raise ValueError('Versão publicada está incompleta; não alterar')
        verify_assets(release(meta['tag']),meta)
        if published['draft']:
            command('gh','api','--method','PATCH',f"repos/{REPO}/releases/{published['id']}",'-F','draft=false','-F','prerelease=true','-f','make_latest=false')
        if channel is None:
            command('gh','release','create',preparer.CHANNEL,str(folder/preparer.MANIFEST),'--repo',REPO,'--prerelease','--latest=false','--target',source,'--title','Canal do novo DM AGRO Professional','--notes','Atualizações exclusivas de com.dmagro.operacional. Beta gratuita.')
        else:
            command('gh','release','upload',preparer.CHANNEL,str(folder/preparer.MANIFEST),'--repo',REPO,'--clobber')
        confirmed=Path(temp)/'confirmed';confirmed.mkdir()
        command('gh','release','download',preparer.CHANNEL,'--repo',REPO,'--pattern',preparer.MANIFEST,'--dir',str(confirmed))
        if json.loads((confirmed/preparer.MANIFEST).read_text())!=candidate:raise ValueError('O canal não confirmou o manifesto enviado')
    if api('releases/latest')['id']!=before:raise ValueError('A versão estável mudou durante a operação; conferir antes de anunciar')
    print('Nova Beta disponível no canal Professional. Canal estável anterior preservado.')

if __name__=='__main__':main()
