package net.accellog.sefaz4j.nfe;

import net.accellog.sefaz4j.assinatura.AssinadorXml;
import net.accellog.sefaz4j.chave.ChaveAcessoEmitente;
import net.accellog.sefaz4j.endpoints.EndpointResolver;
import net.accellog.sefaz4j.endpoints.UF;
import net.accellog.sefaz4j.nfe.endpoints.Servico;
import net.accellog.sefaz4j.nfe.model.TNFe;
import net.accellog.sefaz4j.validacao.ValidadorXsd;
import net.accellog.sefaz4j.nfe.webservice.ReciboPoller;
import net.accellog.sefaz4j.nfe.webservice.SoapEnvelopeBuilder;
import net.accellog.sefaz4j.webservice.ComunicacaoException;
import net.accellog.sefaz4j.webservice.DocumentoComProtocolo;
import net.accellog.sefaz4j.webservice.RespostaSefaz;
import net.accellog.sefaz4j.webservice.RespostaSefazParser;
import net.accellog.sefaz4j.webservice.SefazHttpClient;
import net.accellog.sefaz4j.nfe.xml.EventoXmlBuilder;
import net.accellog.sefaz4j.nfe.xml.NFeXmlBuilder;
import org.apache.xml.security.algorithms.MessageDigestAlgorithm;
import org.apache.xml.security.signature.XMLSignature;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayInputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;

public final class Sefaz4jNFe {

    // Limites do tipo TJust (tiposBasico_v1.03.xsd) — usado por xJust em
    // cancelar (leiauteEventoCancNFe_v1.00.xsd) e em inutilizar
    // (leiauteInutNFe_v4.00.xsd).
    private static final int TAMANHO_MINIMO_JUSTIFICATIVA = 15;
    private static final int TAMANHO_MAXIMO_JUSTIFICATIVA = 255;

    // Limites de xCorrecao em leiauteCCe_v1.00.xsd.
    private static final int TAMANHO_MINIMO_TEXTO_CORRECAO = 15;
    private static final int TAMANHO_MAXIMO_TEXTO_CORRECAO = 1000;

    private static final String NFE_NAMESPACE = "http://www.portalfiscal.inf.br/nfe";
    private static final String NFE_SERVICOS_INI = "/endpoints/nfe-servicos.ini";
    private static final String PREFIXO_SECAO_NFE = "NFE_";

    private Sefaz4jNFe() {
    }

    public static ResultadoEmissao emitir(Sefaz4jConfig config, TNFe nfe) {
        // ok=false deve significar SOMENTE "SEFAZ retornou cStat != 100" —
        // toda falha técnica (montagem/serialização do XML, assinatura,
        // validação de schema, comunicação) deve se propagar como exceção,
        // nunca virar um ResultadoEmissao(ok=false) fabricado. Os três tipos
        // nomeados pelo spec ("Tratamento de erros") — CertificadoException
        // (AssinadorXml.assinar), ValidacaoXsdException/ComunicacaoException
        // (enviarEProcessar) — já são RuntimeException e se propagam
        // naturalmente. montarDocumento()/serializarDocumento() abaixo só
        // convertem a checked Exception declarada por
        // NFeXmlBuilder/Transformer em uma unchecked equivalente — SEM
        // engolir o erro nem RuntimeExceptions já lançadas (ex.:
        // IllegalArgumentException de ChaveAcessoCalculator, NPE de campos
        // obrigatórios ausentes), que continuam se propagando intactas.
        verificarTpAmbCompativel(config, nfe);

        // idCSRT/hashCSRT dependem da chave de acesso, que só existe a partir daqui.
        if (config.getCsrt() != null && !config.getCsrt().isBlank() && config.getIdCsrt() != null) {
            NFeXmlBuilder.preencherCsrt(nfe, config.getIdCsrt(), config.getCsrt());
        }

        Document documento = montarDocumento(nfe);

        // prefixoAssinatura="" (em vez do "ds:" default do Apache Santuario): confirmado
        // empiricamente contra a SEFAZ-PR (homologação) que a mesma exigência do CT-e (cStat 598)
        // e do MDF-e também vale para a NFe (cStat 587 "Usar somente o namespace padrao da NF-e"),
        // mesmo com NFe/infNFe já sem prefixo (NFeXmlBuilder).
        AssinadorXml.assinar(documento, config.getPfxBytes(), config.getSenhaPfx(), NFE_NAMESPACE, "infNFe", XMLSignature.ALGO_ID_SIGNATURE_RSA_SHA1, MessageDigestAlgorithm.ALGO_ID_DIGEST_SHA1, "");

        String xmlAssinado = serializarDocumento(documento);

        try {
            return enviarEProcessar(config, xmlAssinado);
        } catch (ComunicacaoException e) {
            // a SEFAZ pode ter recebido e autorizado: o XML assinado é o que a consulta completa depois
            throw e.comXmlEnviado(xmlAssinado);
        }
    }

