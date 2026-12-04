import { useEffect, useMemo, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate, useParams } from "react-router-dom";
import { textoAlergias, useClinicos } from "../features/pacientes/AntecedentesPaciente";
import { errorNombre } from "../features/pacientes/PacienteForm";
import { api, ApiError, expectOk, unwrap, type Schemas } from "../api/client";

/** Nombre legible de un campo que rechazó la API: los signos vitales con su etiqueta; el resto, "fechaInicio" → "fecha inicio". */
const CAMPOS: Record<string, string> = {
  taSistolica: "TA sistólica", taDiastolica: "TA diastólica", frecuenciaCardiaca: "Frecuencia cardiaca",
  frecuenciaRespiratoria: "Frecuencia respiratoria", temperatura: "Temperatura", saturacionO2: "Saturación O₂",
  pesoKg: "Peso", tallaCm: "Talla",
};
const nombreCampo = (campo: string) => {
  const ultimo = campo.split(".").pop()!.replace(/\[\d+\]/g, "");
  return CAMPOS[ultimo] ?? ultimo.replace(/([a-z])([A-Z0-9])/g, "$1 $2").toLowerCase().replace(/^./, (c) => c.toUpperCase());
};
import { useAuth } from "../auth/AuthContext";
import { ApoyoDiagnostico } from "../features/apoyo/ApoyoDiagnostico";
import { RedactorFormula } from "../features/formulacion/RedactorFormula";
import { DiagnosticosEditor, TIPO_DX, type DiagnosticoForm } from "../features/historia/DiagnosticosEditor";
import { AnularDocumento, BotonArchivo, BotonDescargar, MarcaAnulado, SubirDocumento, TIPO_DOCUMENTO, tamano } from "../features/historia/Documentos";
import { fechaHoraCorta } from "../features/agenda/tiempo";
import { FormatosAtencion, type Diligenciado } from "../features/formatos/FormatosAtencion";
import { FormatoLectura } from "../features/formatos/FormatoLectura";
import { textoFormatos, type Definicion, type Respuestas } from "../features/formatos/motor";
import { CobroAtencion } from "../features/rips/CobroAtencion";
import { FacturaAtencion } from "../features/rips/FacturaAtencion";
import { ProcedimientosEditor, ProcedimientosLectura, type ProcedimientoForm } from "../features/rips/ProcedimientosEditor";
import { useModuloActivo } from "../features/rips/modulos";
import { PlanEnAtencion, usePlanDelPaciente } from "../features/tratamiento/PlanEnAtencion";
import { DatosEncuentro, EncuentroLectura, encuentroDe } from "../features/historia/DatosEncuentro";
import { FactoresEditor, OrdenesEditor, OrdenesFactoresLectura, factoresDe, ordenesDe, sugerirFactores } from "../features/historia/OrdenesFactores";
import { Plegable, usePlegarGenerales } from "../features/historia/Plegables";

type Atencion = Schemas["AtencionVista"];

const TEXTOS = [
  ["motivoConsulta", "Motivo de consulta *"],
  ["enfermedadActual", "Enfermedad actual"],
  ["antecedentes", "Antecedentes"],
  ["revisionSistemas", "Revisión por sistemas"],
] as const;
const SIGNOS = [
  ["taSistolica", "TA sistólica (mmHg)"],
  ["taDiastolica", "TA diastólica (mmHg)"],
  ["frecuenciaCardiaca", "FC (lpm)"],
  ["frecuenciaRespiratoria", "FR (rpm)"],
  ["temperatura", "Temperatura (°C)"],
  ["saturacionO2", "SatO₂ (%)"],
  ["pesoKg", "Peso (kg)"],
  ["tallaCm", "Talla (cm)"],
] as const;
const FINALES = [
  ["examenFisico", "Examen físico"],
  ["analisis", "Análisis"],
  ["plan", "Plan"],
] as const;

type Campo = (typeof TEXTOS)[number][0] | (typeof SIGNOS)[number][0] | (typeof FINALES)[number][0];
type Form = Record<Campo, string>;

function aForm(a: Atencion): Form {
  const f = {} as Form;
  for (const [k] of [...TEXTOS, ...SIGNOS, ...FINALES]) {
    const v = a[k];
    f[k] = v === null || v === undefined ? "" : String(v);
  }
  return f;
}

