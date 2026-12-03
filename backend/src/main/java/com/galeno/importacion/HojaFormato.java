package com.galeno.importacion;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.galeno.formatos.DefinicionFormato;
import com.galeno.formatos.DefinicionFormato.Campo;
import com.galeno.formatos.DefinicionFormato.Columna;
import com.galeno.formatos.DefinicionFormato.Fila;
import com.galeno.formatos.DefinicionFormato.ItemEscala;
import com.galeno.formatos.DefinicionFormato.OpcionEscala;
import com.galeno.formatos.DefinicionFormato.Seccion;
import com.galeno.importacion.LectorTabla.Tabla;

import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * La hoja de un formato de especialidad en la plantilla de importación (p. ej. «Neumología - Historia»): una fila por
 * atención, ligada a la de la hoja Atenciones, y una columna por campo del formato. Las columnas salen de la definición
 * del formato, con el mismo nombre que les pone {@code tools/plantilla-importacion/generar.mjs}:
 * <ul>
 *   <li>«Sección: Etiqueta» para cada campo;</li>
 *   <li>«Sección: Etiqueta - Ítem» para cada ítem de una escala con varios ítems;</li>
 *   <li>«Sección: Fila Columna» para cada celda de una tabla con filas fijas (p. ej. «Espirometría: VEF1 (L) Pre-BD»).</li>
 * </ul>
 * Un valor que no se entiende se omite con un aviso; la fila sigue. No se importan firmas, odontogramas, tablas de filas
 * libres ni campos calculados.
 */
final class HojaFormato {

    /** Los formatos que tienen hoja en la plantilla, con el nombre de la hoja (Excel admite 31 caracteres, sin «:»). */
    static final Map<String, String> HOJAS = linked(
            "neumologia.historia", "Neumología - Historia",
            "neumologia.complementos", "Neumología - Complementos");

    static final String TIPO_DOCUMENTO = "Tipo de documento";
    static final String NUMERO_DOCUMENTO = "Número de documento";
    static final String FECHA = "Fecha de la atención";
    static final String HORA = "Hora";
    static final String ID_ANTERIOR = "ID en el sistema anterior";
    static final List<String> FIJAS = List.of(TIPO_DOCUMENTO, NUMERO_DOCUMENTO, FECHA, HORA, ID_ANTERIOR);

    private static final JsonNodeFactory NODOS = JsonNodeFactory.instance;

    /** Una columna de datos: dónde va su valor en las respuestas. */
    record Col(String titulo, Seccion seccion, Campo campo, String item, Fila fila, Columna columna) {
    }

    /** Una fila leída: a qué atención va y las respuestas del formato ({@code null} si la fila no trae datos). */
    record FilaFormato(int fila, String tipoDocumento, String numeroDocumento, LocalDate dia, LocalTime hora,
                       String idAnterior, ObjectNode respuestas) {
    }

    private HojaFormato() {
    }

    static List<Col> columnas(DefinicionFormato d) {
        List<Col> cols = new ArrayList<>();
        for (Seccion s : d.secciones()) {
            for (Campo c : s.campos()) {
                if (c.calculo() != null) {
                    continue;
                }
                String base = s.titulo() + ": " + c.etiqueta();
                switch (c.tipo()) {
                    case ODONTOGRAMA, FIRMA -> {
                    }
                    case TABLA -> {
                        if (c.filas() != null) {
                            for (Fila f : c.filas()) {
                                for (Columna col : c.columnas()) {
                                    cols.add(new Col(s.titulo() + ": " + f.etiqueta() + " " + col.etiqueta(), s, c, null, f, col));
                                }
                            }
                        }
                    }
                    case ESCALA -> {
                        if (c.items().size() == 1) {
                            cols.add(new Col(base, s, c, c.items().getFirst().clave(), null, null));
                        } else {
                            c.items().forEach(i -> cols.add(new Col(base + " - " + i.etiqueta(), s, c, i.clave(), null, null)));
                        }
                    }
                    default -> cols.add(new Col(base, s, c, null, null, null));
                }
            }
        }
        Set<String> vistos = new HashSet<>();
        FIJAS.forEach(f -> vistos.add(ListadoPacientes.normalizar(f)));
        for (Col c : cols) {
            if (!vistos.add(ListadoPacientes.normalizar(c.titulo()))) {
                throw new IllegalStateException("Dos columnas se llaman igual en la hoja del formato: " + c.titulo());
            }
        }
        return cols;
    }

