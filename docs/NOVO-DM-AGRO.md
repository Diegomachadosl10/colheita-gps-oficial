# Novo DM AGRO Professional

## Orientação atual: uso pessoal

Em 29/11/2026, depois da primeira entrega, Diego decidiu usar somente a nova Beta pessoalmente e retirar a escolha de frente. Cancelou a tentativa de tornar o repositório privado e pediu mantê-lo aberto. O app antigo de assinatura perdida foi aposentado para distribuição.

As 31 releases antigas e as duas releases Professional foram convertidas em rascunhos recuperáveis; seus downloads e feeds publicados foram retirados. Os quatro publicadores automáticos estão pausados. Nenhum banco, usuário Firebase, arquivo instalado, código histórico ou backup de assinatura foi apagado. O código e os APKs já gravados no histórico Git continuam públicos enquanto o repositório estiver aberto; retirar releases não torna o repositório privado.

A Beta 2 pessoal remove a escolha de frente na entrada, o botão de troca, Equipes, gestão de frentes e pedidos de cadastro na interface. Reutiliza os mesmos caminhos de dados da Beta: uma área já usada é mantida e a escolha interna fica salva por conta. Havendo várias áreas locais anteriores sem uma escolha salva, abre a mais recentemente modificada e conserva as demais, sem misturá-las nem apagá-las. A conta continua sujeita às permissões existentes; nenhuma senha ou aprovação é dispensada pela simplificação visual.

A Beta pessoal `1.0.0-beta.2` (código 2) foi entregue separadamente no Drive com acesso somente do proprietário, sem reativar releases públicas. O arquivo remoto foi baixado novamente e conferido por tamanho, SHA-256 e certificado; usa a mesma assinatura permanente da Beta 1. Os registros da primeira publicação abaixo são históricos; não usar os links antigos como canal ativo.

