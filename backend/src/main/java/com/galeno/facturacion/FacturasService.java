package com.galeno.facturacion;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ContentDisposition;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.galeno.facturacion.ArmadorFacturaSiigo.ClienteFactura;
import com.galeno.facturacion.ArmadorFacturaSiigo.DetalleFactura;
import com.galeno.facturacion.ArmadorFacturaSiigo.ItemFactura;
import com.galeno.historia.HistoriaService;
import com.galeno.modulos.Modulo;
import com.galeno.modulos.ModulosService;
import com.galeno.pacientes.Paciente;
import com.galeno.pacientes.PacienteService;
import com.galeno.rips.CobrosService;
import com.galeno.rips.DatosRipsService;
import com.galeno.rips.ReferenciasService;
import com.galeno.shared.security.AuthUser;
import com.galeno.shared.web.ApiExceptionHandler.ApiProblem;

/**
 * Factura electrónica particular desde la atención firmada (docs/diseno-rips.md, Fase 4, entrega 2). Aquí solo se
 * valida y se deja en cola; la envía {@link EnvioFacturas}. Las atenciones de EPS se facturan desde el lote de RIPS.
 */
@Service
public class FacturasService {

    private static final Logger log = LoggerFactory.getLogger(FacturasService.class);

    static final ZoneId COLOMBIA = ZoneId.of("America/Bogota");

    private final FacturaElectronicaRepository facturas;
    private final SiigoService siigo;
    private final SiigoCliente cliente;
    private final HistoriaService historia;
    private final CobrosService cobros;
    private final PacienteService pacientes;
    private final DatosRipsService datosRips;
    private final ReferenciasService referencias;
    private final ModulosService modulos;
    private final TransactionTemplate tx;

    FacturasService(FacturaElectronicaRepository facturas, SiigoService siigo, SiigoCliente cliente,
                    HistoriaService historia, CobrosService cobros, PacienteService pacientes,
                    DatosRipsService datosRips, ReferenciasService referencias, ModulosService modulos,
                    TransactionTemplate tx) {
        this.facturas = facturas;
        this.siigo = siigo;
        this.cliente = cliente;
        this.historia = historia;
        this.cobros = cobros;
        this.pacientes = pacientes;
        this.datosRips = datosRips;
        this.referencias = referencias;
        this.modulos = modulos;
        this.tx = tx;
    }

    /** Lo que se facturaría, si se puede, y las facturas que ya tiene la atención. No llama a Siigo. */
    public PreviaFactura previa(UUID atencionId) {
        modulos.exigir(Modulo.RIPS);
        return tx.execute(s -> armarPrevia(atencionId));
    }

    /** Deja la factura en cola ("Enviando"). Una atención tiene como mucho una factura vigente. */
    public FacturaVista emitir(UUID atencionId, ClienteFactura datos, boolean enviarCorreo) {
        modulos.exigir(Modulo.RIPS);
        ClienteFactura c = normalizar(datos);
        List<String> errores = ArmadorFacturaSiigo.errores(c);
        if (!errores.isEmpty()) {
            throw ApiProblem.badRequest(String.join(". ", errores));
        }
        if (referencias.siExiste("municipio", c.municipio()) == null) {
            throw ApiProblem.badRequest("El municipio " + c.municipio() + " no está en la tabla de municipios");
        }
        UUID usuario = AuthUser.current().id();
        return tx.execute(s -> {
            // Bloquea las facturas de la atención (y el hueco del índice): dos clics a la vez no crean dos
            facturas.findByAtencionIdForUpdate(atencionId);
            PreviaFactura p = armarPrevia(atencionId);
            if (!p.puedeEmitir()) {
                throw ApiProblem.conflict(p.motivo());
            }
            DetalleFactura detalle = new DetalleFactura(p.fechaAtencion(), p.items().stream()
                    .map(i -> new ItemFactura(i.codigoCups(), i.descripcion(), i.cantidad(), i.valorUnitario())).toList());
            var json = SiigoCliente.json();
            FacturaElectronica f = new FacturaElectronica(atencionId, p.pacienteId(), detalle.total(),
                    json.writeValueAsString(c), json.writeValueAsString(detalle), enviarCorreo, usuario);
            FacturaVista vista = vista(facturas.saveAndFlush(f));
            // A nombre del paciente: lo que se escribió y su ficha no tenía queda en la ficha (nunca reemplaza)
            Paciente paciente = pacientes.get(p.pacienteId());
            if (delPaciente(c, paciente)) {
                var llenos = pacientes.completarContacto(paciente.getId(), c.direccion(), c.telefono(), c.correo());
                if (!llenos.isEmpty()) {
                    log.info("Factura {}: se completó en la ficha del paciente {}: {}", f.getId(), paciente.getId(), llenos);
                }
            }
            return vista;
        });
    }

