package net.accellog.sefaz4j.webservice;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.net.ssl.CertPathTrustManagerParameters;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.CollectionCertStoreParameters;
import java.security.cert.PKIXBuilderParameters;
import java.security.cert.X509CertSelector;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.Base64;
import java.util.Collection;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

public final class SefazHttpClient {

    private static final Logger LOGGER = LogManager.getLogger(SefazHttpClient.class);

    // Construir o SSLContext (carregar o PKCS12 + inicializar o
    // KeyManagerFactory) é caro e, como java.net.http.HttpClient não é
    // Closeable no Java 17, um HttpClient novo por chamada também vaza seu
    // pool de conexões/thread de seletor até o GC coletar. Estes caches
    // reaproveitam ambos entre chamadas com o mesmo certificado (e, para o
    // HttpClient, também o mesmo timeout de conexão) — chave e valor nunca
    // são removidos explicitamente; para o padrão de uso desta biblioteca
    // (um número pequeno e estável de certificados A1 por processo) isso é
    // um cache efetivamente limitado, não um leak.
    private static final ConcurrentHashMap<String, SSLContext> SSL_CONTEXT_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, HttpClient> HTTP_CLIENT_CACHE = new ConcurrentHashMap<>();

    // Praticamente todos os webservices tradicionais da SEFAZ (CTe/MDFe/NFe -- diferente da
    // NFSe Padrão Nacional, que roda atrás de um certificado GlobalSign convencional) usam
    // certificados emitidos sob a hierarquia ICP-Brasil. O cacerts padrão do OpenJDK NÃO
    // inclui a raiz "Autoridade Certificadora Raiz Brasileira v10" (ITI) -- só CAs comerciais
    // globais -- então o TrustManager default falha com PKIX path building failed mesmo
    // contra um endpoint de homologação legítimo. Corrigido mesclando essa raiz (empacotada
    // em certs/icp-brasil-raiz-v10.pem, exportada de uma instalação Windows onde ela já era
    // confiável) ao trust store padrão da JVM, em vez de usar TrustManager nulo (=default).
    private static volatile TrustManager[] trustManagersComIcpBrasil;

    private SefazHttpClient() {
    }

    private static TrustManager[] trustManagersComIcpBrasil() throws Exception {
        TrustManager[] cache = trustManagersComIcpBrasil;
        if (cache != null) {
            return cache;
        }

        synchronized (SefazHttpClient.class) {
            if (trustManagersComIcpBrasil != null) {
                return trustManagersComIcpBrasil;
            }

            // Carrega o trust store padrão da JVM (mesmo obtido implicitamente por
            // sslContext.init(..., null, ...)) para preservar as CAs comerciais globais.
            TrustManagerFactory tmfPadrao = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmfPadrao.init((KeyStore) null);
            X509TrustManager tmPadrao = null;
            for (TrustManager tm : tmfPadrao.getTrustManagers()) {
                if (tm instanceof X509TrustManager x509) {
                    tmPadrao = x509;
                    break;
                }
            }

            KeyStore trustStore = KeyStore.getInstance(KeyStore.getDefaultType());
            trustStore.load(null, null);
            if (tmPadrao != null) {
                int i = 0;
                for (X509Certificate cert : tmPadrao.getAcceptedIssuers()) {
                    trustStore.setCertificateEntry("jdk-default-" + (i++), cert);
                }
            }

            trustStore.setCertificateEntry("icp-brasil-raiz-v10", lerCertificadoDoClasspath("/certs/icp-brasil-raiz-v10.pem"));

            trustManagersComIcpBrasil = criarTrustManagers(trustStore, INTERMEDIARIOS_CONHECIDOS.stream()
                .map(SefazHttpClient::lerCertificadoDoClasspath)
                .toList());
            return trustManagersComIcpBrasil;
        }
    }

    // Intermediários de servidores da SEFAZ que não vêm no handshake TLS. Caso real:
    // hom1.nfe.fazenda.gov.br e hom1.cte.fazenda.gov.br (Ambiente Nacional, homologação) mandam
    // SÓ o certificado folha, emitido pela "AC SERPRO AR46 OV TLS CA 2025" sob a GlobalSign
    // Root R46 (que já está no cacerts do JDK). Navegador busca o intermediário que falta pela
    // URL do AIA; o Java não (no JDK 25 isso exige com.sun.security.enableAIAcaIssuers E
    // com.sun.security.allowedAIALocations, propriedades globais da JVM lidas uma vez só), e a
    // conexão falhava com "PKIX path building failed". Os servidores de produção (www1.*) mandam
    // a cadeia completa. Estes certificados NÃO são âncoras de confiança: só ficam disponíveis
    // para montar o caminho até uma raiz que já seja confiável (ver criarTrustManagers).
    // O SERPRO vale até 15/10/2030; se o servidor trocar de AC, acrescente o novo intermediário aqui.
    private static final List<String> INTERMEDIARIOS_CONHECIDOS = List.of(
        "/certs/ac-serpro-ar46-ov-tls-ca-2025.pem"
    );

