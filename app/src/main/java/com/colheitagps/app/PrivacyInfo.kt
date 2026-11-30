package com.colheitagps.app

/** In-app transparency for the free single-company pilot; no claim of legal certification. */
internal object PrivacyInfo {
    val text="""
        DM AGRO • Uso pessoal
        Desenvolvido por Diego Machado

        Finalidade
        Organizar seus registros de campo para uso pessoal. Não há anúncios, mensalidade nem cartão de crédito.

        Cadastro e acesso
        Nome, matrícula e perfil identificam o responsável pelos registros. A autenticação é feita pelo Firebase Authentication. A senha não é salva em texto no cadastro operacional. Esta versão não oferece cadastro de outros usuários. Agrupamentos internos anteriores são preservados para manter a compatibilidade dos dados, sem seleção de frente ou turno.

        Registros da equipe
        Informações de equipamentos, pendências, ocorrências, estoque, chuva, caminhões e relatórios ficam no celular e são sincronizadas quando possível, conforme as permissões. O autor e os responsáveis pela equipe podem consultar ou corrigir dados dentro do seu acesso. Supervisores acompanham os turnos da própria frente; Diego Machado administra a nossa empresa.

        Mapas, fotos e localização
        Importe somente mapas que você tem autorização para usar. Mapas pessoais e suas pinturas permanecem no aparelho do dono. As fotos dos registros ficam no celular de quem anexou; neste aplicativo não são enviadas automaticamente ao armazenamento de fotos do Firebase. Com a permissão de localização precisa já concedida, o aplicativo antecipa a busca por satélites por até dois minutos enquanto está em primeiro plano. O GPS permanece ativo com o mapa aberto e também pode ser solicitado ao registrar uma ocorrência. A busca é interrompida quando você sai do aplicativo; não há rastreamento contínuo em segundo plano.

        Assistente opcional
        A interpretação dos relatos é local e precisa de revisão antes de salvar. O microfone só é solicitado quando você toca em Falar. O serviço de reconhecimento de voz do seu Android pode usar internet e tratar o áudio conforme as próprias configurações. Você pode digitar em todas as ferramentas.

        Compartilhamento e serviços externos
        Mensagens, imagens e PDFs são compartilhados apenas quando você escolhe enviar. Confira destinatários e informações antes de confirmar. Google Drive, WhatsApp e outros aplicativos seguem suas próprias políticas. A previsão utiliza o município escolhido e o serviço MET Norway; isso não compartilha seus registros operacionais.

        Histórico e recuperação
        Excluir um registro da equipe normalmente o arquiva, preservando histórico e autoria. Somente os gestores podem restaurar ou concluir pendências. Mapas pessoais podem ser excluídos pelo próprio dono. O backup manual pode conter dados e fotos: guarde-o em um local privado. Não desinstale nem limpe os dados antes de confirmar a sincronização e fazer uma cópia, pois arquivos ainda locais podem ser perdidos.

        Pedidos e contato
        Para consultar, corrigir, restringir ou solicitar a exclusão dos seus dados, procure seu supervisor ou use Enviar sugestão ou comunicar erro, em Configurações, para encaminhar o pedido a Diego Machado. Não inclua senha. O pedido será analisado considerando os registros compartilhados da equipe e eventuais obrigações de retenção. O aplicativo não promete apagar automaticamente todo o histórico ao arquivar um item.

        Versão deste aviso: 30/11/2026.
    """.trimIndent()
}
