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
        assertEquals("/schemas/nfse/DPS_v1.01.xsd", LeiauteNFSe.NT009.getXsdRaiz());
    }
}
