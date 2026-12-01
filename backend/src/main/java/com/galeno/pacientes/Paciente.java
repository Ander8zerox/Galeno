package com.galeno.pacientes;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.TenantId;
import org.hibernate.annotations.UuidGenerator;

import com.galeno.pacientes.DatosPersona.Cambio;

@Entity
@Table(name = "pacientes")
public class Paciente {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @TenantId
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "tipo_documento", nullable = false, length = 5)
    private String tipoDocumento;

    @Column(name = "numero_documento", nullable = false, length = 30)
    private String numeroDocumento;

    @Column(nullable = false, length = 120)
    private String nombres;

    @Column(nullable = false, length = 120)
    private String apellidos;

    @Column(name = "fecha_nacimiento", nullable = false)
    private LocalDate fechaNacimiento;

    @Column(nullable = false, length = 1)
    private String sexo;

    @Column(length = 30)
    private String telefono;

    @Column(length = 190)
    private String email;

    /** Del domicilio (Res. 1995 de 1999: datos de identificación). La usa también la factura electrónica. */
    @Column(length = 256)
    private String direccion;

    @Column(length = 2000)
    private String alergias;

    @Column(length = 4000)
    private String antecedentes;

    @Column(name = "creado_en", nullable = false)
    private Instant creadoEn;

    @Column(name = "actualizado_en", nullable = false)
    private Instant actualizadoEn;

    /** Creado por una importación sin nombre (el RIPS no lo trae): hay que completar sus datos. */
    @Column(name = "datos_incompletos", nullable = false)
    private boolean datosIncompletos;

    @Column(name = "lote_importacion_id")
    private UUID loteImportacionId;

    /** Pidió no recibir correos sobre sus citas. */
    @Column(name = "sin_correos_citas", nullable = false)
    private boolean sinCorreosCitas;

    /** Quien responde por el paciente si es menor de edad: padre, madre, acudiente o tutor. */
    @Column(name = "responsable_nombre", length = 200)
    private String responsableNombre;

    @Column(name = "responsable_parentesco", length = 40)
    private String responsableParentesco;

    @Column(name = "responsable_tipo_documento", length = 2)
    private String responsableTipoDocumento;

    @Column(name = "responsable_numero_documento", length = 30)
    private String responsableNumeroDocumento;

    @Column(name = "responsable_telefono", length = 30)
    private String responsableTelefono;

    /** Respuesta a "¿tiene alergias?". null: no se ha preguntado. */
    public enum EstadoAlergias { NIEGA, SI }

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(name = "alergias_estado", length = 10)
    private EstadoAlergias alergiasEstado;

    void responderAlergias(EstadoAlergias estado) {
        this.alergiasEstado = estado;
        this.actualizadoEn = Instant.now();
    }

    public EstadoAlergias getAlergiasEstado() {
        return alergiasEstado;
    }

    /** Atención prioritaria (la agenda lo avisa en la cita). Gestante solo aplica a sexo F. */
    @Column(nullable = false)
    private boolean gestante;

    @Column(nullable = false)
    private boolean discapacidad;

    /** Evidencia de la autorización de tratamiento de datos (Ley 1581 de 2012): cuándo, quién la registró y cómo. */
    @Column(name = "autorizacion_datos_en")
    private Instant autorizacionDatosEn;

    @Column(name = "autorizacion_datos_por")
    private UUID autorizacionDatosPor;

    @Column(name = "autorizacion_datos_medio", length = 10)
    private String autorizacionDatosMedio;

    /** Versión del texto de autorización que se le mostró o leyó al paciente. */
    @Column(name = "autorizacion_datos_texto", length = 10)
    private String autorizacionDatosTexto;

    protected Paciente() {
    }

    void actualizarPrioridad(boolean gestante, boolean discapacidad) {
        this.gestante = gestante && "F".equals(sexo);
        this.discapacidad = discapacidad;
    }

    /** Solo la primera vez: la evidencia de una autorización no se reescribe. */
    void registrarAutorizacionDatos(UUID por, String medio, String versionTexto) {
        if (autorizacionDatosEn != null) {
            return;
        }
        this.autorizacionDatosEn = Instant.now();
        this.autorizacionDatosPor = por;
        this.autorizacionDatosMedio = medio;
        this.autorizacionDatosTexto = versionTexto;
    }

    public boolean isGestante() {
        return gestante;
    }

    public boolean isDiscapacidad() {
        return discapacidad;
    }

    public Instant getAutorizacionDatosEn() {
        return autorizacionDatosEn;
    }

    public UUID getAutorizacionDatosPor() {
        return autorizacionDatosPor;
    }

    public String getAutorizacionDatosMedio() {
        return autorizacionDatosMedio;
    }

    public String getAutorizacionDatosTexto() {
        return autorizacionDatosTexto;
    }

    public Paciente(String tipoDocumento, String numeroDocumento) {
        this.tipoDocumento = tipoDocumento;
        this.numeroDocumento = numeroDocumento;
        this.creadoEn = Instant.now();
    }

    /** Paciente creado desde una importación: se identifica por documento hasta que alguien complete el nombre. */
    static Paciente importado(String tipoDocumento, String numeroDocumento, LocalDate fechaNacimiento, String sexo,
                              UUID loteImportacionId) {
        Paciente p = new Paciente(tipoDocumento, numeroDocumento);
        p.nombres = "Paciente";
        p.apellidos = tipoDocumento + " " + numeroDocumento;
        p.fechaNacimiento = fechaNacimiento;
        p.sexo = sexo;
        p.datosIncompletos = true;
        p.loteImportacionId = loteImportacionId;
        p.actualizadoEn = p.creadoEn;
        return p;
    }

    /** Paciente nuevo que llega en un listado de otro sistema (con nombre, a diferencia del RIPS). */
    static Paciente desdeListado(String tipoDocumento, String numeroDocumento, DatosPersona d, UUID loteImportacionId) {
        Paciente p = new Paciente(tipoDocumento, numeroDocumento);
        p.nombres = d.nombres();
        p.apellidos = d.apellidos();
        p.fechaNacimiento = d.fechaNacimiento();
        p.sexo = d.sexo();
        p.telefono = d.telefono();
        p.email = d.email();
        p.loteImportacionId = loteImportacionId;
        p.actualizadoEn = p.creadoEn;
        return p;
    }

    /**
     * Qué cambiaría un listado de otro sistema. Si el paciente tiene datos incompletos (vino del RIPS sin nombre),
     * el listado pone el nombre; si no, solo llena teléfono y correo vacíos. Nunca reemplaza lo que alguien ya
     * registró en Galenum: las diferencias se muestran en la revisión, no se aplican.
     */
    List<Cambio> cambiosDesde(DatosPersona d) {
        List<Cambio> cambios = new ArrayList<>();
        if (datosIncompletos && d.nombres() != null && d.apellidos() != null) {
            cambios.add(new Cambio("nombres", nombres, d.nombres()));
            cambios.add(new Cambio("apellidos", apellidos, d.apellidos()));
            cambios.add(new Cambio("datosIncompletos", "true", "false"));
        }
        if (telefono == null && d.telefono() != null) {
            cambios.add(new Cambio("telefono", null, d.telefono()));
        }
        if (email == null && d.email() != null) {
            cambios.add(new Cambio("email", null, d.email()));
        }
        return cambios;
    }

    /** Diferencias con Galenum que el listado no va a aplicar (para avisar en la revisión). */
    List<String> diferenciasCon(DatosPersona d) {
        List<String> diferencias = new ArrayList<>();
        if (!datosIncompletos && d.nombres() != null && d.apellidos() != null
                && !(d.nombres() + " " + d.apellidos()).equalsIgnoreCase(nombres + " " + apellidos)) {
            diferencias.add("El nombre en el listado es «" + d.nombres() + " " + d.apellidos() + "»; se conserva «"
                    + nombres + " " + apellidos + "»");
        }
        if (d.fechaNacimiento() != null && !d.fechaNacimiento().equals(fechaNacimiento)) {
            diferencias.add("La fecha de nacimiento en el listado es " + d.fechaNacimiento() + "; se conserva " + fechaNacimiento);
        }
        if (d.sexo() != null && !d.sexo().equals(sexo)) {
            diferencias.add("El sexo en el listado es " + d.sexo() + "; se conserva " + sexo);
        }
        if (telefono != null && d.telefono() != null && !d.telefono().equals(telefono)) {
            diferencias.add("El teléfono en el listado es " + d.telefono() + "; se conserva " + telefono);
        }
        if (email != null && d.email() != null && !d.email().equalsIgnoreCase(email)) {
            diferencias.add("El correo en el listado es " + d.email() + "; se conserva " + email);
        }
        return diferencias;
    }

    /**
     * Qué llenaría la plantilla de importación en alergias, antecedentes y responsable: solo los campos vacíos, como el
     * listado con el teléfono y el correo. Unas alergias escritas como «niega» quedan como respuesta, sin texto.
     */
    List<Cambio> cambiosDesde(ExtrasPersona e) {
        List<Cambio> cambios = new ArrayList<>();
        if (alergiasEstado == null && alergias == null && e.alergias() != null) {
            if (ExtrasPersona.niegaAlergias(e.alergias())) {
                cambios.add(new Cambio("alergiasEstado", null, EstadoAlergias.NIEGA.name()));
            } else {
                cambios.add(new Cambio("alergiasEstado", null, EstadoAlergias.SI.name()));
                cambios.add(new Cambio("alergias", null, e.alergias()));
            }
        }
        if (antecedentes == null && e.antecedentes() != null) {
            cambios.add(new Cambio("antecedentes", null, e.antecedentes()));
        }
        if (responsableNombre == null && e.responsableNombre() != null) {
            cambios.add(new Cambio("responsableNombre", null, e.responsableNombre()));
            if (responsableParentesco == null && e.responsableParentesco() != null) {
                cambios.add(new Cambio("responsableParentesco", null, e.responsableParentesco()));
            }
            if (responsableTelefono == null && e.responsableTelefono() != null) {
                cambios.add(new Cambio("responsableTelefono", null, e.responsableTelefono()));
            }
        }
        return cambios;
    }

    void aplicar(List<Cambio> cambios) {
        cambios.forEach(c -> poner(c.campo(), c.despues()));
        this.actualizadoEn = Instant.now();
    }

    /** Deshace los cambios de una importación, salvo en los campos que alguien editó después. */
    void revertir(List<Cambio> cambios) {
        for (Cambio c : cambios) {
            if (Objects.equals(valor(c.campo()), c.despues())) {
                poner(c.campo(), c.antes());
            }
        }
        this.actualizadoEn = Instant.now();
    }

    private String valor(String campo) {
        return switch (campo) {
            case "nombres" -> nombres;
            case "apellidos" -> apellidos;
            case "telefono" -> telefono;
            case "email" -> email;
            case "datosIncompletos" -> String.valueOf(datosIncompletos);
            case "alergias" -> alergias;
            case "alergiasEstado" -> alergiasEstado == null ? null : alergiasEstado.name();
            case "antecedentes" -> antecedentes;
            case "responsableNombre" -> responsableNombre;
            case "responsableParentesco" -> responsableParentesco;
            case "responsableTelefono" -> responsableTelefono;
            default -> throw new IllegalArgumentException(campo);
        };
    }

    private void poner(String campo, String valor) {
        switch (campo) {
            case "nombres" -> nombres = valor;
            case "apellidos" -> apellidos = valor;
            case "telefono" -> telefono = valor;
            case "email" -> email = valor;
            case "datosIncompletos" -> datosIncompletos = Boolean.parseBoolean(valor);
            case "alergias" -> alergias = valor;
            case "alergiasEstado" -> alergiasEstado = valor == null ? null : EstadoAlergias.valueOf(valor);
            case "antecedentes" -> antecedentes = valor;
            case "responsableNombre" -> responsableNombre = valor;
            case "responsableParentesco" -> responsableParentesco = valor;
            case "responsableTelefono" -> responsableTelefono = valor;
            default -> throw new IllegalArgumentException(campo);
        }
    }

    void actualizarDemograficos(String nombres, String apellidos, LocalDate fechaNacimiento, String sexo,
                                String telefono, String email) {
        this.nombres = nombres;
        this.apellidos = apellidos;
        this.fechaNacimiento = fechaNacimiento;
        this.sexo = sexo;
        this.telefono = telefono;
        this.email = email;
        this.datosIncompletos = false;
        this.actualizadoEn = Instant.now();
    }

    void actualizarResponsable(String nombre, String parentesco, String tipoDocumento, String numeroDocumento, String telefono) {
        this.responsableNombre = nombre;
        this.responsableParentesco = parentesco;
        this.responsableTipoDocumento = tipoDocumento;
        this.responsableNumeroDocumento = numeroDocumento;
        this.responsableTelefono = telefono;
        this.actualizadoEn = Instant.now();
    }

    public String getResponsableNombre() {
        return responsableNombre;
    }

    public String getResponsableParentesco() {
        return responsableParentesco;
    }

    public String getResponsableTipoDocumento() {
        return responsableTipoDocumento;
    }

    public String getResponsableNumeroDocumento() {
        return responsableNumeroDocumento;
    }

    public String getResponsableTelefono() {
        return responsableTelefono;
    }

    void preferirSinCorreosCitas(boolean sinCorreos) {
        this.sinCorreosCitas = sinCorreos;
        this.actualizadoEn = Instant.now();
    }

    public boolean isSinCorreosCitas() {
        return sinCorreosCitas;
    }

    /** Solo personal con permiso HISTORIA_VER (médicos). */
    void actualizarClinicos(String alergias, String antecedentes) {
        this.alergias = alergias;
        this.antecedentes = antecedentes;
        this.actualizadoEn = Instant.now();
    }

    public int edad() {
        return Period.between(fechaNacimiento, LocalDate.now()).getYears();
    }

    /**
     * Contexto clínico para la IA sin datos que identifiquen al paciente (nombre, documento,
     * contacto): se envía solo lo necesario para el razonamiento clínico.
     */
    /** Para la IA: sin nombre ni documento. {@code clinico} trae alergias y antecedentes (PacienteService#resumenClinico). */
    public String resumenAnonimizado(AntecedentesService.ResumenClinico clinico) {
        return """
                Paciente: %d años, sexo %s.
                Alergias conocidas: %s
                Antecedentes: %s""".formatted(edad(), sexo, valueOrNone(clinico.alergias()),
                valueOrNone(clinico.antecedentes()));
    }

    private static String valueOrNone(String value) {
        return value == null || value.isBlank() ? "no registradas" : value.strip();
    }

    public UUID getId() {
        return id;
    }

    public String getTipoDocumento() {
        return tipoDocumento;
    }

    public String getNumeroDocumento() {
        return numeroDocumento;
    }

    public String getNombres() {
        return nombres;
    }

    public String getApellidos() {
        return apellidos;
    }

    public LocalDate getFechaNacimiento() {
        return fechaNacimiento;
    }

    public String getSexo() {
        return sexo;
    }

    public String getTelefono() {
        return telefono;
    }

    public String getEmail() {
        return email;
    }

    public String getDireccion() {
        return direccion;
    }

    void actualizarDireccion(String direccion) {
        this.direccion = direccion;
        this.actualizadoEn = Instant.now();
    }

    /**
     * Llena la dirección, el teléfono y el correo que estén vacíos; nunca reemplaza uno existente.
     *
     * @return los campos que llenó
     */
    java.util.List<String> completarContacto(String direccion, String telefono, String email) {
        java.util.List<String> llenos = new java.util.ArrayList<>();
        if (this.direccion == null && direccion != null) {
            this.direccion = direccion;
            llenos.add("dirección");
        }
        if (this.telefono == null && telefono != null) {
            this.telefono = telefono;
            llenos.add("teléfono");
        }
        if (this.email == null && email != null) {
            this.email = email;
            llenos.add("correo");
        }
        if (!llenos.isEmpty()) {
            this.actualizadoEn = Instant.now();
        }
        return llenos;
    }

    public String getAlergias() {
        return alergias;
    }

    public boolean isDatosIncompletos() {
        return datosIncompletos;
    }

    public UUID getLoteImportacionId() {
        return loteImportacionId;
    }

    public String getAntecedentes() {
        return antecedentes;
    }
}
