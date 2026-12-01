package com.galeno.facturacion;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.galeno.facturacion.ArmadorFacturaSiigo.ClienteFactura;
import com.galeno.facturacion.ArmadorFacturaSiigo.DetalleFactura;
import com.galeno.facturacion.ArmadorFacturaSiigo.ItemFactura;
import com.galeno.facturacion.ArmadorFacturaSiigo.Preferencias;
import com.galeno.facturacion.SiigoCliente.FacturaSiigo;
import com.galeno.facturacion.SiigoCliente.SiigoException;
import com.galeno.shared.tenancy.TenantContext;
import com.galeno.shared.web.ApiExceptionHandler.ApiProblem;

/**
 * Manda a Siigo las facturas en cola y pregunta por las que esperan la respuesta de la DIAN (el CUFE). Corre cada
 * pocos segundos; toma las que tocan con {@code for update skip locked} y las aparta 5 minutos, así otra instancia no
 * las toma y, si esta se cae, se retoman solas.
 *
 * <ul>
 *   <li>Enviando: crea en Siigo los servicios (CUPS) que falten y la factura, con la {@code Idempotency-Key} del intento.
 *       Sin respuesta o con Siigo caído, reintenta más tarde con la misma llave (no duplica); si Siigo no acepta los
 *       datos, queda en error.</li>
 *   <li>En la DIAN: cada minuto los primeros 10, luego cada 15, hasta 48 horas.</li>
 * </ul>
 */
@Component
class EnvioFacturas {

    private static final Logger log = LoggerFactory.getLogger(EnvioFacturas.class);
    private static final int POR_RONDA = 10;
    private static final Duration APARTADA = Duration.ofMinutes(5);
    /** Espera entre reintentos por problemas pasajeros: 1, 2, 5, 10, 30 minutos, 1, 2 y 4 horas. */
    private static final int[] ESPERAS_MIN = {1, 2, 5, 10, 30, 60, 120, 240};
    static final Duration MAX_ESPERA_DIAN = Duration.ofHours(48);

    private final FacturaElectronicaRepository facturas;
    private final SiigoService siigo;
    private final SiigoCliente cliente;
    private final TransactionTemplate tx;
    private final FacturasLoteService lotes;

    EnvioFacturas(FacturaElectronicaRepository facturas, SiigoService siigo, SiigoCliente cliente, TransactionTemplate tx,
                  FacturasLoteService lotes) {
        this.lotes = lotes;
        this.facturas = facturas;
        this.siigo = siigo;
        this.cliente = cliente;
        this.tx = tx;
    }

    @Scheduled(fixedDelayString = "${app.siigo.envio-ms:5000}", initialDelay = 10_000)
    void revisar() {
        Instant ahora = Instant.now();
        List<FacturaElectronicaRepository.Pendiente> tomadas = TenantContext.callAs(TenantContext.SYSTEM, () -> tx.execute(s -> {
            var lista = facturas.bloquearPendientes(ahora, POR_RONDA);
            if (!lista.isEmpty()) {
                facturas.apartar(lista.stream().map(p -> UUID.fromString(p.getId())).toList(), ahora.plus(APARTADA));
            }
            return lista;
        }));
        for (var p : tomadas) {
            UUID id = UUID.fromString(p.getId());
            try {
                TenantContext.runAs(UUID.fromString(p.getTenantId()), () -> procesar(id));
            } catch (RuntimeException e) {
                // Queda apartada: se retoma en 5 minutos
                log.error("Factura electrónica {}: falló el envío", id, e);
            }
        }
    }

    void procesar(UUID id) {
        FacturaElectronica f = tx.execute(s -> facturas.findById(id).orElse(null));
        if (f == null) {
            return;
        }
        var conexion = siigo.lista();
        if (conexion.isEmpty()) {
            f.fallida("La cuenta de Siigo no está conectada o le falta configuración (RIPS > Factura electrónica)");
        } else if (f.getEstado() == FacturaElectronica.Estado.ENVIANDO) {
            enviar(f, conexion.get());
        } else if (f.getEstado() == FacturaElectronica.Estado.EN_DIAN) {
            consultar(f, conexion.get());
        } else {
            return;
        }
        tx.executeWithoutResult(s -> facturas.save(f));
    }

