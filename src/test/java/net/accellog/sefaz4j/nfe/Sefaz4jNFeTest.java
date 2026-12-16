package net.accellog.sefaz4j.nfe;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.ByteArrayInputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;

import net.accellog.sefaz4j.endpoints.Ambiente;
import net.accellog.sefaz4j.endpoints.UF;
import net.accellog.sefaz4j.nfe.model.ObjectFactory;
import net.accellog.sefaz4j.nfe.model.TNFe;
import net.accellog.sefaz4j.validacao.ValidacaoXsdException;
import net.accellog.sefaz4j.webservice.ComunicacaoException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;

public class Sefaz4jNFeTest {

    private HttpsServer servidor;
    private byte[] pfxBytes;

    // Sefaz4jNFe delega em SefazHttpClient, que valida o certificado do
    // servidor contra o truststore padrão da JVM (Task 8). O servidor HTTPS
    // local deste teste apresenta o certificado autoassinado de teste.pfx,
    // que não faz parte dessa cadeia de confiança padrão — então, só para
    // este teste, apontamos o truststore padrão da JVM para o próprio
    // teste.pfx, restaurando as propriedades no @After.
    private String trustStoreOriginal;
    private String trustStoreTypeOriginal;
    private String trustStorePasswordOriginal;
    private String disableHostnameVerificationOriginal;

