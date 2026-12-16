package net.accellog.sefaz4j.webservice;

public class ComunicacaoException extends RuntimeException {
    private final String xmlEnviado;

    public ComunicacaoException(String mensagem, Throwable causa) {
        this(mensagem, causa, null);
    }

    public ComunicacaoException(String mensagem, Throwable causa, String xmlEnviado) {
        super(mensagem, causa);
        this.xmlEnviado = xmlEnviado;
    }

    /**
     * XML assinado transmitido na emissão que falhou, ou {@code null} fora da emissão. Numa falha de
     * comunicação a SEFAZ pode ter recebido e autorizado o documento: quem chama guarda este XML
     * para depois anexar o protocolo de uma consulta (montarNfeProc/montarCteProc/montarMdfeProc).
     */
    public String getXmlEnviado() {
        return xmlEnviado;
    }

    /** Mesma exceção (mensagem, causa e pilha), levando o XML assinado que foi transmitido. */
    public ComunicacaoException comXmlEnviado(String xml) {
        ComunicacaoException copia = new ComunicacaoException(getMessage(), getCause(), xml);
        copia.setStackTrace(getStackTrace());
        return copia;
    }
}