    private static X509Certificate lerCertificadoDoClasspath(String recurso) {
        try (InputStream in = SefazHttpClient.class.getResourceAsStream(recurso)) {
            if (in == null) {
                throw new IllegalStateException("Certificado " + recurso + " não encontrado no classpath");
            }
            return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao ler o certificado " + recurso + " do classpath", e);
        }
    }

    /**
     * TrustManagers que confiam nas âncoras de {@code ancoras} e, ao montar o caminho de
     * certificação do servidor, podem usar {@code intermediarios} para completar uma cadeia que o
     * servidor mandou incompleta. Os intermediários não viram âncoras: a cadeia ainda tem que
     * terminar numa das âncoras.
     *
     * <p>Revogação fica desligada, igual ao {@code TrustManagerFactory.init(KeyStore)} padrão do
     * JSSE ({@code com.sun.net.ssl.checkRevocation=false}) usado antes desta mudança —
     * {@code PKIXBuilderParameters} liga por padrão, e isso faria cada handshake depender de
     * CRL/OCSP.</p>
     */
    static TrustManager[] criarTrustManagers(KeyStore ancoras, Collection<X509Certificate> intermediarios) throws Exception {
        PKIXBuilderParameters parametros = new PKIXBuilderParameters(ancoras, new X509CertSelector());
        parametros.setRevocationEnabled(false);
        if (!intermediarios.isEmpty()) {
            parametros.addCertStore(CertStore.getInstance("Collection", new CollectionCertStoreParameters(intermediarios)));
        }

        TrustManagerFactory tmf = TrustManagerFactory.getInstance("PKIX");
        tmf.init(new CertPathTrustManagerParameters(parametros));
        return tmf.getTrustManagers();
    }

    public static String postar(
        String url,
        String contentType,
        String corpo,
        byte[] pfxBytes,
        String senha,
        Duration timeout
    ) {
        HttpResponse<String> response = enviarPost(url, contentType, corpo, pfxBytes, senha, timeout);
        if (response.statusCode() / 100 != 2) {
            throw new ComunicacaoException("SEFAZ retornou HTTP " + response.statusCode() + ": " + resumirCorpo(response.body()), null);
        }
        return response.body();
    }

    /**
     * Mesmo transporte de {@link #postar}, mas devolve o corpo da resposta INDEPENDENTE do
     * status HTTP, em vez de lançar {@link ComunicacaoException} fora da faixa 2xx.
     *
     * <p>Uso: SEFIN Nacional (NFS-e) — ao contrário dos webservices SOAP tradicionais
     * (NFe/CTe/MDFe, onde um status HTTP não-2xx é mesmo falha de transporte e a rejeição de
     * negócio chega dentro de um corpo 200 com cStat≠100), a API REST da NFS-e devolve
     * REJEIÇÃO DE NEGÓCIO (ex.: E0014 "DPS já existe") como HTTP 400 com um corpo JSON
     * perfeitamente válido — lançar exceção nesse caso descarta esse corpo (e, por
     * consequência, o XML enviado, que só o chamador tem em mãos) em vez de deixar
     * {@code RespostaNFSeParser} interpretá-lo como a rejeição estruturada que ele é.</p>
     */
    public static HttpResponse<String> postarAceitandoQualquerStatus(
        String url,
        String contentType,
        String corpo,
        byte[] pfxBytes,
        String senha,
        Duration timeout
    ) {
        return enviarPost(url, contentType, corpo, pfxBytes, senha, timeout);
    }

