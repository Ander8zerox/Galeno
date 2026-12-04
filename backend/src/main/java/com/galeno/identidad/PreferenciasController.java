package com.galeno.identidad;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.galeno.shared.security.AuthUser;
import com.galeno.shared.web.ApiExceptionHandler.ApiProblem;

/**
 * Preferencias del profesional que tiene la sesión. Son de la persona (como su perfil médico), no del consultorio.
 *
 * <p>{@code plegarGenerales}: la atención muestra plegados los signos vitales, la revisión por sistemas y el examen
 * físico (siguen disponibles; se abren con un clic). Sin preferencia guardada, se pliegan en odontología.
 */
@RestController
@RequestMapping("/api/v1/preferencias")
public class PreferenciasController {

    private final PerfilMedicoRepository perfiles;

    PreferenciasController(PerfilMedicoRepository perfiles) {
        this.perfiles = perfiles;
    }

    public record Preferencias(boolean plegarGenerales) {
    }

    public record CambioPreferencias(@NotNull Boolean plegarGenerales) {
    }

    @GetMapping
    @Transactional(readOnly = true)
    public Preferencias ver() {
        return new Preferencias(perfiles.findById(AuthUser.current().id()).map(PerfilMedico::plegarGenerales).orElse(false));
    }

    @PutMapping
    @Transactional
    public Preferencias cambiar(@Valid @RequestBody CambioPreferencias r) {
        PerfilMedico p = perfiles.findById(AuthUser.current().id())
                .orElseThrow(() -> ApiProblem.conflict("Esta preferencia es de los profesionales que registran atenciones"));
        p.fijarPlegarGenerales(r.plegarGenerales());
        return new Preferencias(p.plegarGenerales());
    }
}
