package com.galeno.rips;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.galeno.shared.web.ApiExceptionHandler.ApiProblem;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * El resultado del validador del Ministerio (MUV) para un RIPS: el que devuelve la API FEV-RIPS (manual de consumo
 * API-Docker v4.3, numeral 8.13) y que el consultorio descarga del validador. Se lee sin importar mayúsculas en los
 * nombres de los campos ({@code ResultState} o {@code resultState}).
 */
final class ResultadoValidador {

    /** El MUV lo pide para todo el archivo; un resultado no pasa de unos pocos MB. */
    static final int MAX_BYTES = 5 * 1024 * 1024;
    /** El CUV: 96 caracteres hexadecimales (SHA-384). */
    private static final Pattern CUV = Pattern.compile("[0-9a-fA-F]{96}");
    /** {@code usuarios[1].servicios.consultas[0].codConsulta}: el usuario y, si lo dice, el servicio. */
    private static final Pattern RUTA = Pattern.compile("usuarios\\[(\\d+)](?:\\.servicios\\.(\\w+)\\[(\\d+)])?");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    enum Clase { RECHAZADO, NOTIFICACION }

    /** Una regla del MUV que el RIPS o el XML no pasó (rechazo) o que solo se notifica. */
    record Regla(Clase clase, String codigo, String descripcion, String observaciones, String ruta, String fuente) {
    }

    /**
     * @param valido    {@code ResultState}: true si el MUV lo validó (y dio CUV)
     * @param cuv       el CUV, solo si es válido
     * @param documento el número de la factura (o de la nota) que el MUV leyó
     * @param fecha     la fecha de radicación, como la escribe el MUV
     */
    /** @param procesoId el número del proceso en el MUV; nulo si no lo trae */
    record Lectura(boolean valido, String cuv, String documento, String fecha, List<Regla> reglas, Long procesoId) {
    }

    /** Dónde apunta una regla dentro del JSON del RIPS: el usuario (base 0) y, si la regla lo dice, el servicio. */
    record Ubicacion(int usuario, String lista, Integer indice) {
    }

    private ResultadoValidador() {
    }

    static Lectura leer(byte[] contenido) {
        if (contenido == null || contenido.length == 0) {
            throw ApiProblem.badRequest("El archivo del resultado está vacío");
        }
        if (contenido.length > MAX_BYTES) {
            throw ApiProblem.badRequest("El resultado del validador pesa más de 5 MB");
        }
        JsonNode raiz;
        try {
            raiz = JSON.readTree(new String(contenido, StandardCharsets.UTF_8).replace("﻿", ""));
        } catch (RuntimeException e) {
            throw ApiProblem.badRequest("El archivo no es un JSON: suba el resultado que descargó del validador");
        }
        JsonNode estado = campo(raiz, "ResultState");
        if (raiz == null || !raiz.isObject() || estado == null || !estado.isBoolean()) {
            throw ApiProblem.badRequest("El archivo no parece el resultado del validador del Ministerio (no tiene "
                    + "ResultState)");
        }
        boolean valido = estado.asBoolean();
        String cuv = texto(campo(raiz, "CodigoUnicoValidacion"));
        cuv = valido && cuv != null && CUV.matcher(cuv).matches() ? cuv.toLowerCase(Locale.ROOT) : null;
        if (valido && cuv == null) {
            throw ApiProblem.badRequest("El resultado dice que el RIPS es válido pero no trae un CUV de 96 caracteres");
        }
        List<Regla> reglas = new ArrayList<>();
        JsonNode lista = campo(raiz, "ResultadosValidacion");
        if (lista != null && lista.isArray()) {
            for (JsonNode r : lista) {
                String clase = texto(campo(r, "Clase"));
                reglas.add(new Regla("RECHAZADO".equalsIgnoreCase(clase) ? Clase.RECHAZADO : Clase.NOTIFICACION,
                        texto(campo(r, "Codigo")), texto(campo(r, "Descripcion")), texto(campo(r, "Observaciones")),
                        texto(campo(r, "PathFuente")), texto(campo(r, "Fuente"))));
            }
        }
        JsonNode proceso = campo(raiz, "ProcesoId");
        Long procesoId = proceso != null && proceso.canConvertToLong() ? proceso.asLong() : null;
        return new Lectura(valido, cuv, texto(campo(raiz, "NumFactura")), texto(campo(raiz, "FechaRadicacion")),
                List.copyOf(reglas), procesoId);
    }

    /** El CUV escrito a mano, en minúsculas; {@code null} si no tiene la forma de un CUV. */
    static String cuv(String texto) {
        if (texto == null) {
            return null;
        }
        String limpio = texto.strip();
        return CUV.matcher(limpio).matches() ? limpio.toLowerCase(Locale.ROOT) : null;
    }

    static Ubicacion ubicar(String ruta) {
        if (ruta == null) {
            return null;
        }
        Matcher m = RUTA.matcher(ruta);
        if (!m.find()) {
            return null;
        }
        return new Ubicacion(Integer.parseInt(m.group(1)), m.group(2), m.group(3) == null ? null : Integer.parseInt(m.group(3)));
    }

    static String aJson(List<Regla> reglas) {
        return JSON.writeValueAsString(reglas);
    }

    static List<Regla> deJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        return List.of(JSON.readValue(json, Regla[].class));
    }

    /** El campo, sin importar mayúsculas y minúsculas en su nombre. */
    private static JsonNode campo(JsonNode nodo, String nombre) {
        if (nodo == null || !nodo.isObject()) {
            return null;
        }
        JsonNode directo = nodo.get(nombre);
        if (directo != null) {
            return directo;
        }
        for (Iterator<Map.Entry<String, JsonNode>> it = nodo.properties().iterator(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> e = it.next();
            if (e.getKey().equalsIgnoreCase(nombre)) {
                return e.getValue();
            }
        }
        return null;
    }

    private static String texto(JsonNode n) {
        if (n == null || n.isNull()) {
            return null;
        }
        String s = n.isString() ? n.asString() : n.toString();
        return s.isBlank() ? null : s.strip();
    }
}