const procedimientosDe = (a: Atencion): ProcedimientoForm[] => (a.procedimientos ?? []).map((p) => ({
  codigoCups: p.codigoCups!, descripcion: p.descripcion, cantidad: p.cantidad ?? 1,
  valorUnitario: p.valorUnitario ?? undefined, diente: p.diente ?? undefined, superficies: p.superficies ?? undefined,
  resultado: p.resultado ?? undefined, itemPlanId: p.itemPlanId ?? undefined,
}));

const respuestasDe = (formatos?: Diligenciado[]) =>
  Object.fromEntries((formatos ?? []).map((f) => [f.id!, (f.respuestas ?? {}) as Respuestas])) as Record<string, Respuestas>;

const num = (v: string) => (v.trim() === "" ? undefined : Number(v.replace(",", ".")));
const txt = (v: string) => (v.trim() === "" ? undefined : v);

export function AtencionPage() {
  const { pacienteId, atencionId } = useParams<{ pacienteId: string; atencionId: string }>();
  const alergias = useClinicos(pacienteId!);
  const atencion = useQuery({
    queryKey: ["atencion", atencionId],
    queryFn: async () => unwrap(await api.GET("/api/v1/historia/atenciones/{id}", { params: { path: { id: atencionId! } } })),
  });
  const paciente = useQuery({
    queryKey: ["paciente", pacienteId],
    queryFn: async () => unwrap(await api.GET("/api/v1/pacientes/{id}", { params: { path: { id: pacienteId! } } })),
  });

  // El editor toma los datos una sola vez al abrir: espera la versión del servidor y no la copia en memoria de una
  // visita anterior (si no, al volver a entrar mostraba lo que había antes de guardar el borrador)
  if (atencion.isLoading || (!atencion.isFetchedAfterMount && atencion.isFetching)) return <p className="muted">Cargando…</p>;
  if (atencion.error || !atencion.data) return <p className="alert alert-error">{atencion.error?.message ?? "Atención no encontrada"}</p>;
  const a = atencion.data;
  const p = paciente.data;

  return (
    <section className="stack">
      <Link to={`/pacientes/${pacienteId}`} className="back">← {p ? `${p.nombres} ${p.apellidos}` : "Paciente"}</Link>
      {p && (
        <div className="card row between">
          <span><strong>{p.nombres} {p.apellidos}</strong> · {p.tipoDocumento} {p.numeroDocumento} · {p.edad} años</span>
          {alergias.data && <span className={`badge ${textoAlergias(alergias.data).alerta ? "badge-danger" : ""}`}>{textoAlergias(alergias.data).texto}</span>}
        </div>
      )}
      {a.estado === "BORRADOR" && a.propia
        ? <EditorAtencion atencion={a} paciente={p} />
        : <LecturaAtencion atencion={a} />}
    </section>
  );
}