    /**
     * Lee la hoja. Las filas sin documento o sin fecha van a {@code sueltos}; los valores que no se entienden, a
     * {@code avisos} (con la hoja y la fila).
     */
    static List<FilaFormato> leer(String hoja, Tabla t, DefinicionFormato d, List<String> sueltos, Map<Integer, List<String>> avisos) {
        List<FilaFormato> filas = new ArrayList<>();
        if (t.encabezados().isEmpty()) {
            return filas;
        }
        List<String> enc = t.encabezados().stream().map(h -> ListadoPacientes.normalizar(h.replace("*", ""))).toList();
        Map<String, Integer> fijas = new LinkedHashMap<>();
        for (String f : FIJAS) {
            int i = enc.indexOf(ListadoPacientes.normalizar(f));
            if (i >= 0) {
                fijas.put(f, i);
            }
        }
        if (!fijas.containsKey(TIPO_DOCUMENTO) || !fijas.containsKey(NUMERO_DOCUMENTO) || !fijas.containsKey(FECHA)) {
            throw new IllegalArgumentException("A la hoja «" + hoja + "» le faltan columnas obligatorias: tipo y número de documento y fecha de la atención");
        }
        Map<Col, Integer> datos = new LinkedHashMap<>();
        for (Col c : columnas(d)) {
            int i = enc.indexOf(ListadoPacientes.normalizar(c.titulo()));
            if (i >= 0) {
                datos.put(c, i);
            }
        }
        for (int n = 0; n < t.filas().size(); n++) {
            List<String> fila = t.filas().get(n);
            int numero = n + 2;
            if (fila.stream().allMatch(String::isBlank)) {
                continue;
            }
            String prefijo = hoja + ", fila " + numero + ": ";
            String tipoCrudo = celda(fila, fijas.get(TIPO_DOCUMENTO));
            String tipo = tipoCrudo == null ? null : ListadoPacientes.tipoDocumento(tipoCrudo);
            String documento = ListadoPacientes.numeroDocumento(celda(fila, fijas.get(NUMERO_DOCUMENTO)));
            String fechaCruda = celda(fila, fijas.get(FECHA));
            LocalDate dia = ListadoPacientes.fecha(fechaCruda);
            if (tipo == null || documento == null || dia == null) {
                sueltos.add(prefijo + (tipo == null ? "tipo de documento no reconocido" : documento == null
                        ? "sin número de documento" : "fecha de la atención no reconocida") + "; no se importa");
                continue;
            }
            String horaCruda = celda(fila, fijas.get(HORA));
            LocalTime hora = PlantillaGalenum.hora(horaCruda);
            List<String> problemas = avisos.computeIfAbsent(numero, k -> new ArrayList<>());
            if (horaCruda != null && hora == null) {
                problemas.add(prefijo + "hora no reconocida (" + horaCruda + "); se busca la atención solo por la fecha");
            }
            ObjectNode respuestas = NODOS.objectNode();
            for (Map.Entry<Col, Integer> e : datos.entrySet()) {
                String v = celda(fila, e.getValue());
                if (v != null) {
                    poner(respuestas, e.getKey(), v, prefijo, problemas);
                }
            }
            completarCondiciones(respuestas, d, prefijo, problemas);
            filas.add(new FilaFormato(numero, tipo, documento, dia, hora, celda(fila, fijas.get(ID_ANTERIOR)),
                    respuestas.isEmpty() ? null : respuestas));
        }
        return filas;
    }

