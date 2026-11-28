# Diagnóstico da assinatura permanente

O ambiente de execução de 28/11 retomou sem o checkout e sem o arquivo privado que existia no workspace anterior. Os commits foram recuperados do GitHub. A ausência do arquivo neste ambiente não prova perda de todas as cópias da chave; a disponibilidade no segredo protegido precisa ser verificada separadamente.

O workflow `signing-readiness.yml` é independente da auditoria Beta e não gera APK nem faz publicação. Executa somente na branch de desenvolvimento do repositório autorizado, com permissão `contents: read`, sem artefatos. Testa o diagnóstico com dados fictícios antes de consultar o segredo `ANDROID_UPDATE_KEYSTORE_BASE64`.

O helper `.github/scripts/check-signing.py` devolve somente um estado conhecido: ausente, inválido, não legível, certificado diferente ou certificado conferido. Quando há segredo, decodifica em pasta temporária privada, aplica modo 0600 e consulta somente o certificado da entrada usada pelo build atual. A saída do subprocesso e eventuais exceções não são publicadas. O segredo original não é repassado ao subprocesso e o diretório temporário é removido ao sair.

Os quatro testes do helper verificam rejeição de entradas inválidas/certificados diferentes, exigência de uma entrada com chave privada, permissão/limpeza do temporário, ausência do segredo no subprocesso e supressão de saídas/exceções sensíveis. Foram aprovados localmente; a disponibilidade real será registrada após execução do workflow.

Uma conferência positiva do certificado não substitui assinar e verificar o APK final. Uma conferência negativa mantém a distribuição bloqueada: recuperar a chave **já existente**, sem gerar outra assinatura e sem solicitar seu envio pelo chat. Não tratar APK assinado com chave descartável do runner como atualização compatível.

## Resultado confirmado em 28/11