function EditorAtencion({ atencion, paciente }: { atencion: Atencion; paciente?: { sexo?: string; edad?: number } }) {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const [form, setForm] = useState<Form>(() => aForm(atencion));
  const plegar = usePlegarGenerales();
  const [dx, setDx] = useState<DiagnosticoForm[]>(() => (atencion.diagnosticos ?? []).map((d) => ({ ...d }) as DiagnosticoForm));
  const [version, setVersion] = useState(atencion.version ?? 0);
  const [confirmando, setConfirmando] = useState(false);
  const [panel, setPanel] = useState<"ia" | "formula" | "documentos" | null>(null);
  const [guardadoEn, setGuardadoEn] = useState<Date | null>(null);
  const [formatos, setFormatos] = useState<Diligenciado[]>(() => atencion.formatos ?? []);
  const [respuestas, setRespuestas] = useState(() => respuestasDe(atencion.formatos));
  // Con el módulo de RIPS: lo que se hizo, con su CUPS. Sin él, no se muestra ni se envía (el servidor no lo toca)
  const rips = useModuloActivo("RIPS");
  const [procedimientos, setProcedimientos] = useState<ProcedimientoForm[]>(() => procedimientosDe(atencion));
  // Los procedimientos realizados se muestran con el módulo de RIPS o con el plan de tratamiento
  const planTratamiento = usePlanDelPaciente(atencion.pacienteId!);
  const conProcedimientos = rips || planTratamiento.disponible;
  const [acompanante, setAcompanante] = useState(() => acompananteDe(atencion));
  const [encuentro, setEncuentro] = useState(() => encuentroDe(atencion));
  const [ordenes, setOrdenes] = useState(() => ordenesDe(atencion));
  const [factores, setFactores] = useState(() => factoresDe(atencion));
  const clinicosPaciente = useClinicos(atencion.pacienteId!);
  const iaDisponible = !!useAuth().me?.iaDisponible;
  const menor = (paciente?.edad ?? 99) < 18;

  const original = useMemo(() => JSON.stringify({ f: aForm(atencion), d: atencion.diagnosticos ?? [], p: procedimientosDe(atencion), c: acompananteDe(atencion), e: encuentroDe(atencion), o: ordenesDe(atencion), r: factoresDe(atencion) }), [atencion]);
  const [base, setBase] = useState(original);
  // Lo último guardado de cada formato (agregar o quitar uno no deja la atención "sin guardar")
  const [baseRespuestas, setBaseRespuestas] = useState(() => respuestasDe(atencion.formatos));
  const sucio = JSON.stringify({ f: form, d: dx, p: procedimientos, c: acompanante, e: encuentro, o: ordenes, r: factores }) !== base || JSON.stringify(respuestas) !== JSON.stringify(baseRespuestas);

  useEffect(() => {
    if (!sucio) return;
    const aviso = (e: BeforeUnloadEvent) => e.preventDefault();
    window.addEventListener("beforeunload", aviso);
    return () => window.removeEventListener("beforeunload", aviso);
  }, [sucio]);

  const guardar = useMutation({
    mutationFn: async () =>
      unwrap(await api.PUT("/api/v1/historia/atenciones/{id}", {
        params: { path: { id: atencion.id! } },
        body: {
          version,
          motivoConsulta: txt(form.motivoConsulta), enfermedadActual: txt(form.enfermedadActual),
          antecedentes: txt(form.antecedentes), revisionSistemas: txt(form.revisionSistemas),
          taSistolica: num(form.taSistolica), taDiastolica: num(form.taDiastolica),
          frecuenciaCardiaca: num(form.frecuenciaCardiaca), frecuenciaRespiratoria: num(form.frecuenciaRespiratoria),
          temperatura: num(form.temperatura), saturacionO2: num(form.saturacionO2),
          pesoKg: num(form.pesoKg), tallaCm: num(form.tallaCm),
          examenFisico: txt(form.examenFisico), analisis: txt(form.analisis), plan: txt(form.plan),
          diagnosticos: dx,
          formatos: formatos.map((f) => ({ id: f.id!, respuestas: respuestas[f.id!] ?? {} })),
          procedimientos: conProcedimientos ? procedimientos.map(({ descripcion: _d, ...p }) => p) : undefined,
          acompananteNombre: acompanante.nombre, acompananteParentesco: acompanante.parentesco,
          acompananteTipoDocumento: acompanante.numeroDocumento.trim() ? acompanante.tipoDocumento : "",
          acompananteNumeroDocumento: acompanante.numeroDocumento,
          // Vacío borra (vuelve a la del prestador); se envían siempre, como el acompañante
          modalidadAtencion: encuentro.modalidadAtencion, grupoServicios: encuentro.grupoServicios,
          causaExterna: encuentro.causaExterna, entorno: encuentro.entorno,
          ordenes, factoresRiesgo: factores,
        },
      })),
    onSuccess: (a) => {
      queryClient.setQueryData(["atencion", atencion.id], a);
      setVersion(a.version ?? version);
      setBase(JSON.stringify({ f: form, d: dx, p: procedimientos, c: acompanante, e: encuentro, o: ordenes, r: factores }));
      setBaseRespuestas(respuestas);
      setGuardadoEn(new Date());
    },
  });

  const firmar = useMutation({
    mutationFn: async () => {
      if (sucio) await guardar.mutateAsync();
      return unwrap(await api.POST("/api/v1/historia/atenciones/{id}/firma", { params: { path: { id: atencion.id! } } }));
    },
    onSuccess: (a) => {
      queryClient.setQueryData(["atencion", atencion.id], a);
      queryClient.invalidateQueries({ queryKey: ["historia"] });
      queryClient.invalidateQueries({ queryKey: ["citas"] });
      queryClient.invalidateQueries({ queryKey: ["planes-tratamiento", atencion.pacienteId] });
    },
  });

  const eliminar = useMutation({
    mutationFn: async () => expectOk(await api.DELETE("/api/v1/historia/atenciones/{id}", { params: { path: { id: atencion.id! } } })),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["historia"] });
      navigate(`/pacientes/${atencion.pacienteId}`);
    },
  });

  const set = (k: Campo) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value });
  const imc = (() => {
    const peso = num(form.pesoKg), talla = num(form.tallaCm);
    return peso && talla ? (peso / (talla / 100) ** 2).toFixed(1) : null;
  })();
  const principal = dx.find((d) => d.principal);
  const signosTexto = [
    form.taSistolica && form.taDiastolica && `TA ${form.taSistolica}/${form.taDiastolica}`,
    form.frecuenciaCardiaca && `FC ${form.frecuenciaCardiaca}`, form.frecuenciaRespiratoria && `FR ${form.frecuenciaRespiratoria}`,
    form.temperatura && `T ${form.temperatura} °C`, form.saturacionO2 && `SatO2 ${form.saturacionO2}%`,
  ].filter(Boolean).join(", ");
  const error = guardar.error ?? firmar.error ?? eliminar.error;

  /** Tras agregar o quitar un formato: se conserva lo que aún no se ha guardado en los demás. */
  const cambioFormatos = (a: Atencion) => {
    const nuevos = a.formatos ?? [];
    const conservar = <T,>(r: Record<string, T>, servidor: Record<string, T>) =>
      Object.fromEntries(nuevos.map((f) => [f.id!, f.id! in r ? r[f.id!] : servidor[f.id!]])) as Record<string, T>;
    const delServidor = respuestasDe(nuevos);
    setFormatos(nuevos);
    setRespuestas((r) => conservar(r, delServidor));
    setBaseRespuestas((r) => conservar(r, delServidor));
    setVersion(a.version ?? version);
  };
  const textoDeFormatos = textoFormatos(formatos.map((f) => ({ nombre: f.nombre, definicion: f.definicion as unknown as Definicion, respuestas: respuestas[f.id!] ?? {} })));

  return (
    <div className="stack">
      <div className="row between">
        <h1>Atención <span className="badge badge-warn">Borrador</span></h1>
        <span className="muted small">{guardadoEn ? `Guardado a las ${guardadoEn.toLocaleTimeString("es-CO", { hour: "2-digit", minute: "2-digit" })}` : sucio ? "Cambios sin guardar" : ""}</span>
      </div>

      <div className="card stack">
        {TEXTOS.filter(([k]) => k !== "revisionSistemas").map(([k, label]) => (
          <label key={k}>{label}
            {k === "motivoConsulta" ? <input value={form[k]} onChange={set(k)} /> : <textarea rows={k === "enfermedadActual" ? 4 : 2} value={form[k]} onChange={set(k)} />}
          </label>
        ))}
        <Plegable titulo="Revisión por sistemas" plegado={plegar.plegado} conDatos={!!form.revisionSistemas.trim()}>
          {plegar.plegado
            ? <textarea aria-label="Revisión por sistemas" rows={2} value={form.revisionSistemas} onChange={set("revisionSistemas")} />
            : <label>Revisión por sistemas<textarea rows={2} value={form.revisionSistemas} onChange={set("revisionSistemas")} /></label>}
        </Plegable>
      </div>

      <div className="card stack">
        <Plegable titulo="Signos vitales" plegado={plegar.plegado} conDatos={SIGNOS.some(([k]) => !!form[k].trim())}
          encabezado={<h3>Signos vitales {imc && <span className="muted small">· IMC {imc}</span>}</h3>}>
          <div className="signos">
            {SIGNOS.map(([k, label]) => (
              <label key={k}>{label}<input inputMode="decimal" value={form[k]} onChange={set(k)} /></label>
            ))}
          </div>
        </Plegable>
        <p className="small muted">
          {plegar.plegado
            ? "Signos vitales, revisión por sistemas y examen físico se muestran plegados para usted. "
            : "¿No usa signos vitales, revisión por sistemas ni examen físico (por ejemplo, en odontología)? "}
          <button type="button" className="btn-link" disabled={plegar.cambiando} onClick={() => plegar.cambiar(!plegar.plegado)}>
            {plegar.plegado ? "Mostrarlos siempre abiertos" : "Plegarlos en mis atenciones"}
          </button>
        </p>
      </div>

      <DatosEncuentro valor={encuentro} onChange={setEncuentro} rips={rips} />

      {menor && (
        <div className="card form-grid">
          <h3 className="wide">Acompañante <span className="req">*</span></h3>
          <p className="small muted wide">
            El paciente es menor de edad ({paciente?.edad} años): registre quién lo acompaña (nombre, documento y
            parentesco). Sin esto no se puede firmar.
          </p>
          <label>Nombre<input value={acompanante.nombre} maxLength={200}
            onChange={(e) => setAcompanante({ ...acompanante, nombre: e.target.value })} />
            {errorNombre(acompanante.nombre) && <small className="field-error">{errorNombre(acompanante.nombre)}</small>}</label>
          <label>Parentesco<input value={acompanante.parentesco} maxLength={40} list="parentescos-acompanante"
            onChange={(e) => setAcompanante({ ...acompanante, parentesco: e.target.value })} />
            <datalist id="parentescos-acompanante">
              {["Madre", "Padre", "Abuela", "Abuelo", "Tía", "Tío", "Hermana", "Hermano", "Tutor legal", "Acudiente"]
                .map((p) => <option key={p} value={p} />)}
            </datalist>
          </label>
          <label>Tipo de documento
            <select value={acompanante.tipoDocumento} onChange={(e) => setAcompanante({ ...acompanante, tipoDocumento: e.target.value })}>
              {["CC", "CE", "PA", "PT", "TI", "DE", "PE", "SC", "CD"].map((t) => <option key={t} value={t}>{t}</option>)}
            </select>
          </label>
          <label>Número de documento<input value={acompanante.numeroDocumento} maxLength={30}
            onChange={(e) => setAcompanante({ ...acompanante, numeroDocumento: e.target.value })} /></label>
        </div>
      )}

      <FormatosAtencion atencionId={atencion.id!} pacienteId={atencion.pacienteId!} formatos={formatos} respuestas={respuestas}
        onRespuestas={(id, r) => setRespuestas({ ...respuestas, [id]: r })} onCambio={cambioFormatos} />

      <div className="card stack">
        <Plegable titulo="Examen físico" plegado={plegar.plegado} conDatos={!!form.examenFisico.trim()}>
          {plegar.plegado
            ? <textarea aria-label="Examen físico" rows={4} value={form.examenFisico} onChange={set("examenFisico")} />
            : <label>Examen físico<textarea rows={4} value={form.examenFisico} onChange={set("examenFisico")} /></label>}
        </Plegable>
        <h3>Diagnósticos</h3>
        <DiagnosticosEditor value={dx} onChange={setDx} paciente={paciente} />
        {conProcedimientos && (
          <>
            <h3>Procedimientos realizados</h3>
            {planTratamiento.aceptado && (
              <PlanEnAtencion plan={planTratamiento.aceptado} procedimientos={procedimientos}
                onAgregar={(p) => setProcedimientos([...procedimientos, p])} />
            )}
            <ProcedimientosEditor value={procedimientos} onChange={setProcedimientos} atencionId={atencion.id!} />
          </>
        )}
        <label>Análisis<textarea rows={3} value={form.analisis} onChange={set("analisis")} /></label>
        <label>Plan<textarea rows={3} value={form.plan} onChange={set("plan")} /></label>
        <IncapacidadAtencion atencionId={atencion.id!} formatos={formatos} rips={rips} onCambio={cambioFormatos} />
      </div>

      <OrdenesEditor value={ordenes} onChange={setOrdenes} atencionId={atencion.id!} />
      <FactoresEditor value={factores} onChange={setFactores} sugeridos={sugerirFactores(clinicosPaciente.data, form)} />

      {rips && <CobroAtencion atencionId={atencion.id!} editable />}

      {error && (
        <div className="alert alert-error">
          {error.message}
          {error instanceof ApiError && Object.keys(error.errores).length > 0 && (
            <ul>{Object.entries(error.errores).map(([campo, msg]) => <li key={campo}>{nombreCampo(campo)}: {msg}</li>)}</ul>
          )}
        </div>
      )}
      <div className="card row between acciones-atencion">
        <div className="row">
          <button className="btn btn-secondary" disabled={!sucio || guardar.isPending} onClick={() => guardar.mutate()}>Guardar borrador</button>
          {!confirmando
            ? <button className="btn" onClick={() => setConfirmando(true)}>Firmar atención</button>
            : (
              <span className="row confirmar">
                <span>Al firmar ya no podrá editarla (solo agregar notas aclaratorias).</span>
                <button className="btn" disabled={firmar.isPending} onClick={() => firmar.mutate()}>{firmar.isPending ? "Firmando…" : "Sí, firmar"}</button>
                <button className="btn-link" onClick={() => setConfirmando(false)}>Cancelar</button>
              </span>
            )}
        </div>
        <button className="btn-link danger" disabled={eliminar.isPending} onClick={() => eliminar.mutate()}>Eliminar borrador</button>
      </div>

      <nav className="tabs">
        {iaDisponible && <button className={panel === "ia" ? "active" : ""} onClick={() => setPanel(panel === "ia" ? null : "ia")}>Apoyo diagnóstico con IA</button>}
        <button className={panel === "formula" ? "active" : ""} onClick={() => setPanel(panel === "formula" ? null : "formula")}>Fórmula</button>
        <button className={panel === "documentos" ? "active" : ""} onClick={() => setPanel(panel === "documentos" ? null : "documentos")}>Documentos ({atencion.documentos?.filter((d) => !d.motivoAnulacion).length ?? 0})</button>
      </nav>
      {panel === "ia" && (
        <ApoyoDiagnostico
          pacienteId={atencion.pacienteId!}
          inicial={{ motivoConsulta: form.motivoConsulta, enfermedadActual: form.enfermedadActual, signosVitales: signosTexto, examenFisico: form.examenFisico, formatos: textoDeFormatos }}
          onUsarDiagnostico={(d) => {
            // La IA puede escribir "J02.9"; el catálogo y RIPS usan "J029"
            const codigo = (d.codigoCie10 ?? "").toUpperCase().replace(/[.\s]/g, "");
            if (!codigo || dx.some((x) => x.codigoCie10 === codigo)) return;
            setDx([...dx, { codigoCie10: codigo, descripcion: d.descripcion ?? "", principal: dx.length === 0, tipo: "IMPRESION_DIAGNOSTICA" }]);
          }}
        />
      )}
      {panel === "formula" && (
        <RedactorFormula pacienteId={atencion.pacienteId!} atencionId={atencion.id}
          diagnosticoInicial={principal ? `${principal.codigoCie10} ${principal.descripcion}` : undefined}
          onFirmada={() => queryClient.invalidateQueries({ queryKey: ["formulas", atencion.pacienteId] })} />
      )}
      {panel === "documentos" && <DocumentosAtencion atencion={atencion} editable />}
    </div>
  );
}

