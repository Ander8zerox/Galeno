package com.galeno.facturacion;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.galeno.facturacion.ArmadorFacturaSiigo.ClienteFactura;
import com.galeno.facturacion.FacturasService.FacturaVista;
import com.galeno.facturacion.FacturasService.PreviaFactura;

/**
 * Factura electrónica particular desde la atención. La emite quien recibe o factura (RIPS_PACIENTE, ver
 * SecurityConfig), con el módulo de RIPS.
 */
@RestController
@RequestMapping("/api/v1/rips/facturas")
public class FacturasController {

    private final FacturasService servicio;

    FacturasController(FacturasService servicio) {
        this.servicio = servicio;
    }

    @GetMapping("/atenciones/{atencionId}")
    public PreviaFactura previaFactura(@PathVariable UUID atencionId) {
        return servicio.previa(atencionId);
    }

    /** La deja en cola: responde enseguida con la factura "Enviando"; la pantalla consulta su estado. */
    @PostMapping("/atenciones/{atencionId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public FacturaVista emitirFactura(@PathVariable UUID atencionId, @Valid @RequestBody EmitirFactura r) {
        return servicio.emitir(atencionId, r.cliente().datos(), Boolean.TRUE.equals(r.enviarCorreo()));
    }

    @GetMapping("/{id}")
    public FacturaVista verFactura(@PathVariable UUID id) {
        return servicio.ver(id);
    }

    @PostMapping("/{id}/reintento")
    public FacturaVista reintentarFactura(@PathVariable UUID id) {
        return servicio.reintentar(id);
    }

    @GetMapping(value = "/{id}/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> pdfFactura(@PathVariable UUID id) {
        FacturasService.Pdf pdf = servicio.pdf(id);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, pdf.disposicion()).body(pdf.contenido());
    }

    /** @param enviarCorreo Siigo envía la factura al correo del cliente */
    public record EmitirFactura(@NotNull @Valid DatosCliente cliente, Boolean enviarCorreo) {
    }

    /** @param municipio código DANE de 5 dígitos */
    public record DatosCliente(@NotNull @Size(max = 2) String tipoDocumento, @NotNull @Size(max = 20) String numeroDocumento,
                               @NotNull @Size(max = 100) String nombres, @Size(max = 100) String apellidos,
                               @NotNull @Size(max = 256) String direccion, @NotNull @Size(max = 5) String municipio,
                               @Size(max = 100) String correo, @Size(max = 20) String telefono) {
        ClienteFactura datos() {
            return new ClienteFactura(tipoDocumento, numeroDocumento, nombres, apellidos, direccion, municipio, correo, telefono);
        }
    }
}
