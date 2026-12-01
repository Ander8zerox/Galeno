package com.galeno.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.galeno.shared.web.ApiExceptionHandler.ApiProblem;

class CifradoSecretosTest {

    private final CifradoSecretos cifrado = new CifradoSecretos("clave-de-prueba-de-al-menos-32-caracteres");

    @Test
    void descifraLoQueCifroConElMismoContexto() {
        String valor = cifrado.cifrar("clave-siigo", "consultorio-1");

        assertThat(valor).doesNotContain("clave-siigo");
        assertThat(cifrado.descifrar(valor, "consultorio-1")).isEqualTo("clave-siigo");
        assertThat(cifrado.cifrar("clave-siigo", "consultorio-1")).as("IV aleatorio").isNotEqualTo(valor);
    }

    @Test
    void unValorCopiadoAOtroConsultorioNoSeDescifra() {
        String valor = cifrado.cifrar("clave-siigo", "consultorio-1");

        assertThatThrownBy(() -> cifrado.descifrar(valor, "consultorio-2")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void otraClaveNoDescifra() {
        String valor = cifrado.cifrar("clave-siigo", "consultorio-1");
        CifradoSecretos otra = new CifradoSecretos("otra-clave-de-prueba-de-al-menos-32-caracteres");

        assertThatThrownBy(() -> otra.descifrar(valor, "consultorio-1")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void sinClaveArrancaPeroNoCifra() {
        CifradoSecretos sinClave = new CifradoSecretos("");

        assertThat(sinClave.disponible()).isFalse();
        assertThatThrownBy(() -> sinClave.cifrar("x", "c")).isInstanceOf(ApiProblem.class)
                .hasMessageContaining("cifrado de credenciales");
    }

    @Test
    void claveCortaNoArranca() {
        assertThatThrownBy(() -> new CifradoSecretos("corta")).isInstanceOf(IllegalStateException.class);
    }
}