function LecturaAtencion({ atencion: a }: { atencion: Atencion }) {
  const { me, puede } = useAuth();
  const rips = useModuloActivo("RIPS");
  const zona = me?.zonaHoraria ?? "America/Bogota";
  const queryClient = useQueryClient();
  const [nota, setNota] = useState("");
  const formulas = useQuery({
    queryKey: ["formulas", a.pacienteId],
    queryFn: async () => unwrap(await api.GET("/api/v1/formulacion/formulas", { params: { query: { pacienteId: a.pacienteId! } } })),
    enabled: puede("FORMULA_REDACTAR"),
  });
  const agregarNota = useMutation({
    mutationFn: async () => unwrap(await api.POST("/api/v1/historia/atenciones/{id}/notas", { params: { path: { id: a.id! } }, body: { texto: nota } })),
    onSuccess: (actualizada) => {
      queryClient.setQueryData(["atencion", a.id], actualizada);
      setNota("");
    },
  });
  const signos = [
    a.taSistolica && a.taDiastolica && `TA ${a.taSistolica}/${a.taDiastolica} mmHg`,
    a.frecuenciaCardiaca && `FC ${a.frecuenciaCardiaca} lpm`, a.frecuenciaRespiratoria && `FR ${a.frecuenciaRespiratoria} rpm`,
    a.temperatura && `T ${a.temperatura} °C`, a.saturacionO2 && `SatO₂ ${a.saturacionO2}%`,
    a.pesoKg && `Peso ${a.pesoKg} kg`, a.tallaCm && `Talla ${a.tallaCm} cm`,
  ].filter(Boolean);
  const ligadas = (formulas.data ?? []).filter((f) => f.atencionId === a.id);

  return (
    <div className="stack">
      <div className="row between">
        <h1>Atención {a.origen === "IMPORTADA" ? <span className="badge">Importada de otro sistema</span>
          : a.estado === "FIRMADA" ? <span className="badge badge-ok">Firmada</span> : <span className="badge badge-warn">Borrador</span>}</h1>
        <BotonArchivo ruta={`/api/v1/historia/atenciones/${a.id}/pdf`} nombre={`atencion-${a.id!.slice(0, 8)}.pdf`} className="btn btn-secondary">Descargar PDF</BotonArchivo>
        <span className="muted small">
          {a.medicoNombre}{a.registroMedico && ` · Reg. médico ${a.registroMedico}`} · {fechaHoraCorta(a.fechaAtencion!, zona)}
          {a.firmadaEn && (a.origen === "IMPORTADA" ? ` · importada ${fechaHoraCorta(a.firmadaEn, zona)}` : ` · firmada ${fechaHoraCorta(a.firmadaEn, zona)}`)}
        </span>
      </div>
      {/* En el orden de los bloques del RDA: encuentro, antecedentes, diagnósticos, medicamentos, procedimientos,
          órdenes, factores de riesgo e incapacidad (prestador, paciente y profesional van en el encabezado) */}
      <div className="card stack lectura">
        <EncuentroLectura a={a} rips={rips} zona={zona} />
        {a.acompananteNombre && <p><strong>Acompañante:</strong> {a.acompananteNombre}{a.acompananteParentesco && ` (${a.acompananteParentesco})`}
          {a.acompananteNumeroDocumento && ` · ${a.acompananteTipoDocumento ?? ""} ${a.acompananteNumeroDocumento}`}</p>}
        <Seccion titulo="Motivo de consulta" texto={a.motivoConsulta} />
        <Seccion titulo="Enfermedad actual" texto={a.enfermedadActual} />
        <Seccion titulo="Antecedentes" texto={a.antecedentes} />
        <Seccion titulo="Revisión por sistemas" texto={a.revisionSistemas} />
        {!!signos.length && <Seccion titulo="Signos vitales" texto={signos.join(" · ")} />}
        <Seccion titulo="Examen físico" texto={a.examenFisico} />
        {a.formatos?.map((f) => (
          <div key={f.id} className="stack-sm">
          <FormatoLectura nombre={f.nombre} definicion={f.definicion as unknown as Definicion} respuestas={(f.respuestas ?? {}) as Respuestas} />
          {(f.definicion as unknown as Definicion).documento && (
            <div>
              <BotonArchivo ruta={`/api/v1/historia/atenciones/${a.id}/formatos/${f.id}/pdf`} className="btn btn-secondary"
                nombre={`${(f.nombre ?? "documento").toLowerCase().normalize("NFD").replace(/[\u0300-\u036f]/g, "").replace(/[^a-z0-9]+/g, "-")}.pdf`}>
                {f.nombre}: PDF para el paciente
              </BotonArchivo>
            </div>
          )}
          </div>
        ))}
        {!!a.diagnosticos?.length && (
          <div>
            <h3>Diagnósticos</h3>
            <ul>
              {a.diagnosticos.map((d) => (
                <li key={d.codigoCie10}><strong>{d.codigoCie10}</strong> {d.descripcion} · {TIPO_DX[d.tipo!]}{d.principal && <span className="badge">Principal</span>}</li>
              ))}
            </ul>
          </div>
        )}
        <Seccion titulo="Análisis" texto={a.analisis} />
        <Seccion titulo="Plan" texto={a.plan} />
        {!!ligadas.length && (
        <div>
          <h3>Medicamentos (fórmulas de esta atención)</h3>
          <ul>{ligadas.map((f) => (
            <li key={f.id}>
              {f.items?.map((i) => `${i.medicamento} ${i.concentracion ?? ""} — ${i.dosis} ${i.frecuencia} por ${i.duracion}`).join("; ")}{" "}
              <BotonArchivo ruta={`/api/v1/formulacion/formulas/${f.id}/pdf`} nombre={`formula-${f.id!.slice(0, 8)}.pdf`}>PDF</BotonArchivo>
            </li>
          ))}</ul>
        </div>
        )}
        <ProcedimientosLectura procedimientos={a.procedimientos ?? []} />
        <OrdenesFactoresLectura a={a} pdf={!!a.ordenes?.length && (
          <BotonArchivo ruta={`/api/v1/historia/atenciones/${a.id}/ordenes/pdf`} nombre={`ordenes-${a.id!.slice(0, 8)}.pdf`}>PDF para el paciente</BotonArchivo>
        )} />
        {a.incapacidad && <p><strong>Incapacidad:</strong> expidió incapacidad</p>}
      </div>

      {rips && a.origen !== "IMPORTADA" && <CobroAtencion atencionId={a.id!} editable={puede("HISTORIA_REGISTRAR")} />}
      {rips && a.estado === "FIRMADA" && a.origen !== "IMPORTADA" && puede("RIPS_PACIENTE") && <FacturaAtencion atencionId={a.id!} />}

      <DocumentosAtencion atencion={a} editable={false} />

      {a.estado === "FIRMADA" && (
        <div className="card stack">
          <h3>Notas aclaratorias</h3>
          {!a.notas?.length && <p className="muted small">Sin notas. Una atención firmada no se edita: las correcciones se registran aquí.</p>}
          {a.notas?.map((n) => (
            <div key={n.id} className="nota">
              <div className="muted small">{n.autorNombre} · {fechaHoraCorta(n.creadaEn!, zona)}</div>
              <p>{n.texto}</p>
            </div>
          ))}
          {puede("HISTORIA_REGISTRAR") && (
            <>
              <textarea rows={2} value={nota} onChange={(e) => setNota(e.target.value)} placeholder="Escriba la aclaración o corrección…" />
              {agregarNota.error && <p className="alert alert-error">{agregarNota.error.message}</p>}
              <div><button className="btn btn-secondary" disabled={!nota.trim() || agregarNota.isPending} onClick={() => agregarNota.mutate()}>Agregar nota aclaratoria</button></div>
            </>
          )}
        </div>
      )}
    </div>
  );
}

