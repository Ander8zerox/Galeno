package com.galeno.facturacion;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.galeno.facturacion.ArmadorFacturaSiigo.ClienteFactura;
import com.galeno.facturacion.ArmadorFacturaSiigo.DetalleFactura;
import com.galeno.facturacion.ArmadorFacturaSiigo.ItemFactura;
import com.galeno.facturacion.ArmadorFacturaSiigo.Salud;
import com.galeno.facturacion.FacturasService.FacturaVista;
import com.galeno.modulos.Modulo;
import com.galeno.modulos.ModulosService;
import com.galeno.rips.LotesService;
import com.galeno.rips.LotesService.FacturaDelLote;
import com.galeno.shared.security.AuthUser;
import com.galeno.shared.web.ApiExceptionHandler.ApiProblem;

/**
 * Factura electrónica de un lote de RIPS a la EPS o al convenio (docs/diseno-rips.md, Fase 4, entrega 3): una factura
 * con los servicios del lote, a nombre del pagador. Al aceptarse, su XML se carga en el lote y su número queda como el
 * de la factura del RIPS ({@link EnvioFacturas}).
 *
 * <p>Por ahora solo SS-SinAporte por evento: con copagos o cuotas moderadoras (SS-CUFE) o con otra modalidad (el valor
 * es el del contrato, no el de los servicios) se factura como hasta hoy, por fuera, y se carga el XML a mano.
 */