    private static void verificarTpAmbCompativel(Sefaz4jConfig config, TNFe nfe) {
        if (nfe.getInfNFe() == null || nfe.getInfNFe().getIde() == null) {
            return;
        }
        String tpAmbIde = nfe.getInfNFe().getIde().getTpAmb();
        if (tpAmbIde == null || tpAmbIde.isEmpty()) {
            return;
        }
        String tpAmbEsperado = String.valueOf(config.getAmbiente().getTpAmb());
        if (!tpAmbEsperado.equals(tpAmbIde)) {
            throw new IllegalArgumentException(
                "ide.tpAmb (" + tpAmbIde + ") não corresponde ao Ambiente configurado ("
                    + config.getAmbiente() + ", tpAmb=" + tpAmbEsperado + ")"
            );
        }
    }

    private static Document montarDocumento(TNFe nfe) {
        try {
            return NFeXmlBuilder.marcarChaveEMontarDocumento(nfe);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao montar o documento XML da NFe", e);
        }
    }

    private static String serializarDocumento(Document documento) {
        try {
            return serializar(documento);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao serializar o XML da NFe", e);
        }
    }

    public static ResultadoEmissao enviarXmlAssinado(Sefaz4jConfig config, String xmlAssinado) {
        try {
            return enviarEProcessar(config, xmlAssinado);
        } catch (ComunicacaoException e) {
            // a SEFAZ pode ter recebido e autorizado: o XML assinado é o que a consulta completa depois
            throw e.comXmlEnviado(xmlAssinado);
        }
    }

    /**
     * nfeProc a partir do XML com o NFe assinado (ele mesmo ou um nfeProc anterior) e do protocolo de
     * {@link #consultarSituacao} -- o que o ACBr faz ao consultar com o documento carregado. Devolve
     * {@code null} se o XML não tem o NFe assinado ou se a chave/o digVal não conferem.
     */
    public static String montarNfeProc(String xmlComDocumento, String protocoloXml) {
        return DocumentoComProtocolo.montar(xmlComDocumento, protocoloXml, "NFe", "chNFe", "nfeProc", "4.00", NFE_NAMESPACE);
    }

    public static ResultadoConsulta consultarSituacao(Sefaz4jConfig config, String chaveAcesso) {
        exigirChaveAcessoValida(chaveAcesso);

        String xmlConsulta = "<consSitNFe xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"4.00\">" +
            "<tpAmb>" + config.getAmbiente().getTpAmb() + "</tpAmb>" +
            "<xServ>CONSULTAR</xServ>" +
            "<chNFe>" + chaveAcesso + "</chNFe>" +
            "</consSitNFe>";

        ValidadorXsd.validar(xmlConsulta, "/schemas/nfe/consSitNFe_v4.00.xsd");

        String url = config.getUrlConsultaProtocoloOverride() != null
            ? config.getUrlConsultaProtocoloOverride()
            : urlConsultaProtocolo(config);

        String envelope = SoapEnvelopeBuilder.envelopeConsultaSituacao(xmlConsulta);
        String respostaBruta = SefazHttpClient.postar(
            url,
            "application/soap+xml; charset=utf-8; action=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeConsultaProtocolo4/nfeConsultaNF\"",
            envelope,
            config.getPfxBytes(),
            config.getSenhaPfx(),
            config.getTimeout()
        );

        RespostaSefaz resposta = RespostaSefazParser.parsear(respostaBruta);

        // nProt (protocolo de autorização): sem extraí-lo aqui, um cancelamento/CC-e futuro
        // que dependa da "última autorização" (doe_acao IN 1,4,7) nunca acharia um protocolo
        // nessa linha de CONSULTAR -- mesma extração já usada em enviarEProcessar.
        String protocoloXml = resposta.getProtocoloXml();
        String nProt = protocoloXml != null ? extrairTextoDoElemento(protocoloXml, "nProt") : null;

        return new ResultadoConsulta(
            "100".equals(resposta.getCStat()),
            resposta.getCStat(),
            resposta.getXMotivo(),
            resposta.getChaveDocumento(),
            nProt,
            protocoloXml
        );
    }