function Seccion({ titulo, texto }: { titulo: string; texto?: string | null }) {
  if (!texto) return null;
  return (
    <div>
      <h3>{titulo}</h3>
      <p className="texto-clinico">{texto}</p>
    </div>
  );
}

function DocumentosAtencion({ atencion, editable }: { atencion: Atencion; editable: boolean }) {
  const docs = atencion.documentos ?? [];
  if (!editable && !docs.length) return null;
  return (
    <div className="card stack">
      <h3>Documentos de la atención</h3>
      {docs.map((d) => (
        <div key={d.id} className={`row between ${d.motivoAnulacion ? "documento-anulado" : ""}`}>
          <div className="stack-sm">
            <span>{d.descripcion ?? d.nombreArchivo} <span className="muted small">· {TIPO_DOCUMENTO[d.tipo!]} · {tamano(d.tamanoBytes)}</span></span>
            <MarcaAnulado motivo={d.motivoAnulacion} />
            {editable && !d.motivoAnulacion && <AnularDocumento id={d.id!} pacienteId={atencion.pacienteId!} />}
          </div>
          <BotonDescargar id={d.id!} nombre={d.nombreArchivo!} />
        </div>
      ))}
      {editable && <SubirDocumento pacienteId={atencion.pacienteId!} atencionId={atencion.id} />}
    </div>
  );
}