    @Before
    public void subirServidorHttpsLocal() throws Exception {
        pfxBytes = Files.readAllBytes(Path.of("src/test/resources/certs/teste.pfx"));

        trustStoreOriginal = System.getProperty("javax.net.ssl.trustStore");
        trustStoreTypeOriginal = System.getProperty("javax.net.ssl.trustStoreType");
        trustStorePasswordOriginal = System.getProperty("javax.net.ssl.trustStorePassword");
        disableHostnameVerificationOriginal = System.getProperty("jdk.internal.httpclient.disableHostnameVerification");
        System.setProperty("javax.net.ssl.trustStore", "src/test/resources/certs/teste.pfx");
        System.setProperty("javax.net.ssl.trustStoreType", "PKCS12");
        System.setProperty("javax.net.ssl.trustStorePassword", "teste123");
        System.setProperty("jdk.internal.httpclient.disableHostnameVerification", "true");

        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(new ByteArrayInputStream(pfxBytes), "teste123".toCharArray());
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(keyStore, "teste123".toCharArray());
        SSLContext sslContext = SSLContext.getInstance("TLSv1.2");
        sslContext.init(kmf.getKeyManagers(), null, null);

        servidor = HttpsServer.create(new InetSocketAddress("localhost", 0), 0);
        servidor.setHttpsConfigurator(new HttpsConfigurator(sslContext));
        servidor.createContext("/autorizacao", exchange -> {
            byte[] resposta = ("<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
                "<soap:Body><nfeResultMsg xmlns=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeAutorizacao4\">" +
                "<retEnviNFe xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"4.00\">" +
                "<cStat>104</cStat><xMotivo>Lote processado</xMotivo>" +
                "<protNFe versao=\"4.00\"><infProt>" +
                "<chNFe>35250812345678000195550010000001231123456789</chNFe>" +
                "<cStat>100</cStat><xMotivo>Autorizado o uso da NF-e</xMotivo>" +
                "<nProt>135250000000001</nProt>" +
                "</infProt></protNFe>" +
                "</retEnviNFe></nfeResultMsg></soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resposta.length);
            exchange.getResponseBody().write(resposta);
            exchange.close();
        });
        servidor.start();
    }

    @After
    public void pararServidor() {
        try {
            if (servidor != null) {
                servidor.stop(0);
            }
        } finally {
            restaurarPropriedade("javax.net.ssl.trustStore", trustStoreOriginal);
            restaurarPropriedade("javax.net.ssl.trustStoreType", trustStoreTypeOriginal);
            restaurarPropriedade("javax.net.ssl.trustStorePassword", trustStorePasswordOriginal);
            restaurarPropriedade("jdk.internal.httpclient.disableHostnameVerification", disableHostnameVerificationOriginal);
        }
    }

    private static void restaurarPropriedade(String nome, String valorOriginal) {
        if (valorOriginal == null) {
            System.clearProperty(nome);
        } else {
            System.setProperty(nome, valorOriginal);
        }
    }

    @Test
    public void enviarXmlAssinadoRetornaResultadoAutorizado() {
        Sefaz4jConfig config = new Sefaz4jConfig(
            UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123",
            "https://localhost:" + servidor.getAddress().getPort() + "/autorizacao"
        );

        String xmlJaAssinado = "<NFe xmlns=\"http://www.portalfiscal.inf.br/nfe\">" +
            "<infNFe Id=\"NFe35250812345678000195550010000001231123456789\" versao=\"4.00\">" +
            "<ide>" +
            "<cUF>35</cUF><cNF>12345678</cNF><natOp>Venda</natOp><mod>55</mod><serie>1</serie>" +
            "<nNF>123</nNF><dhEmi>2025-08-12T10:00:00-03:00</dhEmi><tpNF>1</tpNF><idDest>1</idDest>" +
            "<cMunFG>3550308</cMunFG><tpImp>1</tpImp><tpEmis>1</tpEmis><cDV>9</cDV><tpAmb>1</tpAmb>" +
            "<finNFe>1</finNFe><indFinal>1</indFinal><indPres>1</indPres><procEmi>0</procEmi><verProc>1.0</verProc>" +
            "</ide>" +
            "<emit>" +
            "<CNPJ>12345678000195</CNPJ><xNome>Empresa Teste LTDA</xNome>" +
            "<enderEmit><xLgr>Rua Teste</xLgr><nro>100</nro><xBairro>Centro</xBairro>" +
            "<cMun>3550308</cMun><xMun>Sao Paulo</xMun><UF>SP</UF><CEP>01310100</CEP></enderEmit>" +
            "<IE>ISENTO</IE><CRT>3</CRT>" +
            "</emit>" +
            "<det nItem=\"1\">" +
            "<prod><cProd>PROD001</cProd><cEAN>SEM GTIN</cEAN><xProd>Produto Teste</xProd><NCM>00</NCM>" +
            "<CFOP>5102</CFOP><uCom>UN</uCom><qCom>1</qCom><vUnCom>10.00</vUnCom><vProd>10.00</vProd>" +
            "<cEANTrib>SEM GTIN</cEANTrib><uTrib>UN</uTrib><qTrib>1</qTrib><vUnTrib>10.00</vUnTrib><indTot>1</indTot></prod>" +
            "<imposto/>" +
            "</det>" +
            "<total><ICMSTot>" +
            "<vBC>0.00</vBC><vICMS>0.00</vICMS><vICMSDeson>0.00</vICMSDeson><vFCP>0.00</vFCP>" +
            "<vBCST>0.00</vBCST><vST>0.00</vST><vFCPST>0.00</vFCPST><vFCPSTRet>0.00</vFCPSTRet>" +
            "<vProd>10.00</vProd><vFrete>0.00</vFrete><vSeg>0.00</vSeg><vDesc>0.00</vDesc><vII>0.00</vII>" +
            "<vIPI>0.00</vIPI><vIPIDevol>0.00</vIPIDevol><vPIS>0.00</vPIS><vCOFINS>0.00</vCOFINS>" +
            "<vOutro>0.00</vOutro><vNF>10.00</vNF>" +
            "</ICMSTot></total>" +
            "<transp><modFrete>9</modFrete></transp>" +
            "<pag><detPag><tPag>01</tPag><vPag>10.00</vPag></detPag></pag>" +
            "</infNFe>" +
            "<Signature xmlns=\"http://www.w3.org/2000/09/xmldsig#\">" +
            "<SignedInfo>" +
            "<CanonicalizationMethod Algorithm=\"http://www.w3.org/TR/2001/REC-xml-c14n-20010315\"/>" +
            "<SignatureMethod Algorithm=\"http://www.w3.org/2000/09/xmldsig#rsa-sha1\"/>" +
            "<Reference URI=\"#NFe35250812345678000195550010000001231123456789\">" +
            "<Transforms>" +
            "<Transform Algorithm=\"http://www.w3.org/2000/09/xmldsig#enveloped-signature\"/>" +
            "<Transform Algorithm=\"http://www.w3.org/TR/2001/REC-xml-c14n-20010315\"/>" +
            "</Transforms>" +
            "<DigestMethod Algorithm=\"http://www.w3.org/2000/09/xmldsig#sha1\"/>" +
            "<DigestValue>MTIzNDU2Nzg5MDEyMzQ1Njc4OTA=</DigestValue>" +
            "</Reference>" +
            "</SignedInfo>" +
            "<SignatureValue>MTIzNDU2Nzg5MDEyMzQ1Njc4OTA=</SignatureValue>" +
            "<KeyInfo><X509Data><X509Certificate>MTIzNDU2Nzg5MDEyMzQ1Njc4OTA=</X509Certificate></X509Data></KeyInfo>" +
            "</Signature>" +
            "</NFe>";

        ResultadoEmissao resultado = Sefaz4jNFe.enviarXmlAssinado(config, xmlJaAssinado);

        assertTrue(resultado.isOk());
        assertEquals("100", resultado.getCStat());
        assertEquals("35250812345678000195550010000001231123456789", resultado.getChNFe());
        assertTrue(resultado.getXmlAutorizado().contains("<nProt>135250000000001</nProt>"));
        assertTrue("xmlAutorizado deve ser um único documento bem-formado (nfeProc)",
            resultado.getXmlAutorizado().startsWith("<nfeProc") && resultado.getXmlAutorizado().endsWith("</nfeProc>"));
    }

    // 150 "Autorizado o uso da NF-e, autorização fora de prazo" é uma autorização com protocolo
    // (o ACBr aceita 100 e 150); o bot Delphi gravou como rejeitadas as NF-e que receberam 150.
    @Test
    public void enviarXmlAssinadoAutorizadaForaDePrazoEhAutorizada() {
        servidor.createContext("/autorizacao-fora-prazo", exchange -> {
            byte[] resposta = ("<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
                "<soap:Body><nfeResultMsg xmlns=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeAutorizacao4\">" +
                "<retEnviNFe xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"4.00\">" +
                "<cStat>104</cStat><xMotivo>Lote processado</xMotivo>" +
                "<protNFe versao=\"4.00\"><infProt>" +
                "<chNFe>35250812345678000195550010000001231123456789</chNFe>" +
                "<cStat>150</cStat><xMotivo>Autorizado o uso da NF-e, autorizacao fora de prazo</xMotivo>" +
                "<nProt>135250000000001</nProt>" +
                "</infProt></protNFe>" +
                "</retEnviNFe></nfeResultMsg></soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resposta.length);
            exchange.getResponseBody().write(resposta);
            exchange.close();
        });
        Sefaz4jConfig config = new Sefaz4jConfig(
            UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123",
            "https://localhost:" + servidor.getAddress().getPort() + "/autorizacao-fora-prazo"
        );

        ResultadoEmissao resultado = Sefaz4jNFe.enviarXmlAssinado(config, xmlAssinadoValido());

        assertTrue(resultado.isOk());
        assertEquals("150", resultado.getCStat());
        assertTrue(resultado.getXmlAutorizado().startsWith("<nfeProc"));
    }

    // 120 "Autorizado o uso da NF-e, com alerta" (NT 2026.002, inicialmente só NFC-e): a nota é
    // armazenada na SEFAZ e os alertas vêm no protNFe (cMsg/xMsg), sem nova transmissão. O ACBr
    // aceita 100, 120 e 150 (CStatNFeAutorizada).
    @Test
    public void enviarXmlAssinadoAutorizadaComAlertaEhAutorizada() {
        servidor.createContext("/autorizacao-com-alerta", exchange -> {
            byte[] resposta = ("<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
                "<soap:Body><nfeResultMsg xmlns=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeAutorizacao4\">" +
                "<retEnviNFe xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"4.00\">" +
                "<cStat>104</cStat><xMotivo>Lote processado</xMotivo>" +
                "<protNFe versao=\"4.00\"><infProt>" +
                "<chNFe>35250812345678000195550010000001231123456789</chNFe>" +
                "<cStat>120</cStat><xMotivo>Autorizado o uso da NF-e, com alerta</xMotivo>" +
                "<nProt>135250000000001</nProt>" +
                "<cMsg>1</cMsg><xMsg>Alerta de teste</xMsg>" +
                "</infProt></protNFe>" +
                "</retEnviNFe></nfeResultMsg></soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resposta.length);
            exchange.getResponseBody().write(resposta);
            exchange.close();
        });
        Sefaz4jConfig config = new Sefaz4jConfig(
            UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123",
            "https://localhost:" + servidor.getAddress().getPort() + "/autorizacao-com-alerta"
        );

        ResultadoEmissao resultado = Sefaz4jNFe.enviarXmlAssinado(config, xmlAssinadoValido());

        assertTrue(resultado.isOk());
        assertEquals("120", resultado.getCStat());
        assertEquals("135250000000001", resultado.getNProt());
        assertTrue(resultado.getXmlAutorizado().startsWith("<nfeProc"));
    }

    // Prova do contrato de erro corrigido (finding #1 do review final):
    // ok=false deve significar SOMENTE "SEFAZ devolveu cStat != 100" — uma
    // falha técnica de validação de schema tem que se propagar como
    // exceção, nunca ser engolida num ResultadoEmissao(ok=false) fabricado.
    // enviarXmlAssinado valida o XML (ValidadorXsd.validar) antes de tocar
    // rede, então este teste não depende do servidor HTTPS local.
    @Test(expected = ValidacaoXsdException.class)
    public void enviarXmlAssinadoPropagaValidacaoXsdExceptionParaXmlInvalido() {
        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");

        Sefaz4jNFe.enviarXmlAssinado(config, "<NFe xmlns=\"http://www.portalfiscal.inf.br/nfe\"><infNFe/></NFe>");
    }

    // Prova do finding #4 do review final: se o lote continuar com cStat
    // 103 ("em processamento") mesmo depois de ReciboPoller esgotar as
    // tentativas, a fachada deve lançar ComunicacaoException — nunca
    // devolver um ResultadoEmissao(ok=false) indistinguível de uma rejeição
    // de negócio real. Usa um segundo contexto HTTPS local (retautorizacao)
    // que sempre responde 103, e o override de URL simétrico ao de
    // autorização para apontar o polling para ele em vez do endpoint real
    // da SEFAZ.
    @Test(expected = ComunicacaoException.class)
    public void enviarXmlAssinadoLancaComunicacaoExceptionQuandoPollingEsgotaAindaEmProcessamento() {
        servidor.createContext("/autorizacao-em-processamento", exchange -> {
            byte[] resposta = ("<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
                "<soap:Body><nfeResultMsg xmlns=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeAutorizacao4\">" +
                "<retEnviNFe xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"4.00\">" +
                "<cStat>103</cStat><xMotivo>Lote recebido com sucesso</xMotivo>" +
                "<infRec><nRec>123456789012345</nRec></infRec>" +
                "</retEnviNFe></nfeResultMsg></soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resposta.length);
            exchange.getResponseBody().write(resposta);
            exchange.close();
        });
        servidor.createContext("/retautorizacao-em-processamento", exchange -> {
            byte[] resposta = ("<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
                "<soap:Body><nfeResultMsg xmlns=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeRetAutorizacao4\">" +
                "<retConsReciNFe xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"4.00\">" +
                "<cStat>103</cStat><xMotivo>Lote ainda em processamento</xMotivo>" +
                "</retConsReciNFe></nfeResultMsg></soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resposta.length);
            exchange.getResponseBody().write(resposta);
            exchange.close();
        });

        Sefaz4jConfig config = new Sefaz4jConfig(
            UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123",
            "https://localhost:" + servidor.getAddress().getPort() + "/autorizacao-em-processamento"
        );
        config.setUrlRetAutorizacaoOverride(
            "https://localhost:" + servidor.getAddress().getPort() + "/retautorizacao-em-processamento"
        );
        config.setMaxTentativasPolling(2);
        config.setIntervaloPolling(Duration.ofMillis(1));

        Sefaz4jNFe.enviarXmlAssinado(config, xmlAssinadoValido());
    }

    // Esgotar o polling é incerteza: a NF-e pode ter sido autorizada. A exceção leva o XML assinado
    // transmitido, para o chamador guardar e anexar depois o protocolo de uma consulta (#52346).
    @Test
    public void comunicacaoExceptionDaEmissaoLevaOXmlAssinadoTransmitido() {
        servidor.createContext("/autorizacao-103", exchange -> {
            byte[] resposta = ("<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
                "<soap:Body><nfeResultMsg xmlns=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeAutorizacao4\">" +
                "<retEnviNFe xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"4.00\">" +
                "<cStat>103</cStat><xMotivo>Lote recebido com sucesso</xMotivo>" +
                "<infRec><nRec>123456789012345</nRec></infRec>" +
                "</retEnviNFe></nfeResultMsg></soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resposta.length);
            exchange.getResponseBody().write(resposta);
            exchange.close();
        });
        servidor.createContext("/retautorizacao-103", exchange -> {
            byte[] resposta = ("<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
                "<soap:Body><nfeResultMsg xmlns=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeRetAutorizacao4\">" +
                "<retConsReciNFe xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"4.00\">" +
                "<cStat>103</cStat><xMotivo>Lote ainda em processamento</xMotivo>" +
                "</retConsReciNFe></nfeResultMsg></soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resposta.length);
            exchange.getResponseBody().write(resposta);
            exchange.close();
        });
        Sefaz4jConfig config = new Sefaz4jConfig(
            UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123",
            "https://localhost:" + servidor.getAddress().getPort() + "/autorizacao-103"
        );
        config.setUrlRetAutorizacaoOverride("https://localhost:" + servidor.getAddress().getPort() + "/retautorizacao-103");
        config.setMaxTentativasPolling(2);
        config.setIntervaloPolling(Duration.ofMillis(1));

        String xml = xmlAssinadoValido();
        try {
            Sefaz4jNFe.enviarXmlAssinado(config, xml);
            org.junit.Assert.fail("esperava ComunicacaoException");
        } catch (ComunicacaoException e) {
            assertEquals(xml, e.getXmlEnviado());
        }
    }

    // Prova do finding #8 do review final: enviar um TNFe cujo ide.tpAmb
    // não corresponde ao Ambiente configurado deve falhar cedo e
    // explicitamente, antes de montar/assinar/enviar nada — evita o
    // footgun real de emitir um documento marcado Homologação contra
    // Produção (ou vice-versa).
    @Test(expected = IllegalArgumentException.class)
    public void emitirRejeitaTpAmbDivergenteDoAmbienteConfigurado() {
        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");

        ObjectFactory fabrica = new ObjectFactory();
        TNFe nfe = fabrica.createTNFe();
        TNFe.InfNFe infNFe = fabrica.createTNFeInfNFe();
        TNFe.InfNFe.Ide ide = fabrica.createTNFeInfNFeIde();
        ide.setTpAmb("2"); // Homologação, config está em PRODUCAO (tpAmb=1)
        infNFe.setIde(ide);
        nfe.setInfNFe(infNFe);

        Sefaz4jNFe.emitir(config, nfe);
    }

    @Test
    public void consultarSituacaoRetornaAutorizada() {
        servidor.createContext("/consulta", exchange -> {
            byte[] resposta = ("<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
                "<soap:Body><nfeResultMsg xmlns=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeConsultaProtocolo4\">" +
                "<retConsSitNFe xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"4.00\">" +
                "<tpAmb>2</tpAmb><verAplic>SP_1.0.0</verAplic>" +
                "<cStat>100</cStat><xMotivo>Autorizado o uso da NF-e</xMotivo>" +
                "<cUF>35</cUF><dhRecbto>2025-08-12T10:05:00-03:00</dhRecbto>" +
                "<chNFe>35250812345678000195550010000001231123456789</chNFe>" +
                "<protNFe versao=\"4.00\"><infProt>" +
                "<chNFe>35250812345678000195550010000001231123456789</chNFe>" +
                "<cStat>100</cStat><xMotivo>Autorizado o uso da NF-e</xMotivo>" +
                "<nProt>135250000000001</nProt>" +
                "</infProt></protNFe>" +
                "</retConsSitNFe></nfeResultMsg></soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resposta.length);
            exchange.getResponseBody().write(resposta);
            exchange.close();
        });

        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");
        config.setUrlConsultaProtocoloOverride("https://localhost:" + servidor.getAddress().getPort() + "/consulta");

        ResultadoConsulta resultado = Sefaz4jNFe.consultarSituacao(config, "35250812345678000195550010000001231123456789");

        assertTrue(resultado.isOk());
        assertEquals("100", resultado.getCStat());
        assertEquals("35250812345678000195550010000001231123456789", resultado.getChNFe());
        assertTrue(resultado.getProtocoloXml().contains("<nProt>135250000000001</nProt>"));
    }

    @Test
    public void consultarSituacaoRetornaNaoAutorizadaSemLancarExcecao() {
        servidor.createContext("/consulta-inexistente", exchange -> {
            byte[] resposta = ("<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
                "<soap:Body><nfeResultMsg xmlns=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeConsultaProtocolo4\">" +
                "<retConsSitNFe xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"4.00\">" +
                "<tpAmb>2</tpAmb><verAplic>SP_1.0.0</verAplic>" +
                "<cStat>217</cStat><xMotivo>NF-e não consta na base de dados da SEFAZ</xMotivo>" +
                "<cUF>35</cUF><dhRecbto>2025-08-12T10:05:00-03:00</dhRecbto>" +
                "<chNFe>35250812345678000195550010000001231123456789</chNFe>" +
                "</retConsSitNFe></nfeResultMsg></soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resposta.length);
            exchange.getResponseBody().write(resposta);
            exchange.close();
        });

        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");
        config.setUrlConsultaProtocoloOverride("https://localhost:" + servidor.getAddress().getPort() + "/consulta-inexistente");

        ResultadoConsulta resultado = Sefaz4jNFe.consultarSituacao(config, "35250812345678000195550010000001231123456789");

        assertFalse(resultado.isOk());
        assertEquals("217", resultado.getCStat());
    }

    // Prova do finding #4 do review final: chaveAcesso malformado (aqui, curto
    // demais) deve falhar cedo com IllegalArgumentException — nunca vazar como
    // StringIndexOutOfBoundsException/NullPointerException. Não depende do
    // servidor HTTPS local: a validação ocorre antes de qualquer chamada de rede.
    @Test(expected = IllegalArgumentException.class)
    public void consultarSituacaoRejeitaChaveAcessoInvalida() {
        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");

        Sefaz4jNFe.consultarSituacao(config, "chave-invalida");
    }

    @Test
    public void cancelarRetornaEventoRegistrado() {
        servidor.createContext("/evento", exchange -> {
            byte[] resposta = ("<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
                "<soap:Body><nfeResultMsg xmlns=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeRecepcaoEvento4\">" +
                "<retEnvEvento xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"1.00\">" +
                "<idLote>1</idLote><tpAmb>2</tpAmb><verAplic>SP_1.0.0</verAplic><cOrgao>35</cOrgao>" +
                "<cStat>128</cStat><xMotivo>Lote de evento processado</xMotivo>" +
                "<retEvento versao=\"1.00\"><infEvento>" +
                "<tpAmb>2</tpAmb><verAplic>SP_1.0.0</verAplic><cOrgao>35</cOrgao>" +
                "<cStat>135</cStat><xMotivo>Evento registrado e vinculado a NF-e</xMotivo>" +
                "<chNFe>35250812345678000195550010000001231123456789</chNFe>" +
                "<tpEvento>110111</tpEvento><xEvento>Cancelamento</xEvento><nSeqEvento>1</nSeqEvento>" +
                "<dhRegEvento>2025-08-12T10:11:00-03:00</dhRegEvento>" +
                "<nProt>135250000000002</nProt>" +
                "</infEvento></retEvento>" +
                "</retEnvEvento></nfeResultMsg></soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resposta.length);
            exchange.getResponseBody().write(resposta);
            exchange.close();
        });

        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");
        config.setUrlRecepcaoEventoOverride("https://localhost:" + servidor.getAddress().getPort() + "/evento");

        ResultadoEvento resultado = Sefaz4jNFe.cancelar(
            config,
            "35250812345678000195550010000001231123456789",
            "135250000000001",
            "Justificativa de teste com quinze ou mais caracteres"
        );

        assertTrue(resultado.isOk());
        assertEquals("135", resultado.getCStat());
        assertEquals("135250000000002", resultado.getNProt());
        assertTrue(resultado.getXmlEvento().startsWith("<procEventoNFe versao=\"1.00\" xmlns=\"http://www.portalfiscal.inf.br/nfe\"><evento "));
        assertTrue(resultado.getXmlEvento().contains("<tpEvento>110111</tpEvento>"));
        assertTrue(resultado.getXmlEvento().endsWith("</retEvento></procEventoNFe>"));
    }

    // Prova do finding #5 do review final: quando a SEFAZ rejeita o EVENTO no
    // nível do LOTE (sem devolver nenhum <retEvento> individual — cenário
    // real de duplicidade/rejeição de lote), enviarEProcessarEvento tem que
    // cair no fallback (cStat/xMotivo do retEnvEvento) em vez de quebrar por
    // protocoloXml==null; isOk() deve refletir a rejeição, nunca lançar.
    @Test
    public void cancelarRetornaRejeitadoSemRetEventoQuandoLoteERejeitado() {
        servidor.createContext("/evento-lote-rejeitado", exchange -> {
            byte[] resposta = ("<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
                "<soap:Body><nfeResultMsg xmlns=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeRecepcaoEvento4\">" +
                "<retEnvEvento xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"1.00\">" +
                "<idLote>1</idLote><tpAmb>2</tpAmb><verAplic>SP_1.0.0</verAplic><cOrgao>35</cOrgao>" +
                "<cStat>573</cStat><xMotivo>Duplicidade de evento</xMotivo>" +
                "</retEnvEvento></nfeResultMsg></soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resposta.length);
            exchange.getResponseBody().write(resposta);
            exchange.close();
        });

        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");
        config.setUrlRecepcaoEventoOverride("https://localhost:" + servidor.getAddress().getPort() + "/evento-lote-rejeitado");

        ResultadoEvento resultado = Sefaz4jNFe.cancelar(
            config,
            "35250812345678000195550010000001231123456789",
            "135250000000001",
            "Justificativa de teste com quinze ou mais caracteres"
        );

        assertFalse(resultado.isOk());
        assertEquals("573", resultado.getCStat());
    }

    @Test(expected = IllegalArgumentException.class)
    public void cancelarRejeitaJustificativaCurta() {
        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");

        Sefaz4jNFe.cancelar(
            config,
            "35250812345678000195550010000001231123456789",
            "135250000000001",
            "curta"
        );
    }

    // Prova do finding #3 do review final: TJust (usado por xJust em
    // cancelar/inutilizar) exige no máximo 255 caracteres; um valor mais
    // longo deve ser rejeitado localmente (IllegalArgumentException), não
    // deixado para falhar como uma violação genérica de XSD.
    @Test(expected = IllegalArgumentException.class)
    public void cancelarRejeitaJustificativaLonga() {
        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");

        Sefaz4jNFe.cancelar(
            config,
            "35250812345678000195550010000001231123456789",
            "135250000000001",
            "J".repeat(256)
        );
    }

    // Prova do finding #4 do review final.
    @Test(expected = IllegalArgumentException.class)
    public void cancelarRejeitaChaveAcessoInvalida() {
        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");

        Sefaz4jNFe.cancelar(
            config,
            "chave-invalida",
            "135250000000001",
            "Justificativa de teste com quinze ou mais caracteres"
        );
    }

    @Test
    public void corrigirCartaDeCorrecaoRetornaEventoRegistrado() {
        servidor.createContext("/evento-cce", exchange -> {
            byte[] resposta = ("<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
                "<soap:Body><nfeResultMsg xmlns=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeRecepcaoEvento4\">" +
                "<retEnvEvento xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"1.00\">" +
                "<idLote>1</idLote><tpAmb>2</tpAmb><verAplic>SP_1.0.0</verAplic><cOrgao>35</cOrgao>" +
                "<cStat>128</cStat><xMotivo>Lote de evento processado</xMotivo>" +
                "<retEvento versao=\"1.00\"><infEvento>" +
                "<tpAmb>2</tpAmb><verAplic>SP_1.0.0</verAplic><cOrgao>35</cOrgao>" +
                "<cStat>135</cStat><xMotivo>Evento registrado e vinculado a NF-e</xMotivo>" +
                "<chNFe>35250812345678000195550010000001231123456789</chNFe>" +
                "<tpEvento>110110</tpEvento><xEvento>Carta de Correção</xEvento><nSeqEvento>1</nSeqEvento>" +
                "<dhRegEvento>2025-08-12T10:12:00-03:00</dhRegEvento>" +
                "<nProt>135250000000003</nProt>" +
                "</infEvento></retEvento>" +
                "</retEnvEvento></nfeResultMsg></soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resposta.length);
            exchange.getResponseBody().write(resposta);
            exchange.close();
        });

        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");
        config.setUrlRecepcaoEventoOverride("https://localhost:" + servidor.getAddress().getPort() + "/evento-cce");

        ResultadoEvento resultado = Sefaz4jNFe.corrigirCartaDeCorrecao(
            config,
            "35250812345678000195550010000001231123456789",
            "Correção de teste com quinze ou mais caracteres para descrever o erro cadastral corrigido"
        );

        assertTrue(resultado.isOk());
        assertEquals("135", resultado.getCStat());
        assertEquals("135250000000003", resultado.getNProt());
        // #51949: a DACCE do Wezi (sped-da Dacce) lê o <evento> assinado do XML gravado; com só o
        // retEvento ela quebrava em "getElementsByTagName() on null".
        String xmlEvento = resultado.getXmlEvento();
        assertTrue(xmlEvento.startsWith("<procEventoNFe versao=\"1.00\" xmlns=\"http://www.portalfiscal.inf.br/nfe\"><evento "));
        assertTrue(xmlEvento.contains("<xCorrecao>Correção de teste"));
        assertTrue(xmlEvento.indexOf("</evento>") < xmlEvento.indexOf("<retEvento"));
        assertTrue(xmlEvento.contains("<nProt>135250000000003</nProt>"));
        assertTrue(xmlEvento.endsWith("</retEvento></procEventoNFe>"));
    }

    // Prova do finding #5 do review final: mesma forma de rejeição no nível
    // do LOTE (sem <retEvento> individual) para a CC-e, e cobertura da
    // sobrecarga de 4 argumentos com nSeqEvento != 1 (aqui, 2).
    @Test
    public void corrigirCartaDeCorrecaoRetornaRejeitadoSemRetEventoQuandoLoteERejeitado() {
        servidor.createContext("/evento-cce-lote-rejeitado", exchange -> {
            byte[] resposta = ("<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
                "<soap:Body><nfeResultMsg xmlns=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeRecepcaoEvento4\">" +
                "<retEnvEvento xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"1.00\">" +
                "<idLote>1</idLote><tpAmb>2</tpAmb><verAplic>SP_1.0.0</verAplic><cOrgao>35</cOrgao>" +
                "<cStat>999</cStat><xMotivo>Rejeição: Erro não catalogado</xMotivo>" +
                "</retEnvEvento></nfeResultMsg></soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resposta.length);
            exchange.getResponseBody().write(resposta);
            exchange.close();
        });

        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");
        config.setUrlRecepcaoEventoOverride("https://localhost:" + servidor.getAddress().getPort() + "/evento-cce-lote-rejeitado");

        ResultadoEvento resultado = Sefaz4jNFe.corrigirCartaDeCorrecao(
            config,
            "35250812345678000195550010000001231123456789",
            "Correção de teste com quinze ou mais caracteres para descrever o erro cadastral corrigido",
            2
        );

        assertFalse(resultado.isOk());
        assertEquals("999", resultado.getCStat());
        // sem retEvento não há procEventoNFe: fica só o evento assinado, como em ResultadoEmissao
        assertTrue(resultado.getXmlEvento().startsWith("<evento "));
        assertTrue(resultado.getXmlEvento().endsWith("</evento>"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void corrigirCartaDeCorrecaoRejeitaTextoCurto() {
        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");

        Sefaz4jNFe.corrigirCartaDeCorrecao(
            config,
            "35250812345678000195550010000001231123456789",
            "curta",
            2
        );
    }

    // Prova do finding #3 do review final: xCorrecao (leiauteCCe_v1.00.xsd)
    // exige no máximo 1000 caracteres.
    @Test(expected = IllegalArgumentException.class)
    public void corrigirCartaDeCorrecaoRejeitaTextoLongo() {
        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");

        Sefaz4jNFe.corrigirCartaDeCorrecao(
            config,
            "35250812345678000195550010000001231123456789",
            "C".repeat(1001),
            2
        );
    }

    // Prova do finding #4 do review final.
    @Test(expected = IllegalArgumentException.class)
    public void corrigirCartaDeCorrecaoRejeitaChaveAcessoInvalida() {
        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");

        Sefaz4jNFe.corrigirCartaDeCorrecao(
            config,
            "chave-invalida",
            "Correção de teste com quinze ou mais caracteres para descrever o erro cadastral corrigido"
        );
    }

    // Cobre a lacuna apontada em revisão do Task 9: confirma que
    // "confRecebto_v1.00.xsd" (nome oficial do schema da SEFAZ para o grupo
    // "Confirmação de Recebimento"/Manifestação do Destinatário, localizado em
    // C:\Strada_Web\wezi\wezi-sefaz\Schemas\NFe\confRecebto_v1.00.xsd) de fato
    // valida o XML real assinado por manifestarCienciaDaOperacao — exercitando
    // ValidadorXsd.validar (dentro de enviarEProcessarEvento) com uma
    // assinatura XML-DSig real (mesmo certificado de teste usado pelos testes
    // de CC-e/cancelamento acima), não apenas a montagem não assinada já
    // coberta por Sefaz4jNFeManifestacaoTest.
    @Test
    public void manifestarCienciaDaOperacaoValidaXsdEEnviaEventoRegistrado() {
        servidor.createContext("/evento-manifestacao", exchange -> {
            byte[] resposta = ("<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
                "<soap:Body><nfeResultMsg xmlns=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeRecepcaoEvento4\">" +
                "<retEnvEvento xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"1.00\">" +
                "<idLote>1</idLote><tpAmb>2</tpAmb><verAplic>AN_1.0.0</verAplic><cOrgao>91</cOrgao>" +
                "<cStat>128</cStat><xMotivo>Lote de evento processado</xMotivo>" +
                "<retEvento versao=\"1.00\"><infEvento>" +
                "<tpAmb>2</tpAmb><verAplic>AN_1.0.0</verAplic><cOrgao>91</cOrgao>" +
                "<cStat>135</cStat><xMotivo>Evento registrado e vinculado a NF-e</xMotivo>" +
                "<chNFe>35250812345678000195550010000001231123456789</chNFe>" +
                "<tpEvento>210210</tpEvento><xEvento>Ciencia da Operacao</xEvento><nSeqEvento>1</nSeqEvento>" +
                "<dhRegEvento>2025-08-12T10:16:00-03:00</dhRegEvento>" +
                "<nProt>135250000000005</nProt>" +
                "</infEvento></retEvento>" +
                "</retEnvEvento></nfeResultMsg></soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resposta.length);
            exchange.getResponseBody().write(resposta);
            exchange.close();
        });

        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");
        config.setUrlRecepcaoEventoOverride("https://localhost:" + servidor.getAddress().getPort() + "/evento-manifestacao");

        ResultadoManifestacao resultado = Sefaz4jNFe.manifestarCienciaDaOperacao(
            config,
            "35250812345678000195550010000001231123456789",
            "98765432000188"
        );

        assertTrue(resultado.getResultadoEvento().isOk());
        assertEquals("135", resultado.getResultadoEvento().getCStat());
        assertEquals("135250000000005", resultado.getResultadoEvento().getNProt());
        assertTrue(resultado.getXmlEnvio().contains("<cOrgao>91</cOrgao>"));
        assertTrue(resultado.getXmlEnvio().contains("<tpEvento>210210</tpEvento>"));
        assertTrue(resultado.getXmlEnvio().contains("<descEvento>Ciencia da Operacao</descEvento>"));
        assertTrue("xmlEnvio deve carregar a assinatura de fato enviada",
            resultado.getXmlEnvio().contains("<Signature xmlns=\"http://www.w3.org/2000/09/xmldsig#\">"));
    }

    @Test
    public void inutilizarRetornaHomologado() {
        servidor.createContext("/inutilizacao", exchange -> {
            byte[] resposta = ("<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
                "<soap:Body><nfeResultMsg xmlns=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeInutilizacao4\">" +
                "<retInutNFe xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"4.00\">" +
                "<infInut Id=\"ID35" + "25" + "12345678000195" + "55" + "001" + "000000123" + "000000124\">" +
                "<tpAmb>2</tpAmb><verAplic>SP_1.0.0</verAplic>" +
                "<cStat>102</cStat><xMotivo>Inutilização de número homologado</xMotivo>" +
                "<cUF>35</cUF><ano>25</ano><CNPJ>12345678000195</CNPJ><mod>55</mod><serie>001</serie>" +
                "<nNFIni>000000123</nNFIni><nNFFin>000000124</nNFFin>" +
                "<dhRecbto>2025-08-12T10:15:00-03:00</dhRecbto>" +
                "<nProt>135250000000004</nProt>" +
                "</infInut>" +
                "</retInutNFe></nfeResultMsg></soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resposta.length);
            exchange.getResponseBody().write(resposta);
            exchange.close();
        });

        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");
        config.setUrlInutilizacaoOverride("https://localhost:" + servidor.getAddress().getPort() + "/inutilizacao");

        ResultadoInutilizacao resultado = Sefaz4jNFe.inutilizar(
            config, "35", "25", "12345678000195", "1", "123", "124",
            "Justificativa de teste com quinze ou mais caracteres"
        );

        assertTrue(resultado.isOk());
        assertEquals("102", resultado.getCStat());
    }

    // Prova do finding #5 do review final: rejeição de negócio da SEFAZ
    // (cStat != 102) deve virar ResultadoInutilizacao(ok=false), nunca lançar.
    @Test
    public void inutilizarRetornaRejeitado() {
        servidor.createContext("/inutilizacao-rejeitada", exchange -> {
            byte[] resposta = ("<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
                "<soap:Body><nfeResultMsg xmlns=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeInutilizacao4\">" +
                "<retInutNFe xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"4.00\">" +
                "<infInut Id=\"ID35" + "25" + "12345678000195" + "55" + "001" + "000000123" + "000000124\">" +
                "<tpAmb>2</tpAmb><verAplic>SP_1.0.0</verAplic>" +
                "<cStat>241</cStat><xMotivo>nNFIni deve ser menor ou igual a nNFFin</xMotivo>" +
                "<cUF>35</cUF><ano>25</ano><CNPJ>12345678000195</CNPJ><mod>55</mod><serie>001</serie>" +
                "<nNFIni>000000123</nNFIni><nNFFin>000000124</nNFFin>" +
                "<dhRecbto>2025-08-12T10:15:00-03:00</dhRecbto>" +
                "</infInut>" +
                "</retInutNFe></nfeResultMsg></soap:Body></soap:Envelope>").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, resposta.length);
            exchange.getResponseBody().write(resposta);
            exchange.close();
        });

        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");
        config.setUrlInutilizacaoOverride("https://localhost:" + servidor.getAddress().getPort() + "/inutilizacao-rejeitada");

        ResultadoInutilizacao resultado = Sefaz4jNFe.inutilizar(
            config, "35", "25", "12345678000195", "1", "123", "124",
            "Justificativa de teste com quinze ou mais caracteres"
        );

        assertFalse(resultado.isOk());
        assertEquals("241", resultado.getCStat());
    }

    @Test(expected = IllegalArgumentException.class)
    public void inutilizarRejeitaJustificativaCurta() {
        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");

        Sefaz4jNFe.inutilizar(config, "35", "25", "12345678000195", "1", "123", "124", "curta");
    }

    // Prova do finding #3 do review final.
    @Test(expected = IllegalArgumentException.class)
    public void inutilizarRejeitaJustificativaLonga() {
        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");

        Sefaz4jNFe.inutilizar(config, "35", "25", "12345678000195", "1", "123", "124", "J".repeat(256));
    }

    @Test(expected = IllegalArgumentException.class)
    public void inutilizarRejeitaCamposComTamanhoErrado() {
        Sefaz4jConfig config = new Sefaz4jConfig(UF.SP, Ambiente.PRODUCAO, pfxBytes, "teste123");

        // nNFIni com 10 dígitos (formato natural, sem zero à esquerda) excede a largura de 9
        // reservada para o Id — concatenação não bate em 41 dígitos.
        Sefaz4jNFe.inutilizar(
            config, "35", "25", "12345678000195", "1", "1234567890", "124",
            "Justificativa de teste com quinze ou mais caracteres"
        );
    }

    private static String xmlAssinadoValido() {
        return "<NFe xmlns=\"http://www.portalfiscal.inf.br/nfe\">" +
            "<infNFe Id=\"NFe35250812345678000195550010000001231123456789\" versao=\"4.00\">" +
            "<ide>" +
            "<cUF>35</cUF><cNF>12345678</cNF><natOp>Venda</natOp><mod>55</mod><serie>1</serie>" +
            "<nNF>123</nNF><dhEmi>2025-08-12T10:00:00-03:00</dhEmi><tpNF>1</tpNF><idDest>1</idDest>" +
            "<cMunFG>3550308</cMunFG><tpImp>1</tpImp><tpEmis>1</tpEmis><cDV>9</cDV><tpAmb>1</tpAmb>" +
            "<finNFe>1</finNFe><indFinal>1</indFinal><indPres>1</indPres><procEmi>0</procEmi><verProc>1.0</verProc>" +
            "</ide>" +
            "<emit>" +
            "<CNPJ>12345678000195</CNPJ><xNome>Empresa Teste LTDA</xNome>" +
            "<enderEmit><xLgr>Rua Teste</xLgr><nro>100</nro><xBairro>Centro</xBairro>" +
            "<cMun>3550308</cMun><xMun>Sao Paulo</xMun><UF>SP</UF><CEP>01310100</CEP></enderEmit>" +
            "<IE>ISENTO</IE><CRT>3</CRT>" +
            "</emit>" +
            "<det nItem=\"1\">" +
            "<prod><cProd>PROD001</cProd><cEAN>SEM GTIN</cEAN><xProd>Produto Teste</xProd><NCM>00</NCM>" +
            "<CFOP>5102</CFOP><uCom>UN</uCom><qCom>1</qCom><vUnCom>10.00</vUnCom><vProd>10.00</vProd>" +
            "<cEANTrib>SEM GTIN</cEANTrib><uTrib>UN</uTrib><qTrib>1</qTrib><vUnTrib>10.00</vUnTrib><indTot>1</indTot></prod>" +
            "<imposto/>" +
            "</det>" +
            "<total><ICMSTot>" +
            "<vBC>0.00</vBC><vICMS>0.00</vICMS><vICMSDeson>0.00</vICMSDeson><vFCP>0.00</vFCP>" +
            "<vBCST>0.00</vBCST><vST>0.00</vST><vFCPST>0.00</vFCPST><vFCPSTRet>0.00</vFCPSTRet>" +
            "<vProd>10.00</vProd><vFrete>0.00</vFrete><vSeg>0.00</vSeg><vDesc>0.00</vDesc><vII>0.00</vII>" +
            "<vIPI>0.00</vIPI><vIPIDevol>0.00</vIPIDevol><vPIS>0.00</vPIS><vCOFINS>0.00</vCOFINS>" +
            "<vOutro>0.00</vOutro><vNF>10.00</vNF>" +
            "</ICMSTot></total>" +
            "<transp><modFrete>9</modFrete></transp>" +
            "<pag><detPag><tPag>01</tPag><vPag>10.00</vPag></detPag></pag>" +
            "</infNFe>" +
            "<Signature xmlns=\"http://www.w3.org/2000/09/xmldsig#\">" +
            "<SignedInfo>" +
            "<CanonicalizationMethod Algorithm=\"http://www.w3.org/TR/2001/REC-xml-c14n-20010315\"/>" +
            "<SignatureMethod Algorithm=\"http://www.w3.org/2000/09/xmldsig#rsa-sha1\"/>" +
            "<Reference URI=\"#NFe35250812345678000195550010000001231123456789\">" +
            "<Transforms>" +
            "<Transform Algorithm=\"http://www.w3.org/2000/09/xmldsig#enveloped-signature\"/>" +
            "<Transform Algorithm=\"http://www.w3.org/TR/2001/REC-xml-c14n-20010315\"/>" +
            "</Transforms>" +
            "<DigestMethod Algorithm=\"http://www.w3.org/2000/09/xmldsig#sha1\"/>" +
            "<DigestValue>MTIzNDU2Nzg5MDEyMzQ1Njc4OTA=</DigestValue>" +
            "</Reference>" +
            "</SignedInfo>" +
            "<SignatureValue>MTIzNDU2Nzg5MDEyMzQ1Njc4OTA=</SignatureValue>" +
            "<KeyInfo><X509Data><X509Certificate>MTIzNDU2Nzg5MDEyMzQ1Njc4OTA=</X509Certificate></X509Data></KeyInfo>" +
            "</Signature>" +
            "</NFe>";
    }
}