    public static ResultadoEvento cancelar(Sefaz4jConfig config, String chaveAcesso, String nProt, String justificativa) {
        exigirChaveAcessoValida(chaveAcesso);
        exigirTamanho(justificativa, TAMANHO_MINIMO_JUSTIFICATIVA, TAMANHO_MAXIMO_JUSTIFICATIVA, "justificativa do cancelamento");
        // nProt não usa um validador dedicado: é interpolado sem escapar no
        // XML montado abaixo, mas o schema (TProt, tiposBasico_v1.03.xsd)
        // exige exatamente 15 dígitos numéricos, então um nProt malformado só
        // pode falhar a validação XSD subsequente (ValidacaoXsdException) —
        // nunca introduzir metacaracteres de XML, já que dígitos não são.
        if (nProt == null || !nProt.matches("[0-9]{15}")) {
            throw new IllegalArgumentException("O campo 'nProt' deve ter exatamente 15 dígitos numéricos, obteve: '" + nProt + "'");
        }

        String cUF = chaveAcesso.substring(0, 2);
        String cnpj = ChaveAcessoEmitente.cnpjOuCpf(chaveAcesso);

        String detEvento = "<detEvento versao=\"1.00\">" +
            "<descEvento>Cancelamento</descEvento>" +
            "<nProt>" + nProt + "</nProt>" +
            "<xJust>" + escaparTextoXml(justificativa) + "</xJust>" +
            "</detEvento>";

        Document documento = EventoXmlBuilder.montar(cUF, String.valueOf(config.getAmbiente().getTpAmb()), cnpj, chaveAcesso, "110111", 1, "1.00", detEvento);
        // prefixoAssinatura="" -- mesma exigência já confirmada para a emissão (enviarEProcessar,
        // cStat 587) também vale para o evento de cancelamento, confirmado empiricamente contra a
        // SEFAZ-PR.
        AssinadorXml.assinar(documento, config.getPfxBytes(), config.getSenhaPfx(), NFE_NAMESPACE, "infEvento", XMLSignature.ALGO_ID_SIGNATURE_RSA_SHA1, MessageDigestAlgorithm.ALGO_ID_DIGEST_SHA1, "");
        String xmlEventoAssinado = serializarDocumento(documento);

        return enviarEProcessarEvento(config, urlRecepcaoEventoDoAutorizador(config), xmlEventoAssinado, "eventoCancNFe_v1.00.xsd");
    }

    private static final String X_COND_USO_CCE =
        "A Carta de Correção é disciplinada pelo § 1º-A do art. 7º do Convênio S/N, de 15 de dezembro de 1970 " +
        "e pode ser utilizada para regularização de erro ocorrido na emissão de documento fiscal, desde que o " +
        "erro não esteja relacionado com: I - as variáveis que determinam o valor do imposto tais como: base " +
        "de cálculo, alíquota, diferença de preço, quantidade, valor da operação ou da prestação; II - a " +
        "correção de dados cadastrais que implique mudança do remetente ou do destinatário; III - a data de " +
        "emissão ou de saída.";

    public static ResultadoEvento corrigirCartaDeCorrecao(Sefaz4jConfig config, String chaveAcesso, String textoCorrecao) {
        return corrigirCartaDeCorrecao(config, chaveAcesso, textoCorrecao, 1);
    }

