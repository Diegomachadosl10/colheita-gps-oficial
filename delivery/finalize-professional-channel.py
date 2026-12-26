#!/usr/bin/env python3
"""Finish the first channel using an existing draft and an already tested, published APK."""
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('publisher', ROOT/'scripts/publish-professional.py')
publisher = importlib.util.module_from_spec(spec)
spec.loader.exec_module(publisher)
QA_RUN = 46304140561
QA_JOBS = {
    'validate / Compilacao, testes e lint - sem distribuicao',
    'validate / Regras em emuladores isolados',
    'validate / PDF, compartilhamento e Keystore no Android nativo',
    'validate / Servico gratuito e publicador',
    'smoke / signed-install',
}


def verify_jobs(jobs):
    observed = {job['name']: job['conclusion'] for job in jobs if job['name'] in QA_JOBS}
    if set(observed) != QA_JOBS or any(value != 'success' for value in observed.values()):
        raise ValueError('All five validation jobs, including the signed APK, must have passed')


def main():
    if (os.environ.get('GITHUB_REPOSITORY') != publisher.REPO
            or os.environ.get('GITHUB_REF') != 'refs/heads/dm-agro-professional-novo'
            or os.environ.get('GITHUB_EVENT_NAME') not in ('push', 'workflow_dispatch')):
        raise ValueError('Only the new application branch can finalize its channel')
    meta = publisher.checked_files('professional-release')
    if meta['version'] != '1.0.0-beta.1' or meta['versionCode'] != 1:
        raise ValueError('This bootstrap is exclusively for the first Beta')
    run = publisher.api(f'actions/runs/{QA_RUN}')
    if run['head_branch'] != 'dm-agro-professional-novo' or run['event'] != 'push':
        raise ValueError('Unexpected validation origin')
    verify_jobs(publisher.api(f'actions/runs/{QA_RUN}/attempts/1/jobs?per_page=100')['jobs'])
    publisher.command('git', 'merge-base', '--is-ancestor', run['head_sha'], 'HEAD')
    publisher.command('git', 'diff', '--exit-code', run['head_sha'], 'HEAD', '--',
                      'app', 'backend', 'firebase', 'build.gradle.kts', 'settings.gradle.kts',
                      'gradle.properties', 'professional-release', 'professional-qa',
                      'scripts/android-signing.sha256', 'scripts/android-release-smoke')
    stable = publisher.api('releases/latest')
    if stable['id'] != 461342222 or stable['tag_name'] != 'v2.2.8':
        raise ValueError('The old stable release differs; do not change it')
    version = publisher.release(meta['tag'])
    if not version or version['draft'] or not version['prerelease'] or version['target_commitish'] != meta['sourceCommit']:
        raise ValueError('The tested Beta must already be published independently')
    publisher.verify_assets(version, meta)
    channel = publisher.release(publisher.preparer.CHANNEL)
    if not channel or not channel['prerelease'] or channel['target_commitish'] != meta['sourceCommit']:
        raise ValueError('Create the independent channel draft with the authorized GitHub connection first')
    manifest = publisher.preparer.MANIFEST
    assets = {item['name']: item for item in channel['assets']}
    if set(assets) - {manifest}:
        raise ValueError('Unexpected files in the channel')
    expected = Path('professional-release')/manifest
    with tempfile.TemporaryDirectory() as temporary:
        temp = Path(temporary)
        # The published release must hold these exact manifest bytes, not just the APK.
        publisher.command('gh', 'release', 'download', meta['tag'], '--repo', publisher.REPO,
                          '--pattern', manifest, '--dir', str(temp))
        if (temp/manifest).read_bytes() != expected.read_bytes():
            raise ValueError('Published version manifest differs')
        if manifest not in assets:
            publisher.command('gh', 'release', 'upload', publisher.preparer.CHANNEL, str(expected), '--repo', publisher.REPO)
        current = publisher.release(publisher.preparer.CHANNEL)
        asset = current['assets']
        if len(asset) != 1 or asset[0]['name'] != manifest or asset[0].get('digest') != 'sha256:'+meta['files'][manifest]['sha256']:
            raise ValueError('Uploaded channel manifest did not match')
        if current['draft']:
            publisher.command('gh', 'api', '--method', 'PATCH', f"repos/{publisher.REPO}/releases/{current['id']}",
                              '-F', 'draft=false', '-F', 'prerelease=true', '-f', 'make_latest=false')
        confirmed = temp/'confirmed'
        confirmed.mkdir()
        publisher.command('gh', 'release', 'download', publisher.preparer.CHANNEL, '--repo', publisher.REPO,
                          '--pattern', manifest, '--dir', str(confirmed))
        if (confirmed/manifest).read_bytes() != expected.read_bytes():
            raise ValueError('Public channel readback differs')
    if publisher.api('releases/latest')['id'] != stable['id']:
        raise ValueError('The stable release changed')
    proof = {'published': True, 'version': meta['version'], 'sourceCommit': meta['sourceCommit'],
             'validationRun': QA_RUN, 'validationJobs': sorted(QA_JOBS),
             'channel': publisher.preparer.CHANNEL, 'oldStablePreserved': stable['tag_name'],
             'apkSha256': meta['files'][f"DM-AGRO-Professional-{meta['version']}.apk"]['sha256']}
    output = Path('.qa/professional-publication.json')
    output.parent.mkdir(exist_ok=True)
    output.write_text(json.dumps(proof, indent=2)+'\n')
    print(json.dumps(proof))


if __name__ == '__main__':
    main()