    private static HttpResponse<String> enviarPost(
        String url,
        String contentType,
        String corpo,
        byte[] pfxBytes,
        String senha,
        Duration timeout
    ) {
        try {
            String chaveCertificado = chaveCertificado(pfxBytes, senha);
            SSLContext sslContext = SSL_CONTEXT_CACHE.computeIfAbsent(chaveCertificado, k -> {
                try {
                    return criarSslContext(pfxBytes, senha);
                } catch (Exception e) {
                    throw new ComunicacaoException("Falha ao preparar SSLContext para comunicação com a SEFAZ", e);
                }
            });
            HttpClient httpClient = HTTP_CLIENT_CACHE.computeIfAbsent(
                chaveCertificado + "|" + timeout.toMillis(),
                k -> HttpClient.newBuilder()
                    .sslContext(sslContext)
                    .connectTimeout(timeout)
                    .version(HttpClient.Version.HTTP_1_1)
                    .build()
            );

            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(timeout)
                .header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofString(corpo))
                .build();

            logarRequisicao("POST", request, corpo);
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            logarResposta(response);
            return response;
        } catch (ComunicacaoException e) {
            throw e;
        } catch (Exception e) {
            throw new ComunicacaoException("Falha de comunicação com a SEFAZ em " + url, e);
        }
    }

    public static String buscar(String url, byte[] pfxBytes, String senha, Duration timeout) {
        try {
            String chaveCertificado = chaveCertificado(pfxBytes, senha);
            SSLContext sslContext = SSL_CONTEXT_CACHE.computeIfAbsent(chaveCertificado, k -> {
                try {
                    return criarSslContext(pfxBytes, senha);
                } catch (Exception e) {
                    throw new ComunicacaoException("Falha ao preparar SSLContext para comunicação com a SEFAZ", e);
                }
            });
            HttpClient httpClient = HTTP_CLIENT_CACHE.computeIfAbsent(
                chaveCertificado + "|" + timeout.toMillis(),
                k -> HttpClient.newBuilder()
                    .sslContext(sslContext)
                    .connectTimeout(timeout)
                    .version(HttpClient.Version.HTTP_1_1)
                    .build()
            );

            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(timeout)
                .GET()
                .build();

            logarRequisicao("GET", request, null);
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            logarResposta(response);
            if (response.statusCode() / 100 != 2) {
                throw new ComunicacaoException("SEFAZ retornou HTTP " + response.statusCode() + ": " + resumirCorpo(response.body()), null);
            }
            return response.body();
        } catch (ComunicacaoException e) {
            throw e;
        } catch (Exception e) {
            throw new ComunicacaoException("Falha de comunicação com a SEFAZ em " + url, e);
        }
    }

    // Limite curto o suficiente para caber num campo de "motivo" de uma linha de fila (e na UI
    // que o exibe) sem quebrar layout -- visto na prática quando um proxy/WAF em frente à SEFAZ
    // (ex.: IIS do SVRS) devolve uma página HTML de erro inteira (milhares de caracteres) em vez
    // de um corpo SOAP curto. O corpo completo já foi gravado em DEBUG por logarResposta logo
    // antes desta exceção ser lançada -- nada se perde, só não vai inteiro para doe_retorno_motivo.
    private static final int LIMITE_RESUMO_CORPO = 300;

    private static String resumirCorpo(String corpo) {
        if (corpo == null) {
            return "";
        }
        String semQuebrasDeLinha = corpo.replaceAll("\\s+", " ").trim();
        if (semQuebrasDeLinha.length() <= LIMITE_RESUMO_CORPO) {
            return semQuebrasDeLinha;
        }
        return semQuebrasDeLinha.substring(0, LIMITE_RESUMO_CORPO) + "... (corpo truncado, ver log em DEBUG)";
    }

    /**
     * Log em DEBUG (resumo: metodo/url/corpo) para toda chamada a SEFAZ, de qualquer tipo de
     * documento (NFe/CTe/MDFe/NFSe passam todos por aqui) -- pedido explicito do usuario para dar
     * visibilidade ao processo de envio sem precisar do nivel TRACE. Em TRACE, alem disso, imprime
     * um bloco no estilo do interceptor OkHttp (linha de requisicao + cada header) que ja existe em
     * AccellogREST -- mesma verbosidade, agora tambem para as chamadas SOAP/REST da SEFAZ.
     */
    private static void logarRequisicao(String metodo, HttpRequest request, String corpo) {
        LOGGER.debug("SEFAZ --> {} {}", metodo, request.uri());
        if (corpo != null) {
            LOGGER.debug("SEFAZ --> corpo: {}", corpo);
        }
        if (LOGGER.isTraceEnabled()) {
            request.headers().map().forEach((nome, valores) ->
                LOGGER.trace("SEFAZ --> {}: {}", nome, String.join(", ", valores)));
            LOGGER.trace("SEFAZ --> END {}", metodo);
        }
    }

    private static void logarResposta(HttpResponse<String> response) {
        LOGGER.debug("SEFAZ <-- HTTP {} {}", response.statusCode(), response.uri());
        LOGGER.debug("SEFAZ <-- corpo: {}", response.body());
        if (LOGGER.isTraceEnabled()) {
            response.headers().map().forEach((nome, valores) ->
                LOGGER.trace("SEFAZ <-- {}: {}", nome, String.join(", ", valores)));
            LOGGER.trace("SEFAZ <-- END HTTP");
        }
    }

    // Chave de cache derivada de um digest do PFX + senha, em vez das
    // próprias bytes/senha em claro, para não manter a senha do certificado
    // como chave de um Map de longa duração.
    private static String chaveCertificado(byte[] pfxBytes, String senha) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(pfxBytes);
            digest.update((byte) 0);
            digest.update(senha.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(digest.digest());
        } catch (Exception e) {
            // Nunca deveria faltar SHA-256 numa JVM padrão; se faltar, cai
            // para uma chave por instância de array (sem cache efetivo, mas
            // sem quebrar a chamada).
            return String.valueOf(System.identityHashCode(pfxBytes)) + "|" + senha.length();
        }
    }

    private static SSLContext criarSslContext(byte[] pfxBytes, String senha) throws Exception {
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(new ByteArrayInputStream(pfxBytes), senha.toCharArray());
        completarCadeiasIncompletas(keyStore, senha.toCharArray(), SefazHttpClient::baixarBytesAia);

        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(keyStore, senha.toCharArray());

        // "TLS" (em vez de "TLSv1.2" fixo) deixa a JVM negociar a melhor
        // versão mutuamente suportada com o servidor da SEFAZ.
        SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(kmf.getKeyManagers(), trustManagersComIcpBrasil(), null);
        return sslContext;
    }

    /**
     * Para cada entrada de chave privada do KeyStore cujo certificado veio sozinho (sem a cadeia da
     * AC), tenta completar a cadeia via {@link CadeiaCertificadoCompleta#completar} e regrava a
     * entrada com a cadeia completa. Ver a javadoc de {@link CadeiaCertificadoCompleta} para o
     * porquê disso ser necessário (caso real: PFX de cliente exportado só com a folha).
     *
     * <p>É best-effort: qualquer falha ao completar a cadeia de um alias (rede indisponível,
     * certificado sem AIA, etc.) só loga um aviso e segue com a cadeia original daquele alias —
     * igual ao comportamento de antes desta funcionalidade existir, nunca impede o envio.</p>
     */
    static void completarCadeiasIncompletas(KeyStore keyStore, char[] senha, Function<String, byte[]> downloader) throws Exception {
        Enumeration<String> aliases = keyStore.aliases();
        while (aliases.hasMoreElements()) {
            String alias = aliases.nextElement();
            if (!keyStore.isKeyEntry(alias)) {
                continue;
            }

            Certificate[] cadeia = keyStore.getCertificateChain(alias);
            if (cadeia == null || cadeia.length != 1 || !(cadeia[0] instanceof X509Certificate)) {
                continue;
            }

            X509Certificate[] cadeiaOriginal = new X509Certificate[]{(X509Certificate) cadeia[0]};
            X509Certificate[] cadeiaCompleta;
            try {
                cadeiaCompleta = CadeiaCertificadoCompleta.completar(cadeiaOriginal, downloader);
            } catch (Exception e) {
                LOGGER.warn("Falha ao tentar completar a cadeia do certificado (alias={}); seguindo só com o certificado-folha, como antes", alias, e);
                continue;
            }

            if (cadeiaCompleta.length > cadeiaOriginal.length) {
                LOGGER.debug("Cadeia do certificado completada via AIA (alias={}): {} -> {} certificados", alias, cadeiaOriginal.length, cadeiaCompleta.length);
                Key chave = keyStore.getKey(alias, senha);
                keyStore.setKeyEntry(alias, chave, senha, cadeiaCompleta);
            }
        }
    }

    private static byte[] baixarBytesAia(String url) {
        try {
            // URLs de "CA Issuers" ICP-Brasil são tipicamente HTTP simples (repositório público da
            // AC) -- HttpClient.newHttpClient() com o trust store padrão da JVM é suficiente, sem
            // precisar do SSLContext com certificado cliente usado para falar com a SEFAZ.
            HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
            HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() / 100 != 2) {
                throw new ComunicacaoException("Busca de CA Issuers retornou HTTP " + response.statusCode() + ": " + url, null);
            }
            return response.body();
        } catch (ComunicacaoException e) {
            throw e;
        } catch (Exception e) {
            throw new ComunicacaoException("Falha ao buscar CA Issuers em " + url, e);
        }
    }
}
