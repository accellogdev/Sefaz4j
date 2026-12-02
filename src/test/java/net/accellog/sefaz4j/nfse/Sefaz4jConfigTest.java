package net.accellog.sefaz4j.nfse;

import net.accellog.sefaz4j.endpoints.Ambiente;
import org.junit.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class Sefaz4jConfigTest {

    @Test
    public void construtorSemOverrideDeixaUrlNula() {
        Sefaz4jConfig config = new Sefaz4jConfig(Ambiente.HOMOLOGACAO, new byte[0], "senha");

        assertEquals(Ambiente.HOMOLOGACAO, config.getAmbiente());
        assertNull(config.getUrlOverride());
        assertEquals(Duration.ofSeconds(30), config.getTimeout());
    }

    @Test
    public void setUrlOverrideEhFluenteEEfetivo() {
        Sefaz4jConfig config = new Sefaz4jConfig(Ambiente.HOMOLOGACAO, new byte[0], "senha");

        Sefaz4jConfig retorno = config.setUrlOverride("https://exemplo.invalido");

        assertEquals(config, retorno);
        assertEquals("https://exemplo.invalido", config.getUrlOverride());
    }

    @Test
    public void leiauteSemOverrideEhOVigenteNoAmbiente() {
        Sefaz4jConfig config = new Sefaz4jConfig(Ambiente.HOMOLOGACAO, new byte[0], "senha");

        assertEquals(LeiauteNFSe.NT009, config.getLeiaute());
    }

    @Test
    public void setLeiauteFixaOLeiauteENullVoltaAoAutomatico() {
        Sefaz4jConfig config = new Sefaz4jConfig(Ambiente.HOMOLOGACAO, new byte[0], "senha");

        assertEquals(config, config.setLeiaute(LeiauteNFSe.NT004));
        assertEquals(LeiauteNFSe.NT004, config.getLeiaute());

        config.setLeiaute(null);
        assertEquals(LeiauteNFSe.NT009, config.getLeiaute());
    }

    @Test
    public void setInicioNt009ProducaoMudaAEscolhaAutomaticaENullVoltaAoPadrao() {
        Sefaz4jConfig config = new Sefaz4jConfig(Ambiente.PRODUCAO, new byte[0], "senha");
        assertEquals(LeiauteNFSe.INICIO_NT009_PRODUCAO, config.getInicioNt009Producao());

        assertEquals(config, config.setInicioNt009Producao(Instant.now().plus(Duration.ofDays(1))));
        assertEquals(LeiauteNFSe.NT004, config.getLeiaute());

        config.setInicioNt009Producao(Instant.now().minus(Duration.ofDays(1)));
        assertEquals(LeiauteNFSe.NT009, config.getLeiaute());

        config.setInicioNt009Producao(null);
        assertEquals(LeiauteNFSe.INICIO_NT009_PRODUCAO, config.getInicioNt009Producao());
    }

    @Test
    public void setTimeoutEhFluenteEEfetivo() {
        Sefaz4jConfig config = new Sefaz4jConfig(Ambiente.HOMOLOGACAO, new byte[0], "senha");

        config.setTimeout(Duration.ofSeconds(5));

        assertEquals(Duration.ofSeconds(5), config.getTimeout());
    }
}