[Actions 46172841688](https://github.com/Diegomachadosl10/colheita-gps-oficial/actions/runs/46172841688), código `d92b7da692faa0c2c1379f8a7fb7d8e2bd093051`: os quatro testes do diagnóstico passaram. O passo de disponibilidade devolveu **ausente**, interrompendo o job com código 1. Portanto, a assinatura não está disponível ao workflow pelo segredo esperado; isso não é falha de compilação Android. A auditoria de aplicativo/checkpoint no [run 46172120333](https://github.com/Diegomachadosl10/colheita-gps-oficial/actions/runs/46172120333) passou separadamente, nos quatro jobs.

Diego informou não saber onde guardou uma cópia. Foram consultadas todas as branches/tags remotas disponíveis sem trocar o checkout Beta. A busca por nomes de arquivos de keystore no histórico alcançável não encontrou cópia. Uma inspeção de 786 blobs Git de até 300 KiB também não identificou os cabeçalhos de keystore pesquisados, binários ou codificados em blocos Base64 contíguos. Isso não certifica ausência de qualquer formato/representação de segredo.

Também foram conferidos 30 ZIPs de código das releases e o APK atual 2.2.8: nenhum candidato foi identificado pelos nomes/extensões e formatos pesquisados. Os arquivos foram lidos em pasta privada fora do repositório, sem publicar conteúdo. Os nomes dos artefatos e os metadados dos caches do Actions não indicaram backup específico da assinatura; não se concluiu que todo conteúdo desses caches foi inspecionado.

O arquivo privado que existia em `/workspace/dm-agro-build-tools/assinatura-permanente/dm-agro.keystore` e o keystore de debug padrão não estão presentes neste ambiente. A API do ambiente o informa conectado/em execução; isso não prova retenção dos arquivos do runtime anterior. Não afirmar perda definitiva de todas as cópias, nem tentar recriar a chave a partir do certificado público do APK.

O próximo passo de recuperação é localizar uma cópia original em arquivos privados do titular ou recuperar o workspace anterior pelo provedor. Se for encontrado um arquivo com nome compatível, conferir seu certificado contra `scripts/android-signing.sha256` antes de considerá-lo a assinatura correta. Manter a chave fora do chat, Git, logs e artefatos públicos. A versão estável permanece disponível e nenhuma atualização substituta foi distribuída.

### Conferência adicional e pedido ao provedor

Diego informou que não encontrou o arquivo no celular. A busca somente por nomes nas pastas acessíveis `/workspace`, `/tmp` e na home do usuário do agente também não encontrou arquivos `.keystore`, `.jks`, `.p12` ou `.pfx`. A busca por esses nomes no Google Drive conectado, incluindo arquivos acessíveis compartilhados, não retornou candidato. Não foram lidos conteúdos dos mapas encontrados por termos amplos nem adicionados seus dados ao repositório.

Não há, nas ferramentas disponíveis nesta conversa, uma operação para restaurar um snapshot dos arquivos do runtime anterior. A existência de backup pelo provedor ainda não foi confirmada. O pedido abaixo está preparado para o titular encaminhar ao suporte da OpenAI; nenhum chamado foi aberto ou mensagem enviada em seu nome:

> Na tarefa de desenvolvimento do DM AGRO, o ambiente voltou sem os arquivos anteriores. Preciso verificar se há backup ou snapshot do arquivo `/workspace/dm-agro-build-tools/assinatura-permanente/dm-agro.keystore`, usado na assinatura da versão 2.2.8 em 28/11/2026. É possível recuperá-lo no workspace privado? Não enviar o conteúdo da chave pelo chat. O objetivo é preservar a assinatura dos aplicativos já instalados, não criar uma nova chave.

A recuperação pelo provedor não é garantida. Enquanto não houver uma cópia válida, não é possível produzir uma nova atualização Android compatível com a assinatura fixada. Isso não remove o aplicativo atual nem altera seus dados. O desenvolvimento e a homologação restantes do Beta continuam separados dessa pendência de distribuição.

### Busca ampliada autorizada

Diego pediu ampliar a busca pelo agente. Foram consultados quatro repositórios antigos relacionados ao projeto; a API confirmou que estão vazios (HTTP 409), sem material para recuperar. As buscas pelos nomes técnicos nos arquivos vinculados ao ChatGPT e nos anexos do e-mail conectado não retornaram candidato. Não foram lidos corpos de e-mail ou conteúdos de mapas. Também não foi encontrado candidato nas pastas de artefatos acessíveis do runtime ou na lixeira do Drive conectado.

A consulta de metadados de segredos do repositório retornou HTTP 403; não autoriza concluir que não exista nenhum segredo sob qualquer nome. A API de ambientes de publicação retornou zero ambientes. O certificado público extraído do APK 2.2.8 corresponde ao pin fixado e identifica `Android Debug`, com início de validade em 09/11/2026 às 15:04:55 UTC. Isso é compatível com uma chave de depuração gerada automaticamente, sem provar qual processo a criou; não permite reconstruir a chave privada.

A revisão automática inicialmente recusou a execução da busca por nomes alternativos em segredos protegidos. A rotina não foi executada nessa tentativa. Após explicar o escopo e o motivo da autorização, Diego autorizou explicitamente a verificação dos 12 nomes preparados, sem exibir valores, gerar chave/APK ou publicar atualização.

[Actions 46178381320](https://github.com/Diegomachadosl10/colheita-gps-oficial/actions/runs/46178381320), código `e4d92448b137a126049bc21fcb5583991eebaabb`: o job de presença executou com sucesso e registrou **zero nomes alternativos disponíveis**. A validação de certificado foi pulada por não haver candidato. Apenas indicadores de presença chegaram ao processo de busca; não houve enumeração dos valores de todos os segredos, exposição de chave/senha ou produção de APK.

A rotina temporária de busca foi removida da branch após a conferência, conforme a autorização. Seu código revisável permanece no commit da execução, sem valores privados. Esse resultado cobre somente os 12 nomes conhecidos verificados; a assinatura continua não recuperada. As limitações de distribuição e a necessidade de uma cópia original válida permanecem.

### Atendimento solicitado e conferência dos backups

Posteriormente, Diego autorizou o assistente a procurar atendimento diretamente. Foi enviado e conferido em Enviados, pelo Gmail conectado, um pedido ao endereço de suporte indicado pela OpenAI para incidentes do Codex. A tentativa inicial com identificadores internos e caminhos privados foi bloqueada pela revisão automática; o pedido efetivamente enviado não contém esses dados, chaves ou senhas. A confirmação de envio não é protocolo de atendimento nem confirmação de recuperação; não havia resposta confirmada ao registrar esta etapa. O texto anterior preparado para encaminhamento descreve a situação antes desse envio.

Diego lembrou que haviam sido feitos backups. Os pacotes ZIP de código e os bundles Git confirmam cópias do código/histórico. A pasta privada de assinatura do workspace anterior também era uma cópia local, mas isso não comprova retenção em outro ambiente ou backup externo recuperável.

A investigação adicional abriu os **61 artefatos disponíveis do GitHub Actions**, incluindo os APKs dentro dos ZIPs, e o **bundle de histórico da release 2.2.7**. Todos os 61 arquivos foram baixados pela ferramenta oficial e lidos em pasta privada fora do repositório. A busca por extensões de keystore nos arquivos ZIP e por cabeçalhos de JKS/JCEKS/PKCS12 ou blocos Base64 contíguos em entradas de até 300 KiB não identificou candidato. No bundle foram inspecionados 604 blobs de até 300 KiB, entre 1.833 objetos, também sem candidato. Essa verificação é limitada aos formatos e tamanhos pesquisados; não prova ausência de toda representação possível de segredo. Os caches de compilação tiveram somente seus metadados conferidos; seus conteúdos não foram abertos.

Nenhum conteúdo desses backups, chave, URL temporária de download ou dado operacional foi adicionado ao Git ou distribuído. A assinatura permanece não recuperada; nenhuma chave substituta ou atualização foi produzida nesta investigação.
