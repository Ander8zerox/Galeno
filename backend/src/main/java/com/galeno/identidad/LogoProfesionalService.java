package com.galeno.identidad;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import javax.imageio.ImageIO;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.galeno.shared.web.ApiExceptionHandler.ApiProblem;

/**
 * Logo de cada profesional en el consultorio (sin logo, el encabezado lleva solo el nombre y el NIT del consultorio).
 * Los PDF se arman al pedirlos: un logo nuevo se ve también en los documentos de atenciones ya firmadas.
 */
@Service
public class LogoProfesionalService {

    /** La pantalla lo reduce antes de subirlo; esto frena un archivo que no pasó por ella. */
    static final int MAXIMO_BYTES = 300 * 1024;
    static final int MAXIMO_LADO = 2000;

    private final LogoProfesionalRepository logos;

    LogoProfesionalService(LogoProfesionalRepository logos) {
        this.logos = logos;
    }

    public record Imagen(byte[] contenido, String tipo) {
    }

    @Transactional(readOnly = true)
    public Optional<Imagen> de(UUID usuarioId) {
        return usuarioId == null ? Optional.empty()
                : logos.findByUsuarioId(usuarioId).map(l -> new Imagen(l.getImagen(), l.getTipo()));
    }

    /** Para el {@code <img src>} del encabezado del PDF; {@code null} si el profesional no tiene logo. */
    @Transactional(readOnly = true)
    public String dataUri(UUID usuarioId) {
        return de(usuarioId).map(i -> "data:" + i.tipo() + ";base64," + Base64.getEncoder().encodeToString(i.contenido()))
                .orElse(null);
    }

    @Transactional
    public void guardar(UUID usuarioId, byte[] contenido) {
        String tipo = tipo(contenido);
        LogoProfesional l = logos.findByUsuarioId(usuarioId).orElseGet(() -> new LogoProfesional(usuarioId));
        l.reemplazar(contenido, tipo);
        logos.save(l);
    }

    @Transactional
    public void quitar(UUID usuarioId) {
        logos.deleteByUsuarioId(usuarioId);
    }

    /**
     * PNG o JPG que de verdad se lee como imagen (por sus bytes, no por el nombre del archivo). SVG no: puede traer
     * código.
     */
    static String tipo(byte[] c) {
        if (c == null || c.length == 0) {
            throw ApiProblem.badRequest("El archivo está vacío");
        }
        if (c.length > MAXIMO_BYTES) {
            throw ApiProblem.badRequest("El logo pesa más de 300 KB. Use una imagen más pequeña.");
        }
        String tipo;
        if (c.length > 8 && (c[0] & 0xff) == 0x89 && c[1] == 'P' && c[2] == 'N' && c[3] == 'G') {
            tipo = "image/png";
        } else if (c.length > 3 && (c[0] & 0xff) == 0xFF && (c[1] & 0xff) == 0xD8 && (c[2] & 0xff) == 0xFF) {
            tipo = "image/jpeg";
        } else {
            throw ApiProblem.badRequest("El logo debe ser una imagen PNG o JPG");
        }
        BufferedImage img;
        try {
            img = ImageIO.read(new ByteArrayInputStream(c));
        } catch (IOException | RuntimeException e) {
            img = null;
        }
        if (img == null) {
            throw ApiProblem.badRequest("No se pudo leer la imagen. Pruebe con otro archivo PNG o JPG.");
        }
        if (img.getWidth() > MAXIMO_LADO || img.getHeight() > MAXIMO_LADO) {
            throw ApiProblem.badRequest("La imagen es demasiado grande (máximo " + MAXIMO_LADO + " px por lado)");
        }
        return tipo;
    }
}