function acompananteDe(a: Atencion) {
  return { nombre: a.acompananteNombre ?? "", parentesco: a.acompananteParentesco ?? "",
    tipoDocumento: a.acompananteTipoDocumento ?? "CC", numeroDocumento: a.acompananteNumeroDocumento ?? "" };
}

const CODIGO_INCAPACIDAD = "general.incapacidad";

/**
 * La incapacidad se expide con su formato (días, inicio, fin y certificado en PDF). Al firmar, la atención queda
 * marcada con incapacidad (y el RIPS la reporta) sin marcarla aparte.
 */
function IncapacidadAtencion({ atencionId, formatos, rips, onCambio }: {
  atencionId: string; formatos: Diligenciado[]; rips: boolean; onCambio: (a: Atencion) => void;
}) {
  const disponibles = useQuery({
    queryKey: ["formatos-disponibles"],
    queryFn: async () => unwrap(await api.GET("/api/v1/formatos/disponibles")),
  });
  const formato = disponibles.data?.find((d) => d.codigo === CODIGO_INCAPACIDAD);
  const agregar = useMutation({
    mutationFn: async () => unwrap(await api.POST("/api/v1/historia/atenciones/{id}/formatos",
      { params: { path: { id: atencionId } }, body: { formatoId: formato!.formatoId! } })),
    onSuccess: onCambio,
  });
  if (formatos.some((f) => f.codigo === CODIGO_INCAPACIDAD)) {
    return (
      <p className="small muted">
        Incapacidad: diligencie los días y la fecha de inicio en su formato. Al firmar se genera el certificado en PDF
        {rips ? " y el RIPS la reporta" : ""}.
      </p>
    );
  }
  return (
    <div className="row">
      <button type="button" className="btn btn-secondary" disabled={!formato || agregar.isPending} onClick={() => agregar.mutate()}>
        {agregar.isPending ? "Agregando…" : "Expedir incapacidad"}
      </button>
      {disponibles.isSuccess && !formato && (
        <small className="muted">Para expedirla, active el formato de incapacidad en <Link to="/formatos">Formatos</Link>.</small>
      )}
      {agregar.error && <small className="field-error">{agregar.error.message}</small>}
    </div>
  );
}