    public static ResultadoEvento corrigirCartaDeCorrecao(Sefaz4jConfig config, String chaveAcesso, String textoCorrecao, int nSeqEvento) {
        exigirChaveAcessoValida(chaveAcesso);
        exigirTamanho(textoCorrecao, TAMANHO_MINIMO_TEXTO_CORRECAO, TAMANHO_MAXIMO_TEXTO_CORRECAO, "texto de correção da CC-e");

        String cUF = chaveAcesso.substring(0, 2);
        String cnpj = ChaveAcessoEmitente.cnpjOuCpf(chaveAcesso);

        String detEvento = "<detEvento versao=\"1.00\">" +
            "<descEvento>Carta de Correção</descEvento>" +
            "<xCorrecao>" + escaparTextoXml(textoCorrecao) + "</xCorrecao>" +
            "<xCondUso>" + escaparTextoXml(X_COND_USO_CCE) + "</xCondUso>" +
            "</detEvento>";

        Document documento = EventoXmlBuilder.montar(cUF, String.valueOf(config.getAmbiente().getTpAmb()), cnpj, chaveAcesso, "110110", nSeqEvento, "1.00", detEvento);
        // prefixoAssinatura="" -- mesma exigência do evento de cancelamento acima (cStat 587,
        // confirmado empiricamente contra a SEFAZ-PR).
        AssinadorXml.assinar(documento, config.getPfxBytes(), config.getSenhaPfx(), NFE_NAMESPACE, "infEvento", XMLSignature.ALGO_ID_SIGNATURE_RSA_SHA1, MessageDigestAlgorithm.ALGO_ID_DIGEST_SHA1, "");
        String xmlEventoAssinado = serializarDocumento(documento);

        return enviarEProcessarEvento(config, urlRecepcaoEventoDoAutorizador(config), xmlEventoAssinado, "CCe_v1.00.xsd");
    }

    public static ResultadoManifestacao manifestarCienciaDaOperacao(Sefaz4jConfig config, String chaveAcesso, String cnpjDestinatario) {
        exigirChaveAcessoValida(chaveAcesso);

        String xmlEventoAssinado = assinarXmlManifestacaoCiencia(config, chaveAcesso, cnpjDestinatario, 1);
        // "confRecebto_v1.00.xsd" (não "envEventoManifDestinatario_v1.00.xsd", nome assumido no
        // planejamento original antes de localizar o schema oficial): é o schema oficial da SEFAZ
        // para o grupo "Confirmação de Recebimento" (Manifestação do Destinatário), que cobre os
        // tpEvento 210200/210210/210220/210240 -- confirmado em
        // C:\Strada_Web\wezi\wezi-sefaz\Schemas\NFe\confRecebto_v1.00.xsd (mesmo padrão raiz-evento
        // usado por CCe_v1.00.xsd para a Carta de Correção).
        ResultadoEvento resultadoEvento = enviarEProcessarEvento(
            config,
            EndpointResolver.resolver(NFE_SERVICOS_INI, PREFIXO_SECAO_NFE, UF.AN, config.getAmbiente(), Servico.RECEPCAO_EVENTO.getChaveIni()),
            xmlEventoAssinado,
            "confRecebto_v1.00.xsd"
        );
        return new ResultadoManifestacao(xmlEventoAssinado, resultadoEvento);
    }

    static String montarXmlManifestacaoCiencia(Sefaz4jConfig config, String chaveAcesso, String cnpjDestinatario, int nSeqEvento) {
        String detEvento = "<detEvento versao=\"1.00\">"
            + "<descEvento>Ciencia da Operacao</descEvento>"
            + "</detEvento>";

        Document documento = EventoXmlBuilder.montar("91", String.valueOf(config.getAmbiente().getTpAmb()), cnpjDestinatario, chaveAcesso, "210210", nSeqEvento, "1.00", detEvento);
        return serializarDocumento(documento);
    }

    private static String assinarXmlManifestacaoCiencia(Sefaz4jConfig config, String chaveAcesso, String cnpjDestinatario, int nSeqEvento) {
        Document documento = EventoXmlBuilder.montar("91", String.valueOf(config.getAmbiente().getTpAmb()), cnpjDestinatario, chaveAcesso, "210210", nSeqEvento, "1.00",
            "<detEvento versao=\"1.00\"><descEvento>Ciencia da Operacao</descEvento></detEvento>");
        AssinadorXml.assinar(documento, config.getPfxBytes(), config.getSenhaPfx(), NFE_NAMESPACE, "infEvento", XMLSignature.ALGO_ID_SIGNATURE_RSA_SHA1, MessageDigestAlgorithm.ALGO_ID_DIGEST_SHA1, "");
        return serializarDocumento(documento);
    }

