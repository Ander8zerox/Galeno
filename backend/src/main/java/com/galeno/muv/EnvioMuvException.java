package com.galeno.muv;

/** Por qué no se pudo entregar un paquete al MUV (no es un rechazo de la validación: ese viene en la respuesta). */
public class EnvioMuvException extends RuntimeException {

    public enum Causa {
        /** No hay sesión en SISPRO ni clave recordada para abrirla: hay que iniciar sesión. */
        SIN_SESION,
        /** El Ministerio no respondió o respondió con un error de su lado: se puede reintentar más tarde. */
        PASAJERO
    }

    private final Causa causa;

    EnvioMuvException(Causa causa, String mensaje) {
        super(mensaje);
        this.causa = causa;
    }

    public Causa causa() {
        return causa;
    }
}
