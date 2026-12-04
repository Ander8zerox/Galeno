package com.galeno.identidad;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PerfilMedicoTest {

    @Test
    void enOdontologiaSePlieganLasSeccionesGeneralesSiNoHayPreferencia() {
        assertThat(new PerfilMedico(null, "RM-1", "Odontología").plegarGenerales()).isTrue();
        assertThat(new PerfilMedico(null, "RM-1", "odontóloga general").plegarGenerales()).isTrue();
        assertThat(new PerfilMedico(null, "RM-1", "ODONTOPEDIATRÍA").plegarGenerales()).isTrue();
        assertThat(new PerfilMedico(null, "RM-1", "Medicina general").plegarGenerales()).isFalse();
        assertThat(new PerfilMedico(null, "RM-1", null).plegarGenerales()).isFalse();
    }

    @Test
    void laPreferenciaGuardadaMandaSobreLaEspecialidad() {
        PerfilMedico odonto = new PerfilMedico(null, "RM-1", "Odontología");
        odonto.fijarPlegarGenerales(false);
        assertThat(odonto.plegarGenerales()).isFalse();
        PerfilMedico medico = new PerfilMedico(null, "RM-1", "Medicina interna");
        medico.fijarPlegarGenerales(true);
        assertThat(medico.plegarGenerales()).isTrue();
    }
}
