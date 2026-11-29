# Novo DM AGRO Professional

Autorização em 29/11/2026: novo aplicativo, nova assinatura permanente e início sem importar dados antigos. O código das funções já testadas serve de base; o aplicativo anterior e seus canais permanecem separados.

## Identidade e assinatura

- Pacote novo: com.dmagro.operacional.
- Nome inicial: DM AGRO Beta — Gestão Operacional Agrícola.
- Versão inicial candidata: 1.0.0-beta.1, código 1.
- Certificado público: 05bfba9113f17fd8e68e16936e8f0337183668c00b4f03cfdbf3a8091fc3b5bf.
- Backup privado autorizado e salvo no Drive do titular. Conferida permissão exclusiva de proprietário, baixado o arquivo remoto e verificados integridade e certificado recuperado. Nenhum segredo acompanha este documento ou o repositório.

## Entrega solicitada

Uma empresa inicial gratuita, login/aprovações seguros e papéis de administrador, supervisor, operador, tratorista e ajudante. Tema claro/escuro, abertura própria, painel de dados reais, ferramentas legíveis, funcionamento offline e fila de sincronização. Mapas georreferenciados com GPS, rotação, polígonos e compartilhamento; estoque livre com mapas/fotos e PDF separado; relatórios de turno; equipamentos e pendências; ocorrências; caminhões por dia/turno; equipes/frentes editáveis; calendário; indicadores; IA local confirmada; configurações e feedback.

Não importar dados ou ativar cobranças. Funções planejadas ou não homologadas não devem aparecer como concluídas. Outras empresas ficam somente na arquitetura futura.

O projeto Firebase pode reconhecer uma credencial de matrícula já existente no Authentication. Isso não importa os dados nem aprovações do app antigo: o perfil Professional é novo e depende da aprovação correspondente. Nesse caso, entrar com a credencial existente permite concluir o novo cadastro. Não excluir a conta compartilhada para contornar matrícula já cadastrada, pois isso poderia afetar o acesso ao aplicativo anterior.

## Andamento verificável

- Implementado: branch/pasta independentes, identidade Android nova, espaço `ambientes/professional`, arquivos e preferências próprios, vetor original de abertura/ícone, temas claro e noturno, painel com dados disponíveis, equipamentos, equipes, relatórios e assistente local opcional com revisão antes de salvar.
- Implementado: diretório editável de frentes, com nomes e status separados dos registros operacionais. Renomear mantém identificadores; arquivar impede novos cadastros e preserva o histórico. Somente Diego edita o catálogo; gravações exigem confirmação do servidor, revisão e comparação de versão. Primeiro são criadas as credenciais; depois a pessoa autenticada escolhe frente, turno e perfil. Nenhum catálogo, documento de usuário ou operação é consultável anonimamente.
- Implementado: GPS direto do receptor por satélite, acompanhamento que preserva zoom/rotação, pausa do acompanhamento ao tocar no mapa, distinção entre sinal antigo/impreciso/fora da georreferência. A queda de Wi-Fi/dados não reinicia a assinatura de localização. Mapas já importados e pinturas ficam locais.
- Assinatura: chave permanente nova, backup privado autorizado no Drive, download remoto conferido por hash, certificado recuperado e operação de assinatura/verificação com a chave privada aprovada. Nenhum segredo em Git, APK, artefatos ou logs.
- Entrega preparada: candidato release sem assinatura via Actions, conferência de configuração Firebase do pacote novo, preparação de APK previamente assinado e publicador separado. Tags `professional-v...` e feed `professional-channel/dm-agro-professional-update.json`; pré-versões nunca são marcadas como a versão estável mais recente. Falta executar esse fluxo com um APK real homologado.
- Transparência: aviso de privacidade acessível nas Configurações; feedback passa pela conferência e escolha de destinatário do usuário. Nenhum envio automático de feedback, cobrança ou contratação de serviço.

## Validação e limites

Validação final [46277284843](https://github.com/Diegomachadosl10/colheita-gps-oficial/actions/runs/46277284843), commit `f03d485`: 438 testes Android aprovados, sem falhas ou testes ignorados; quatro testes nativos Android API 35 aprovados; 72 verificações de regras emuladas (28 estáveis, 28 de compatibilidade e 16 Professional) e 61 de serviços/publicação (18 estáveis, 22 Professional e 21 Python) aprovadas. Lint: nenhum erro fatal/erro; 139 avisos, principalmente internacionalização, gravação síncrona de preferências e alocações em desenho. Esses avisos não foram ocultados.

As prévias visuais usam dados fictícios. Testes de localização injetam posições conhecidas e não substituem medição física do aparelho no campo. Nenhuma execução de emulador implanta regras ou comprova o login na infraestrutura real.

A interpretação de texto do assistente é um parser local para relatos operacionais definidos, não um modelo de linguagem geral. Ele pede correção em casos ambíguos; voz depende do reconhecedor Android e pode precisar de conexão. Não há escuta contínua ou pintura por voz. Mapas e fotos podem ser escolhidos no formulário, sem anexos inventados.

Indicadores usam apenas dados ativos da equipe selecionada. Texto livre não vira zero, e produtividade é ponderada pela área numérica comparável. Área colhida global permanece pendente de classificação e prevenção de soma duplicada entre mapas; o mapa mantém a medição das suas áreas destacadas. Os turnos A/B/C continuam com os horários definidos por Diego; turnos personalizados são evolução pendente.

## Pendências para disponibilizar

1. Registrar `com.dmagro.operacional` como outro app Android no Firebase `dm-agro-c0e04`, obter configuração legítima e colocá-la em `app/src/release/google-services.json`. O arquivo de debug é exclusivamente fictício. Não basta trocar o package_name no arquivo antigo.
2. Conferir e implantar as regras candidatas para o namespace novo, preservando o bloco estável; homologar cadastro, aprovação, acesso offline e sincronização no ambiente real. A conexão desta tarefa ainda não tem administração do Firebase.
3. Homologar o Worker independente e avisos; `notificationsReady` e `credentialChangesReady` permanecem desligados. Não prometer notificações ou correções de credenciais por servidor enquanto não estiverem configuradas.
4. Compilar candidato release, assinar com a chave permanente recuperável, verificar pacote/certificado/versão e instalar em teste. O auxiliar `scripts/sign-professional.py` verifica o hash do candidato, recusa APK debug/de outro pacote e assina localmente usando arquivos de senha temporários restritos, sem imprimir ou enviar a chave ao GitHub. A existência desse auxiliar não significa que o APK já foi assinado. Validar nova instalação vazia e atualização consecutiva da nova linha com a mesma assinatura, antes da primeira distribuição.
5. Publicar somente o novo APK e seu feed após as verificações. Nenhum arquivo da chave acompanha a publicação. A primeira instalação do novo app é separada do aplicativo anterior; as futuras atualizações da nova linha serão feitas pelo próprio novo app.

Nenhum APK novo foi publicado nesta etapa. Os dados e o aplicativo anterior não foram apagados.