    public static ResultadoInutilizacao inutilizar(
        Sefaz4jConfig config,
        String cUF,
        String ano,
        String cnpj,
        String serie,
        String nNFIni,
        String nNFFin,
        String justificativa
    ) {
        exigirTamanho(justificativa, TAMANHO_MINIMO_JUSTIFICATIVA, TAMANHO_MAXIMO_JUSTIFICATIVA, "justificativa da inutilização");

        String serieParaId = padEsquerdaComZeros(serie, 3);
        String nNFIniParaId = padEsquerdaComZeros(nNFIni, 9);
        String nNFFinParaId = padEsquerdaComZeros(nNFFin, 9);

        String idNumerico = cUF + ano + cnpj + "55" + serieParaId + nNFIniParaId + nNFFinParaId;
        if (idNumerico.length() != 41 || !idNumerico.matches("[0-9]{41}")) {
            throw new IllegalArgumentException(
                "A concatenação cUF+ano+CNPJ+mod+serie+nNFIni+nNFFin (serie/nNFIni/nNFFin completados "
                    + "com zeros à esquerda só para o Id) deve ter 41 dígitos numéricos (2+2+14+2+3+9+9), "
                    + "obteve " + idNumerico.length() + ": '" + idNumerico + "'"
            );
        }

        String xmlInutilizacao = "<inutNFe xmlns=\"http://www.portalfiscal.inf.br/nfe\" versao=\"4.00\">" +
            "<infInut Id=\"ID" + idNumerico + "\">" +
            "<tpAmb>" + config.getAmbiente().getTpAmb() + "</tpAmb>" +
            "<xServ>INUTILIZAR</xServ>" +
            "<cUF>" + cUF + "</cUF>" +
            "<ano>" + ano + "</ano>" +
            "<CNPJ>" + cnpj + "</CNPJ>" +
            "<mod>55</mod>" +
            "<serie>" + serie + "</serie>" +
            "<nNFIni>" + nNFIni + "</nNFIni>" +
            "<nNFFin>" + nNFFin + "</nNFFin>" +
            "<xJust>" + escaparTextoXml(justificativa) + "</xJust>" +
            "</infInut>" +
            "</inutNFe>";

        Document documento = parseXmlParaDocumento(xmlInutilizacao);
        // prefixoAssinatura="" -- mesma exigência da emissão/eventos acima (cStat 587, confirmado
        // empiricamente contra a SEFAZ-PR).
        AssinadorXml.assinar(documento, config.getPfxBytes(), config.getSenhaPfx(), NFE_NAMESPACE, "infInut", XMLSignature.ALGO_ID_SIGNATURE_RSA_SHA1, MessageDigestAlgorithm.ALGO_ID_DIGEST_SHA1, "");
        String xmlAssinado = serializarDocumento(documento);

        ValidadorXsd.validar(xmlAssinado, "/schemas/nfe/inutNFe_v4.00.xsd");

        String url = config.getUrlInutilizacaoOverride() != null
            ? config.getUrlInutilizacaoOverride()
            : EndpointResolver.resolver(NFE_SERVICOS_INI, PREFIXO_SECAO_NFE, config.getUf(), config.getAmbiente(), Servico.NFE_INUTILIZACAO.getChaveIni());

        String envelope = SoapEnvelopeBuilder.envelopeInutilizacao(xmlAssinado);
        String respostaBruta = SefazHttpClient.postar(
            url,
            "application/soap+xml; charset=utf-8; action=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeInutilizacao4/nfeInutilizacaoNF\"",
            envelope,
            config.getPfxBytes(),
            config.getSenhaPfx(),
            config.getTimeout()
        );

        RespostaSefaz resposta = RespostaSefazParser.parsear(respostaBruta, "infInut");

        return new ResultadoInutilizacao(
            "102".equals(resposta.getCStat()),
            resposta.getCStat(),
            resposta.getXMotivo(),
            resposta.getProtocoloXml()
        );
    }

    // Completa com zeros à esquerda só para compor o atributo Id de infInut (que exige largura
    // fixa) — nunca usado para o conteúdo dos elementos serie/nNFIni/nNFFin em si, que o schema
    // (TSerie/TNF) proíbe ter zero à esquerda.
    private static String padEsquerdaComZeros(String valor, int tamanho) {
        StringBuilder sb = new StringBuilder(valor);
        while (sb.length() < tamanho) {
            sb.insert(0, '0');
        }
        return sb.toString();
    }

