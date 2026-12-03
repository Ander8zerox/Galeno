package com.galeno.rips;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.galeno.modulos.Modulo;
import com.galeno.modulos.ModulosService;
import com.galeno.muv.EnvioMuvException;
import com.galeno.muv.SisproService;
import com.galeno.muv.SisproService.Paquete;
import com.galeno.muv.SisproService.RespuestaMuv;
import com.galeno.shared.security.AuthUser;
import com.galeno.shared.tenancy.TenantContext;
import com.galeno.shared.web.ApiExceptionHandler.ApiProblem;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * El envío de los lotes al MUV del Ministerio (docs/diseno-rips.md, Fase 3, entrega 3). "Enviar al Ministerio" crea un
 * envío ENVIANDO; cada pocos segundos se toman los pendientes ({@code for update skip locked}, apartados 10 minutos por
 * si la instancia se cae) y se entregan con la sesión de SISPRO del consultorio. El MUV puede tardar minutos: por eso no
 * se espera en la petición del navegador (CloudFront corta a los 30 s).
 *
 * <ul>
 *   <li>Respuesta con el resultado: VALIDADO (el CUV) o RECHAZADO (las reglas), y se copia al lote como el registro a
 *       mano, con las reglas en cada atención.</li>
 *   <li>Sin sesión de SISPRO (y sin clave recordada): ERROR, hay que iniciar sesión y volver a enviar.</li>
 *   <li>El Ministerio no respondió o falló de su lado: se reintenta solo (1, 2, 5, 10 y 30 minutos) y después ERROR.
 *       Si llegó a procesarlo sin que supiéramos, el reenvío lo dirá (pendiente de confirmar qué responde a una factura
 *       ya validada).</li>
 * </ul>
 */
@Component
class EnviosMuv {

