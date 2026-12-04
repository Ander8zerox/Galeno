package com.galeno.importacion;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import com.galeno.formatos.DefinicionFormato;
import com.galeno.importacion.LectorTabla.Tabla;
import com.galeno.importacion.PlantillaGalenum.AtencionFila;
import com.galeno.importacion.PlantillaGalenum.ColA;
import com.galeno.importacion.PlantillaGalenum.ColP;
import com.galeno.importacion.PlantillaGalenum.FormatoHoja;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class HojaFormatoTest {

    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(tools.jackson.databind.DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    private static final DefinicionFormato HISTORIA = definicion("neumologia.historia.v2");
    private static final DefinicionFormato COMPLEMENTOS = definicion("neumologia.complementos.v1");
    private static final List<FormatoHoja> FORMATOS = List.of(
            new FormatoHoja("neumologia.historia", "Historia neumológica", "Neumología - Historia", HISTORIA),
            new FormatoHoja("neumologia.complementos", "Neumología: complementos", "Neumología - Complementos", COMPLEMENTOS));

    /** Las hojas de la plantilla descargable (generar.mjs) tienen exactamente las columnas que se leen. */
    @Test
    void laPlantillaTieneLasColumnasDelFormato() throws IOException {
        Path ruta = Path.of("../frontend/public/plantillas/plantilla-importacion-galenum.xlsx");
        Assumptions.assumeTrue(Files.exists(ruta), "sin el frontend al lado");
        Map<String, Tabla> hojas = LectorTabla.leerHojas("plantilla.xlsx", Files.readAllBytes(ruta));
        for (FormatoHoja f : FORMATOS) {
            List<String> esperadas = new ArrayList<>();
            HojaFormato.FIJAS.forEach(c -> esperadas.add(c));
            HojaFormato.columnas(f.definicion()).forEach(c -> esperadas.add(c.titulo()));
            List<String> enc = hojas.get(f.hoja()).encabezados().stream().map(h -> h.replace("*", "").strip()).toList();
            assertThat(enc).as(f.hoja()).containsExactlyElementsOf(esperadas);
        }
        assertThat(HojaFormato.HOJAS.values()).allMatch(h -> h.length() <= 31);
    }

    @Test
    void convierteLosValoresDeLasCeldas() {
        Tabla t = hoja(COMPLEMENTOS, Map.of(
                "Disnea y exacerbaciones: Disnea (escala mMRC)", "2",
                "Disnea y exacerbaciones: Exacerbaciones en el último año", "3",
                "Disnea y exacerbaciones: Hospitalizaciones por causa respiratoria en el último año", "99",
                "Exposiciones: Tabaquismo", "exfumador",
                "Exposiciones: Exposición ocupacional", "Asbesto; polvos orgánicos (harinas, granos, madera); Plutonio",
                "Clasificación: EPOC: grupo (GOLD)", "a",
                "Clasificación: EPOC: grado espirométrico (GOLD)", "gold 3",
                "Espirometría: VEF1 (L) Pre-BD", "1,85",
                "Espirometría: VEF1 (L) Post-BD % del predicho", "62",
                "Espirometría: Fecha de la espirometría", "10/09/2025"));
        List<String> sueltos = new ArrayList<>();
        Map<Integer, List<String>> avisos = new LinkedHashMap<>();

        List<HojaFormato.FilaFormato> filas = HojaFormato.leer("Neumología - Complementos", t, COMPLEMENTOS, sueltos, avisos);

        assertThat(sueltos).isEmpty();
        JsonNode r = filas.getFirst().respuestas();
        assertThat(r.at("/disnea/mmrc/grado").asInt()).isEqualTo(2);
        assertThat(r.at("/disnea/exacerbaciones").asInt()).isEqualTo(3);
        assertThat(r.at("/disnea/hospitalizaciones").isMissingNode()).isTrue();
        assertThat(r.at("/exposiciones/tabaquismo").stringValue()).isEqualTo("Exfumador");
        assertThat(r.at("/exposiciones/ocupacional").valueStream().map(JsonNode::stringValue).toList())
                .containsExactly("Asbesto", "Polvos orgánicos (harinas, granos, madera)");
        assertThat(r.at("/clasificacion/gold_grupo").stringValue()).isEqualTo("A · Pocos síntomas, bajo riesgo");
        assertThat(r.at("/clasificacion/gold_espirometrico").stringValue()).startsWith("GOLD 3 ·");
        assertThat(r.at("/espirometria/fecha").stringValue()).isEqualTo("2025-09-10");
        JsonNode vef1 = r.at("/espirometria/valores").valueStream().filter(f -> f.get("fila").stringValue().equals("vef1"))
                .findFirst().orElseThrow();
        assertThat(vef1.get("pre").decimalValue()).isEqualByComparingTo("1.85");
        assertThat(vef1.get("post_pct").asInt()).isEqualTo(62);
        assertThat(r.at("/espirometria/realizada").booleanValue()).as("se infiere de los valores").isTrue();
        assertThat(String.join("\n", avisos.get(2))).contains("Hospitalizaciones").contains("Plutonio");
    }

    @Test
    void avisaUnCampoQueNoAplicaPorLaCondicion() {
        Tabla t = hoja(COMPLEMENTOS, Map.of("Exposiciones: Tabaquismo", "Nunca ha fumado",
                "Exposiciones: Hace cuánto dejó de fumar", "10 años"));
        Map<Integer, List<String>> avisos = new LinkedHashMap<>();
        HojaFormato.leer("Neumología - Complementos", t, COMPLEMENTOS, new ArrayList<>(), avisos);
        assertThat(String.join("\n", avisos.get(2))).contains("solo aplica si «Tabaquismo» es Exfumador");
    }

    @Test
    void reconoceSiYNo() {
        assertThat(HojaFormato.siNo("Sí")).isTrue();
        assertThat(HojaFormato.siNo("x")).isTrue();
        assertThat(HojaFormato.siNo("NO")).isFalse();
        assertThat(HojaFormato.siNo("tal vez")).isNull();
    }

    @Test
    void ligaCadaFilaASuAtencionPorIdOPorFecha() {
        Map<String, Tabla> hojas = libro(
                List.of(atencion("20/11/2025", "08:00", "h-1"), atencion("20/11/2025", "15:00", "h-2"), atencion("21/11/2025", null, null)),
                List.of(fila(HISTORIA, "20/11/2025", null, "h-2", "Estado del paciente: Asiste a control y está asintomático", "Sí"),
                        fila(HISTORIA, "21/11/2025", null, null, "Estado del paciente: Asiste a control y está asintomático", "No"),
                        fila(HISTORIA, "20/11/2025", null, null, "Estado del paciente: Asiste a control y está asintomático", "No"),
                        fila(HISTORIA, "01/01/2020", null, null, "Estado del paciente: Asiste a control y está asintomático", "No")));

        PlantillaGalenum.Resultado r = PlantillaGalenum.leer(hojas, FORMATOS);

        PlantillaGalenum.PacienteFila p = r.pacientes().get("CC 1020304");
        List<AtencionFila> at = p.atenciones;
        assertThat(at.get(0).formatos()).isEmpty();
        assertThat(at.get(1).formatos()).singleElement().satisfies(f -> {
            assertThat(f.codigo()).isEqualTo("neumologia.historia");
            assertThat(f.respuestas().at("/estado/asintomatico").booleanValue()).isTrue();
        });
        assertThat(at.get(2).formatos()).singleElement()
                .satisfies(f -> assertThat(f.respuestas().at("/estado/asintomatico").booleanValue()).isFalse());
        assertThat(String.join("\n", p.advertencias)).contains("hay 2 atenciones ese día").contains("esa fecha");
        assertThat(r.omitidas()).isEqualTo(2);
    }

    @Test
    void unaFilaDeUnPacienteSinAtencionesNoSeImporta() {
        Map<String, Tabla> hojas = libro(List.of(),
                List.of(fila(HISTORIA, "20/11/2025", null, null, "Estado del paciente: Asiste a control y está asintomático", "Sí")));
        PlantillaGalenum.Resultado r = PlantillaGalenum.leer(hojas, FORMATOS);
        assertThat(r.erroresSueltos()).singleElement().asString().contains("no tiene atenciones");
    }

    // --- ayudas ---

    /** La versión que usa la plantilla: la última publicada del formato ({@code "neumologia.historia.v2"}). */
    private static DefinicionFormato definicion(String archivo) {
        try (InputStream in = HojaFormatoTest.class.getResourceAsStream("/formatos/" + archivo + ".json")) {
            return JSON.treeToValue(JSON.readTree(in).get("definicion"), DefinicionFormato.class);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> encabezados(DefinicionFormato d) {
        List<String> enc = new ArrayList<>(HojaFormato.FIJAS);
        HojaFormato.columnas(d).forEach(c -> enc.add(c.titulo()));
        return enc;
    }

    private static Tabla hoja(DefinicionFormato d, Map<String, String> valores) {
        List<String> enc = encabezados(d);
        List<String> f = new ArrayList<>(java.util.Collections.nCopies(enc.size(), ""));
        f.set(0, "CC");
        f.set(1, "1020304");
        f.set(2, "20/11/2025");
        valores.forEach((k, v) -> {
            int i = enc.indexOf(k);
            assertThat(i).as(k).isGreaterThanOrEqualTo(0);
            f.set(i, v);
        });
        return new Tabla(enc, List.of(f));
    }

    private static List<String> fila(DefinicionFormato d, String fecha, String hora, String id, String columna, String valor) {
        List<String> enc = encabezados(d);
        List<String> f = new ArrayList<>(java.util.Collections.nCopies(enc.size(), ""));
        f.set(0, "CC");
        f.set(1, "1020304");
        f.set(2, fecha);
        f.set(3, hora == null ? "" : hora);
        f.set(4, id == null ? "" : id);
        f.set(enc.indexOf(columna), valor);
        return f;
    }

    private static List<String> atencion(String fecha, String hora, String id) {
        List<ColA> cols = Arrays.asList(ColA.values());
        List<String> f = new ArrayList<>(java.util.Collections.nCopies(cols.size(), ""));
        f.set(cols.indexOf(ColA.TIPO_DOCUMENTO), "CC");
        f.set(cols.indexOf(ColA.NUMERO_DOCUMENTO), "1020304");
        f.set(cols.indexOf(ColA.FECHA), fecha);
        f.set(cols.indexOf(ColA.HORA), hora == null ? "" : hora);
        f.set(cols.indexOf(ColA.ID_ANTERIOR), id == null ? "" : id);
        f.set(cols.indexOf(ColA.PROFESIONAL), "Jairo Guerrero");
        f.set(cols.indexOf(ColA.MOTIVO), "Control");
        return f;
    }

    private static Map<String, Tabla> libro(List<List<String>> atenciones, List<List<String>> historia) {
        List<ColP> colsP = Arrays.asList(ColP.values());
        List<String> p = new ArrayList<>(java.util.Collections.nCopies(colsP.size(), ""));
        p.set(colsP.indexOf(ColP.TIPO_DOCUMENTO), "CC");
        p.set(colsP.indexOf(ColP.NUMERO_DOCUMENTO), "1020304");
        p.set(colsP.indexOf(ColP.PRIMER_NOMBRE), "Ana");
        p.set(colsP.indexOf(ColP.PRIMER_APELLIDO), "Pérez");
        p.set(colsP.indexOf(ColP.FECHA_NACIMIENTO), "05/03/1990");
        p.set(colsP.indexOf(ColP.SEXO), "F");
        Map<String, Tabla> hojas = new LinkedHashMap<>();
        hojas.put("Pacientes", new Tabla(colsP.stream().map(c -> c.titulo).toList(), List.of(p)));
        hojas.put("Atenciones", new Tabla(Arrays.stream(ColA.values()).map(c -> c.titulo).toList(), atenciones));
        hojas.put("Neumología - Historia", new Tabla(encabezados(HISTORIA), historia));
        return hojas;
    }
}
