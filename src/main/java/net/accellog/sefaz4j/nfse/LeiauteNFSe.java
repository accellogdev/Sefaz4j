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
 * <p>A NT 009 entrou em produção como leiaute "versão 1.02" nos endpoints novos do Sefin ({@code /v2},
 * gov.br/nfse, notícias de 04 e 08/12/2026), e é o leiaute padrão nos dois ambientes desde que o ACBr
 * (r49900, 21/12/2026) virou a produção ({@code ProVersaoNT=009.1.02}). Os endpoints antigos de
 * produção ({@code /sefinnacional}) seguem só com a NT 004 durante a convivência, sem data de fim
 * (adequação recomendada até 01/01/2027): {@code Sefaz4jNFSe} escolhe a URL de produção pelo leiaute, então
 * {@link Sefaz4jConfig#setLeiaute}({@link #NT004}) ainda emite por eles. A NT 009 nos endpoints antigos, ou
 * a 1.01 na produção restrita (só 1.02 desde 07/12/2026), é E1235.</p>
 */
public enum LeiauteNFSe {

    /** NT 004 v2.0: o que os endpoints antigos de produção ({@code /sefinnacional}) aceitam. Só por override. */
    NT004("/schemas/nfse/nt004/DPS_v1.01.xsd", "/schemas/nfse/nt004/pedRegEvento_v1.01.xsd", "1.01"),

    /** NT 009 versão 1.02 (Release 3): produção restrita desde 07/12/2026 e produção nos endpoints {@code /v2}. */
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

    /** Leiaute padrão do ambiente: NT 009 nos dois (produção pelos endpoints {@code /v2}). */
    public static LeiauteNFSe vigente(Ambiente ambiente) {
        return NT009;
    }
}
