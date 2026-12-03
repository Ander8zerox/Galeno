package com.galeno.muv;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.galeno.identidad.IdentidadService;
import com.galeno.identidad.IdentidadService.ConsultorioResumen;
import com.galeno.modulos.ModulosService;
import com.galeno.muv.SisproCliente.SisproException;
import com.galeno.muv.SisproCliente.Token;
import com.galeno.shared.security.CifradoSecretos;

/** La renovación de la sesión con la clave recordada, como la usará el envío en segundo plano (entrega 3). */
class SisproServiceTest {

    private static final UUID CONSULTORIO = UUID.randomUUID();
    private final SisproConexionRepository conexiones = mock(SisproConexionRepository.class);
    private final SisproCliente cliente = mock(SisproCliente.class);
    private final IdentidadService identidad = mock(IdentidadService.class);
    private final CifradoSecretos cifrado = new CifradoSecretos("clave-de-prueba-para-cifrar-0123456789");
    private SisproService servicio;
    private SisproConexion conexion;

    @BeforeEach
    void preparar() throws Exception {
        servicio = new SisproService(conexiones, cliente, cifrado, mock(ModulosService.class), identidad);
        conexion = new SisproConexion("CC", "1020304050");
        Field f = SisproConexion.class.getDeclaredField("tenantId");
        f.setAccessible(true);
        f.set(conexion, CONSULTORIO);
        when(conexiones.findFirstBy()).thenReturn(Optional.of(conexion));
        when(conexiones.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
        when(identidad.consultorio(CONSULTORIO)).thenReturn(new ConsultorioResumen(CONSULTORIO, "C", "900123456-7", ZoneId.of("America/Bogota")));
    }

    @Test
    void sinSesionNiClaveNoHayToken() {
        assertThat(servicio.token()).isEmpty();
        verify(cliente, never()).iniciarSesion(any(), any(), any(), any());
    }

    @Test
    void conSesionVigenteDevuelveElToken() {
        conexion.sesion(cifrado.cifrar("tok-1", CONSULTORIO.toString()), Instant.now().plusSeconds(600), null);
        assertThat(servicio.token()).contains("tok-1");
        verify(cliente, never()).iniciarSesion(any(), any(), any(), any());
    }

    @Test
    void sesionVencidaSeRenuevaConLaClaveRecordada() {
        conexion.recordarClave(cifrado.cifrar("mi-clave", CONSULTORIO.toString()), UUID.randomUUID());
        conexion.sesion(cifrado.cifrar("viejo", CONSULTORIO.toString()), Instant.now().minusSeconds(5), null);
        when(cliente.iniciarSesion(any(), eq("mi-clave"), eq("900123456"), eq("RE")))
                .thenReturn(new Token("tok-nuevo", Instant.now().plusSeconds(3000)));
        assertThat(servicio.token()).contains("tok-nuevo");
        assertThat(conexion.conSesion(Instant.now())).isTrue();
    }

    @Test
    void siElMinisterioRechazaLaClaveRecordadaSeOlvida() {
        conexion.recordarClave(cifrado.cifrar("vieja", CONSULTORIO.toString()), UUID.randomUUID());
        when(cliente.iniciarSesion(any(), any(), any(), any()))
                .thenThrow(new SisproException(400, "El Ministerio no aceptó el inicio de sesión en SISPRO: Usuario o contraseña incorrectos."));
        assertThat(servicio.token()).isEmpty();
        assertThat(conexion.claveRecordada()).isFalse();
        assertThat(conexion.getUltimoError()).contains("incorrectos");
    }

    @Test
    void siElMinisterioNoRespondeLaClaveSeConserva() {
        conexion.recordarClave(cifrado.cifrar("buena", CONSULTORIO.toString()), UUID.randomUUID());
        when(cliente.iniciarSesion(any(), any(), any(), any()))
                .thenThrow(new SisproException(0, "No se pudo conectar con el Ministerio (SISPRO)."));
        assertThat(servicio.token()).isEmpty();
        assertThat(conexion.claveRecordada()).isTrue();
    }
}