    // xmlSemAssinatura é montado por concatenação de string por esta
    // própria classe (não é entrada remota) — sem necessidade do
    // hardening XXE aplicado a criarDocumentBuilderSeguro (que trata
    // resposta HTTP da SEFAZ). Mesmo padrão que EventoXmlBuilder já usa
    // internamente para o mesmo tipo de parse.
    private static Document parseXmlParaDocumento(String xmlSemAssinatura) {
        try {
            javax.xml.parsers.DocumentBuilderFactory dbf = javax.xml.parsers.DocumentBuilderFactory.newInstance();
            dbf.setNamespaceAware(true);
            return dbf.newDocumentBuilder().parse(
                new ByteArrayInputStream(xmlSemAssinatura.getBytes(StandardCharsets.UTF_8))
            );
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao montar o documento XML de inutilização", e);
        }
    }

    private static void exigirTamanho(String texto, int tamanhoMinimo, int tamanhoMaximo, String nomeCampo) {
        if (texto == null || texto.length() < tamanhoMinimo || texto.length() > tamanhoMaximo) {
            throw new IllegalArgumentException(
                "O campo '" + nomeCampo + "' deve ter entre " + tamanhoMinimo + " e " + tamanhoMaximo + " caracteres"
            );
        }
    }

    // Validação local (IllegalArgumentException) antes de qualquer
    // substring/montagem de XML — sem isso, uma chaveAcesso nula ou curta
    // vazava como NullPointerException/StringIndexOutOfBoundsException, que
    // não é nenhum dos três tipos de exceção técnica documentados nem segue o
    // padrão de validação local já usado por inutilizar. Também garante que
    // chNFe, interpolado sem escapar no XML montado por concatenação de
    // string (consSitNFe/detEvento), não pode carregar metacaracteres de XML.
    private static void exigirChaveAcessoValida(String chaveAcesso) {
        if (chaveAcesso == null || !chaveAcesso.matches("[0-9]{44}")) {
            throw new IllegalArgumentException(
                "O campo 'chaveAcesso' deve ter exatamente 44 dígitos numéricos, obteve: '" + chaveAcesso + "'"
            );
        }
    }

    // Escapa os 5 caracteres especiais de XML — necessário porque, ao
    // contrário do fluxo de emissão (TNFe é serializado via JAXB, que já
    // escapa automaticamente), aqui o XML do evento é montado por
    // concatenação de string, e xJust/xCorrecao são texto livre do
    // chamador.
    private static String escaparTextoXml(String texto) {
        return texto
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;");
    }

    private static ResultadoEvento enviarEProcessarEvento(Sefaz4jConfig config, String urlPadrao, String xmlEventoAssinado, String xsdRaiz) {
        ValidadorXsd.validar(xmlEventoAssinado, "/schemas/nfe/" + xsdRaiz);

        String url = config.getUrlRecepcaoEventoOverride() != null
            ? config.getUrlRecepcaoEventoOverride()
            : urlPadrao;

        String envelope = SoapEnvelopeBuilder.envelopeRecepcaoEvento(xmlEventoAssinado, 1L);
        String respostaBruta = SefazHttpClient.postar(
            url,
            "application/soap+xml; charset=utf-8; action=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeRecepcaoEvento4/nfeRecepcaoEvento\"",
            envelope,
            config.getPfxBytes(),
            config.getSenhaPfx(),
            config.getTimeout()
        );

        RespostaSefaz resposta = RespostaSefazParser.parsear(respostaBruta, "retEvento");

        // Mesma distinção lote-vs-item já usada em enviarEProcessar (Task
        // original de emissão): cStat/xMotivo do retEnvEvento descrevem o
        // LOTE de evento; o cStat/xMotivo/nProt que realmente importa é o
        // do retEvento individual, dentro do fragmento capturado como
        // protocoloXml.
        String protocoloXml = resposta.getProtocoloXml();
        String cStatFinal = protocoloXml != null ? extrairTextoDoElemento(protocoloXml, "cStat") : resposta.getCStat();
        String xMotivoFinal = protocoloXml != null ? extrairTextoDoElemento(protocoloXml, "xMotivo") : resposta.getXMotivo();
        String nProtFinal = protocoloXml != null ? extrairTextoDoElemento(protocoloXml, "nProt") : null;

        // procEventoNFe, como o ACBr/bot Delphi gravava: a DACCE do Wezi lê o <evento> daqui (#51949).
        String xmlEvento = protocoloXml != null
            ? "<procEventoNFe versao=\"1.00\" xmlns=\"" + NFE_NAMESPACE + "\">" + xmlEventoAssinado + protocoloXml + "</procEventoNFe>"
            : xmlEventoAssinado;

        return new ResultadoEvento("135".equals(cStatFinal), cStatFinal, xMotivoFinal, nProtFinal, protocoloXml, xmlEvento);
    }

