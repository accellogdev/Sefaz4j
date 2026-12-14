package net.accellog.sefaz4j.nfse.xml;

import org.junit.Test;
import org.w3c.dom.Document;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayInputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DpsLeiauteNT004Test {

    private static final String INICIO =
        "<DPS xmlns=\"http://www.sped.fazenda.gov.br/nfse\" versao=\"1.01\"><infDPS Id=\"DPS1\">"
            + "<tpEmit>1</tpEmit><finNFSe>0</finNFSe><cLocEmi>4106902</cLocEmi><prest><CNPJ>1</CNPJ></prest>";

    @Test
    public void semIbsCbsRemoveIndDestEDestDaRaiz() throws Exception {
        String xml = rebaixar(INICIO
            + "<indDest>1</indDest><dest><CNPJ>2</CNPJ></dest><serv/><valores/></infDPS></DPS>");

        assertFalse(xml, xml.contains("indDest"));
        assertFalse(xml, xml.contains("<dest>"));
        assertFalse(xml, xml.contains("finNFSe"));
        assertTrue(xml, xml.contains("</prest><serv/><valores/></infDPS>"));
    }

    @Test
    public void comIbsCbsDevolveIndDestEDestAoGrupoAntesDeImovelOuValores() throws Exception {
        String xml = rebaixar(INICIO
            + "<indDest>1</indDest><dest><CNPJ>2</CNPJ></dest><serv/><valores/>"
            + "<IBSCBS><finNFSe>0</finNFSe><cIndOp>100301</cIndOp><tpEnteGov>1</tpEnteGov>"
            + "<imovel/><valores/></IBSCBS></infDPS></DPS>");

        assertTrue(xml, xml.contains("</prest><serv/><valores/><IBSCBS>"));
        assertTrue(xml, xml.contains(
            "<tpEnteGov>1</tpEnteGov><indDest>1</indDest><dest><CNPJ>2</CNPJ></dest><imovel/><valores/></IBSCBS>"));
        assertEquals("o finNFSe do IBSCBS é da NT 004 e fica", 1, contar(xml, "<finNFSe>"));
    }

    @Test
    public void comIbsCbsSemImovelInsereAntesDeValores() throws Exception {
        String xml = rebaixar(INICIO
            + "<indDest>0</indDest><serv/><valores/>"
            + "<IBSCBS><cIndOp>100301</cIndOp><valores/></IBSCBS></infDPS></DPS>");

        assertTrue(xml, xml.contains("<IBSCBS><cIndOp>100301</cIndOp><indDest>0</indDest><valores/></IBSCBS>"));
    }

    /** O modelo é o da NT 009 v1.02; a NT 004 só aceita versao 1.00/1.01. */
    @Test
    public void voltaAVersaoParaUmPontoZeroUm() throws Exception {
        String xml = rebaixar(INICIO.replace("versao=\"1.01\"", "versao=\"1.02\"")
            + "<serv/><valores/></infDPS></DPS>");

        assertTrue(xml, xml.startsWith("<DPS xmlns=\"http://www.sped.fazenda.gov.br/nfse\" versao=\"1.01\">"));
    }

    private static int contar(String texto, String trecho) {
        return texto.split(java.util.regex.Pattern.quote(trecho), -1).length - 1;
    }

    private static String rebaixar(String xml) throws Exception {
        DocumentBuilderFactory fabrica = DocumentBuilderFactory.newInstance();
        fabrica.setNamespaceAware(true);
        Document documento = fabrica.newDocumentBuilder()
            .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));

        DpsLeiauteNT004.rebaixar(documento);

        StringWriter saida = new StringWriter();
        var transformador = TransformerFactory.newInstance().newTransformer();
        transformador.setOutputProperty("omit-xml-declaration", "yes");
        transformador.transform(new DOMSource(documento), new StreamResult(saida));
        return saida.toString();
    }
}
