package net.accellog.sefaz4j.webservice;

import org.junit.Test;

import net.accellog.sefaz4j.cte.Sefaz4jCTe;
import net.accellog.sefaz4j.mdfe.Sefaz4jMDFe;
import net.accellog.sefaz4j.nfe.Sefaz4jNFe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

// A consulta (consSitNFe/CTe/MDFe) devolve só o protocolo; o documento de distribuição (nfeProc,
// cteProc, mdfeProc) que DANFE/DACTE/DAMDFE leem precisa do XML assinado transmitido antes. O ACBr
// (TNFeConsulta.TratarResposta) anexa o protocolo ao documento carregado só quando a chave confere
// e o DigestValue da assinatura é o digVal do protocolo (ValidarDigest).
public class DocumentoComProtocoloTest {
    private static final String NS_NFE = "http://www.portalfiscal.inf.br/nfe";
    private static final String CHAVE_NFE = "35250812345678000195550010000001231123456789";

    private static String nfeAssinada(String chave, String digest) {
        return "<NFe xmlns=\"" + NS_NFE + "\"><infNFe Id=\"NFe" + chave + "\" versao=\"4.00\"><ide><nNF>123</nNF></ide></infNFe>"
            + "<Signature xmlns=\"http://www.w3.org/2000/09/xmldsig#\"><SignedInfo><Reference URI=\"#NFe" + chave + "\">"
            + "<DigestValue>" + digest + "</DigestValue></Reference></SignedInfo><SignatureValue>AAAA</SignatureValue></Signature></NFe>";
    }

    private static String protNFe(String chave, String digVal, String cStat) {
        return "<protNFe versao=\"4.00\" xmlns=\"" + NS_NFE + "\"><infProt Id=\"ID135250000000001\"><tpAmb>1</tpAmb>"
            + "<chNFe>" + chave + "</chNFe><nProt>135250000000001</nProt>"
            + (digVal == null ? "" : "<digVal>" + digVal + "</digVal>")
            + "<cStat>" + cStat + "</cStat><xMotivo>Autorizado o uso da NF-e</xMotivo></infProt></protNFe>";
    }

    @Test
    public void anexaProtocoloAoXmlAssinado() {
        String nfe = nfeAssinada(CHAVE_NFE, "c2ludGV0aWNvLWRpZ2VzdA==");
        String prot = protNFe(CHAVE_NFE, "c2ludGV0aWNvLWRpZ2VzdA==", "100");

        assertEquals("<nfeProc versao=\"4.00\" xmlns=\"" + NS_NFE + "\">" + nfe + prot + "</nfeProc>",
            Sefaz4jNFe.montarNfeProc(nfe, prot));
    }

    // Caso do chamado #52346: o único XML assinado guardado era o nfeProc da tentativa rejeitada
    // por duplicidade (204) -- o protNFe dele é trocado pelo da autorização, e a declaração XML some.
    @Test
    public void aproveitaNFeDeDentroDeUmNfeProcAnterior() {
        String nfe = nfeAssinada(CHAVE_NFE, "c2ludGV0aWNvLWRpZ2VzdA==");
        String procRejeitado = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><nfeProc versao=\"4.00\" xmlns=\"" + NS_NFE + "\">" + nfe
            + protNFe(CHAVE_NFE, "c2ludGV0aWNvLWRpZ2VzdA==", "204") + "</nfeProc>";
        String protAutorizado = protNFe(CHAVE_NFE, "c2ludGV0aWNvLWRpZ2VzdA==", "100");

        assertEquals("<nfeProc versao=\"4.00\" xmlns=\"" + NS_NFE + "\">" + nfe + protAutorizado + "</nfeProc>",
            Sefaz4jNFe.montarNfeProc(procRejeitado, protAutorizado));
    }

    // Comparação sem diferenciar maiúsculas, como o ACBr (UpperCase dos dois lados).
    @Test
    public void digestComparadoSemDiferenciarMaiusculas() {
        String nfe = nfeAssinada(CHAVE_NFE, "abcDEF=");
        String prot = protNFe(CHAVE_NFE, "ABCdef=", "100");

        assertEquals("<nfeProc versao=\"4.00\" xmlns=\"" + NS_NFE + "\">" + nfe + prot + "</nfeProc>",
            Sefaz4jNFe.montarNfeProc(nfe, prot));
    }

    // Outro XML com a mesma chave (a NF-e foi alterada e reassinada depois do envio autorizado):
    // anexar o protocolo produziria um nfeProc que não é o documento que a SEFAZ autorizou.
    @Test
    public void recusaQuandoDigestNaoConfere() {
        assertNull(Sefaz4jNFe.montarNfeProc(nfeAssinada(CHAVE_NFE, "AAAA"), protNFe(CHAVE_NFE, "BBBB", "100")));
    }

    @Test
    public void recusaQuandoChaveNaoConfere() {
        String outraChave = "35250812345678000195550010000001241123456780";
        assertNull(Sefaz4jNFe.montarNfeProc(nfeAssinada(outraChave, "AAAA"), protNFe(CHAVE_NFE, "AAAA", "100")));
    }