    // Consulta, cancelamento e CC-e de uma nota autorizada em SVC vão para o mesmo SVC
    // (Sefaz4jConfig.setTpEmis) — como no ACBr, onde a FormaEmissao vale para todos os serviços
    // exceto inutilização e eventos do Ambiente Nacional.
    static String urlConsultaProtocolo(Sefaz4jConfig config) {
        return resolverUrlAutorizador(config, config.getTpEmis(), Servico.NFE_CONSULTA_PROTOCOLO);
    }

    static String urlRecepcaoEventoDoAutorizador(Sefaz4jConfig config) {
        return resolverUrlAutorizador(config, config.getTpEmis(), Servico.RECEPCAO_EVENTO);
    }

    // tpEmis 6 (SVC-AN) e 7 (SVC-RS) não vão para o autorizador da UF: a SEFAZ Virtual de
    // Contingência tem endpoints próprios, e o autorizador normal rejeita a nota. O ACBr fazia esse
    // desvio sozinho a partir da FormaEmissao; na emissão o tpEmis vem do próprio XML a enviar.
    static String resolverUrlAutorizador(Sefaz4jConfig config, String tpEmis, Servico servico) {
        String secaoBase = switch (tpEmis == null ? "" : tpEmis) {
            case "6" -> "NFe_SVC-AN";
            case "7" -> "NFe_SVC-RS";
            default -> PREFIXO_SECAO_NFE + config.getUf().name();
        };
        return EndpointResolver.resolverSecao(NFE_SERVICOS_INI, secaoBase, config.getAmbiente(), servico.getChaveIni());
    }

