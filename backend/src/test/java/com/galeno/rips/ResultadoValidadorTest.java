package com.galeno.rips;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/** El resultado del MUV con la forma del manual de consumo API-Docker FEV-RIPS v4.3 (numeral 8.13). */
class ResultadoValidadorTest {

    private static final String CUV = "8d3992db9c2a86110f1c048dc82c96dfb9a72158136dd10f23b11d8c9946646fabfeecc2a4eb661af6877940ab5896cd";

    private static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void validoConCuvYNotificaciones() {
        var r = ResultadoValidador.leer(b("""
                {"ResultState": true, "ProcesoId": 11, "NumFactura": "FE1001", "CodigoUnicoValidacion": "%s",
                 "FechaRadicacion": "2025-10-30T21:31:18.3971023+00:00", "RutaArchivos": null,
                 "ResultadosValidacion": [{"Clase": "NOTIFICACION", "Codigo": "RVC019",
                   "Descripcion": "El código de CUPS se puede validar con el diagnóstico principal.",
                   "Observaciones": "Verificar tabla de referencia Dato (890201)",
                   "PathFuente": "usuarios[1].servicios.consultas[0].codConsulta", "Fuente": "Rips"}]}
                """.formatted(CUV.toUpperCase())));
        assertThat(r.valido()).isTrue();
        assertThat(r.cuv()).isEqualTo(CUV);
        assertThat(r.documento()).isEqualTo("FE1001");
        assertThat(r.fecha()).startsWith("2025-10-30");
        assertThat(r.reglas()).singleElement().satisfies(x -> {
            assertThat(x.clase()).isEqualTo(ResultadoValidador.Clase.NOTIFICACION);
            assertThat(x.codigo()).isEqualTo("RVC019");
            assertThat(x.ruta()).isEqualTo("usuarios[1].servicios.consultas[0].codConsulta");
        });
    }

    @Test
    void rechazadoSinCuvYCamposEnMinuscula() {
        var r = ResultadoValidador.leer(b("""
                ﻿{"resultState": false, "numFactura": "FE1001",
                 "codigoUnicoValidacion": "No aplica a paquetes procesados en estado [RECHAZADO]",
                 "resultadosValidacion": [{"clase": "RECHAZADO", "codigo": "FEV001", "descripcion": "No coincide",
                   "pathFuente": "Invoice/cbc:ID", "fuente": "FacturaElectronica"}]}
                """));
        assertThat(r.valido()).isFalse();
        assertThat(r.cuv()).isNull();
        assertThat(r.reglas()).singleElement().extracting(ResultadoValidador.Regla::clase)
                .isEqualTo(ResultadoValidador.Clase.RECHAZADO);
    }

    @Test
    void noEsElResultado() {
        assertThatThrownBy(() -> ResultadoValidador.leer(b("{\"usuarios\": []}"))).hasMessageContaining("ResultState");
        assertThatThrownBy(() -> ResultadoValidador.leer(b("<xml/>"))).hasMessageContaining("no es un JSON");
        assertThatThrownBy(() -> ResultadoValidador.leer(b("{\"ResultState\": true, \"CodigoUnicoValidacion\": \"abc\"}")))
                .hasMessageContaining("96 caracteres");
    }

    @Test
    void cuvEscrito() {
        assertThat(ResultadoValidador.cuv("  " + CUV.toUpperCase() + "\n")).isEqualTo(CUV);
        assertThat(ResultadoValidador.cuv(CUV.substring(1))).isNull();
        assertThat(ResultadoValidador.cuv(CUV.substring(1) + "g")).isNull();
    }

    @Test
    void ubicaUsuarioYServicio() {
        assertThat(ResultadoValidador.ubicar("usuarios[1].servicios.consultas[0].codConsulta"))
                .isEqualTo(new ResultadoValidador.Ubicacion(1, "consultas", 0));
        assertThat(ResultadoValidador.ubicar("usuarios[3].fechaNacimiento"))
                .isEqualTo(new ResultadoValidador.Ubicacion(3, null, null));
        assertThat(ResultadoValidador.ubicar("Invoice/cbc:ID")).isNull();
        assertThat(ResultadoValidador.ubicar(null)).isNull();
    }

    @Test
    void reglasIdaYVuelta() {
        var reglas = ResultadoValidador.leer(b("""
                {"ResultState": false, "ResultadosValidacion": [{"Clase": "RECHAZADO", "Codigo": "RVG01",
                 "Descripcion": "d", "Observaciones": null, "PathFuente": "usuarios[0]", "Fuente": "Rips"}]}
                """)).reglas();
        assertThat(ResultadoValidador.deJson(ResultadoValidador.aJson(reglas))).isEqualTo(reglas);
        assertThat(ResultadoValidador.deJson(null)).isEmpty();
    }
}
