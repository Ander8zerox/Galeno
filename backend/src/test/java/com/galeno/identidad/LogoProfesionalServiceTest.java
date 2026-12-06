package com.galeno.identidad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.UUID;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import com.galeno.historia.EncabezadoPdf;
import com.galeno.identidad.IdentidadService.ConsultorioResumen;

class LogoProfesionalServiceTest {

    @Test
    void aceptaPngYJpgPorSusBytes() throws Exception {
        assertThat(LogoProfesionalService.tipo(imagen("png", 120, 60))).isEqualTo("image/png");
        assertThat(LogoProfesionalService.tipo(imagen("jpg", 120, 60))).isEqualTo("image/jpeg");
    }

    @Test
    void rechazaLoQueNoEsUnaImagenPngOJpg() {
        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> LogoProfesionalService.tipo(svg)).hasMessageContaining("PNG o JPG");
        byte[] falso = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
        assertThatThrownBy(() -> LogoProfesionalService.tipo(falso)).hasMessageContaining("No se pudo leer");
        assertThatThrownBy(() -> LogoProfesionalService.tipo(new byte[0])).hasMessageContaining("vacío");
        assertThatThrownBy(() -> LogoProfesionalService.tipo(new byte[LogoProfesionalService.MAXIMO_BYTES + 1]))
                .hasMessageContaining("300 KB");
    }

    @Test
    void rechazaUnaImagenDemasiadoGrande() throws Exception {
        assertThatThrownBy(() -> LogoProfesionalService.tipo(imagen("png", 2100, 10))).hasMessageContaining("2000 px");
    }

    @Test
    void elEncabezadoLlevaElLogoYSigueNombrandoAlConsultorio() {
        var c = new ConsultorioResumen(UUID.randomUUID(), "Consultorio Prueba", "900123456", ZoneId.of("America/Bogota"));
        assertThat(EncabezadoPdf.html(c, "FÓRMULA", "hoy")).doesNotContain("<img");
        String html = EncabezadoPdf.html(c.conLogo("data:image/png;base64,AAAA"), "FÓRMULA", "hoy");
        assertThat(html).contains("<img src=\"data:image/png;base64,AAAA\"").contains("Consultorio Prueba").contains("900123456");
    }

    private static byte[] imagen(String formato, int ancho, int alto) throws Exception {
        BufferedImage img = new BufferedImage(ancho, alto, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, formato, out);
        return out.toByteArray();
    }
}
