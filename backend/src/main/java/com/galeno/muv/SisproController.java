package com.galeno.muv;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.galeno.muv.SisproService.ConexionSispro;

/**
 * Conexión con el Ministerio (SISPRO) para enviar los RIPS al MUV. Bajo /api/v1/rips: la maneja quien gestiona RIPS
 * (ver SecurityConfig) y exige el módulo de RIPS.
 */
@RestController
@RequestMapping("/api/v1/rips/sispro")
public class SisproController {

    private final SisproService servicio;

    SisproController(SisproService servicio) {
        this.servicio = servicio;
    }

    @GetMapping
    public ConexionSispro conexionSispro() {
        return servicio.ver();
    }

    @PutMapping("/persona")
    public ConexionSispro personaSispro(@Valid @RequestBody PersonaSispro r) {
        return servicio.persona(r.tipoDocumento(), r.numeroDocumento());
    }

    /**
     * Inicia sesión en SISPRO. Sin clave, con la recordada. Con {@code recordar}, la clave escrita se guarda cifrada para
     * renovar la sesión (lo autoriza quien la escribe); si no, no se guarda y se olvida la que hubiera.
     */
    @PostMapping("/sesion")
    public ConexionSispro sesionSispro(@Valid @RequestBody ClaveSispro r) {
        return servicio.iniciarSesion(r.clave(), Boolean.TRUE.equals(r.recordar()));
    }

    /** Cierra la sesión y olvida la clave recordada. */
    @DeleteMapping("/sesion")
    public ConexionSispro cerrarSesionSispro() {
        return servicio.cerrarSesion();
    }

    /** Olvida la clave recordada; la sesión abierta sigue hasta que venza. */
    @DeleteMapping("/clave")
    public ConexionSispro olvidarClaveSispro() {
        return servicio.olvidarClave();
    }

    public record PersonaSispro(@NotBlank @Size(max = 3) String tipoDocumento, @NotBlank @Size(max = 30) String numeroDocumento) {
    }

    public record ClaveSispro(@Size(max = 200) String clave, Boolean recordar) {
    }
}
