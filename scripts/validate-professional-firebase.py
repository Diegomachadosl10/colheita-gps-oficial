#!/usr/bin/env python3
"""Reject a demo or another Android registration before compiling a distributable app."""
import argparse
import json
from pathlib import Path
import re

PACKAGE = 'com.dmagro.operacional'
PROJECT = 'dm-agro-c0e04'

def validate(path):
    data = json.loads(Path(path).read_text())
    if data.get('project_info',{}).get('project_id') != PROJECT:
        raise ValueError('A configuração não pertence ao projeto DM AGRO')
    if str(data['project_info'].get('project_number')) != '452186413375':
        raise ValueError('Número do projeto Firebase diferente')
    clients = [c for c in data.get('client',[]) if c.get('client_info',{}).get('android_client_info',{}).get('package_name') == PACKAGE]
    if len(clients) != 1:
        raise ValueError('Cadastre com.dmagro.operacional como outro aplicativo Android no Firebase')
    info = clients[0].get('client_info',{})
    if not re.fullmatch(r'1:452186413375:android:[a-f0-9]{16,64}', info.get('mobilesdk_app_id','')):
        raise ValueError('Registro Android incompleto')
    if not any(re.fullmatch(r'AIza[A-Za-z0-9_-]{35}',k.get('current_key','')) for k in clients[0].get('api_key',[])):
        raise ValueError('Chave de configuração do cliente ausente ou inválida')
    # This checks shape/project/package only. It cannot prove server registration or deployed rules.
    return info['mobilesdk_app_id']

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('configuration')
    args = parser.parse_args()
    validate(args.configuration)
    print('Projeto e pacote conferidos. A autenticação e as regras reais ainda exigem homologação.')
