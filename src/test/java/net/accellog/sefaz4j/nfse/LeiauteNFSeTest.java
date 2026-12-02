package net.accellog.sefaz4j.nfse;

import net.accellog.sefaz4j.endpoints.Ambiente;
import org.junit.Test;

import java.time.Instant;
import java.time.OffsetDateTime;

import static org.junit.Assert.assertEquals;

public class LeiauteNFSeTest {

    @Test
    public void producaoUsaNT004Ate6DeDezembroNoHorarioDeBrasilia() {
        assertEquals(LeiauteNFSe.NT004, LeiauteNFSe.vigente(Ambiente.PRODUCAO,
            OffsetDateTime.parse("2026-12-01T10:00:00-03:00").toInstant()));
        assertEquals(LeiauteNFSe.NT004, LeiauteNFSe.vigente(Ambiente.PRODUCAO,
            OffsetDateTime.parse("2026-12-06T23:59:59-03:00").toInstant()));
        // 02:59 UTC de 07/12 ainda é 06/12 em Brasília
        assertEquals(LeiauteNFSe.NT004, LeiauteNFSe.vigente(Ambiente.PRODUCAO,
            OffsetDateTime.parse("2026-12-07T02:59:59Z").toInstant()));
    }

    @Test
    public void producaoUsaNT009A_partirDe7DeDezembro() {
        assertEquals(LeiauteNFSe.NT009, LeiauteNFSe.vigente(Ambiente.PRODUCAO,
            OffsetDateTime.parse("2026-12-07T00:00:00-03:00").toInstant()));
        assertEquals(LeiauteNFSe.NT009, LeiauteNFSe.vigente(Ambiente.PRODUCAO,
            OffsetDateTime.parse("2027-03-01T10:00:00-03:00").toInstant()));
    }

    @Test
    public void viradaInformadaSubstituiAPadrao() {
        Instant inicio = OffsetDateTime.parse("2026-12-14T00:00:00-03:00").toInstant();

        assertEquals(LeiauteNFSe.NT004, LeiauteNFSe.vigente(Ambiente.PRODUCAO,
            OffsetDateTime.parse("2026-12-10T10:00:00-03:00").toInstant(), inicio));
        assertEquals(LeiauteNFSe.NT009, LeiauteNFSe.vigente(Ambiente.PRODUCAO, inicio, inicio));
        assertEquals(LeiauteNFSe.NT009, LeiauteNFSe.vigente(Ambiente.HOMOLOGACAO,
            OffsetDateTime.parse("2026-12-10T10:00:00-03:00").toInstant(), inicio));
    }

    @Test
    public void homologacaoJaUsaNT009() {
        assertEquals(LeiauteNFSe.NT009, LeiauteNFSe.vigente(Ambiente.HOMOLOGACAO,
            OffsetDateTime.parse("2026-11-18T10:00:00-03:00").toInstant()));
    }

    @Test
    public void cadaLeiauteValidaContraASuaXsd() {
        assertEquals("/schemas/nfse/nt004/DPS_v1.01.xsd", LeiauteNFSe.NT004.getXsdRaiz());
        assertEquals("/schemas/nfse/DPS_v1.01.xsd", LeiauteNFSe.NT009.getXsdRaiz());
    }
}
