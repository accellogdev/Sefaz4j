package net.accellog.sefaz4j.webservice;

import org.junit.Test;

import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.fail;

/**
 * Cobre {@link SefazHttpClient#criarTrustManagers}: a validação do certificado do <em>servidor</em>
 * da SEFAZ quando ele manda só o certificado folha, sem o intermediário (caso real:
 * {@code hom1.nfe.fazenda.gov.br}/{@code hom1.cte.fazenda.gov.br}, emitidos pela
 * "AC SERPRO AR46 OV TLS CA 2025" sob a GlobalSign Root R46).
 *
 * <p>{@code cadeia3-*-fake-teste.pem} são uma cadeia 100% sintética raiz → intermediária → folha
 * (validade até 2126), sem relação com nenhum certificado real — assim o teste não quebra quando o
 * certificado real do servidor de homologação for renovado.</p>
 */
public class SefazHttpClientTrustTest {

    private static X509Certificate lerCertificado(String nomeArquivo) throws Exception {
        Path caminho = Path.of("src/test/resources/certs/" + nomeArquivo);
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        return (X509Certificate) cf.generateCertificate(new ByteArrayInputStream(Files.readAllBytes(caminho)));
    }

    private static KeyStore ancorasSoComARaizFake() throws Exception {
        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        ks.setCertificateEntry("raiz", lerCertificado("cadeia3-raiz-fake-teste.pem"));
        return ks;
    }

    private static X509TrustManager x509(TrustManager[] tms) {
        for (TrustManager tm : tms) {
            if (tm instanceof X509TrustManager x509) {
                return x509;
            }
        }
        throw new AssertionError("nenhum X509TrustManager retornado");
    }

    @Test
    public void aceitaServidorQueMandaSoAFolhaQuandoOIntermediarioEhConhecido() throws Exception {
        X509TrustManager tm = x509(SefazHttpClient.criarTrustManagers(
            ancorasSoComARaizFake(), List.of(lerCertificado("cadeia3-intermediaria-fake-teste.pem"))));

        tm.checkServerTrusted(new X509Certificate[]{lerCertificado("cadeia3-folha-fake-teste.pem")}, "UNKNOWN");
    }

    @Test
    public void recusaServidorQueMandaSoAFolhaSemOIntermediario() throws Exception {
        X509TrustManager tm = x509(SefazHttpClient.criarTrustManagers(ancorasSoComARaizFake(), List.of()));

        try {
            tm.checkServerTrusted(new X509Certificate[]{lerCertificado("cadeia3-folha-fake-teste.pem")}, "UNKNOWN");
            fail("sem o intermediário a cadeia não deveria fechar");
        } catch (CertificateException esperado) {
            // PKIX path building failed -- o mesmo erro visto contra o hom1 antes da correção
        }
    }

    @Test
    public void intermediarioNaoViraAncoraDeConfianca() throws Exception {
        // O intermediário só ajuda a montar o caminho; quem dá a confiança continua sendo a raiz.
        // Sem a raiz entre as âncoras, a folha tem que ser recusada mesmo com o intermediário.
        KeyStore ancorasSemARaiz = KeyStore.getInstance(KeyStore.getDefaultType());
        ancorasSemARaiz.load(null, null);
        ancorasSemARaiz.setCertificateEntry("outra", lerCertificado("raiz-fake-teste.pem"));
        X509Certificate intermediario = lerCertificado("cadeia3-intermediaria-fake-teste.pem");

        X509TrustManager tm = x509(SefazHttpClient.criarTrustManagers(ancorasSemARaiz, List.of(intermediario)));

        for (X509Certificate aceito : tm.getAcceptedIssuers()) {
            assertFalse("intermediário não pode aparecer como emissor confiável",
                aceito.getSubjectX500Principal().equals(intermediario.getSubjectX500Principal()));
        }
        try {
            tm.checkServerTrusted(new X509Certificate[]{lerCertificado("cadeia3-folha-fake-teste.pem")}, "UNKNOWN");
            fail("sem a raiz entre as âncoras a cadeia não deveria ser aceita");
        } catch (CertificateException esperado) {
            // ok
        }
    }

    @Test
    public void intermediarioSerproEmpacotadoEhOEmitidoPelaGlobalSignR46() throws Exception {
        try (InputStream in = SefazHttpClient.class.getResourceAsStream("/certs/ac-serpro-ar46-ov-tls-ca-2025.pem")) {
            assertNotNull("recurso /certs/ac-serpro-ar46-ov-tls-ca-2025.pem não encontrado no classpath", in);
            X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);

            assertEquals("CN=AC SERPRO AR46 OV TLS CA 2025, O=SERVICO FEDERAL DE PROCESSAMENTO DE DADOS (SERPRO), C=BR",
                cert.getSubjectX500Principal().getName(javax.security.auth.x500.X500Principal.RFC1779));
            assertEquals("CN=GlobalSign Root R46, O=GlobalSign nv-sa, C=BE",
                cert.getIssuerX500Principal().getName(javax.security.auth.x500.X500Principal.RFC1779));
        }
    }
}
