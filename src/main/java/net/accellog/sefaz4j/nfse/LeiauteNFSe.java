package net.accellog.sefaz4j.nfse;

import net.accellog.sefaz4j.endpoints.Ambiente;

/**
 * Leiaute da DPS aceito pelo SEFIN Nacional.
 *
 * <p>O modelo JAXB ({@code net.accellog.sefaz4j.nfse.model}) é gerado do leiaute da NT 009 v1.01,
 * Release 2 ({@code schemas/nfse/}, pacote da produção restrita de 24/11/2026: {@code indDest}/{@code dest}
 * na raiz de {@code infDPS}). O leiaute anterior (NT 004 v2.0, {@code schemas/nfse/nt004/}) é obtido
 * rebaixando o DOM da DPS antes da assinatura ({@code DpsLeiauteNT004}). Mesmo papel do
 * {@code ProVersaoNT}/{@code HomVersaoNT} do {@code ACBrNFSeXServicos.ini}.</p>
 *
 * <p>A produção não vira por data: a NT 009 entrou em produção em 07/12/2026 como leiaute "versão 1.02",
 * em endpoints novos do Sefin/ADN, e os endpoints atuais ({@code Sefaz4jNFSe.URL_PRODUCAO}) seguem só com
 * a NT 004 durante a convivência (gov.br/nfse, notícia de 04/12/2026; o ACBr virou e desfez a virada no
 * mesmo dia, r49588–r49591). Mandar a NT 009 para eles é E1235.</p>
 */
public enum LeiauteNFSe {

    /** NT 004 v2.0: o que os endpoints atuais de produção aceitam. */
    NT004("/schemas/nfse/nt004/DPS_v1.01.xsd"),

    /**
     * NT 009 v1.01 (Release 2): produção restrita desde 24/11/2026. Em produção só com
     * {@link Sefaz4jConfig#setLeiaute} explícito — o leiaute 1.02 e seus endpoints ainda não estão no Sefaz4j.
     */
    NT009("/schemas/nfse/DPS_v1.01.xsd");

    private final String xsdRaiz;

    LeiauteNFSe(String xsdRaiz) {
        this.xsdRaiz = xsdRaiz;
    }

    public String getXsdRaiz() {
        return xsdRaiz;
    }

    /** Leiaute que os endpoints do SEFIN Nacional usados pelo Sefaz4j aceitam no ambiente. */
    public static LeiauteNFSe vigente(Ambiente ambiente) {
        return ambiente == Ambiente.PRODUCAO ? NT004 : NT009;
    }
}
