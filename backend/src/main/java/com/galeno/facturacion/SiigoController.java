package com.galeno.facturacion;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.galeno.facturacion.SiigoService.CatalogosSiigo;
import com.galeno.facturacion.SiigoService.ConexionSiigo;

/**
 * Conexión con Siigo Nube para la factura electrónica. Bajo /api/v1/rips: la configura quien gestiona RIPS (ver
 * SecurityConfig) y exige el módulo de RIPS.
 */
@RestController
@RequestMapping("/api/v1/rips/siigo")
public class SiigoController {

    private final SiigoService servicio;

    SiigoController(SiigoService servicio) {
        this.servicio = servicio;
    }

    @GetMapping
    public ConexionSiigo conexionSiigo() {
        return servicio.ver();
    }

    /** Guarda las credenciales solo si Siigo las acepta. */
    @PutMapping("/credenciales")
    public ConexionSiigo credencialesSiigo(@Valid @RequestBody CredencialesSiigo r) {
        return servicio.conectar(r.usuario(), r.clave());
    }

    @PostMapping("/prueba")
    public ConexionSiigo probarSiigo() {
        return servicio.probar();
    }

    @GetMapping("/catalogos")
    public CatalogosSiigo catalogosSiigo() {
        return servicio.catalogos();
    }

    @PutMapping("/preferencias")
    public ConexionSiigo preferenciasSiigo(@Valid @RequestBody PreferenciasSiigo r) {
        return servicio.preferencias(r.comprobanteId(), r.vendedorId(), r.formaPagoId(), r.grupoInventarioId());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void desconectarSiigo() {
        servicio.desconectar();
    }

    /** @param usuario el de Siigo Nube > Alianzas > Mi credencial API (suele ser un correo) */
    public record CredencialesSiigo(@NotBlank @Size(max = 120) String usuario, @NotBlank @Size(max = 200) String clave) {
    }

    public record PreferenciasSiigo(@NotNull @Positive Long comprobanteId, @NotNull @Positive Long vendedorId,
                                    @NotNull @Positive Long formaPagoId, @NotNull @Positive Long grupoInventarioId) {
    }
}