Validação da Beta 2: [Actions 46309699540](https://github.com/Diegomachadosl10/colheita-gps-oficial/actions/runs/46309699540), commit `dd753b585e463c34c3b870c5dede7dbb7ed5a57a`, 452 testes Android aprovados sem falhas, erros ou ignorados; quatro testes nativos Android aprovados; lint sem erros e 140 avisos. Os testes novos verificam manutenção dos mapas nos caminhos existentes, estabilidade da área por conta e respeito às permissões. Pacote/certificado da Beta 1 e da Beta 2 foram comparados e o código da versão aumentou de 1 para 2. A instalação física da atualização 1→2 ainda depende do aparelho do usuário; não foi apresentada como testada nesta execução.

Autorização em 29/11/2026: novo aplicativo, nova assinatura permanente e início sem importar dados antigos. O código das funções já testadas serve de base; o aplicativo anterior e seus canais permanecem separados.

## Correções pessoais 1.0.1 — 01/12/2026

- Fotos: o visualizador oferece Excluir com confirmação. A foto sai da galeria e fica na Lixeira de fotos, com opção Restaurar. O arquivo original é conservado para não quebrar anexos de pendências, estoques, relatórios ou rascunhos; a lixeira é local e não altera registros sincronizados. Cancelar a confirmação mantém a foto na galeria.
- Início: retirados os textos Uso pessoal do cabeçalho, da saudação e da abertura. Isso altera somente a apresentação; a distribuição continua pessoal e privada.
- Equipamentos: Excluir só pendências permite selecionar itens, selecionar todas e confirmar a exclusão. O equipamento continua cadastrado. Somente os IDs selecionados do equipamento informado são arquivados; peças, outros equipamentos e itens já excluídos ficam intactos. Informações e anexos continuam no histórico; a função exige supervisor/administrador.
- Pintura: uma única barra discreta no rodapé substitui as duas faixas e o botão flutuante. No modo normal oferece Pintar, Desfazer, Refazer e Mais; ao marcar contornos oferece + Ponto, Voltar, Concluir e Mais. Cancelar contorno fica em Mais e pede confirmação quando há pontos. Cor, transparência, medidas, compartilhamento e GPS continuam disponíveis.
- Versão 1.0.1, código 4; pacote, assinatura, dados existentes e permissões preservados. Nenhuma regra Firebase ou publicação pública é alterada por estas correções.

Validação do código `d607a178554deaee8680dc4623ba8e1a7aca031d`: [auditoria 46631660599](https://github.com/Diegomachadosl10/colheita-gps-oficial/actions/runs/46631660599) aprovada, com 486 testes automatizados e cinco testes nativos Android API 35, todos sem falhas, erros ou ignorados. Lint com zero erros e 144 avisos. Os novos testes cobrem cancelar/excluir/restaurar foto mantendo o anexo, seleção e confirmação de pendências, bloqueio do operador, proteção de equipamento/peças/outros itens e barra única com desfazer/refazer de ponto e cancelamento de contorno. As prévias do início sem os rótulos e do mapa com barra única foram conferidas usando dados fictícios. Regras e serviços também passaram em ambiente de teste, sem alteração do Firebase real.

O [candidato 46631788448](https://github.com/Diegomachadosl10/colheita-gps-oficial/actions/runs/46631788448) terminou aprovado. O APK 1.0.1 foi assinado localmente com a chave permanente; pacote, nome DM AGRO, código 4, ausência de modo debug e certificado foram conferidos e comparados com a versão de código 3. O arquivo foi entregue no Drive com permissão exclusiva de proprietário, baixado novamente e verificado por tamanho, hash e certificado. SHA-256: `6a236bee560e146540a5fa2450ac87f560dc2122421e4758d07cfc9f19fc88bb`; tamanho: 10.382.492 bytes. A instalação física 3→4 no celular do titular não foi realizada nesta execução. Nenhum APK novo, link privado ou material de assinatura foi adicionado ao Git; os publicadores continuam pausados.

## Atualização pessoal 1.0.0 — 30/11/2026

O nome instalado passa a **DM AGRO**, versão `1.0.0`, código 3. Mantém pacote, certificado permanente, preferências e caminhos da Beta pessoal; não requer desinstalação. As frentes e os turnos deixam de aparecer nas ferramentas e nos compartilhamentos. Os identificadores internos permanecem para não romper dados locais ou sincronização; isso não é uma migração nem uma exclusão de registros.

- Envios: mensagens, imagens e PDFs gerados ficam sem DM AGRO/Colheita GPS e sem agrupamentos de frente/turno. Tabelas antigas perdem somente as colunas de agrupamento, preservando o alinhamento das informações. O conteúdo original de mapas de terceiros não é adulterado.
- Câmera: acesso nos formulários e pelo atalho Foto, captura em arquivo completo, correção da orientação e redução de resolução para limitar memória. A recompressão remove metadados de software/localização da captura. A galeria permite conferir e enviar fotos. O destino e o rascunho são guardados antes de abrir a câmera; cancelamento não apaga anexos existentes.
- Mapas: toque para marcar contornos, ferramentas Mover/Pintar/Desfazer/Refazer, cor e transparência em uma única confirmação. Contornos novos incompletos têm rascunho recuperável; traçados cruzados ou degenerados são recusados. A edição preserva polígonos vizinhos e mantém a área original salva até a confirmação. Coordenadas/georreferência não são modificadas.
- GPS: com permissão precisa previamente concedida, antecipa a busca por satélite durante até dois minutos em primeiro plano. Ao abrir o mapa, continua a mesma busca; a tela permanece acordada. Uma posição antiga aparece como referência antiga, sem ser tratada como posição atual. Reiniciar a busca é explícito, e sair do app interrompe o receptor. O aviso de privacidade explica esse uso.
- Visual: azul-petróleo e areia, modo escuro preservado, atalhos Mapa/Pendência/Foto e ferramentas antes do resumo. Estoque e pendências mantêm os registros anteriores.
- Registros diários: caminhões usam data de chegada/saída e histórico, sem reiniciar no limite de turno; veículos aguardando continuam visíveis. Chuva e relatórios usam títulos sem turnos.

A validação automatizada não mede o tempo real de aquisição de satélites no celular de Diego. A primeira posição ainda depende do receptor, da permissão precisa e de céu visível; funcionamento offline não significa localização instantânea. A instalação física desta atualização também precisa ser distinguida da comparação automatizada de pacote, versão e certificado.

Validação do código `9ca0cc00c893d9de69e0faf5c1ac9087c2326043`: [auditoria 46512159146](https://github.com/Diegomachadosl10/colheita-gps-oficial/actions/runs/46512159146) integralmente aprovada. Foram 478 testes automatizados sem falhas, erros ou ignorados e cinco testes nativos Android API 35 aprovados, incluindo a normalização de JPEG com orientação EXIF. Lint: zero erros e 144 avisos, mantidos no relatório. As prévias claras/escuras e a imagem de pendência sem marca foram conferidas visualmente; usam dados fictícios. Regras em emuladores isolados e verificações de serviços também passaram, sem alterar o Firebase real.

O [candidato 46512288980](https://github.com/Diegomachadosl10/colheita-gps-oficial/actions/runs/46512288980) também terminou aprovado. O APK foi assinado localmente com o certificado permanente, conferido por pacote, código 3, versão 1.0.0, nome DM AGRO e ausência de modo debug. Foi entregue no Drive com permissão exclusiva de proprietário; o arquivo remoto foi baixado novamente e conferido por tamanho, SHA-256 e certificado. SHA-256 do APK: `6683a9715885f8c8ac6ed4cdf5f4f30b84cac9661a0d4e9730612a8ffe7c0e43`; tamanho: 10.378.396 bytes. A assinatura coincide com a Beta pessoal de código 2. Nenhum APK novo, link privado ou material de assinatura acompanha o Git.

Esta entrega permanece pessoal, sem reativar feeds ou releases públicos. Os registros de publicação inicial mais abaixo são históricos.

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
- Entrega preparada: candidato release sem assinatura via Actions, conferência de configuração Firebase do pacote novo, preparação de APK previamente assinado e publicador separado. Tags `professional-v...` e feed `professional-channel/dm-agro-professional-update.json`; pré-versões nunca são marcadas como a versão estável mais recente. O APK real da primeira Beta já foi compilado e assinado; o publicador exige também instalação assinada e verificações offline em Android antes de liberar a versão.
- Transparência: aviso de privacidade acessível nas Configurações; feedback passa pela conferência e escolha de destinatário do usuário. Nenhum envio automático de feedback, cobrança ou contratação de serviço.

## Validação e limites

O código do APK é o commit `0e7b1473fa9090d18673329b6d74f926abf8e848`. A [compilação candidata 46300696259](https://github.com/Diegomachadosl10/colheita-gps-oficial/actions/runs/46300696259) passou: 442 testes Android sem falhas/erros/ignorados, quatro testes nativos Android API 35, 72 verificações de regras emuladas e 61 de serviços/publicação. Lint: zero erros e 140 avisos; os avisos do relatório permanecem visíveis. Os commits de entrega seguintes não alteram app, backend, regras, Gradle ou pin do certificado usados nesse APK.

A configuração do novo app foi obtida do registro Android real no Firebase; os certificados públicos foram registrados somente nesse app. Não há chave administrativa no código. As regras de `firebase/firestore.beta.rules` foram publicadas, após autorização explícita de Diego, exclusivamente com `--only firestore:rules`, e lidas novamente do servidor. Correspondem exatamente à revisão aprovada; o bloco estável antigo foi preservado. O índice frente/papel/solicitação está pronto.

Homologação real com o SDK cliente: 19 verificações aprovadas, incluindo cadastro pendente sem autoaprovação, isolamento entre frentes, restrições do operador, conclusão pelo supervisor, rejeição de revisão antiga e proibição de exclusão direta. As três contas fictícias e os cinco documentos criados foram removidos ao terminar; nenhum registro operacional antigo foi alterado. A verificação com SDK cliente não equivale a login manual em cada modelo de celular.

As prévias usam dados fictícios. Testes de localização injetam posições conhecidas e não substituem medição física do aparelho no campo. Não há promessa de sinal ou precisão onde o receptor não consegue obter posição.

A interpretação de texto do assistente é um parser local para relatos operacionais definidos, não um modelo de linguagem geral. Ele pede correção em casos ambíguos; voz depende do reconhecedor Android e pode precisar de conexão. Não há escuta contínua ou pintura por voz. Mapas e fotos são escolhidos no formulário, sem anexos inventados.

Indicadores usam apenas dados ativos da equipe selecionada. Texto livre não vira zero, e produtividade é ponderada pela área numérica comparável. Área colhida global permanece pendente de classificação e prevenção de soma duplicada entre mapas; o mapa mantém a medição das suas áreas destacadas. Os turnos A/B/C continuam com os horários definidos por Diego; turnos personalizados são evolução pendente.

## Instalação assinada e publicação

O APK real está preparado em `professional-release`, com hash, notas, manifesto de atualização e vínculo ao commit compilado. O publicador verifica novamente assinatura, identidade e origem; somente publica quando a auditoria e a instalação em Android terminam com sucesso. Não publica APK de debug ou chave descartável.

O teste de instalação utiliza exclusivamente um emulador vazio: instala o release, verifica certificado e FileProvider privado, reinstala preservando preferências/arquivo e faz atualização de uma cópia interna de código 0 para o APK público exato de código 1. Essa cópia altera somente o versionCode no manifesto; não representa uma versão funcional anterior nem é anexada à release. Os testes nativos rodam com Wi-Fi/dados desativados e modo avião ligado; uma cópia com outra assinatura precisa ser rejeitada pelo Android. Os APKs em `professional-qa` são instrumentos de teste, nunca o aplicativo para usuários. Nenhuma chave privada é enviada ao runner.

**Publicado em 29/11/2026:** [APK 1.0.0-beta.1](https://github.com/Diegomachadosl10/colheita-gps-oficial/releases/download/professional-v1.0.0-beta.1/DM-AGRO-Professional-1.0.0-beta.1.apk) e [canal exclusivo](https://github.com/Diegomachadosl10/colheita-gps-oficial/releases/download/professional-channel/dm-agro-professional-update.json), em pré-versões. O manifesto público respondeu HTTP 200 e foi comparado byte a byte com o pacote aprovado. O APK publicado foi baixado novamente: hash, tamanho e certificado permanentes conferidos. O latest antigo segue `v2.2.8`.

Os cinco jobs de validação da [execução 46304140561](https://github.com/Diegomachadosl10/colheita-gps-oficial/actions/runs/46304140561) passaram, incluindo a instalação assinada, retenção de preferências/arquivo na atualização 0→1, rejeição de assinatura estrangeira e quatro testes nativos em modo avião. A etapa de publicação enviou e publicou o APK, mas seu GITHUB_TOKEN recebeu HTTP 403 na criação de releases, mesmo declarando Contents: write. A conta conectada autorizada criou os rascunhos; o Actions fez os uploads e a publicação. A [finalização 46305768685](https://github.com/Diegomachadosl10/colheita-gps-oficial/actions/runs/46305768685) passou, verificou os cinco jobs anteriores, a ausência de mudanças no aplicativo, os anexos e o manifesto, e preservou o latest antigo. O resultado completo está em [PROFESSIONAL-PUBLICADO.json](beta/PROFESSIONAL-PUBLICADO.json). Não apresentar a execução original como inteiramente verde: a criação inicial foi concluída pela conexão autorizada.

Para a próxima versão, compilar/testar no Actions, assinar localmente com a mesma chave privada recuperável e preparar pacote/manifesto. Criar a tag e o rascunho `professional-v...` no commit compilado com a conexão GitHub autorizada antes de disparar o publicador; não depender do token limitado para criar releases. O canal já existe e pode receber o manifesto validado da versão seguinte. Não exportar tokens ou chaves para contornar permissões. O finalizador em `delivery/` é exclusivo da primeira Beta e não deve ser usado para publicar outra versão.

A primeira instalação do novo app é separada do aplicativo anterior; futuras atualizações usarão o próprio novo app. Não é necessário desinstalar o anterior. Como autorizado, dados e aprovações começam novos.

## Evoluções ainda pendentes

- Worker independente para avisos e recuperação de credenciais não foi homologado/implantado; `notificationsReady` e `credentialChangesReady` permanecem desligados.
- Turnos personalizados e área colhida global conforme os limites descritos acima.
- Piloto com o aparelho real no campo, especialmente aquisição de satélites e precisão do mapa importado.
- Estrutura comercial, painel web, outras empresas e cobranças continuam fora da Beta gratuita atual.
