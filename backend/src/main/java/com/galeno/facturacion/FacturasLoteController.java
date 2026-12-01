package com.galeno.facturacion;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.galeno.facturacion.FacturasLoteService.PreviaLote;
import com.galeno.facturacion.FacturasService.FacturaVista;

/**
 * Factura electrónica de un lote de RIPS (a la EPS o al convenio). Bajo /api/v1/rips/lotes: la emite quien gestiona
 * RIPS (ver SecurityConfig). El estado, el PDF y el reintento son los de /api/v1/rips/facturas/{id}.
 */
@RestController
@RequestMapping("/api/v1/rips/lotes/{loteId}/factura-electronica")
public class FacturasLoteController {

    private final FacturasLoteService servicio;

    FacturasLoteController(FacturasLoteService servicio) {
        this.servicio = servicio;
    }

    @GetMapping
    public PreviaLote previaFacturaLote(@PathVariable UUID loteId) {
        return servicio.previa(loteId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public FacturaVista emitirFacturaLote(@PathVariable UUID loteId) {
        return servicio.emitir(loteId);
    }

    /** Vuelve a traer de Siigo el XML de la factura aceptada y lo carga en el lote. */
    @PostMapping("/{facturaId}/xml")
    public FacturaVista traerXmlFacturaLote(@PathVariable UUID loteId, @PathVariable UUID facturaId) {
        return servicio.traerXml(facturaId);
    }
}