    private static ResultadoEmissao enviarEProcessar(Sefaz4jConfig config, String xmlAssinado) {
        ValidadorXsd.validar(xmlAssinado);

        String tpEmis = extrairTextoDoElemento(xmlAssinado, "tpEmis");
        String urlAutorizacao = config.getUrlAutorizacaoOverride() != null
            ? config.getUrlAutorizacaoOverride()
            : resolverUrlAutorizador(config, tpEmis, Servico.NFE_AUTORIZACAO);

        String envelope = SoapEnvelopeBuilder.envelopeAutorizacao(xmlAssinado, 1L);
        String respostaBruta = SefazHttpClient.postar(
            urlAutorizacao,
            "application/soap+xml; charset=utf-8; action=\"http://www.portalfiscal.inf.br/nfe/wsdl/NFeAutorizacao4/nfeAutorizacaoLote\"",
            envelope,
            config.getPfxBytes(),
            config.getSenhaPfx(),
            config.getTimeout()
        );

        RespostaSefaz resposta = RespostaSefazParser.parsear(respostaBruta);

        if ("103".equals(resposta.getCStat())) {
            String urlRetAutorizacao = config.getUrlRetAutorizacaoOverride() != null
                ? config.getUrlRetAutorizacaoOverride()
                : resolverUrlAutorizador(config, tpEmis, Servico.NFE_RET_AUTORIZACAO);
            resposta = ReciboPoller.aguardarProtocolo(
                resposta.getNRec(),
                config.getAmbiente().getTpAmb(),
                urlRetAutorizacao,
                config.getPfxBytes(),
                config.getSenhaPfx(),
                config.getMaxTentativasPolling(),
                config.getIntervaloPolling(),
                config.getTimeout()
            );

            // Esgotar as tentativas de polling com o lote ainda "em
            // processamento" (103) é uma situação de INCERTEZA técnica, não
            // uma rejeição de negócio — não sabemos se a NFe foi autorizada
            // ou não. Tratar isso como ResultadoEmissao(ok=false) seria
            // indistinguível de uma rejeição real da SEFAZ e, combinado com
            // o risco de retentativa às cegas já documentado no spec, pode
            // levar a emitir a mesma NFe duas vezes. Por isso lançamos
            // ComunicacaoException em vez de devolver um resultado.
            if ("103".equals(resposta.getCStat())) {
                throw new ComunicacaoException(
                    "Lote ainda em processamento (cStat 103) após esgotar as tentativas de polling; "
                        + "não é possível determinar se a NFe foi autorizada ou rejeitada",
                    null
                );
            }
        }

        // RespostaSefaz.getCStat()/getXMotivo() refletem o status do LOTE
        // (ex.: "104"/"Lote processado" ou o retorno de ReciboPoller); quando
        // há protocolo (protNFe/infProt), o status que realmente importa
        // para o consumidor da fachada é o da NF-e individual dentro dele
        // (ex.: "100"/"Autorizado o uso da NF-e"), por isso extraímos daí
        // quando presente, com o cStat/xMotivo do lote como fallback.
        String protocoloXml = resposta.getProtocoloXml();
        String cStatFinal = protocoloXml != null ? extrairTextoDoElemento(protocoloXml, "cStat") : resposta.getCStat();
        String xMotivoFinal = protocoloXml != null ? extrairTextoDoElemento(protocoloXml, "xMotivo") : resposta.getXMotivo();
        // nProt (protocolo de autorização) -- mesma extração já usada em enviarEProcessarEvento
        // para ResultadoEvento; sem isso, quem chama emitir() não tinha como saber o nProt para
        // um cancelamento/CC-e futuro sobre esta mesma NFe.
        String nProtFinal = protocoloXml != null ? extrairTextoDoElemento(protocoloXml, "nProt") : null;

        // 150 = "autorização fora de prazo" e 120 = "autorizado com alerta" (NT 2026.002, alertas
        // em cMsg/xMsg do protNFe) -- autorizadas com protocolo, como no ACBr (CStatNFeAutorizada).
        boolean autorizado = "100".equals(cStatFinal) || "120".equals(cStatFinal) || "150".equals(cStatFinal);
        // xmlAutorizado precisa ser um único documento XML bem-formado
        // ("pronto para persistência/DANFE"), não a concatenação crua de
        // dois elementos-raiz irmãos (NFe + protNFe) — por isso, quando há
        // protocolo, envolvemos os dois no elemento de distribuição
        // canônico nfeProc. Sem protocolo (rejeição de negócio ou ainda em
        // processamento sem chegar a 103-esgotado), devolvemos o XML
        // assinado isolado, que já é bem-formado por si só.
        String xmlFinal = protocoloXml != null
            ? "<nfeProc versao=\"4.00\" xmlns=\"http://www.portalfiscal.inf.br/nfe\">" + xmlAssinado + protocoloXml + "</nfeProc>"
            : xmlAssinado;

        return new ResultadoEmissao(autorizado, cStatFinal, xMotivoFinal, resposta.getChaveDocumento(), nProtFinal, xmlFinal);
    }

    private static String extrairTextoDoElemento(String xmlFragmento, String nomeLocalElemento) {
        try {
            Document documento = criarDocumentBuilderSeguro().parse(
                new ByteArrayInputStream(xmlFragmento.getBytes(StandardCharsets.UTF_8))
            );
            NodeList lista = documento.getElementsByTagNameNS("*", nomeLocalElemento);
            return lista.getLength() > 0 ? lista.item(0).getTextContent() : null;
        } catch (Exception e) {
            return null;
        }
    }

    // xmlFragmento vem de resposta.getProtocoloXml(), que por sua vez vem da
    // resposta HTTP da SEFAZ (entrada remota) — protegido aqui contra XXE/
    // expansão de entidades, mesmo tratamento dado a RespostaSefazParser.
    private static javax.xml.parsers.DocumentBuilder criarDocumentBuilderSeguro() throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return dbf.newDocumentBuilder();
    }

    private static String serializar(Document documento) throws Exception {
        Transformer transformer = TransformerFactory.newInstance().newTransformer();
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
        StringWriter writer = new StringWriter();
        transformer.transform(new DOMSource(documento), new StreamResult(writer));
        return writer.toString();
    }
}