    private static final Logger log = LoggerFactory.getLogger(EnviosMuv.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int POR_RONDA = 5;
    private static final Duration APARTADO = Duration.ofMinutes(10);
    static final int[] ESPERAS_MIN = {1, 2, 5, 10, 30};

    private final EnvioMuvRepository envios;
    private final LoteRepository lotes;
    private final LoteXmlRepository xmls;
    private final SisproService sispro;
    private final ModulosService modulos;
    private final TransactionTemplate tx;

    EnviosMuv(EnvioMuvRepository envios, LoteRepository lotes, LoteXmlRepository xmls, SisproService sispro,
              ModulosService modulos, TransactionTemplate tx) {
        this.envios = envios;
        this.lotes = lotes;
        this.xmls = xmls;
        this.sispro = sispro;
        this.modulos = modulos;
        this.tx = tx;
    }

    /** "Enviar al Ministerio": valida que se pueda y deja el envío en cola. */
    void encolar(UUID loteId) {
        modulos.exigir(Modulo.RIPS);
        tx.executeWithoutResult(s -> {
            Lote lote = lotes.findById(loteId).orElseThrow(() -> ApiProblem.notFound("Lote no encontrado"));
            if (lote.getEstado() != Lote.Estado.GENERADO) {
                throw ApiProblem.conflict(lote.getEstado() == Lote.Estado.BORRADOR
                        ? "Genere el RIPS antes de enviarlo al Ministerio" : "El lote está anulado");
            }
            if (lote.getMuvEstado() == Lote.EstadoMuv.VALIDADO) {
                throw ApiProblem.conflict("El Ministerio ya validó este lote (tiene CUV)");
            }
            List<EnvioMuv> anteriores = envios.findByLoteIdOrderByIntentoDesc(loteId);
            if (!anteriores.isEmpty() && anteriores.get(0).getEstado() == EnvioMuv.Estado.ENVIANDO) {
                throw ApiProblem.conflict("El lote ya se está enviando al Ministerio");
            }
            if (!lote.isSinFactura() && !xmls.existsById(loteId)) {
                throw ApiProblem.badRequest("Cargue el XML de la factura electrónica en el lote: el Ministerio lo valida con el RIPS");
            }
            if (!sispro.puedeEnviar()) {
                throw ApiProblem.conflict("No hay sesión en SISPRO: inicie sesión con la clave del consultorio para enviar");
            }
            int intento = anteriores.isEmpty() ? 1 : anteriores.get(0).getIntento() + 1;
            try {
                envios.saveAndFlush(new EnvioMuv(loteId, intento, AuthUser.current().id()));
            } catch (DataIntegrityViolationException e) {
                throw ApiProblem.conflict("El lote ya se está enviando al Ministerio");
            }
        });
        log.info("MUV: lote {} en cola para enviar", loteId);
    }

    /** Si el lote tiene un envío en curso (no se anula ni se registra a mano mientras tanto). */
    boolean enviando(UUID loteId) {
        return envios.existsByLoteIdAndEstado(loteId, EnvioMuv.Estado.ENVIANDO);
    }

    @Scheduled(fixedDelayString = "${app.sispro.envio-ms:5000}", initialDelay = 15_000)
    void revisar() {
        Instant ahora = Instant.now();
        List<EnvioMuvRepository.Pendiente> tomados = TenantContext.callAs(TenantContext.SYSTEM, () -> tx.execute(s -> {
            var lista = envios.bloquearPendientes(ahora, POR_RONDA);
            if (!lista.isEmpty()) {
                envios.apartar(lista.stream().map(p -> UUID.fromString(p.getId())).toList(), ahora.plus(APARTADO));
            }
            return lista;
        }));
        for (var p : tomados) {
            UUID id = UUID.fromString(p.getId());
            try {
                TenantContext.runAs(UUID.fromString(p.getTenantId()), () -> procesar(id));
            } catch (RuntimeException e) {
                // Queda apartado: se retoma en 10 minutos
                log.error("MUV: falló el envío {}", id, e);
            }
        }
    }

    void procesar(UUID id) {
        record Preparado(EnvioMuv envio, Paquete paquete, String cuerpo) {
        }
        Preparado p = tx.execute(s -> {
            EnvioMuv e = envios.findById(id).orElse(null);
            if (e == null || e.getEstado() != EnvioMuv.Estado.ENVIANDO) {
                return null;
            }
            Lote lote = lotes.findById(e.getLoteId()).orElse(null);
            if (lote == null || lote.getEstado() != Lote.Estado.GENERADO || lote.getJson() == null) {
                e.fallido("El lote ya no está generado: no se envió");
                envios.save(e);
                return null;
            }
            ObjectNode cuerpo = JSON.createObjectNode();
            cuerpo.set("rips", JSON.readTree(lote.getJson()));
            if (!lote.isSinFactura()) {
                byte[] xml = xmls.findById(lote.getId()).map(LoteXml::getContenido).orElse(null);
                if (xml == null) {
                    e.fallido("El lote no tiene el XML de la factura: cárguelo y vuelva a enviar");
                    envios.save(e);
                    return null;
                }
                cuerpo.put("xmlFevFile", Base64.getEncoder().encodeToString(xml));
            }
            return new Preparado(e, lote.isSinFactura() ? Paquete.SIN_FACTURA : Paquete.FACTURA, JSON.writeValueAsString(cuerpo));
        });
        if (p == null) {
            return;
        }
        EnvioMuv envio = p.envio();
        envio.contarLlamada();
        RespuestaMuv r;
        try {
            r = sispro.enviar(p.paquete(), p.cuerpo());
        } catch (EnvioMuvException e) {
            if (e.causa() == EnvioMuvException.Causa.PASAJERO && envio.getLlamadas() <= ESPERAS_MIN.length) {
                envio.esperar(e.getMessage() + " Se reintenta solo.",
                        Instant.now().plus(Duration.ofMinutes(ESPERAS_MIN[envio.getLlamadas() - 1])));
                log.info("MUV: envío {} sin respuesta, se reintenta ({})", id, envio.getLlamadas());
            } else {
                envio.fallido(e.getMessage());
            }
            tx.executeWithoutResult(s -> envios.save(envio));
            return;
        }
        aplicar(envio, r);
    }

    /** Lo que respondió el MUV: el resultado va al envío y al lote. */
    private void aplicar(EnvioMuv envio, RespuestaMuv r) {
        ResultadoValidador.Lectura lectura;
        try {
            lectura = ResultadoValidador.leer(r.cuerpo());
        } catch (ApiProblem e) {
            envio.fallido("El Ministerio respondió (código " + r.status() + ") sin el resultado de la validación: "
                    + resumen(r.cuerpo()));
            tx.executeWithoutResult(s -> envios.save(envio));
            log.warn("MUV: respuesta {} sin resultado para el envío {}", r.status(), envio.getId());
            return;
        }
        String reglas = lectura.reglas().isEmpty() ? null : ResultadoValidador.aJson(lectura.reglas());
        if (lectura.valido()) {
            envio.validado(lectura.procesoId(), lectura.cuv(), lectura.fecha(), reglas);
        } else {
            envio.rechazado(lectura.procesoId(), lectura.fecha(), reglas);
        }
        tx.executeWithoutResult(s -> {
            envios.save(envio);
            lotes.findById(envio.getLoteId()).filter(l -> l.getEstado() == Lote.Estado.GENERADO).ifPresent(l -> {
                l.registrarMuv(lectura.valido() ? Lote.EstadoMuv.VALIDADO : Lote.EstadoMuv.RECHAZADO, lectura.cuv(),
                        lectura.fecha(), reglas, envio.getEnviadoPor());
                lotes.save(l);
            });
        });
        log.info("MUV: lote {} {} (proceso {})", envio.getLoteId(), lectura.valido() ? "validado con CUV" : "rechazado",
                lectura.procesoId());
    }

    /** Un pedazo legible de una respuesta inesperada (sin datos del paciente: el MUV responde con mensajes). */
    private static String resumen(byte[] cuerpo) {
        String s = cuerpo == null ? "" : new String(cuerpo, java.nio.charset.StandardCharsets.UTF_8).strip();
        return s.isEmpty() ? "(vacía)" : s.substring(0, Math.min(200, s.length()));
    }
}
