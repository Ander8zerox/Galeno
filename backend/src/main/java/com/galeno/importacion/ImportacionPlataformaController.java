package com.galeno.importacion;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.galeno.identidad.IdentidadService;
import com.galeno.identidad.IdentidadService.ConsultorioPlataforma;
import com.galeno.importacion.ImportacionService.LoteVista;
import com.galeno.plataforma.PlataformaService;
import com.galeno.shared.correo.Correo;
import com.galeno.shared.correo.EnvioCorreo;
import com.galeno.shared.tenancy.TenantContext;
import com.galeno.shared.web.ApiExceptionHandler.ApiProblem;

/**
 * Soporte de Galenum carga el historial de un consultorio desde la consola de la plataforma (token PLATAFORMA).
 *
 * <p>El operador sube la plantilla de Galenum a nombre del consultorio; el lote queda en revisión, marcado como de
 * soporte, y solo el consultorio puede revisarlo y confirmarlo (el operador no ve el contenido clínico: la respuesta
 * trae solo los totales). Queda en la auditoría de la plataforma y se avisa por correo a los administradores.
 */
@RestController
@RequestMapping("/api/v1/plataforma")
public class ImportacionPlataformaController {

    private final ImportacionService importacion;
    private final PlataformaService plataforma;
    private final IdentidadService identidad;
    private final EnvioCorreo correo;
    private final String baseUrl;

    ImportacionPlataformaController(ImportacionService importacion, PlataformaService plataforma, IdentidadService identidad,
                                    EnvioCorreo correo, @Value("${app.web.base-url}") String baseUrl) {
        this.importacion = importacion;
        this.plataforma = plataforma;
        this.identidad = identidad;
        this.correo = correo;
        this.baseUrl = baseUrl;
    }

    @PostMapping(path = "/consultorios/{id}/importaciones/plantilla", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public LoteVista subirPlantilla(@PathVariable UUID id, @RequestPart("archivo") MultipartFile archivo) {
        plataforma.operadorActual();
        ConsultorioPlataforma consultorio = identidad.todosLosConsultorios().stream().filter(c -> c.id().equals(id))
                .findFirst().orElseThrow(() -> ApiProblem.notFound("Consultorio no encontrado"));
        ImportacionService.ArchivoSubido leido = ImportacionController.leer(archivo);
        LoteVista lote = TenantContext.callAs(id, () -> importacion.crearDesdePlantillaPorSoporte(leido));
        plataforma.auditar("CARGAR_HISTORIAL", id, leido.nombre() + " · " + lote.pacientes() + " pacientes · "
                + lote.atenciones() + " atenciones · " + lote.errores() + " con errores");
        avisar(consultorio, lote);
        return lote;
    }

    private void avisar(ConsultorioPlataforma consultorio, LoteVista lote) {
        String texto = """
                Hola:

                El equipo de soporte de Galenum cargó el historial de %s: %d pacientes y %d atenciones quedaron en revisión.

                Nada entra todavía a las historias clínicas. Para terminar, entre a Importar historias, revise los pacientes \
                y pulse «Importar»:

                %s/importar/%s

                Si no pidió esta carga, puede descartar el lote desde la misma pantalla y escribirnos.

                Galenum
                """.formatted(consultorio.nombre(), lote.pacientes(), lote.atenciones(), baseUrl, lote.id());
        for (String para : identidad.correosAdministradores(consultorio.id())) {
            correo.enviar(new Correo(para, "Su historial está listo para revisar en Galenum", texto));
        }
    }
}