    public FacturaVista ver(UUID id) {
        modulos.exigir(Modulo.RIPS);
        return vista(get(id));
    }

    /** Una factura con error vuelve a la cola, con una llave nueva (Siigo no la creó). */
    public FacturaVista reintentar(UUID id) {
        modulos.exigir(Modulo.RIPS);
        return tx.execute(s -> {
            FacturaElectronica f = get(id);
            if (f.getEstado() != FacturaElectronica.Estado.ERROR) {
                throw ApiProblem.conflict("Solo se reintenta una factura con error");
            }
            var hermanas = f.getLoteId() != null ? facturas.findByLoteIdForUpdate(f.getLoteId())
                    : facturas.findByAtencionIdForUpdate(f.getAtencionId());
            if (hermanas.stream().anyMatch(x -> !x.getId().equals(id) && x.getEstado().vigente())) {
                throw ApiProblem.conflict(f.getLoteId() != null ? "El lote ya tiene otra factura" : "La atención ya tiene otra factura");
            }
            f.reintentar();
            return vista(facturas.saveAndFlush(f));
        });
    }

    /** El PDF de Siigo de una factura aceptada. */
    public Pdf pdf(UUID id) {
        modulos.exigir(Modulo.RIPS);
        FacturaElectronica f = get(id);
        if (f.getEstado() != FacturaElectronica.Estado.ACEPTADA) {
            throw ApiProblem.conflict("El PDF está disponible cuando la DIAN acepta la factura");
        }
        SiigoConexion c = siigo.lista().orElseThrow(() -> ApiProblem.conflict("La cuenta de Siigo no está conectada"));
        byte[] contenido = siigo.conToken(c, t -> cliente.pdfFactura(t, f.getSiigoId()));
        String nombre = "factura-" + (f.getNumero() == null ? f.getId().toString().substring(0, 8) : f.getNumero()) + ".pdf";
        return new Pdf(ContentDisposition.inline().filename(nombre).build().toString(), contenido);
    }

    public record Pdf(String disposicion, byte[] contenido) {
    }

    private PreviaFactura armarPrevia(UUID atencionId) {
        var ref = historia.referencia(atencionId)
                .orElseThrow(() -> ApiProblem.notFound("Atención no encontrada"));
        List<FacturaVista> existentes = facturas.findByAtencionIdOrderByCreadaEnDesc(atencionId).stream()
                .map(this::vista).toList();
        var atencion = historia.atencionesRips(List.of(atencionId)).stream().findFirst();
        Paciente paciente = pacientes.get(ref.pacienteId());
        ClienteFactura sugerido = clienteSugerido(paciente);
        boolean conexion = siigo.lista().isPresent();
        if (atencion.isEmpty()) {
            return PreviaFactura.no(ref.pacienteId(), conexion, sugerido, existentes,
                    ref.firmada() ? "Solo se facturan atenciones registradas en Galenum" : "Firme la atención antes de facturarla");
        }
        var a = atencion.get();
        LocalDate fecha = LocalDate.ofInstant(a.fecha(), COLOMBIA);
        List<ItemPrevia> items = a.procedimientos().stream()
                .filter(p -> p.valorUnitario() != null && p.valorUnitario().signum() > 0)
                .map(p -> new ItemPrevia(p.codigoCups(), p.descripcion(), p.cantidad(), p.valorUnitario(),
                        p.valorUnitario().multiply(BigDecimal.valueOf(p.cantidad()))))
                .toList();
        BigDecimal total = items.stream().map(ItemPrevia::total).reduce(BigDecimal.ZERO, BigDecimal::add);
        var cobro = cobros.atencion(atencionId);
        String motivo = null;
        if (!conexion) {
            motivo = "La cuenta de Siigo no está lista: configúrela en RIPS > Factura electrónica";
        } else if (existentes.stream().anyMatch(f -> f.estado().vigente())) {
            motivo = "La atención ya tiene factura";
        } else if (cobro.pagadorId() == null) {
            // Sin pagador no se supone particular: un paciente de EPS quedaría facturado a él
            motivo = "La atención no tiene pagador: elíjalo en el cobro de la atención (Particular, si paga el paciente)";
        } else if (!cobro.particular()) {
            motivo = "El pagador es " + cobro.pagadorNombre() + ": las atenciones de EPS y convenios se facturan desde el lote de RIPS";
        } else if (items.isEmpty()) {
            motivo = "La atención no tiene procedimientos con valor para facturar";
        }
        return new PreviaFactura(motivo == null, motivo, conexion, ref.pacienteId(), fecha, items, total, sugerido, existentes);
    }

