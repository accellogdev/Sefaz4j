# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project state

Sefaz4j is a pure-Java library (no framework, no `main`/`spring-boot:run`) that builds, signs,
XSD-validates, and transmits Brazilian NFe (electronic invoices) 4.00 to SEFAZ web services over
mutual-TLS SOAP. It targets the A1 (software-certificate) emission flow. CTe (Conhecimento de
Transporte Eletrônico) 4.00 emission was added alongside NFe as the library's second document type,
later joined by its post-emission lifecycle (see "## CTe (emissão + ciclo de vida pós-emissão)" below);
the two share the same root infrastructure packages. NFS-e (Padrão Nacional / SEFIN Nacional) is the
third document type (see "## NFS-e (Padrão Nacional)" below) and the architectural outlier: REST+JSON
transport instead of SOAP, and a single national endpoint instead of per-UF ones. MDFe (Manifesto
Eletrônico de Documentos Fiscais) 3.00 is the fourth document type (see "## MDFe (Padrão SOAP, 3.00) —
emissão + ciclo de vida" below): architecturally it swings back toward NFe rather than CTe or NFS-e —
SOAP over mutual TLS and per-UF/Ambiente endpoints (its emission now goes through the synchronous
`MDFeRecepcaoSinc`, like CTe — see the MDFe section). Separately from the four document types,
`net.accellog.sefaz4j.distdfe` implements Distribuição de DFe (NFe/CTe document download by NSU/chave
from the Ambiente Nacional) — see "## Distribuição de DFe" below.

## Build & test

```bash
mvn compile                              # compile (also runs JAXB codegen, see below)
mvn test                                  # run the unit/integration-lite suite (JUnit 4)
mvn test -Dtest=ClassName#methodName      # run a single test method
mvn test -Pintegration-tests               # also run the **/integration/** tests (see below)
```

Java 25. There is no Spring Boot plugin and no packaged executable — `mvn package` just produces a
plain library jar.

### Integration tests (real SEFAZ Homologação)

`nfe/integration/HomologacaoIntegrationTest`, `cte/integration/HomologacaoIntegrationTestCTe` and
`distdfe/integration/Sefaz4jDistDfeIntegrationTest` call the real SEFAZ Homologação environment
end-to-end. They are excluded by the default `maven-surefire-plugin` config (`**/integration/**`)
and only re-included by the `integration-tests` Maven profile. Even then, they self-skip
(`org.junit.Assume`) unless the environment variables `SEFAZ4J_TEST_PFX_PATH` and
`SEFAZ4J_TEST_PFX_SENHA` point at a real A1 certificate (the DistDFe one also needs
`SEFAZ4J_TEST_CNPJ`). `mvn test` alone never hits the network. MDFe and NFS-e have no integration
test.

## Public API

Everything an NFe consumer needs lives in the top-level package `net.accellog.sefaz4j.nfe` (the CTe
equivalent, `net.accellog.sefaz4j.cte`, and the NFS-e equivalent, `net.accellog.sefaz4j.nfse`, are
documented in their own sections below):

- **`Sefaz4jNFe`** — the facade. `emitir(Sefaz4jConfig, TNFe)` builds the chave de acesso, signs, XSD-validates,
  transmits, and (if the lot is still processing) polls `NFeRetAutorizacao4`, returning a `ResultadoEmissao`.
  `enviarXmlAssinado(Sefaz4jConfig, String)` skips straight to validate+transmit for an already-signed XML.
  `consultarSituacao(Sefaz4jConfig, String chaveAcesso)` consulta o status de uma NFe já
  transmitida, sem assinar nada. `cancelar(Sefaz4jConfig, String chaveAcesso, String nProt, String justificativa)`
  e `corrigirCartaDeCorrecao(Sefaz4jConfig, String chaveAcesso, String textoCorrecao[, int nSeqEvento])`
  montam e assinam um evento (`infEvento`, não `infNFe`) e o enviam a `RecepcaoEvento4`.
  `inutilizar(Sefaz4jConfig, String cUF, String ano, String cnpj, String serie, String nNFIni, String nNFFin, String justificativa)`
  inutiliza uma faixa de numeração não usada — não depende de uma NFe específica.
  `manifestarCienciaDaOperacao(Sefaz4jConfig, String chaveAcesso, String cnpjDestinatario)` envia o
  evento `210210` (Manifestação do Destinatário) — assinado pelo *destinatário*, com `cOrgao=91` e
  sempre roteado para `UF.AN` (Ambiente Nacional), nunca para a UF do config; validado contra
  `confRecebto_v1.00.xsd`. Retorna `ResultadoManifestacao` (embrulha o `ResultadoEvento` + o XML
  assinado enviado).
- **`Sefaz4jConfig`** — UF, `Ambiente`, PFX bytes + password, optional URL overrides
  (`urlAutorizacaoOverride` via constructor, `setUrlRetAutorizacaoOverride` fluently — mainly for tests/proxies),
  and fluent setters for `timeout`/`maxTentativasPolling`/`intervaloPolling` (defaults: 30s, 5, 5s).
  Fluent `setTpEmis` routes consulta/cancelamento/CC-e of a note authorized in SVC — see "Contingency".
- **`ResultadoEmissao`** — `isOk()` is `true` **only** when SEFAZ's returned `cStat` is `100`; `getXmlAutorizado()`
  is a single well-formed XML document (wrapped in `<nfeProc>` when a protocol/`protNFe` is present).
- **`ResultadoConsulta`/`ResultadoEvento`/`ResultadoInutilizacao`** — mesmo formato de `ResultadoEmissao`
  (`ok` estrito para o `cStat` de sucesso específico da operação — 100/135/102 respectivamente —, `cStat`/
  `xMotivo` sempre preenchidos para o chamador inspecionar qualquer outro código).
- **`Ambiente`** — `PRODUCAO`/`HOMOLOGACAO`, carries the numeric `tpAmb`.

### Error contract

`ok=false` in `ResultadoEmissao` means *only* "SEFAZ returned a non-100 `cStat`" (business rejection or
an unresolved still-processing state is never silently turned into `ok=false`). Every technical failure
propagates as one of three unchecked exception types instead:

- `net.accellog.sefaz4j.assinatura.CertificadoException` — bad PFX/password, or the signing step itself failed.
- `net.accellog.sefaz4j.validacao.ValidacaoXsdException` — the built/given XML fails XSD validation (carries `getViolacoes()` and `getXmlInvalido()`, the exact XML that failed).
- `net.accellog.sefaz4j.webservice.ComunicacaoException` — HTTP/SOAP failure, unparseable SEFAZ response, or
  the lot still being `103` after `ReciboPoller` exhausts its polling attempts (an ambiguous outcome, deliberately
  not reported as `ok=false` — the caller must not blindly retry an NFe of unknown status).

## CTe (emissão + ciclo de vida pós-emissão)

`net.accellog.sefaz4j.cte` is the second document type, mirroring the NFe package shape. Fase 1 covered
only emission; fase 2 added the post-emission lifecycle (`consultarSituacao`/`cancelar`/
`corrigirCartaDeCorrecao`). **Inutilização is permanently out of scope for CTe** — SEFAZ discontinued it
for CTe 4.00 (confirmed against the ACBr reference implementation: `ACBrCTeWebServices.pas` raises an
exception for any v4.00 inutilização call, and no `CTeInutilizacao_4.00` key exists in any UF section of
`ACBrCTeServicos.ini`), so there is no `Sefaz4jCTe.inutilizar` and none is planned.

- **`Sefaz4jCTe`** — the facade. `emitir(Sefaz4jConfig, TCTe)` first checks
  that `infCte/ide/tpAmb` (when present) matches the configured `Ambiente`'s `tpAmb`, throwing
  `IllegalArgumentException` early otherwise (the same tpAmb-vs-Ambiente safety guard `Sefaz4jNFe.emitir`
  has); it then builds the chave de acesso + `Document` via `CTeXmlBuilder`, signs the `infCte` element,
  XSD-validates against `cte_v4.00.xsd`, and transmits once — there is **no lot/polling step**: CTe 4.00
  has no `enviCTe_v4.00.xsd` (only v2.00/v3.00 have one), the root element sent to `CTeRecepcaoSinc` is
  the `<CTe>` itself, and the `retCTe` response's `cStat`/`protCTe` are already final. `Sefaz4jCTe` has
  no `ReciboPoller` equivalent for this reason. `enviarXmlAssinado(Sefaz4jConfig, String)` skips straight
  to validate+transmit for an already-signed XML. `consultarSituacao(Sefaz4jConfig, String chaveAcesso)`
  consulta o status de um CT-e já transmitido, sem assinar nada, retornando `ResultadoConsulta`.
  `cancelar(Sefaz4jConfig, String chaveAcesso, String nProt, String justificativa)` (tpEvento `110111`,
  `nProt` com 15 dígitos, `justificativa` com 15 a 255 caracteres) e
  `corrigirCartaDeCorrecao(Sefaz4jConfig, String chaveAcesso, List<InfCorrecao> correcoes[, int
  nSeqEvento])` (tpEvento `110110`) montam e assinam um evento (`infEvento`, não `infCte`) e o enviam a
  `RecepcaoEvento_4.00`, retornando `ResultadoEvento`.
- **CC-e do CTe usa uma lista estruturada, não texto livre.** Ao contrário do
  `corrigirCartaDeCorrecao` da NFe (que recebe uma `String textoCorrecao`), o do CTe recebe
  `List<InfCorrecao>`: o XSD `evCCeCTe_v4.00.xsd` não tem campo de texto livre, só o grupo repetível
  `infCorrecao` (`grupoAlterado`/`campoAlterado`/`valorAlterado`, mais o `nroItemAlterado` opcional).
  `InfCorrecao` é um DTO imutável com construtores de 3 e 4 argumentos — o de 3 deixa
  `getNroItemAlterado()` como `null`.
- **Validação de evento em duas passadas.** Ao contrário da NFe (que tem um schema "leiaute" próprio por
  operação, `leiauteEventoCancNFe_v1.00.xsd`/`leiauteCCe_v1.00.xsd`), o CTe não tem um schema
  per-operation dedicado — então cada evento é validado duas vezes: o fragmento específico
  (`evCancCTe_v4.00.xsd`/`evCCeCTe_v4.00.xsd`) antes de embrulhá-lo em `detEvento`, e o documento
  `eventoCTe` completo e assinado contra o schema genérico `eventoCTe_v4.00.xsd` logo antes de
  transmitir.
- **`net.accellog.sefaz4j.cte.Sefaz4jConfig`** — `UF`, `Ambiente`, PFX bytes + password, optional
  `urlAutorizacaoOverride` (constructor arg, or fluent `setUrlAutorizacaoOverride`), fluent
  `setUrlConsultaProtocoloOverride`/`setUrlRecepcaoEventoOverride` for the fase-2 endpoints, and a
  fluent `setTimeout` (default 30s). No polling-related setters — there is nothing to poll. Fluent
  `setTpEmis` works like the NFe one (7/8 → SVC-RS/SVC-SP) — see "Contingency".
- **`net.accellog.sefaz4j.cte.ResultadoEmissao`** — same shape as the NFe one: `isOk()` is `true` only
  when `cStat` is `100`; `getCStat()`/`getXMotivo()` always populated; `getChCTe()` (chave de acesso);
  `getXmlAutorizado()` is a single well-formed XML document, wrapped in `<cteProc>` when a `protCTe` is
  present.
- **`net.accellog.sefaz4j.cte.ResultadoConsulta`/`ResultadoEvento`** — mesmo formato de
  `ResultadoEmissao`: `isOk()` estrito para o `cStat` de sucesso específico da operação (`100` para
  consulta, `135` para cancelamento/CC-e), `getCStat()`/`getXMotivo()` sempre preenchidos.
  `ResultadoConsulta` tem `getChCTe()` (em vez do `getChNFe()` da NFe) e `getProtocoloXml()`;
  `ResultadoEvento` tem `getNProt()`/`getProtocoloXml()`, igual à NFe.
- **`infModal` is `xs:any` — deliberately untyped/unvalidated.** `cteTiposBasico_v4.00.xsd` declares
  `infCTeNorm/infModal` as an `<xs:any processContents="skip"/>`, so the official layout itself delegates
  modal-specific content (rodoviário/aéreo/aquaviário/ferroviário/dutoviário, each with its own XSD) to
  an unvalidated extension point — this isn't a gap introduced by this library. `CTeXmlBuilder` and
  `ValidadorXsd` never generate or validate that fragment; the caller builds the modal-specific DOM
  content themselves and sets it on the `TCTe` before calling `emitir`. None of the `cteModal*.xsd`
  files are bundled or referenced anywhere in the library.

## NFS-e (Padrão Nacional)

`net.accellog.sefaz4j.nfse` is the third document type, and architecturally the outlier of the three:
transport is **REST+JSON, not SOAP**, and there is **no UF/Ambiente-per-state split** — a single
national endpoint (ADN/SEFIN Nacional) serves every municipality, so
`net.accellog.sefaz4j.nfse.Sefaz4jConfig` takes no `UF` constructor argument (unlike the NFe/CTe
configs). The signed XML is gzip-compressed, Base64-encoded, and wrapped in a small JSON object for
both request and response (see `net.accellog.sefaz4j.nfse.webservice.PayloadCompactado`/
`RespostaNFSeParser`), mirroring the pattern in reverse for the response.

- **`Sefaz4jNFSe`** — the facade, with 5 methods:
  - `emitir(Sefaz4jConfig config, TCDPS dps): ResultadoEmissao` — injects `infDPS/@Id` (via
    `DpsIdCalculator`) if absent, downgrades the DOM to the NT 004 layout when that's the config's
    layout (see below), signs `infDPS`, XSD-validates against the layout's `DPS_v1.01.xsd`, POSTs the
    compressed/encoded JSON body, and parses the response.
  - `enviarXmlAssinado(Sefaz4jConfig config, String xmlAssinado): ResultadoEmissao` — skips straight
    to validate+transmit for an already-signed DPS XML (validated against the config's layout).
  - `consultarSituacao(Sefaz4jConfig config, String chaveAcesso): ResultadoConsulta` — GETs
    `{baseUrl}/{chaveAcesso}`.
  - `cancelar(Sefaz4jConfig config, String chaveAcesso, String cnpjAutor, int cMotivo, String xMotivo): ResultadoEvento`
    — builds+signs the `e101101` event and POSTs it to `{baseUrl}/{chaveAcesso}/eventos`.
  - `cancelarPorSubstituicao(Sefaz4jConfig config, String chaveAntiga, String cnpjAutor, TCDPS dpsSubstituta): ResultadoEvento`
    — issues the substitute DPS via `emitir`; only if that emission's own `ResultadoEmissao.isOk()` is
    `true` does it then build+sign the `e105102` event referencing both the old and new keys. If the
    substitute emission fails (technically or by business rejection), the event is never attempted and
    the returned `ResultadoEvento` carries the failed emission's `cStat`/`mensagem` instead.
- **The document Sefaz4j builds/signs is `net.accellog.sefaz4j.nfse.model.TCDPS`** (JAXB-generated
  from `DPS_v1.01.xsd`) — the DPS (Declaração de Prestação de Serviços), analogous to how NFe/CTe
  build `TNFe`/`TCTe`. The root XML element is `<DPS>` (`ObjectFactory.createDPS`), but its Java type
  is `TCDPS`, not a class literally named `DPS`.
- **Two DPS layouts during the NT 009 transition.** The bundled `schemas/nfse/*.xsd` and the JAXB model
  are the NT 009 v1.01 layout (ACBr's `PadraoNacional/1.01/Homologacao`): `infDPS/finNFSe` is mandatory
  (only `0`), and `valores/vDedRed`/`vDR`/`pDR` became `vAjusteBC`/`vAjusteBCISSQN`/`pAjusteBCISSQN`.
  The production endpoints in `Sefaz4jNFSe` (`URL_PRODUCAO`, `URL_DPS_PRODUCAO`) keep the NT 004 v2.0
  layout (`schemas/nfse/nt004/`, ACBr's `Producao`); produção restrita is on NT 009. **Production does
  not switch by date**: NT 009 went live on 07/12/2026 as layout "versão 1.02" on *new* Sefin/ADN
  endpoints, while the current ones stay NT 004-only for a transition with no end date yet (gov.br/nfse,
  04/12/2026; ACBr switched and reverted the same day, r49588–r49591). So `LeiauteNFSe.vigente(ambiente)`
  is NT 004 for PRODUCAO and NT 009 otherwise; `Sefaz4jConfig.setLeiaute` pins one. Supporting 1.02 in
  production needs its XSD package, `versao`, and endpoints — not a date. For NT 004,
  `nfse.xml.DpsLeiauteNT004` removes `finNFSe`, moves `indDest`/`dest` back into `IBSCBS` (or drops
  them) and renames `vAjusteBC` back before signing (`documentos` has no NT 004 equivalent and is
  refused); anything else NT 009-only is caught by the NT 004 XSD. The wrong layout is answered with
  E1235 "Falha no esquema XML do DF-e" (confirmed in produção restrita, 2026-11-18). The event XSDs
  (`tiposEventos`, `pedRegEvento`) are identical in both layouts.
- **Three distinct, non-interchangeable identifiers:**
  1. `infDPS/@Id` — the DPS's own Id, computed locally by `net.accellog.sefaz4j.nfse.chave.DpsIdCalculator`
     when absent: `"DPS" + cLocEmi(7) + tipoInscricaoFederal(1) + inscricaoFederal(14) + serie(5) +
     nDPS(15)`, pure concatenation with **no check digit** — a different algorithm from NFe/CTe's
     mod-11 `ChaveAcessoCalculator`. This is why `DpsIdCalculator` lives under `nfse.chave` rather than
     the shared root `chave` package.
  2. `chaveAcesso`/`chNFSe` — the NFS-e's own access key. Sefaz4j **never computes this one**: it's
     read from the `"chaveAcesso"` field of the server's JSON response to `emitir`/`enviarXmlAssinado`
     (exposed as `ResultadoEmissao.getChaveAcesso()`) and thereafter passed back in as an opaque
     `String` to `consultarSituacao`/`cancelar`/`cancelarPorSubstituicao` (only locally checked to be
     50 alphanumeric characters, never otherwise validated or parsed).
  3. `infNFSe/@Id` (`TSIdNFSe`) — an attribute embedded inside the *returned* NFS-e XML itself
     (present in `getXmlAutorizado()`'s raw text). Sefaz4j never parses it out or computes it; it's
     just along for the ride inside the XML.
- **Event structure is 4 levels deep, unlike NFe/CTe's 2.** NFe/CTe events nest `evento` →
  `infEvento` (signed) → an event-specific fragment. NFS-e nests `evento` → `infEvento` (signed,
  required) → `pedRegEvento` (embedded; also independently declared as its own root element in
  `pedRegEvento_v1.01.xsd`, enabling the same two-pass validation convention already used for CTe
  events) → `infPedReg` → the event-specific element (`e101101`/`e105102`). Two separately-computed
  `Id` attributes exist with **different formulas** — see
  `net.accellog.sefaz4j.nfse.xml.EventoNFSeXmlBuilder`'s class javadoc for the full derivation,
  including a documented XSD self-contradiction the implementer found and resolved (`TSIdPedRegEvt`'s
  doc comment says `"PRE"` + key + event type + `nPedRegEvento`, but its own `maxLength`/pattern only
  leave room for key + event type — no `nPedRegEvento` — so the pattern, which the validator actually
  enforces, wins over the comment).
- **`cnpjAutor` is an explicit parameter on `cancelar`/`cancelarPorSubstituicao`**, unlike NFe/CTe,
  which derive the equivalent CNPJ by slicing a fixed substring out of their own access key
  (`chaveAcesso.substring(6, 20)`). NFS-e's `chNFSe` has no internal byte layout confirmed in this
  library from which to safely extract a CNPJ, so the caller must supply it directly.
- **`cancelarPorSubstituicao`'s `cMotivo`/`xMotivo` are NOT separate parameters** — they come from
  `dpsSubstituta.getInfDPS().getSubst()` (a `TCSubstituicao`), because `TE105102`'s own XSD
  documentation states these fields are sourced from the DPS's `subst` group. The facade validates
  that `subst.getChSubstda()` equals `chaveAntiga` and throws `IllegalArgumentException` early if
  `subst` is null or mismatched.
- **No Carta de Correção equivalent exists in this standard** — `cancelarPorSubstituicao`
  (substituição) is the mechanism used to correct an already-issued NFS-e instead.
- **Confirmação/rejeição events (tomador/intermediário) are explicitly out of scope** for this plan
  (a separate "Plano B" scoped out at design time, not yet implemented) — don't assume they exist in
  this library.
- **Operational caveat:** `cancelarPorSubstituicao` has no atomicity between issuing the substitute
  DPS and submitting the cancellation event. If the substitute is issued successfully but the event
  submission then fails, the new NFS-e exists and the old one remains active — there is no dedicated
  "retry just the event" method.

### NFS-e event (cancelamento) transmission — root-caused and fixed 2026-09-10

`cancelar`/`cancelarPorSubstituicao` originally got HTTP 500 (`{"message":"An error has occurred."}`,
an ASP.NET default error page, not a SEFIN Nacional business rejection) against real Homologação,
because of two wrong guesses baked into the original implementation — both now fixed and **confirmed
real** by decoding the exact bytes a working reference implementation (ACBr, the legacy Delphi bot at
`wezi-sefaz`) transmitted for a cancellation SEFAZ actually accepted (`doce_envio.doe_id 989248`,
`doe_xmlretorno`'s `pedidoRegistroEventoXmlGZipB64` field, gzip+base64-decoded):

1. **Request JSON field name was wrong**: `"eventoXmlGZipB64"` is the RESPONSE field (what the ADN
   hands back once it registers the event) — the REQUEST field is `"pedidoRegistroEventoXmlGZipB64"`.
   These are two different fields on two sides of the same exchange; the original code used the
   response name for both. `Sefaz4jNFSe` now has `CAMPO_JSON_PEDIDO_EVENTO` (request) and
   `CAMPO_JSON_EVENTO_RESPOSTA` (response) as separate constants.
2. **Transmitted document structure was wrong**: the request body is the bare `pedRegEvento` (root
   element, with its own `<?xml ...?>` prologue), signed ONLY at `infPedReg` — there is **no outer
   `evento`/`infEvento` wrapper in the request**. The original code built and signed that wrapper
   (mirroring NFe/CTe's convention of signing the outermost envelope) and never sent the bare
   `pedRegEvento` at all. `EventoNFSeXmlBuilder.parsearDocumento` + signing directly at `infPedReg`
   (see `Sefaz4jNFSe.cancelar`/`cancelarPorSubstituicao`) is the fix. `EventoNFSeXmlBuilder
   .envolverEmEvento`/`montarCancelamento` (the `evento`/`infEvento` wrapper builders) are **not
   dead code** — the ADN's own RESPONSE, when it registers a cancellation, comes back wrapped in
   exactly that `evento`/`infEvento` structure (with an ADN-assigned `infEvento` signed in
   RSA-SHA256/SHA-256, and `verAplic` = the ADN's own app version, e.g. `"SefinNacional_1.6.0"` — NOT
   the emitter's), so those builders are kept (and still tested by `EventoNFSeXmlBuilderTest`) as a
   schema-valid reference, just never transmitted by the client.
3. **Signing algorithm for the event was wrong**: `pedRegEvento`/`infPedReg` is signed with
   **RSA-SHA1/SHA1** (`ALGORITMO_ASSINATURA_EVENTO`/`ALGORITMO_DIGEST_EVENTO`) — the same pair NFe/
   CTe/MDFe already use — NOT RSA-SHA256/SHA-256. That newer pair (`ALGORITMO_ASSINATURA`/
   `ALGORITMO_DIGEST`) is real, but only for `infDPS` at emission time (`emitir`), confirmed by
   several real NFS-e actually authorized by SEFAZ (e.g. `doce_envio.doe_id` 989223/989236, cStat 100)
   — a genuinely different algorithm choice for a genuinely different signature, not a typo to
   collapse into one constant.

Also confirmed independently (before the ACBr byte-level comparison, so worth keeping as corroboration):
the event submission endpoint path `POST /nfse/{chaveAcesso}/eventos` matches section 1.5.2(a) of the
official Manual dos Contribuintes (Sistema Nacional NFS-e) verbatim — `{baseUrl}/{chaveAcesso}/eventos`
(`baseUrl` already ends in `.../nfse`) was never the problem.

**Re-tested live after all three fixes and confirmed genuinely accepted** (`doce_envio.doe_id 989249`,
2026-09-10): `doe_xmlenvio` came back populated with the ADN's real registered-event document (the
`evento`/`infEvento`-wrapped structure described in point 2), not empty/null and not another HTTP 500.

One more bug found and fixed along the way, independent of the three above: `RespostaNFSeParser
.parsear` originally only treated a response as rejected when it had an `"erros"` JSON array — the
generic ASP.NET error body (no `"erros"`, no recognizable field) fell through to the success path by
default, so bot-sefaz recorded a false `"cancelada com sucesso"` in `doce_envio` for a cancellation
that never actually happened at SEFAZ. Fixed: `parsear` now also takes the HTTP status and treats any
non-2xx without a valid `"erros"` array as a failure.

- **CNPJ/CPF-type-code mapping used when auto-generating `infDPS/@Id`**
  (`DpsXmlBuilder.injetarIdSeAusente`) — the numeric codes (CNPJ=2, CPF=1, NIF=3, cNaoNIF=9) and the
  left-zero-pad-to-14 convention are still a best-effort placeholder, not confirmed against any
  official manual or the ACBr reference implementation. The one remaining unconfirmed guess in this
  area — everything else in this section is now settled.

## MDFe (Padrão SOAP, 3.00) — emissão + ciclo de vida

`net.accellog.sefaz4j.mdfe` is the fourth document type: SOAP over mutual TLS, per-UF/Ambiente
endpoints (`mdfe-servicos.ini`). **Emission uses the synchronous `MDFeRecepcaoSinc`** (`Servico
.MDFE_RECEPCAO_SINC`, `SoapEnvelopeBuilder.envelopeRecepcaoSinc`), with the signed `<MDFe>`
gzip+Base64-compressed into `mdfeDadosMsg` (`webservice.GzipBase64`) — the same pattern as CTe's
`CTeRecepcaoSinc`. The library originally implemented the asynchronous lot pair (`MDFeRecepcao`/
`MDFeRetRecepcao`), but `MDFeRecepcao` answered HTTP 404 when tested live against SVRS on 2026-09-09
(apparently discontinued), so emission was switched to the Sinc service. What's left of the old flow:
if the response still comes back `cStat 103`, `enviarEProcessar` falls back to polling
`MDFeRetRecepcao` via `ReciboPoller` (and throws `ComunicacaoException` if it's still `103` after the
polling attempts run out); `envelopeRecepcao`/`MDFE_RECEPCAO` remain in the code but emission no
longer uses them.

**No inutilização for MDFe, and for a stronger reason than CTe's.** CTe's inutilização was merely
*discontinued* for v4.00 (see the CTe section above); MDFe's inutilização **never existed in the
standard at all** — confirmed by its total absence anywhere in the ACBr reference implementation, not
just for one version. There is no `Sefaz4jMDFe.inutilizar` and none is planned.

- **`Sefaz4jMDFe`** — the facade, with 7 methods:
  - `emitir(Sefaz4jConfig config, TMDFe mdfe): ResultadoEmissao` — checks `infMDFe/ide/tpAmb` (when
    present) against the configured `Ambiente`, throwing `IllegalArgumentException` early on a
    mismatch (the same tpAmb-vs-Ambiente guard `Sefaz4jNFe`/`Sefaz4jCTe` already have); builds the
    chave de acesso + `Document` via `MDFeXmlBuilder`, signs `infMDFe`, XSD-validates against
    `mdfe_v3.00.xsd`, transmits to `MDFeRecepcaoSinc` (gzip+Base64), and polls `MDFeRetRecepcao`
    only if the response comes back `103`.
  - `enviarXmlAssinado(Sefaz4jConfig config, String xmlAssinado): ResultadoEmissao` — skips straight
    to validate+transmit(+poll) for an already-signed MDF-e XML.
  - `consultarSituacao(Sefaz4jConfig config, String chaveAcesso): ResultadoConsulta` — builds and
    sends a `consSitMDFe` (validated against `consSitMDFe_v3.00.xsd`) to `MDFeConsultaProtocolo`, no
    signing involved.
  - `cancelar(Sefaz4jConfig config, String chaveAcesso, String nProt, String justificativa):
    ResultadoEvento` — tpEvento `110111`; `nProt` must be exactly 15 numeric digits, `justificativa`
    between 15 and 255 characters (same limits as NFe/CTe cancelamento).
  - `encerrar(Sefaz4jConfig config, String chaveAcesso, String nProt, String cUFEnc, String cMunEnc,
    String dtEnc): ResultadoEvento` — tpEvento `110112` (encerramento); requires `nProt` (15 digits)
    plus the closing UF/município/date the manifest's travel actually ended at, since a manifest is
    routinely closed somewhere other than where `infMDFe/ide` originally planned.
  - `incluirCondutor(Sefaz4jConfig config, String chaveAcesso, String xNome, String cpf):
    ResultadoEvento` — tpEvento `110114`; unlike `cancelar`/`encerrar`, takes **no `nProt`** —
    `evIncCondutorMDFe`'s schema has no such field, because adding a driver mid-manifest isn't tied to
    the original authorization protocol the way cancelling or closing the manifest is. This 4-arg form
    delegates to a 5th-arg overload `incluirCondutor(..., int nSeqEvento)` with `nSeqEvento=1`, the
    same overload pattern `Sefaz4jCTe`/`Sefaz4jNFe`'s `corrigirCartaDeCorrecao` already use — needed
    because `evIncCondutorMDFe_v3.00.xsd` only allows one `condutor` per event, so a second driver on
    the same manifest requires a second event with `nSeqEvento=2`.
  - `incluirDFe(Sefaz4jConfig config, String chaveAcesso, String nProt, String cMunCarrega, String
    xMunCarrega, List<InfDocInclusao> documentos[, int nSeqEvento]): ResultadoEvento` — tpEvento
    `110115`, used to attach NF-es to an MDF-e issued with late loading (`ide/indCarregaPosterior="1"`).
    `evInclusaoDFeMDFe_v3.00.xsd` accepts only `chNFe` in `InfDocInclusao`: this event has no field
    for CT-e, unlike the original emission's `infDoc`.
  - All four event methods build the event via the shared `EventoMDFeXmlBuilder.montar(...)`, sign
    `infEvento`, XSD-validate the event-specific fragment first (`evCancMDFe_v3.00.xsd`/
    `evEncMDFe_v3.00.xsd`/`evIncCondutorMDFe_v3.00.xsd`/`evInclusaoDFeMDFe_v3.00.xsd`) and then the
    assembled `eventoMDFe_v3.00.xsd` document (the same two-pass validation convention already used
    for CTe/NFS-e events), then POST to `RecepcaoEvento_3.00`, returning a `ResultadoEvento` whose
    `isOk()` is strict for `cStat 135`.
- **Explicitly out of scope**, the same "Plano B" precedent already used for NFS-e's confirmação/
  rejeição events:
  - `MDFeConsultaMDFeNaoEnc` — an operational report ("which MDF-es for this CNPJ are still open"),
    not a per-document operation, so it doesn't fit this library's chaveAcesso-scoped method shape.
  - The v3.00-only payment events (`evConfirmaServMDFe`/`evPagtoOperMDFe`/
    `evAlteracaoPagtoServMDFe`) — a separate payment-confirmation workflow, not part of the core
    lifecycle. (`evInclusaoDFeMDFe` was originally in this list; it has since been implemented as
    `incluirDFe`, see above.)
  - Fleet/manifest-registration services (`mdfeManCadTransp`/`Frota`) — pre-registering vehicles/
    drivers with SEFAZ is a distinct concern from emitting and managing MDF-e documents themselves.
  - `distMDFe` (document distribution/download) — a pull-style query for documents addressed to a
    given CNPJ, not part of the emit-and-manage lifecycle this library covers.
- **`net.accellog.sefaz4j.mdfe.Sefaz4jConfig`** — `UF`, `Ambiente`, PFX bytes + password, optional
  `urlRecepcaoOverride` (constructor arg; overrides the `MDFeRecepcaoSinc` URL), fluent `setUrlRetRecepcaoOverride`/
  `setUrlConsultaProtocoloOverride`/`setUrlRecepcaoEventoOverride`, and fluent
  `setTimeout`/`setMaxTentativasPolling`/`setIntervaloPolling` (defaults: 30s, 5, 5s — same as NFe).
  The override method names use MDFe's own WSDL vocabulary — "Recepção"/"RetRecepção" — rather than
  NFe's "Autorização", because MDFe's actual services are never called `MDFeAutorizacao`.
- **`net.accellog.sefaz4j.mdfe.ResultadoEmissao`/`ResultadoConsulta`/`ResultadoEvento`** — same shape
  as NFe's: `isOk()` strict for the operation's specific success `cStat` (`100` for emissão/consulta,
  `135` for any of the four events), `getCStat()`/`getXMotivo()` always populated;
  `ResultadoEmissao`/`ResultadoConsulta` expose `getChMDFe()` (chave de acesso, MDFe's own naming, not
  `getChNFe()`); `getXmlAutorizado()` wraps in `<mdfeProc>` when a `protMDFe` is present.
- **Chave de acesso uses the shared `chave` package, unlike NFS-e.** `MDFeXmlBuilder` calls the same
  root `net.accellog.sefaz4j.chave.ChaveAcessoCalculator` (mod-11) NFe/CTe use — there is no
  `mdfe.chave` package — because MDFe's access key follows the same 44-digit DFe convention, unlike
  NFS-e's unrelated, check-digit-less `infDPS/@Id` scheme.

## Distribuição de DFe (NFe + CTe)

`net.accellog.sefaz4j.distdfe` is a separate facade, `Sefaz4jDistDfe`, that pulls documents addressed
to a CNPJ/CPF from the Ambiente Nacional. It isn't a fifth document type: one implementation serves
both NFe and CTe, parameterized by the `TipoDocumentoDistDfe` enum (`NFE`/`CTE`), which holds every
per-type difference: document namespace + version, request XSD, WSDL namespace, SOAP body element,
ini file/section prefix/service key, and whether `cUFAutor` is required.

- Three methods, each taking `(TipoDocumentoDistDfe, Sefaz4jConfig, Integer cUFAutor, String cnpjCpf, …)`:
  `distribuicaoPorUltNSU`, `distribuicaoPorNSU`, `distribuicaoPorChave`. `cUFAutor` is mandatory
  for CTe (`IllegalArgumentException` if null) and optional for NFe.
- **`distdfe.Sefaz4jConfig` takes no `UF`.** The endpoint is always resolved with `UF.AN` (the
  `AN` constant in the shared `UF` enum → `[NFe_AN_*]`/`[CTE_AN_*]` sections of the existing ini files),
  never from the interested party's state. The only override is `setUrlDistribuicaoDFeOverride`.
- Flow: `DistDfeIntXmlBuilder` builds `distDFeInt` (not signed) → XSD-validated → wrapped in a SOAP
  envelope whose data element is `nfeDadosMsg` or `cteDadosMsg` depending on the type →
  `RetDistDFeIntParser` parses `retDistDFeInt` and gunzips each `docZip` into a `DocumentoDistDfe`
  (`nsu`/`schema`/`xml`).
- `ResultadoDistribuicaoDFe` exposes `ultNSU`/`maxNSU`/`documentos` plus `cStat` helpers for driving
  an NSU loop: `temMaisDocumentos()` (138), `nadaMaisADistribuir()` (137), `consumoIndevido()` (656).
  `getXmlEnvio()`/`getXmlRetorno()` carry the raw request/response for audit logging only.
- **CTe's `distDFeInt` uses the `http://www.portalfiscal.inf.br/cte` namespace, not `nfe`**, with its
  own bundled `schemas/distdfe/distDFeInt_cte_v1.00.xsd`. The CTe copy of the XSD that ACBr ships in its
  examples is a byte-for-byte duplicate of the NFe one and is misleading. With `nfe`, SEFAZ rejected
  every call with `cStat 215`. See the comment on `TipoDocumentoDistDfe.CTE`.

## Contingency (NFe/CTe/MDFe)

Same rule as ACBr's `FormaEmissao` (`ACBrNFe.LerServicoDeParams`, `TACBrCTe.GetUFFormaEmissao`,
`ACBrNFeWebServices`/`ACBrCTeWebServices` `DefinirURL`):

- **SVC routing.** NFe `tpEmis` 6/7 → sections `NFe_SVC-AN_*`/`NFe_SVC-RS_*` of `nfe-servicos.ini`; CTe
  7/8 → `CTE_SVC-RS_*`/`CTE_SVC-SP_*` of `cte-servicos.ini` (copied from `ACBrCTeServicos.ini`). Any other
  value stays on the UF. Emission (`NFeAutorizacao4`/`NFeRetAutorizacao4`, `CTeRecepcaoSinc`) reads
  `tpEmis` from the signed XML itself; consulta and the autorizador's events (cancelamento, CC-e) have no
  document to read it from, so they use `Sefaz4jConfig.setTpEmis` — a caller that doesn't set it sends
  them to the UF. NFe inutilização and Ambiente Nacional events (manifestação) never follow SVC — ACBr
  doesn't route them either. Resolution lives in package-private `resolverUrlAutorizador`/
  `urlConsultaProtocolo`/`urlRecepcaoEvento*` (covered by `*RoteamentoContingenciaTest`); explicit
  `setUrl...Override`s still win. MDFe has no SVC (its `tpEmis` is only 1/2/3).
- **QR Code `&sign=` in offline contingency** (MDFe `tpEmis=2`; CTe `tpEmis=2` since NT CT-e 2026.004,
  which retires 4 EPEC / 5 FS-DA — production 14/12/2026 per its v1.01; the bundled CTe XSD is the v1.01
  one (ACBr r49088, which also brought NT CT-e 2026.005's `tpRegimeIBSCBS`/`gTribSN` and
  `evApropriaCredPres_v4.00.xsd`, event 211110, not implemented): it rejects 5 locally, while 4 is accepted
  again as "em desativação"): the access key
  signed SHA1withRSA with the emitter's certificate, Base64, appended to the caller-built `qrCodMDFe`/
  `qrCodCTe` URL. `emitir` does it on the DOM (after the builder injects the `Id`, before signing; the
  `infMDFeSupl`/`infCTeSupl` is outside the signed element anyway) only if the URL has no `&sign=` yet.
  The algorithm was verified against a production-authorized MDF-e, using the certificate from that XML's
  own `<Signature>`. SVC needs no `sign` — authorized SVC CT-e use the plain emitter-UF URL.
- **Not in the library**: `dhCont`/`xJust` (document data, filled by the caller), and the EPEC event
  (NFe 110140 / CTe EPEC) that registers EPEC contingency before the document is sent.

## Package layout

- `net.accellog.sefaz4j.nfe` / `net.accellog.sefaz4j.cte` / `net.accellog.sefaz4j.nfse` /
  `net.accellog.sefaz4j.mdfe` — the four document-specific facades and their config/result types,
  described above. The shared infrastructure packages below (`chave`, `assinatura`, `validacao`,
  `webservice`, `endpoints`) live at the root and are used by all four (NFS-e's `chave` and event-XML
  logic is the exception — see the NFS-e section above for why `DpsIdCalculator` lives under
  `nfse.chave` instead; MDFe follows NFe/CTe's convention and has no `chave` package of its own).
- `net.accellog.sefaz4j.chave` (shared) — `ChaveAcessoCalculator`: builds the 44-digit chave de acesso (43 digits + check digit, mod-11).
- `net.accellog.sefaz4j.nfe.xml` — `NFeXmlBuilder`: marshals a `TNFe` (JAXB) into a DOM `Document`, injecting `infNFe/@Id` and `ide/cDV`
  from the computed chave when absent.
- `net.accellog.sefaz4j.cte.xml` — `CTeXmlBuilder`: same role for `TCTe`, injecting `infCte/@Id` and `ide/cDV`.
- `net.accellog.sefaz4j.assinatura` (shared) — `AssinadorXml` (Apache Santuario XML signature), `CertificadoA1` (PKCS12 loading),
  `CertificadoException`, and `AssinaturaQrCode` (the offline-contingency QR Code `&sign=` — see "Contingency").
- `net.accellog.sefaz4j.validacao` (shared) — `ValidadorXsd`: validates a serialized XML string against the bundled `nfe_v4.00.xsd`/
  `cte_v4.00.xsd`/`DPS_v1.01.xsd`/`evento_v1.01.xsd`/`pedRegEvento_v1.01.xsd`/`mdfe_v3.00.xsd`/
  `consSitMDFe_v3.00.xsd`/`evCancMDFe_v3.00.xsd`/`evEncMDFe_v3.00.xsd`/`evIncCondutorMDFe_v3.00.xsd`/
  `eventoMDFe_v3.00.xsd` chains (root XSD path is a parameter); `ValidacaoXsdException`. `carregarSchema`
  also relaxes `jdk.xml.maxOccurLimit` on the specific `SchemaFactory` instance it compiles with (see
  "Key technical facts" below), needed only by the MDFe schema chain.
- `net.accellog.sefaz4j.webservice` (shared) — `SefazHttpClient` (mutual-TLS `java.net.http.HttpClient`, with per-certificate
  `SSLContext`/`HttpClient` caching), `RespostaSefazParser`, `RespostaSefaz`, `ComunicacaoException`,
  `GzipBase64` (compresses the `*DadosMsg` payload for `CTeRecepcaoSinc`/`MDFeRecepcaoSinc`; without it SEFAZ
  answers `cStat 244`. Consulta/evento/inutilização and NFe's `NFeAutorizacao4` send plain XML), and
  `CadeiaCertificadoCompleta`: when a client's PFX contains only the leaf certificate, `SefazHttpClient`
  downloads the missing intermediate CAs via the certificate's AIA extension before building the
  `KeyManager`. Without them, SEFAZ's IIS rejects the TLS handshake with "403 Forbidden".
  The *server* side has its own trust setup (`trustManagersComIcpBrasil()` → `criarTrustManagers()`): JDK cacerts +
  the bundled ICP-Brasil root (`certs/icp-brasil-raiz-v10.pem`) as anchors, plus `INTERMEDIARIOS_CONHECIDOS`
  (`certs/ac-serpro-ar46-ov-tls-ca-2025.pem`) offered only as path-building material — **not** anchors. That
  intermediate exists because `hom1.nfe.fazenda.gov.br`/`hom1.cte.fazenda.gov.br` send only their leaf
  certificate (issuer "AC SERPRO AR46 OV TLS CA 2025" → GlobalSign Root R46), which made every homologação call
  fail with "PKIX path building failed" (the `www1.*` production hosts send the full chain). Java does not fetch
  a missing server intermediate via AIA unless both `com.sun.security.enableAIAcaIssuers` and (JDK 25)
  `com.sun.security.allowedAIALocations` are set JVM-wide, so bundling it is the deterministic fix. If a SEFAZ
  server starts failing with PKIX after a certificate renewal, check its chain with
  `openssl s_client -showcerts` and add the new intermediate to that list. Revocation checking stays off
  (same as the JSSE default the code used before).
- `net.accellog.sefaz4j.nfe.webservice` — `SoapEnvelopeBuilder`, `ReciboPoller` (polls `NFeRetAutorizacao4` while `cStat == 103`);
  NFe-specific, not shared.
- `net.accellog.sefaz4j.cte.webservice` — `SoapEnvelopeBuilder` with `envelopeRecepcaoSinc(String)`/
  `envelopeConsultaSituacao(String)`/`envelopeRecepcaoEvento(String)`; CTe-specific, not shared
  (no `ReciboPoller` equivalent — see the CTe section above).
- `net.accellog.sefaz4j.endpoints` (shared) — `EndpointResolver` + `UF`/`Ambiente`, backed by `src/main/resources/endpoints/nfe-servicos.ini`
  (NFe), `cte-servicos.ini` (CTe), and `mdfe-servicos.ini` (MDFe), selected via a path/section-prefix
  argument to `EndpointResolver.resolver(...)`; `resolverSecao(...)` takes a section name directly, for
  sections that aren't a UF (the `SVC-*` contingency ones). `UF` includes a pseudo-UF `AN` (Ambiente Nacional),
  used for NFe manifestação and Distribuição de DFe. Tests that iterate "all 27 UFs" must exclude it. NFS-e reuses only the `Ambiente` enum from here (no
  `UF`, no ini file): its single national URLs are hardcoded constants in `Sefaz4jNFSe`
  (`URL_PRODUCAO`/`URL_HOMOLOGACAO`), never routed through `EndpointResolver`.
- `net.accellog.sefaz4j.nfe.endpoints` — `Servico`; NFe-specific, not shared.
- `net.accellog.sefaz4j.cte.endpoints` — `Servico` (`CTE_RECEPCAO_SINC`/`CTE_CONSULTA_PROTOCOLO`/
  `CTE_RECEPCAO_EVENTO`); CTe-specific, not shared.
- `net.accellog.sefaz4j.mdfe.endpoints` — `Servico` (`MDFE_RECEPCAO_SINC`/`MDFE_RECEPCAO`/
  `MDFE_RET_RECEPCAO`/`MDFE_CONSULTA_PROTOCOLO`/`RECEPCAO_EVENTO`); MDFe-specific, not shared.
- `net.accellog.sefaz4j.nfe.model` — **generated** JAXB classes (`TNFe`, `ObjectFactory`, etc.) — do not hand-edit, see below.
- `net.accellog.sefaz4j.cte.model` — **generated** JAXB classes (`TCTe`, `ObjectFactory`, etc.), from `cte_v4.00.xsd` — do not hand-edit.
- `net.accellog.sefaz4j.mdfe.model` — **generated** JAXB classes (`TMDFe`, `ObjectFactory`, etc.), from
  `mdfe_v3.00.xsd` — do not hand-edit.
- `net.accellog.sefaz4j.nfse.chave` — `DpsIdCalculator`: pure-concatenation `infDPS/@Id` builder, NOT
  shared with NFe/CTe's `chave` package (different algorithm, no check digit).
- `net.accellog.sefaz4j.nfse.xml` — `DpsXmlBuilder` (mirrors `NFeXmlBuilder`/`CTeXmlBuilder`: marshals
  `TCDPS` to DOM, injecting `infDPS/@Id` when absent) and `EventoNFSeXmlBuilder` (builds the 4-level
  `evento`/`infEvento`/`pedRegEvento`/`infPedReg` event structure — see the NFS-e section above).
- `net.accellog.sefaz4j.nfse.webservice` — `PayloadCompactado` (gzip+Base64 compress/decompress and
  JSON request wrapping), `RespostaNFSeParser`/`RespostaNFSe` (JSON response parsing, including the
  `erros` array business-rejection path); NFS-e-specific, not shared (no SOAP envelope builder here —
  there's no SOAP).
- `net.accellog.sefaz4j.nfse.model` — **generated** JAXB classes (`TCDPS`, `ObjectFactory`, etc.), from
  `DPS_v1.01.xsd` — do not hand-edit.
- `net.accellog.sefaz4j.mdfe.xml` — `MDFeXmlBuilder` (mirrors `NFeXmlBuilder`/`CTeXmlBuilder`: marshals
  `TMDFe` to DOM via JAXB, injecting `infMDFe/@Id` and `ide/cDV` from the computed chave when absent)
  and `EventoMDFeXmlBuilder` (builds the `eventoMDFe`/`infEvento` event structure by string
  concatenation — no JAXB — reusing NFe's `Id` format `"ID" + tpEvento + chave + nSeqEvento` padded to
  2 digits, unlike CTe's 3-digit padding).
- `net.accellog.sefaz4j.mdfe.webservice` — `SoapEnvelopeBuilder` (`envelopeRecepcaoSinc` — the one
  emission uses — plus `envelopeRecepcao`/`envelopeRetRecepcao`/`envelopeConsultaSituacao`/
  `envelopeRecepcaoEvento`) and `ReciboPoller` (the `cStat 103` fallback, polling `MDFeRetRecepcao`);
  MDFe-specific, not shared.
- `net.accellog.sefaz4j.distdfe` — `Sefaz4jDistDfe` facade, its UF-less `Sefaz4jConfig`,
  `TipoDocumentoDistDfe`, `DistDfeIntXmlBuilder`, `RetDistDFeIntParser`, and the result DTOs. See the
  "Distribuição de DFe" section above.

## Key technical facts for future sessions

- **JAXB codegen**: `org.jvnet.jaxb2.maven2:maven-jaxb2-plugin` generates `net.accellog.sefaz4j.nfe.model`
  from the XSDs under `src/main/resources/schemas/nfe/` (`nfe_v4.00.xsd`, `enviNFe_v4.00.xsd`,
  `retEnviNFe_v4.00.xsd`, `consReciNFe_v4.00.xsd`, `retConsReciNFe_v4.00.xsd`) during `generate-sources`.
  The generated classes use the **`javax.xml.bind`** namespace (JAXB 2.3-era `jaxb-api` + `jaxb-runtime`),
  **not** `jakarta.xml.bind` — don't mix the two on the classpath. Each of the four `<execution>`s
  (`xjc-mdfe`/`xjc-nfe`/`xjc-cte`/`xjc-nfse`) has its own `generateDirectory`
  (`target/generated-sources/xjc-mdfe/`, `xjc-nfe/`, `xjc-cte/`, `xjc-nfse/` — see the staleness-bug note
  below for why); run `mvn generate-sources` (or `compile`) to (re)populate them before browsing `model`
  classes in an IDE.
- **`generateDirectory` must be distinct per xjc `<execution>` — a shared one silently drops 3 of the 4
  model packages on a fresh checkout.** `maven-jaxb2-plugin`'s staleness check compares the latest mtime
  among a schema's *source* files against the earliest mtime among the *target* directory's files; when
  multiple executions shared the plugin's default `target/generated-sources/xjc` directory, the first
  execution to actually run (`xjc-mdfe`, alphabetically/declaration-order first) wrote into that shared
  directory, and its write timestamp then made the *shared* directory look newer than the `xjc-nfe`/
  `xjc-cte`/`xjc-nfse` schema files' own (near-identical, freshly-checked-out) mtimes — so the plugin
  concluded those three were "already up-to-date" and skipped them entirely, even though nothing had
  ever been generated for them. This reliably breaks a fresh CI checkout (`git checkout` gives every
  file essentially the same mtime) but is easy to miss locally, where schema file mtimes are usually
  spread out enough that the false-positive skip doesn't trigger — confirmed 2026-09-03 by reproducing
  the exact GitHub Actions failure (`package net.accellog.sefaz4j.nfe.model does not exist`, etc.) only
  after a `rm -rf target` + fresh `mvn package`, not with an incrementally-built `target/`. Fixed by
  giving each execution its own `generateDirectory`, isolating the staleness check per schema set.
- **Signing algorithm**: NFe signatures use **RSA-SHA1** (`SignatureMethod`) with a **SHA-1** digest and
  the plain (non-`WithComments`) C14N transform. This is fixed by the bundled, binding
  `schemas/nfe/xmldsig-core-schema_v1.01.xsd` (`<xsd:restriction>`, not a default) — SEFAZ mandates it for
  the DFe signature itself. This is unrelated to TLS (mutual-TLS to SEFAZ negotiates its own, unpinned,
  modern TLS version).
- **Signatures must be unprefixed (`<Signature xmlns="…">`, not `<ds:Signature>`).** Every
  `AssinadorXml.assinar(...)` call passes `prefixoAssinatura=""`, overriding Apache Santuario's
  default `ds:`. SEFAZ rejects the prefixed form for NFe (`cStat 587`), CT-e (`cStat 598`) and
  NFS-e (`E1228`), and MDFe follows the same rule. New signing code must pass `""` too.
- **Bundled XSDs are trusted**; only `DocumentBuilderFactory` instances that parse *remote* SEFAZ response
  XML (`RespostaSefazParser`, the protocol-fragment parsing in `Sefaz4jNFe`) are hardened against
  XXE/DOCTYPE — `ValidadorXsd`'s `SchemaFactory` loading the bundled schema chain is intentionally left as-is.
- Maven resource filtering (`${...}` substitution) is scoped to exclude `schemas/**` and `endpoints/**` in
  `pom.xml`, so a literal `${...}` in a bundled XSD/ini is never mistaken for a Maven property placeholder.
- The `org.jvnet.jaxb2.maven2:maven-jaxb2-plugin:0.14.0` used for JAXB codegen bundles an old JAXB RI that
  calls `sun.misc.Unsafe.defineClass`, which was removed in JDK 24+; a clean `generate-sources` on JDK 25
  fails with `NoSuchMethodException`/`NoSuchFieldException` on `Injector` without the version overrides
  already pinned in the plugin's `<dependencies>` in `pom.xml` (`org.glassfish.jaxb:jaxb-xjc:2.3.5`,
  `org.glassfish.jaxb:jaxb-runtime:2.3.9`, `com.sun.xml.bind.external:rngom:4.0.5` — the last one because
  `jaxb-xjc:2.3.5` expects the old `com.sun.tools.rngom.*` package, but the `rngom` version it resolves by
  default ships the renamed `org.kohsuke.rngom.*` instead). Don't remove or downgrade these without
  re-verifying a full clean `mvn package` (delete `target/generated-sources` first — a stale generated
  model masks the failure).
- **Consulta/evento/inutilização não usam JAXB.** Os XSDs oficiais de evento
  (`leiauteEventoCancNFe_v1.00.xsd`, `leiauteCCe_v1.00.xsd`) e de consulta (`leiauteConsSitNFe_v4.00.xsd`)
  cada um redefine seu próprio `TEvento`/`TRetEvento`/`TProcEvento` no mesmo target namespace — incluir
  mais de uma dessas cadeias na mesma execução do `maven-jaxb2-plugin` quebra o XJC com tipo duplicado.
  Por isso `consultarSituacao`/`cancelar`/`corrigirCartaDeCorrecao`/`inutilizar` constroem e leem XML à
  mão (mesmo estilo de `SoapEnvelopeBuilder`/`RespostaSefazParser`), nunca via JAXB — `AssinadorXml` e
  `ValidadorXsd` foram generalizados (nome do elemento a assinar / caminho do XSD raiz como parâmetro)
  em vez de duplicados. Os XSDs correspondentes em `src/main/resources/schemas/nfe/` são só para
  `ValidadorXsd`, nunca aparecem no `schemaIncludes` do plugin JAXB.
- **`src/main/resources/schemas/nfe/leiauteCCe_v1.00.xsd` difere deliberadamente do arquivo oficial
  da SEFAZ**: o arquivo oficial redefine o `xs:complexType`/`xs:simpleType` `TCOrgaoIBGE`, que já
  vem incluído de `tiposBasico_v1.03.xsd` — um defeito de autoria genuíno do arquivo oficial que o
  `SchemaFactory`/validador XSD do Java rejeita com `sch-props-correct.2` (tipo duplicado no mesmo
  namespace). O bloco duplicado foi removido desta cópia bundled (comentário no próprio arquivo, logo
  após o `simpleType` `TVerEvento`); a versão de referência original, com o defeito, continua em
  `Schemas/NFe/leiauteCCe_v1.00.xsd`, fora do controle de versão — não copie esse arquivo de volta
  por cima do bundled.
- **`src/main/resources/schemas/mdfe/consReciMDFeTiposBasico_v3.00.xsd` difere deliberadamente do
  arquivo oficial da SEFAZ**: o arquivo oficial redefine ali o `xs:complexType` `TProtMDFe`, já
  definido diretamente em `mdfeTiposBasico_v3.00.xsd` (que por sua vez inclui
  `tiposGeralMDFe_v3.00.xsd`, não o contrário) — um defeito de autoria genuíno da mesma categoria do
  já documentado acima para `leiauteCCe_v1.00.xsd`
  (`TCOrgaoIBGE` duplicado), que o `SchemaFactory`/validador XSD do Java rejeita com
  `sch-props-correct.2` (tipo duplicado no mesmo namespace). O bloco duplicado foi removido desta
  cópia bundled; para que `TRetConsReciMDFe.protMDFe` continue resolvendo `TProtMDFe` quando este
  arquivo é validado isoladamente (o XJC valida cada `schemaInclude` por si, não só o modelo
  combinado), um `<xs:include>` para `mdfeTiposBasico_v3.00.xsd` foi acrescentado no lugar do bloco
  removido — inofensivo, já que os outros `schemaInclude`s da mesma execução `xjc-mdfe` já o incluem,
  e o include duplicado de `tiposGeralMDFe_v3.00.xsd` que isso implica é idempotente (mesmo arquivo).
  A versão de referência original, com o defeito, continua em
  `Schemas/MDFe/consReciMDFeTiposBasico_v3.00.xsd`, fora do controle de versão — não copie esse
  arquivo de volta por cima do bundled.
- **`mdfeTiposBasico_v3.00.xsd`'s `infDoc/infMunDescarga/infCTe` declares `maxOccurs="20000"`**, above
  the JDK's default `jdk.xml.maxOccurLimit=5000` guard on *compiling* a schema (unrelated to
  validating an XML instance against it — this only governs how large a `maxOccurs` the schema
  document itself may declare). Without raising this, `SchemaFactory.newSchema(...)` throws on the
  very first MDF-e validation call in any downstream JVM that hasn't separately raised the limit via
  a launch flag — which a library consumer has no reason to know it needs to do. `.mvn/jvm.config`
  sets `-Djdk.xml.maxOccurLimit=0` for Maven's own JVM, covering `generate-sources`/JAXB codegen only
  — it does **not** reach `mvn test`, since `maven-surefire-plugin` forks a separate JVM for tests and
  `pom.xml` sets no `argLine` there. The runtime/test case is instead handled entirely by
  `ValidadorXsd` itself: `carregarSchema` calls `factory.setProperty("jdk.xml.maxOccurLimit", "0")` on
  the specific `SchemaFactory` instance right before compiling a schema, scoped to that instance only
  (never JVM-wide), wrapped in a try/catch for `SAXNotRecognizedException`/`SAXNotSupportedException`
  in case a provider doesn't support the property. This makes `ValidadorXsd` self-contained regardless
  of the consuming application's own JVM flags, without ever mutating a global system property or
  silently disabling the guard for NFe/CTe/NFS-e schema compilation or any unrelated XML processing
  the host application does.

## Release / CI

`.github/workflows/maven-publish.yml` builds, tests, and publishes the jar to **GitHub Packages**
(`https://maven.pkg.github.com/accellogdev/Sefaz4j`, `distributionManagement` in `pom.xml`) on
`release: created`. Two things that bite:

- The `release` event pins the commit the tag pointed to **at creation time**. Re-running a stale workflow
  run (or a run tied to an already-existing tag) rebuilds that old commit — it does not pick up new pushes
  to `main`. To actually test a `pom.xml`/workflow fix, cut a new release/tag against the current commit
  (bump the version) rather than just re-running an old job.
- GitHub Packages' Maven registry 422s on artifact IDs with uppercase letters — `artifactId` is `sefaz4j`
  (lowercase) for this reason, distinct from the project `<name>` (`Accellog`). Consumers also need a
  GitHub PAT with `read:packages` even for this public repo (see README for the `settings.xml` snippet) —
  GitHub Packages has no anonymous download for Maven.
- Pre-releases used a Maven-native qualifier scheme (`1.0.0-alpha-1`, `-alpha-2`, ...) so they sort
  before `1.0.0` per Maven's version comparator; `pom.xml` is now at `1.0.1`. Keep the README's
  dependency snippet (`<version>`) in sync when bumping.