    @Test
    public void recusaSemDocumentoAssinado() {
        String prot = protNFe(CHAVE_NFE, "AAAA", "100");
        // a própria linha de uma CONSULTAR anterior: só o protNFe
        assertNull(Sefaz4jNFe.montarNfeProc(prot, prot));
        assertNull(Sefaz4jNFe.montarNfeProc(null, prot));
        assertNull(Sefaz4jNFe.montarNfeProc("", prot));
        assertNull(Sefaz4jNFe.montarNfeProc(nfeAssinada(CHAVE_NFE, "AAAA"), null));
        // NF-e sem assinatura não é o documento transmitido
        assertNull(Sefaz4jNFe.montarNfeProc(
            "<NFe xmlns=\"" + NS_NFE + "\"><infNFe Id=\"NFe" + CHAVE_NFE + "\" versao=\"4.00\"/></NFe>", prot));
    }

    // Um evento (procEventoNFe de CC-e/cancelamento) guardado em doe_xmlenvio não tem <NFe>.
    @Test
    public void ignoraXmlDeEvento() {
        String procEvento = "<procEventoNFe versao=\"1.00\" xmlns=\"" + NS_NFE + "\"><evento versao=\"1.00\">"
            + "<infEvento Id=\"ID110110" + CHAVE_NFE + "01\"><chNFe>" + CHAVE_NFE + "</chNFe></infEvento>"
            + "<Signature xmlns=\"http://www.w3.org/2000/09/xmldsig#\"><SignedInfo><Reference><DigestValue>AAAA</DigestValue>"
            + "</Reference></SignedInfo></Signature></evento></procEventoNFe>";
        assertNull(Sefaz4jNFe.montarNfeProc(procEvento, protNFe(CHAVE_NFE, "AAAA", "100")));
    }

    // Sem digVal no protocolo o ACBr não tem o que comparar e anexa (só a chave confere).
    @Test
    public void protocoloSemDigValAnexaPelaChave() {
        String nfe = nfeAssinada(CHAVE_NFE, "AAAA");
        String prot = protNFe(CHAVE_NFE, null, "100");
        assertEquals("<nfeProc versao=\"4.00\" xmlns=\"" + NS_NFE + "\">" + nfe + prot + "</nfeProc>",
            Sefaz4jNFe.montarNfeProc(nfe, prot));
    }

    @Test
    public void cteProc() {
        String ns = "http://www.portalfiscal.inf.br/cte";
        String chave = "41261212345678000195570010000000011000000019";
        String cte = "<CTe xmlns=\"" + ns + "\"><infCte Id=\"CTe" + chave + "\" versao=\"4.00\"/>"
            + "<Signature xmlns=\"http://www.w3.org/2000/09/xmldsig#\"><SignedInfo><Reference><DigestValue>QQ==</DigestValue>"
            + "</Reference></SignedInfo></Signature></CTe>";
        String prot = "<protCTe versao=\"4.00\" xmlns=\"" + ns + "\"><infProt><chCTe>" + chave + "</chCTe>"
            + "<digVal>QQ==</digVal><cStat>100</cStat></infProt></protCTe>";

        assertEquals("<cteProc versao=\"4.00\" xmlns=\"" + ns + "\">" + cte + prot + "</cteProc>",
            Sefaz4jCTe.montarCteProc(cte, prot));
        assertNull(Sefaz4jCTe.montarCteProc(cte, prot.replace("QQ==", "Qg==")));
    }

    @Test
    public void mdfeProc() {
        String ns = "http://www.portalfiscal.inf.br/mdfe";
        String chave = "41261212345678000195580010000000011000000016";
        String mdfe = "<MDFe xmlns=\"" + ns + "\"><infMDFe Id=\"MDFe" + chave + "\" versao=\"3.00\"/>"
            + "<Signature xmlns=\"http://www.w3.org/2000/09/xmldsig#\"><SignedInfo><Reference><DigestValue>QQ==</DigestValue>"
            + "</Reference></SignedInfo></Signature></MDFe>";
        String prot = "<protMDFe versao=\"3.00\" xmlns=\"" + ns + "\"><infProt><chMDFe>" + chave + "</chMDFe>"
            + "<digVal>QQ==</digVal><cStat>100</cStat></infProt></protMDFe>";

        assertEquals("<mdfeProc versao=\"3.00\" xmlns=\"" + ns + "\">" + mdfe + prot + "</mdfeProc>",
            Sefaz4jMDFe.montarMdfeProc(mdfe, prot));
    }

    // A ComunicacaoException de uma emissão leva o XML assinado que foi transmitido: numa falha de
    // comunicação a SEFAZ pode ter autorizado o documento, e só esse XML vira o nfeProc depois.
    @Test
    public void comXmlEnviadoPreservaMensagemCausaEPilha() {
        Throwable causa = new java.net.SocketTimeoutException("timeout");
        ComunicacaoException original = new ComunicacaoException("Falha de comunicação", causa);

        ComunicacaoException comXml = original.comXmlEnviado("<NFe/>");

        assertNull(original.getXmlEnviado());
        assertEquals("<NFe/>", comXml.getXmlEnviado());
        assertEquals("Falha de comunicação", comXml.getMessage());
        assertEquals(causa, comXml.getCause());
        assertEquals(original.getStackTrace().length, comXml.getStackTrace().length);
    }
}