@Service
public class FacturasLoteService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(FacturasLoteService.class);

    private final FacturaElectronicaRepository facturas;
    private final FacturasService facturasService;
    private final SiigoService siigo;
    private final LotesService lotes;
    private final ModulosService modulos;
    private final TransactionTemplate tx;
    private final SiigoCliente cliente;

    FacturasLoteService(FacturaElectronicaRepository facturas, FacturasService facturasService, SiigoService siigo,
                        LotesService lotes, ModulosService modulos, TransactionTemplate tx, SiigoCliente cliente) {
        this.cliente = cliente;
        this.facturas = facturas;
        this.facturasService = facturasService;
        this.siigo = siigo;
        this.lotes = lotes;
        this.modulos = modulos;
        this.tx = tx;
    }

    /** Lo que se facturaría, si se puede, y las facturas del lote. No llama a Siigo. */
    public PreviaLote previa(UUID loteId) {
        modulos.exigir(Modulo.RIPS);
        return tx.execute(s -> armar(loteId).previa());
    }

    /** Deja la factura del lote en cola. Un lote tiene como mucho una factura vigente. */
    public FacturaVista emitir(UUID loteId) {
        modulos.exigir(Modulo.RIPS);
        UUID usuario = AuthUser.current().id();
        return tx.execute(s -> {
            facturas.findByLoteIdForUpdate(loteId);
            Armado a = armar(loteId);
            if (!a.previa().puedeEmitir()) {
                throw ApiProblem.conflict(a.previa().motivo());
            }
            var json = SiigoCliente.json();
            FacturaElectronica f = FacturaElectronica.delLote(loteId, a.detalle().total(), json.writeValueAsString(a.cliente()),
                    json.writeValueAsString(a.detalle()), usuario);
            return facturasService.vista(facturas.saveAndFlush(f));
        });
    }

    /**
     * Trae de Siigo el XML de la factura aceptada y lo carga en el lote (con su número). Si no se puede (Siigo no
     * responde, el lote ya no está en borrador), la factura sigue aceptada con el aviso; se reintenta con
     * {@link #traerXml(UUID)}.
     *
     * @return si quedó cargado
     */
    boolean cargarXml(FacturaElectronica f, SiigoConexion c) {
        try {
            byte[] xml = siigo.conTokenCrudo(c, t -> cliente.xmlFactura(t, f.getSiigoId()));
            lotes.registrarFacturaElectronica(f.getLoteId(), xml);
            f.avisar(null);
            log.info("Factura electrónica {}: XML cargado en el lote {}", f.getId(), f.getLoteId());
            return true;
        } catch (RuntimeException e) {
            log.warn("Factura electrónica {}: no se pudo cargar el XML en el lote {}: {}", f.getId(), f.getLoteId(), e.getMessage());
            f.avisar("La factura quedó aceptada, pero no se pudo cargar su XML en el lote (" + e.getMessage()
                    + "). Use \"Traer el XML\" o cárguelo a mano.");
            return false;
        }
    }

    /** Vuelve a traer el XML de la factura aceptada del lote. */
    public FacturaVista traerXml(UUID facturaId) {
        modulos.exigir(Modulo.RIPS);
        FacturaElectronica f = facturas.findById(facturaId).orElseThrow(() -> ApiProblem.notFound("Factura no encontrada"));
        if (f.getLoteId() == null || f.getEstado() != FacturaElectronica.Estado.ACEPTADA) {
            throw ApiProblem.conflict("Solo se trae el XML de la factura aceptada de un lote");
        }
        SiigoConexion c = siigo.lista().orElseThrow(() -> ApiProblem.conflict("La cuenta de Siigo no está conectada"));
        boolean listo = cargarXml(f, c);
        facturas.saveAndFlush(f);
        if (!listo) {
            throw ApiProblem.conflict(f.getError());
        }
        return facturasService.vista(f);
    }

    private record Armado(PreviaLote previa, ClienteFactura cliente, DetalleFactura detalle) {
    }

    private Armado armar(UUID loteId) {
        FacturaDelLote d = lotes.paraFactura(loteId);
        List<FacturaVista> existentes = facturas.findByLoteIdOrderByCreadaEnDesc(loteId).stream()
                .map(facturasService::vista).toList();
        boolean conexion = siigo.lista().isPresent();

        // Los servicios por CUPS y valor (la factura no necesita una línea por atención)
        Map<String, ItemFactura> porCodigo = new LinkedHashMap<>();
        long sinValor = 0;
        for (var s : d.servicios()) {
            if (s.valorUnitario() == null || s.valorUnitario().signum() <= 0) {
                sinValor++;
                continue;
            }
            String clave = s.codigoCups() + "|" + s.valorUnitario().stripTrailingZeros().toPlainString();
            ItemFactura previo = porCodigo.get(clave);
            porCodigo.put(clave, new ItemFactura(s.codigoCups(), s.descripcion(),
                    (previo == null ? 0 : previo.cantidad()) + s.cantidad(), s.valorUnitario()));
        }
        List<ItemFactura> items = List.copyOf(porCodigo.values());
        String[] porQue = new String[1];
        String plan = ArmadorFacturaSiigo.plan(d.cobertura(), d.tiposUsuario(), porQue);
        String nit = d.pagadorNit() == null ? null : d.pagadorNit().split("-")[0].strip();
        long yaFacturadas = facturas.findByAtencionIdIn(d.servicios().stream().map(s -> s.atencionId()).distinct().toList())
                .stream().filter(f -> f.getEstado().vigente()).map(FacturaElectronica::getAtencionId).distinct().count();

        String motivo = null;
        if (!conexion) {
            motivo = "La cuenta de Siigo no está lista: configúrela en RIPS > Factura electrónica";
        } else if (existentes.stream().anyMatch(f -> f.estado().vigente())) {
            motivo = "El lote ya tiene factura electrónica";
        } else if (!d.borrador()) {
            motivo = "El RIPS del lote ya se generó: la factura se emite antes de generarlo";
        } else if (d.sinFactura()) {
            motivo = "Un RIPS sin factura no lleva factura";
        } else if (d.particular()) {
            motivo = "Las atenciones particulares se facturan una por una, desde cada atención";
        } else if (d.numeroXml() != null) {
            motivo = "El lote ya tiene cargado el XML de la factura " + d.numeroXml() + ": quítelo para emitirla en Siigo";
        } else if (nit == null || !nit.matches("\\d{5,15}")) {
            motivo = "El pagador " + d.pagadorNombre() + " no tiene NIT: complételo en RIPS > Pagadores";
        } else if (!"04".equals(d.modalidadPago())) {
            motivo = "Por ahora Galenum emite la factura por evento (modalidad 04). Con "
                    + (d.modalidadPago() == null ? "la modalidad sin definir" : "la modalidad " + d.modalidadPago())
                    + " el valor es el del contrato: facture por fuera y cargue el XML";
        } else if (d.pagosModeradores() != null && d.pagosModeradores().signum() > 0) {
            motivo = "El lote tiene copagos o cuotas moderadoras: esa factura (SS-CUFE) aún no se emite desde Galenum. "
                    + "Facture por fuera y cargue el XML";
        } else if (plan == null) {
            motivo = porQue[0];
        } else if (ArmadorFacturaSiigo.vacio(d.cucon()) && ArmadorFacturaSiigo.vacio(d.facturaSinContrato())) {
            motivo = "El pagador no tiene contrato (CUCON) ni motivo de factura sin contrato: complételo en RIPS > Pagadores";
        } else if (yaFacturadas > 0) {
            motivo = yaFacturadas == 1 ? "Una atención del lote ya tiene factura propia: quítela del lote"
                    : yaFacturadas + " atenciones del lote ya tienen factura propia: quítelas del lote";
        } else if (sinValor > 0) {
            motivo = sinValor == 1 ? "Un servicio del lote no tiene valor: corríjalo antes de facturar"
                    : sinValor + " servicios del lote no tienen valor: corríjalos antes de facturar";
        } else if (items.isEmpty()) {
            motivo = "El lote no tiene servicios para facturar";
        }

        Salud salud = new Salud(d.desde(), d.hasta(), "04", plan, d.cucon(), d.numeroPoliza(), d.facturaSinContrato());
        DetalleFactura detalle = new DetalleFactura(d.desde(), items, salud);
        ClienteFactura c = new ClienteFactura(ArmadorFacturaSiigo.NIT, nit, d.pagadorNombre(), null, null, null, null, null);
        PreviaLote previa = new PreviaLote(motivo == null, motivo, conexion, d.pagadorNombre(), nit, d.desde(), d.hasta(),
                plan, Objects.requireNonNullElse(d.cucon(), ""), items.stream()
                        .map(i -> new FacturasService.ItemPrevia(i.codigoCups(), i.descripcion(), i.cantidad(), i.valorUnitario(), i.total()))
                        .toList(), detalle.total(), existentes);
        return new Armado(previa, c, detalle);
    }

    /**
     * @param plan     el {@code service_plan} de Siigo (de la cobertura del pagador)
     * @param contrato el CUCON del pagador (vacío: sin contrato)
     */
    public record PreviaLote(boolean puedeEmitir, String motivo, boolean conexionLista, String pagadorNombre,
                             String pagadorNit, LocalDate desde, LocalDate hasta, String plan, String contrato,
                             List<FacturasService.ItemPrevia> items, BigDecimal total, List<FacturaVista> facturas) {
    }
}
