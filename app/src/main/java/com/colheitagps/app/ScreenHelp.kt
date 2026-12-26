package com.colheitagps.app

internal object ScreenHelp {
    fun text(title:String):String=when {
        title=="DM AGRO"->"Abra uma ferramenta para registrar ou consultar seu trabalho. Organize os atalhos e escolha o tema em Configurações. Seus registros permanecem no celular e sincronizam quando há conexão."
        title=="Mapas"->"Abra um PDF do celular. Pintar permite tocar no contorno; arrastar move o mapa e dois dedos fazem zoom e rotação. Feche a área, escolha cor e intensidade e salve. Desfazer e Refazer recuperam as alterações recentes. O contorno novo em andamento fica como rascunho. GPS depende dos satélites, não da internet; toque no estado do sinal para conferir a busca."
        title=="Fotos"->"Use Tirar foto agora para abrir a câmera. A foto é guardada neste celular, com resolução limitada para evitar travamentos. Você decide se deseja enviar ou excluir. Fotos excluídas vão para a lixeira e podem ser restauradas; os anexos dos registros são preservados. Também é possível fotografar dentro dos formulários."
        title.contains("Caminh",true)->"Registre a data real, a entrada e depois a saída. A lista é organizada por dia e mantém os veículos sem saída. Consulte outras datas ou todos os registros no Histórico."
        title.contains("chuva",true)->"Registre os milímetros e a data. Informe o acumulado completo do dia ao corrigir, sem somar novamente a mesma leitura."
        title.contains("Relat",true)->"Escreva o relato e as pendências para acompanhar. Anexe fotos da galeria ou tire uma foto. Os relatos ficam organizados por data e podem ser editados e enviados."
        title.contains("Estoque",true)->"Lote, talhões, área e produtividade aceitam texto livre. Anexe foto da câmera, da galeria ou um mapa pintado salvo. Confira a prévia antes de enviar; apenas os dados e anexos escolhidos são enviados."
        title.contains("Pend",true)||title.contains("Equipamento",true)->"Cadastre o equipamento e registre suas pendências. Marque serviços para parada de chuva e prioridades. Compartilhe uma pendência ou todas as abertas, com ou sem imagens. Concluídos permanecem no histórico. Excluir só pendências permite selecionar os itens e manter o equipamento cadastrado."
        title.contains("Peça",true)->"Informe código, descrição e quantidade. Fotografe a peça e acompanhe o pedido até o recebimento. Receber uma peça não conclui a manutenção."
        title.contains("Configura",true)->"Escolha aparência, atalhos e cópia de segurança. As atualizações pessoais são instaladas sobre o aplicativo existente; mantenha seus dados ao atualizar."
        else->"Toque em um registro para ver as opções. Fotos e relatos podem ser corrigidos antes de salvar ou enviar. Excluídos ficam preservados no histórico."
    }
}