    private void enviar(FacturaElectronica f, SiigoConexion c) {
        var json = SiigoCliente.json();
        ClienteFactura datos = json.readValue(f.getCliente(), ClienteFactura.class);
        DetalleFactura detalle = json.readValue(f.getDetalle(), DetalleFactura.class);
        try {
            crearServiciosQueFalten(c, detalle.items());
            var cuerpo = ArmadorFacturaSiigo.factura(
                    new Preferencias(c.getComprobanteId(), c.getVendedorId(), c.getFormaPagoId()), datos, detalle,
                    LocalDate.now(FacturasService.COLOMBIA), f.isEnviarCorreo());
            FacturaSiigo r = siigo.conTokenCrudo(c, t -> cliente.crearFactura(t, cuerpo, f.llave()));
            if (r.id() == null) {
                f.fallida("Siigo no devolvió la factura creada: revise en Siigo Nube antes de reintentar");
                return;
            }
            log.info("Factura electrónica {}: creada en Siigo como {} ({})", f.getId(), r.nombre(), r.estado());
            f.creada(r.id(), r.nombre(), Instant.now().plus(Duration.ofMinutes(1)));
            aplicar(f, r, c);
        } catch (SiigoException e) {
            fallo(f, e.pasajero(), e.getMessage());
        } catch (ApiProblem e) {
            fallo(f, pasajero(e), e.getMessage());
        }
    }

    private void consultar(FacturaElectronica f, SiigoConexion c) {
        try {
            FacturaSiigo r = siigo.conTokenCrudo(c, t -> cliente.consultarFactura(t, f.getSiigoId()));
            aplicar(f, r, c);
            if (f.getEstado() == FacturaElectronica.Estado.EN_DIAN) {
                programarConsulta(f, null);
            }
        } catch (SiigoException e) {
            if (e.pasajero()) {
                programarConsulta(f, e.getMessage());
            } else {
                f.sinRespuestaDeLaDian("No se pudo consultar la factura en Siigo: " + e.getMessage());
            }
        } catch (ApiProblem e) {
            programarConsulta(f, e.getMessage());
        }
    }

    /** Lo que dijo Siigo: aceptada (con CUFE), rechazada o todavía en proceso. */
    private void aplicar(FacturaElectronica f, FacturaSiigo r, SiigoConexion c) {
        if (r.aceptada()) {
            f.aceptada(r.nombre(), r.cufe());
            log.info("Factura electrónica {}: aceptada por la DIAN", f.getId());
            if (f.getLoteId() != null) {
                lotes.cargarXml(f, c);
            }
        } else if (r.rechazada()) {
            f.rechazada(r.nombre(), r.errores() == null ? null : "La DIAN rechazó la factura: " + r.errores());
            log.info("Factura electrónica {}: rechazada por la DIAN", f.getId());
        }
    }

    private static void programarConsulta(FacturaElectronica f, String error) {
        Duration edad = Duration.between(f.getEnviadaEn() == null ? Instant.now() : f.getEnviadaEn(), Instant.now());
        if (edad.compareTo(MAX_ESPERA_DIAN) > 0) {
            f.sinRespuestaDeLaDian("Siigo no ha confirmado la respuesta de la DIAN en 48 horas: revise la factura en Siigo Nube");
            return;
        }
        Instant proxima = Instant.now().plus(edad.toMinutes() < 10 ? Duration.ofMinutes(1) : Duration.ofMinutes(15));
        if (error != null) {
            f.esperar(error, proxima);
        } else {
            f.programar(proxima);
        }
    }

    private static void fallo(FacturaElectronica f, boolean pasajero, String mensaje) {
        if (pasajero && f.getLlamadas() < ESPERAS_MIN.length) {
            f.esperar(mensaje + " Se reintenta solo.", Instant.now().plus(Duration.ofMinutes(ESPERAS_MIN[f.getLlamadas()])));
        } else {
            f.fallida(mensaje);
        }
    }

    private static boolean pasajero(ApiProblem e) {
        return e.status() == HttpStatus.BAD_GATEWAY || e.status() == HttpStatus.TOO_MANY_REQUESTS;
    }

    /** Siigo exige que cada código facturado exista como producto: los CUPS que falten se crean como servicios. */
    private void crearServiciosQueFalten(SiigoConexion c, List<ItemFactura> items) {
        Map<String, String> codigos = new LinkedHashMap<>();
        items.forEach(i -> codigos.putIfAbsent(i.codigoCups(), i.descripcion()));
        codigos.forEach((codigo, descripcion) -> {
            if (!siigo.conTokenCrudo(c, t -> cliente.productoExiste(t, codigo))) {
                siigo.conTokenCrudo(c, t -> {
                    cliente.crearServicio(t, codigo, descripcion, c.getGrupoInventarioId());
                    return null;
                });
                log.info("Siigo: se creó el servicio {} en la cuenta del consultorio", codigo);
            }
        });
    }
}