    /** De la última factura del paciente (dirección y municipio) o, si no hay, de su ficha y sus datos RIPS. */
    /**
     * A nombre del paciente con los datos de su ficha (dirección, teléfono, correo) y el municipio de sus datos RIPS;
     * lo que falte, de su última factura. Si la última fue a nombre de otra persona (el responsable), esa otra vez.
     */
    private ClienteFactura clienteSugerido(Paciente p) {
        ClienteFactura ultima = facturas.findFirstByPacienteIdOrderByCreadaEnDesc(p.getId())
                .map(f -> SiigoCliente.json().readValue(f.getCliente(), ClienteFactura.class)).orElse(null);
        if (ultima != null && !delPaciente(ultima, p)) {
            return ultima;
        }
        String municipio = datosRips.paciente(p.getId()).municipioResidencia();
        return new ClienteFactura(p.getTipoDocumento(), p.getNumeroDocumento(), p.getNombres(), p.getApellidos(),
                primero(p.getDireccion(), ultima == null ? null : ultima.direccion()),
                primero(municipio, ultima == null ? null : ultima.municipio()),
                primero(p.getEmail(), ultima == null ? null : ultima.correo()),
                primero(p.getTelefono(), ultima == null ? null : ultima.telefono()));
    }

    private static boolean delPaciente(ClienteFactura c, Paciente p) {
        return p.getTipoDocumento().equals(c.tipoDocumento()) && p.getNumeroDocumento().equalsIgnoreCase(c.numeroDocumento());
    }

    private static String primero(String a, String b) {
        return a != null && !a.isBlank() ? a : b;
    }

    private static ClienteFactura normalizar(ClienteFactura c) {
        return new ClienteFactura(limpio(c.tipoDocumento()), limpio(c.numeroDocumento()), limpio(c.nombres()),
                limpio(c.apellidos()), limpio(c.direccion()), limpio(c.municipio()), limpio(c.correo()),
                limpio(c.telefono()));
    }

    private static String limpio(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private FacturaElectronica get(UUID id) {
        return facturas.findById(id).orElseThrow(() -> ApiProblem.notFound("Factura no encontrada"));
    }

    FacturaVista vista(FacturaElectronica f) {
        return new FacturaVista(f.getId(), f.getAtencionId(), f.getLoteId(), f.getEstado(), f.getTotal(), f.getNumero(), f.getCufe(),
                f.getError(), f.getCreadaEn(), f.getEnviadaEn(), f.getAceptadaEn(),
                SiigoCliente.json().readValue(f.getCliente(), ClienteFactura.class));
    }

    /**
     * @param puedeEmitir falso: {@code motivo} dice por qué
     * @param cliente     sugerido para el formulario
     * @param facturas    las de la atención, la más reciente primero
     */
    public record PreviaFactura(boolean puedeEmitir, String motivo, boolean conexionLista, UUID pacienteId,
                                LocalDate fechaAtencion, List<ItemPrevia> items, BigDecimal total,
                                ClienteFactura cliente, List<FacturaVista> facturas) {

        static PreviaFactura no(UUID pacienteId, boolean conexion, ClienteFactura cliente, List<FacturaVista> facturas,
                                String motivo) {
            return new PreviaFactura(false, motivo, conexion, pacienteId, null, List.of(), BigDecimal.ZERO, cliente, facturas);
        }
    }

    public record ItemPrevia(String codigoCups, String descripcion, int cantidad, BigDecimal valorUnitario,
                             BigDecimal total) {
    }

    /** @param error lo último que dijo Siigo o la DIAN (también en "En la DIAN" mientras se reintenta) */
    public record FacturaVista(UUID id, UUID atencionId, UUID loteId, FacturaElectronica.Estado estado, BigDecimal total,
                               String numero, String cufe, String error, Instant creadaEn, Instant enviadaEn,
                               Instant aceptadaEn, ClienteFactura cliente) {
    }
}
