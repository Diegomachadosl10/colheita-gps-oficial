# Melhorias sobre o aplicativo existente

Diego pediu continuar sobre o DM AGRO atual e priorizou GPS/mapas. A correção parte da produção 2.2.8 em uma branch própria, sem introduzir o namespace ou as preferências da Professional Beta. A produção, os dados e a branch Beta permanecem preservados.

O botão GPS antes centralizava a visualização uma única vez. Agora permite acompanhar o deslocamento, mantendo zoom e rotação, e exibe “Seguindo” enquanto ativo. Pode ser acionado antes da primeira posição: aguardará uma posição atual dentro da cobertura do mapa. Uma posição antiga ou fora da cobertura não desloca a visualização. Ao tocar no mapa ou ativar pintura/medição, o acompanhamento pausa imediatamente, preservando o controle da edição. No modo de edição, o botão continua oferecendo a centralização manual existente.

A mensagem distingue mapa sem georreferência, localização fora da cobertura e perda de sinal por satélite. Os PDFs e suas coordenadas não são reescritos. O receptor continua usando GPS_PROVIDER do Android independentemente de internet; essas mudanças não melhoram por software a precisão física informada pelo receptor nem substituem a verificação no campo.

Foram acrescentados cenários automatizados de acompanhamento, recuperação de sinal, movimento fora do mapa, pausa ao tocar/editar e conservação de zoom, rotação, coordenadas e pinturas. O teste nativo existente foi ampliado para verificar o mapa acompanhando posições fictícias, com Wi-Fi e dados móveis desligados.

## Validação concluída

[Actions 46196098821](https://github.com/Diegomachadosl10/colheita-gps-oficial/actions/runs/46196098821), código `11da60e6c890ea200d36d20249c0de48a7bcf8f5`: os três jobs foram aprovados. Foram executados **299 testes Android**, sem falhas, erros ou testes ignorados; os dez casos novos cobrem cinco cenários nas APIs 28 e 35, incluindo os controles reais da tela. Compilação do aplicativo e lint aprovados, com zero erros e 131 avisos. O teste nativo executou um cenário no Android API 35, usando posições fictícias e rádios de internet desligados. Também passaram 18 testes do serviço e nove dos scripts Python. Os totais Android e lint foram conferidos nos XMLs dos relatórios; o teste nativo foi conferido no log de execução, além do estado final do job.

Isso valida o comportamento automatizado do acompanhamento e da recuperação do provedor; não comprova a precisão física do receptor no celular de Diego em condições reais de campo. Nenhuma conta real ou dado operacional foi usado.

Nenhuma atualização foi publicada nesta etapa. A distribuição permanece dependente da recuperação da assinatura original, além de compilação/testes e preparação de versão e canal compatíveis.