    /**
     * Un campo que solo se muestra si otro tiene un valor ({@code visibleSi}, p. ej. los valores de la espirometría con
     * «Se realizó o se revisó una espirometría» en Sí) se perdería si ese otro viene vacío: entonces se le pone el valor
     * que lo muestra. Si viene con otro valor, se avisa que el campo no se importa.
     */
    static void completarCondiciones(ObjectNode r, DefinicionFormato d, String prefijo, List<String> problemas) {
        for (Seccion s : d.secciones()) {
            if (!(r.get(s.clave()) instanceof ObjectNode seccion)) {
                continue;
            }
            for (Campo c : s.campos()) {
                if (c.visibleSi() == null || !seccion.has(c.clave())) {
                    continue;
                }
                String control = c.visibleSi().campo();
                var igual = c.visibleSi().igual();
                var actual = seccion.get(control);
                if (actual == null) {
                    seccion.set(control, igual.deepCopy());
                } else if (!actual.equals(igual) && !(actual.isArray() && actual.valueStream().anyMatch(igual::equals))) {
                    String etiqueta = s.campos().stream().filter(x -> x.clave().equals(control)).findFirst().map(Campo::etiqueta).orElse(control);
                    problemas.add(prefijo + "«" + s.titulo() + ": " + c.etiqueta() + "» solo aplica si «" + etiqueta + "» es "
                            + (igual.isBoolean() ? (igual.booleanValue() ? "Sí" : "No") : igual.asString()) + "; no se importa");
                }
            }
        }
    }

    /** Convierte el texto de la celda al valor del campo y lo pone en su sitio; si no se entiende, avisa y lo omite. */
    private static void poner(ObjectNode r, Col col, String v, String prefijo, List<String> problemas) {
        Campo c = col.campo();
        ObjectNode seccion = r.has(col.seccion().clave()) ? (ObjectNode) r.get(col.seccion().clave()) : r.putObject(col.seccion().clave());
        String donde = prefijo + "«" + col.titulo() + "»";
        switch (c.tipo()) {
            case TABLA -> {
                BigDecimal n = numero(v, null, null);
                if (n == null) {
                    problemas.add(donde + ": no es un número (" + v + "); no se importa");
                    return;
                }
                ArrayNode filas = seccion.has(c.clave()) ? (ArrayNode) seccion.get(c.clave()) : seccion.putArray(c.clave());
                ObjectNode f = null;
                for (var x : filas) {
                    if (col.fila().clave().equals(x.get("fila").stringValue())) {
                        f = (ObjectNode) x;
                    }
                }
                if (f == null) {
                    f = filas.addObject();
                    f.put("fila", col.fila().clave());
                }
                f.put(col.columna().clave(), n);
            }
            case ESCALA -> {
                ItemEscala item = c.items().stream().filter(i -> i.clave().equals(col.item())).findFirst().orElseThrow();
                Integer puntaje = puntaje(item, v);
                if (puntaje == null) {
                    problemas.add(donde + ": valor no válido (" + v + "); se espera el puntaje o la opción; no se importa");
                    return;
                }
                ObjectNode escala = seccion.has(c.clave()) ? (ObjectNode) seccion.get(c.clave()) : seccion.putObject(c.clave());
                escala.put(item.clave(), puntaje);
            }
            case SI_NO -> {
                Boolean b = siNo(v);
                if (b == null) {
                    problemas.add(donde + ": se espera Sí o No (" + v + "); no se importa");
                    return;
                }
                seccion.put(c.clave(), b);
            }
            case NUMERO -> {
                BigDecimal n = numero(v, c.min(), c.max());
                if (n == null) {
                    problemas.add(donde + ": número no válido o fuera de rango (" + v + "); no se importa");
                    return;
                }
                seccion.put(c.clave(), n);
            }
            case FECHA -> {
                LocalDate f = ListadoPacientes.fecha(v);
                if (f == null) {
                    problemas.add(donde + ": fecha no reconocida (" + v + "); no se importa");
                    return;
                }
                seccion.put(c.clave(), f.toString());
            }
            case SELECCION -> {
                String o = opcion(c.opciones(), v);
                if (o == null) {
                    problemas.add(donde + ": opción no reconocida (" + v + "); no se importa");
                    return;
                }
                seccion.put(c.clave(), o);
            }
            case MULTIPLE -> {
                ArrayNode lista = NODOS.arrayNode();
                for (String parte : partes(c.opciones(), v)) {
                    String o = opcion(c.opciones(), parte);
                    if (o == null) {
                        problemas.add(donde + ": opción no reconocida (" + parte + "); se omite");
                    } else {
                        lista.add(o);
                    }
                }
                if (!lista.isEmpty()) {
                    seccion.set(c.clave(), lista);
                }
            }
            case TEXTO -> seccion.put(c.clave(), recortar(v, 500));
            case TEXTO_LARGO -> seccion.put(c.clave(), recortar(v.replace("\r\n", "\n").replace('\r', '\n'), 20_000));
            default -> {
            }
        }
        if (seccion.isEmpty()) {
            r.remove(col.seccion().clave());
        }
    }

