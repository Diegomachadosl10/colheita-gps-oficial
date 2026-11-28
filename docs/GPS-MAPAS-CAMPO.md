# Melhorias sobre o aplicativo existente

Diego pediu continuar sobre o DM AGRO atual e priorizou GPS/mapas. A correção parte da produção 2.2.8 em uma branch própria, sem introduzir o namespace ou as preferências da Professional Beta. A produção, os dados e a branch Beta permanecem preservados.

O botão GPS antes centralizava a visualização uma única vez. Agora permite acompanhar o deslocamento, mantendo zoom e rotação, e exibe “Seguindo” enquanto ativo. Pode ser acionado antes da primeira posição: aguardará uma posição atual dentro da cobertura do mapa. Uma posição antiga ou fora da cobertura não desloca a visualização. Ao tocar no mapa ou ativar pintura/medição, o acompanhamento pausa imediatamente, preservando o controle da edição. No modo de edição, o botão continua oferecendo a centralização manual existente.

A mensagem distingue mapa sem georreferência, localização fora da cobertura e perda de sinal por satélite. Os PDFs e suas coordenadas não são reescritos. O receptor continua usando GPS_PROVIDER do Android independentemente de internet; essas mudanças não melhoram por software a precisão física informada pelo receptor nem substituem a verificação no campo.

Foram acrescentados cenários automatizados de acompanhamento, recuperação de sinal, movimento fora do mapa, pausa ao tocar/editar e conservação de zoom, rotação, coordenadas e pinturas. O teste nativo existente foi ampliado para verificar o mapa acompanhando posições fictícias, com Wi-Fi e dados móveis desligados. A execução e os resultados serão registrados depois da validação no Actions.

Nenhuma atualização foi publicada nesta etapa. A distribuição permanece dependente da recuperação da assinatura original, além de compilação/testes e preparação de versão e canal compatíveis.
