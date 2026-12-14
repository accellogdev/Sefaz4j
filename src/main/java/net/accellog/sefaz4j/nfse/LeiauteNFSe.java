package net.accellog.sefaz4j.nfse;

import net.accellog.sefaz4j.endpoints.Ambiente;

/**
 * Leiaute da DPS aceito pelo SEFIN Nacional.
 *
 * <p>O modelo JAXB ({@code net.accellog.sefaz4j.nfse.model}) é gerado do leiaute da NT 009 versão 1.02,
 * Release 3 ({@code schemas/nfse/}, pacote oficial "Esquemas XSD Produção Restrita 20261208"). O leiaute
 * anterior (NT 004 v2.0, {@code schemas/nfse/nt004/}, igual ao {@code 1.01/Producao} do ACBr) é obtido
 * rebaixando o DOM da DPS antes da assinatura ({@code DpsLeiauteNT004}). Mesmo papel do
 * {@code ProVersaoNT}/{@code HomVersaoNT} do {@code ACBrNFSeXServicos.ini}.</p>
 *
 * <p>A produção não vira por data: a NT 009 entrou em produção como leiaute "versão 1.02" em endpoints
 * novos do Sefin/ADN ({@code /v2}), e os endpoints atuais ({@code Sefaz4jNFSe.URL_PRODUCAO}) seguem só com
 * a NT 004 durante a convivência (gov.br/nfse, notícias de 04 e 08/12/2026; o ACBr r49674 também mantém
 * {@code ProVersaoNT=0}). Mandar a NT 009 para eles é E1235. A produção restrita só aceita a 1.02 desde
 * 07/12/2026 (com 1.01, também E1235).</p>
 */
public enum LeiauteNFSe {

    /** NT 004 v2.0: o que os endpoints atuais de produção aceitam. */
    NT004("/schemas/nfse/nt004/DPS_v1.01.xsd", "/schemas/nfse/nt004/pedRegEvento_v1.01.xsd", "1.01"),

    /**
     * NT 009 versão 1.02 (Release 3): produção restrita desde 07/12/2026. Em produção só com
     * {@link Sefaz4jConfig#setLeiaute} explícito — os endpoints {@code /v2} ainda não estão no Sefaz4j.
     */
    NT009("/schemas/nfse/DPS_v1.02.xsd", "/schemas/nfse/pedRegEvento_v1.02.xsd", "1.02");

    private final String xsdRaiz;
    private final String xsdPedRegEvento;
    private final String versao;

    LeiauteNFSe(String xsdRaiz, String xsdPedRegEvento, String versao) {
        this.xsdRaiz = xsdRaiz;
        this.xsdPedRegEvento = xsdPedRegEvento;
        this.versao = versao;
    }

    public String getXsdRaiz() {
        return xsdRaiz;
    }

    /** XSD do pedido de registro de evento ({@code pedRegEvento}) transmitido no leiaute. */
    public String getXsdPedRegEvento() {
        return xsdPedRegEvento;
    }

    /** Atributo {@code versao} da DPS e do {@code pedRegEvento} ({@code TVerNFSe}). */
    public String getVersao() {
        return versao;
    }

    /** Leiaute que os endpoints do SEFIN Nacional usados pelo Sefaz4j aceitam no ambiente. */
    public static LeiauteNFSe vigente(Ambiente ambiente) {
        return ambiente == Ambiente.PRODUCAO ? NT004 : NT009;
    }
}
