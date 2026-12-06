package com.galeno.identidad;

import java.io.IOException;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.galeno.shared.security.AuthUser;
import com.galeno.shared.web.ApiExceptionHandler.ApiProblem;

/**
 * El logo de quien tiene la sesión en este consultorio, para el encabezado de sus documentos (HISTORIA_REGISTRAR, ver
 * SecurityConfig).
 */
@RestController
@RequestMapping("/api/v1/preferencias/logo")
public class LogoProfesionalController {

    private final LogoProfesionalService logos;

    LogoProfesionalController(LogoProfesionalService logos) {
        this.logos = logos;
    }

    @GetMapping(produces = {MediaType.IMAGE_PNG_VALUE, MediaType.IMAGE_JPEG_VALUE})
    public ResponseEntity<byte[]> ver() {
        var i = logos.de(AuthUser.current().id()).orElseThrow(() -> ApiProblem.notFound("No tiene logo"));
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(i.tipo()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Content-Type-Options", "nosniff")
                .body(i.contenido());
    }

    @PutMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void subir(@RequestPart("archivo") MultipartFile archivo) throws IOException {
        logos.guardar(AuthUser.current().id(), archivo.getBytes());
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void quitar() {
        logos.quitar(AuthUser.current().id());
    }
}
