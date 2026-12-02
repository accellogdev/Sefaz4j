package net.accellog.sefaz4j.nfse;

import net.accellog.sefaz4j.endpoints.Ambiente;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * Leiaute da DPS aceito pelo SEFIN Nacional.
 *
 * <p>O modelo JAXB ({@code net.accellog.sefaz4j.nfse.model}) é gerado do leiaute da NT 009 v1.01,
 * Release 2 ({@code schemas/nfse/}, pacote da produção restrita de 24/11/2026: {@code indDest}/{@code dest}
 * na raiz de {@code infDPS}). O leiaute anterior (NT 004 v2.0, {@code schemas/nfse/nt004/}) vale em
 * produção até a virada — a produção restrita já está na NT 009 — e é obtido rebaixando o DOM da DPS
 * antes da assinatura ({@code DpsLeiauteNT004}). Mesmo papel do {@code ProVersaoNT}/{@code HomVersaoNT}
 * do {@code ACBrNFSeXServicos.ini}.</p>
 */
public enum LeiauteNFSe {

    /** NT 004 v2.0: produção até a virada ({@link #INICIO_NT009_PRODUCAO}). */
    NT004("/schemas/nfse/nt004/DPS_v1.01.xsd"),

    /** NT 009 v1.01 (Release 2): produção restrita desde 24/11/2026, produção a partir de 07/12/2026. */
    NT009("/schemas/nfse/DPS_v1.01.xsd");

    /**
     * Início padrão da NT 009 em produção: 07/12/2026, releases 1 a 3 ("Cronograma das releases da Nota
     * Técnica 009", gov.br/nfse, 27/11/2026 — a notícia de 20/10/2026 dava 01/12/2026). A data já mudou uma
     * vez; quem usa a biblioteca pode trocá-la sem nova versão com
     * {@link Sefaz4jConfig#setInicioNt009Producao}.
     */
    public static final Instant INICIO_NT009_PRODUCAO =
        LocalDateTime.of(2026, 12, 7, 0, 0).atZone(ZoneId.of("America/Sao_Paulo")).toInstant();

    private final String xsdRaiz;

    LeiauteNFSe(String xsdRaiz) {
        this.xsdRaiz = xsdRaiz;
    }

    public String getXsdRaiz() {
        return xsdRaiz;
    }

    /** Leiaute que o SEFIN Nacional do ambiente aceita no instante informado, com a virada padrão. */
    public static LeiauteNFSe vigente(Ambiente ambiente, Instant instante) {
        return vigente(ambiente, instante, INICIO_NT009_PRODUCAO);
    }

    /** Leiaute que o SEFIN Nacional do ambiente aceita no instante informado, com a NT 009 em produção a partir de {@code inicioNt009Producao}. */
    public static LeiauteNFSe vigente(Ambiente ambiente, Instant instante, Instant inicioNt009Producao) {
        if (ambiente == Ambiente.PRODUCAO && instante.isBefore(inicioNt009Producao)) {
            return NT004;
        }
        return NT009;
    }
}
