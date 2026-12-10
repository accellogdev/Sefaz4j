package net.accellog.sefaz4j.nfse;

import net.accellog.sefaz4j.endpoints.Ambiente;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class LeiauteNFSeTest {

    @Test
    public void producaoFicaNaNT004PorqueANT009VaiParaEndpointsNovos() {
        assertEquals(LeiauteNFSe.NT004, LeiauteNFSe.vigente(Ambiente.PRODUCAO));
    }

    @Test
    public void homologacaoUsaNT009() {
        assertEquals(LeiauteNFSe.NT009, LeiauteNFSe.vigente(Ambiente.HOMOLOGACAO));
    }

    @Test
    public void cadaLeiauteValidaContraASuaXsd() {
        assertEquals("/schemas/nfse/nt004/DPS_v1.01.xsd", LeiauteNFSe.NT004.getXsdRaiz());
        assertEquals("/schemas/nfse/DPS_v1.02.xsd", LeiauteNFSe.NT009.getXsdRaiz());
    }

    /** Release 3 da NT 009 (produção restrita desde 07/12/2026) só aceita versao="1.02". */
    @Test
    public void cadaLeiauteTemASuaVersaoEXsdDoPedidoDeEvento() {
        assertEquals("1.01", LeiauteNFSe.NT004.getVersao());
        assertEquals("1.02", LeiauteNFSe.NT009.getVersao());
        assertEquals("/schemas/nfse/nt004/pedRegEvento_v1.01.xsd", LeiauteNFSe.NT004.getXsdPedRegEvento());
        assertEquals("/schemas/nfse/pedRegEvento_v1.02.xsd", LeiauteNFSe.NT009.getXsdPedRegEvento());
    }
}