    /** «Sí», «Si», «S», «X», «1», «Verdadero» o «No», «N», «0», «Falso». */
    static Boolean siNo(String v) {
        String n = ListadoPacientes.normalizar(v);
        return switch (n) {
            case "si", "s", "x", "1", "verdadero", "true", "yes" -> true;
            case "no", "n", "0", "falso", "false" -> false;
            default -> null;
        };
    }

    /**
     * La opción, sin importar mayúsculas ni tildes. Si las opciones empiezan por un código («A · Pocos síntomas…»,
     * «GOLD 1 · Leve»), basta el código.
     */
    static String opcion(List<String> opciones, String v) {
        String n = ListadoPacientes.normalizar(v);
        for (String o : opciones) {
            if (ListadoPacientes.normalizar(o).equals(n)) {
                return o;
            }
        }
        for (String o : opciones) {
            int punto = o.indexOf(" · ");
            if (punto > 0 && ListadoPacientes.normalizar(o.substring(0, punto)).equals(n)) {
                return o;
            }
        }
        return null;
    }

    /**
     * Las opciones elegidas: separadas por «;», «|» o saltos de línea. Con comas solo si ninguna opción lleva coma
     * dentro (así «Polvos orgánicos (harinas, granos, madera)» no se parte).
     */
    static List<String> partes(List<String> opciones, String v) {
        String separadores = opciones.stream().anyMatch(o -> o.contains(",")) ? "[;|\\n\\r]+" : "[;|,\\n\\r]+";
        List<String> partes = new ArrayList<>();
        for (String p : v.split(separadores)) {
            if (!p.isBlank()) {
                partes.add(p.strip());
            }
        }
        return partes;
    }

    /** El puntaje (2) o la opción («2 · Camina más despacio…», o solo «2»). */
    static Integer puntaje(ItemEscala item, String v) {
        String n = ListadoPacientes.normalizar(v);
        for (OpcionEscala o : item.opciones()) {
            String et = o.etiqueta();
            int punto = et.indexOf(" · ");
            if (ListadoPacientes.normalizar(et).equals(n) || (punto > 0 && ListadoPacientes.normalizar(et.substring(0, punto)).equals(n))) {
                return o.puntaje();
            }
        }
        BigDecimal num = numero(v, null, null);
        if (num != null && num.stripTrailingZeros().scale() <= 0) {
            int p = num.intValue();
            if (item.opciones().stream().anyMatch(o -> o.puntaje() == p)) {
                return p;
            }
        }
        return null;
    }

    private static BigDecimal numero(String v, BigDecimal min, BigDecimal max) {
        try {
            BigDecimal n = new BigDecimal(v.strip().replace(',', '.'));
            if ((min != null && n.compareTo(min) < 0) || (max != null && n.compareTo(max) > 0)) {
                return null;
            }
            return n;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String celda(List<String> fila, Integer i) {
        if (i == null || i < 0 || i >= fila.size()) {
            return null;
        }
        String v = fila.get(i).strip();
        return v.isEmpty() ? null : v;
    }

    private static String recortar(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    private static Map<String, String> linked(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }
}
