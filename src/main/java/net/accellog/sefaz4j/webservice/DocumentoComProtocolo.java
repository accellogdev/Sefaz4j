package net.accellog.sefaz4j.webservice;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Monta o documento de distribuição (nfeProc/cteProc/mdfeProc) a partir de um XML que contém o
 * documento assinado -- ele mesmo, ou um *Proc anterior, como o de uma tentativa rejeitada por
 * duplicidade -- e do protocolo devolvido por uma consulta de situação.
 *
 * <p>Mesma regra do ACBr ({@code TNFeConsulta.TratarResposta}, {@code ValidarDigest}): o protocolo
 * só é anexado se a chave do documento for a do protocolo e o DigestValue da assinatura for o
 * {@code digVal} do protocolo (sem diferenciar maiúsculas; sem digVal, vale só a chave). Do
 * contrário o resultado seria um documento que não é o que a SEFAZ autorizou.
 *
 * <p>Trabalha sobre o texto, sem reserializar o documento, para não alterar o XML assinado.
 */
public final class DocumentoComProtocolo {
    private static final Pattern DIGEST_VALUE = Pattern.compile("<(?:[\\w.-]+:)?DigestValue>\\s*([^<\\s]+)\\s*</");

    private DocumentoComProtocolo() {
    }

    /**
     * @param elementoDocumento nome do elemento do documento (NFe, CTe, MDFe), que também é o prefixo
     *                          do atributo Id do infXxx
     * @param elementoChave     elemento da chave no protocolo (chNFe, chCTe, chMDFe)
     * @return o *Proc, ou {@code null} se não há documento assinado ou ele não é o do protocolo
     */
    public static String montar(String xmlComDocumento, String protocoloXml, String elementoDocumento, String elementoChave,
                         String elementoProc, String versaoProc, String namespace) {
        if (vazio(xmlComDocumento) || vazio(protocoloXml)) {
            return null;
        }

        String documento = extrairElemento(xmlComDocumento, elementoDocumento);
        if (documento == null) {
            return null;
        }

        String chaveDocumento = primeiroGrupo(documento, "\\sId=\"" + elementoDocumento + "([0-9A-Za-z]{44})\"");
        String chaveProtocolo = textoDoElemento(protocoloXml, elementoChave);
        if (chaveDocumento == null || !chaveDocumento.equals(chaveProtocolo)) {
            return null;
        }

        Matcher digest = DIGEST_VALUE.matcher(documento);
        if (!digest.find()) {
            return null;
        }
        String digVal = textoDoElemento(protocoloXml, "digVal");
        if (!vazio(digVal) && !digVal.trim().equalsIgnoreCase(digest.group(1))) {
            return null;
        }

        return "<" + elementoProc + " versao=\"" + versaoProc + "\" xmlns=\"" + namespace + "\">"
            + documento + protocoloXml.trim() + "</" + elementoProc + ">";
    }

    // Do "<NFe" (seguido de espaço ou ">", para não pegar outro elemento com o mesmo prefixo) até o
    // último "</NFe>".
    private static String extrairElemento(String xml, String elemento) {
        Matcher inicio = Pattern.compile("<" + elemento + "[\\s>]").matcher(xml);
        if (!inicio.find()) {
            return null;
        }
        String fechamento = "</" + elemento + ">";
        int fim = xml.lastIndexOf(fechamento);
        if (fim < inicio.start()) {
            return null;
        }
        return xml.substring(inicio.start(), fim + fechamento.length());
    }

    private static String textoDoElemento(String xml, String elemento) {
        return primeiroGrupo(xml, "<(?:[\\w.-]+:)?" + elemento + ">\\s*([^<]*?)\\s*</");
    }

    private static String primeiroGrupo(String texto, String regex) {
        Matcher m = Pattern.compile(regex).matcher(texto);
        return m.find() ? m.group(1) : null;
    }

    private static boolean vazio(String s) {
        return s == null || s.isBlank();
    }
}
