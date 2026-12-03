import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api, unwrap, type Schemas } from "../../api/client";

type Conexion = Schemas["ConexionSispro"];
const CLAVE = ["sispro-conexion"];
const fechaHora = new Intl.DateTimeFormat("es-CO", { dateStyle: "medium", timeStyle: "short" });
const TIPOS: [string, string][] = [["CC", "Cédula de ciudadanía"], ["CE", "Cédula de extranjería"], ["PA", "Pasaporte"], ["PT", "Permiso por protección temporal"]];

/**
 * La conexión con el Ministerio (SISPRO) para validar los RIPS en el MUV y obtener el CUV: quién tiene el usuario de
 * SISPRO del consultorio y su sesión. La clave se pide cada vez, salvo que el consultorio autorice recordarla.
 */
export function ConexionSispro() {
  const conexion = useQuery({ queryKey: CLAVE, queryFn: async () => unwrap(await api.GET("/api/v1/rips/sispro")) });
  if (conexion.isLoading) return <p className="muted">Cargando…</p>;
  if (conexion.error || !conexion.data) return <p className="alert alert-error">{conexion.error?.message}</p>;
  const c = conexion.data;
  return (
    <section className="stack">
      <p className="muted">
        Para que Galenum valide los RIPS en el Ministerio (MUV) y traiga el CUV, inicia sesión en SISPRO con el usuario del
        consultorio: el de la persona registrada en SISPRO como el prestador o su representante. Galenum conserva la sesión
        mientras el Ministerio la mantenga abierta; la clave solo la guarda si marcas «Recordar la clave».
      </p>
      {!c.nit && <p className="alert alert-warn">El consultorio no tiene NIT. Escríbelo en la pestaña Prestador.</p>}
      <Persona conexion={c} />
      {c.numeroDocumento && c.nit && <Sesion conexion={c} />}
    </section>
  );
}

function Persona({ conexion: c }: { conexion: Conexion }) {
  const queryClient = useQueryClient();
  const [editando, setEditando] = useState(!c.numeroDocumento);
  const [tipo, setTipo] = useState(c.tipoDocumento ?? "CC");
  const [numero, setNumero] = useState(c.numeroDocumento ?? "");
  const guardar = useMutation({
    mutationFn: async () => unwrap(await api.PUT("/api/v1/rips/sispro/persona", { body: { tipoDocumento: tipo, numeroDocumento: numero } })),
    onSuccess: (n) => { queryClient.setQueryData(CLAVE, n); setEditando(false); },
  });
  if (!editando) {
    return (
      <div className="card row between">
        <span>
          <strong>Usuario de SISPRO:</strong> {c.tipoDocumento} {c.numeroDocumento}
          <span className="muted small"> · NIT {c.nit} · {c.tipoUsuario === "PIN" ? "el prestador mismo" : "representante o delegado"}</span>
        </span>
        <button className="btn-link" onClick={() => setEditando(true)}>Cambiar</button>
      </div>
    );
  }
  return (
    <form className="card stack-sm" onSubmit={(e) => { e.preventDefault(); guardar.mutate(); }}>
      <h3>¿Quién tiene el usuario de SISPRO?</h3>
      <p className="small muted">
        El documento con el que esa persona entra a SISPRO. Si es el prestador mismo (su documento es el NIT del consultorio),
        Galenum inicia sesión como prestador independiente; si no, como representante o delegado.
      </p>
      <div className="row">
        <label>Tipo de documento
          <select value={tipo} onChange={(e) => setTipo(e.target.value)}>
            {TIPOS.map(([v, n]) => <option key={v} value={v}>{n}</option>)}
          </select>
        </label>
        <label>Número
          <input className="campo-medio" required maxLength={20} value={numero} inputMode="numeric"
            onChange={(e) => setNumero(e.target.value.replace(/[\s.]/g, ""))} />
        </label>
      </div>
      {guardar.error && <p className="alert alert-error">{guardar.error.message}</p>}
      <div className="row">
        <button className="btn" disabled={guardar.isPending}>{guardar.isPending ? "Guardando…" : "Guardar"}</button>
        {c.numeroDocumento && <button type="button" className="btn btn-secondary" onClick={() => setEditando(false)}>Cancelar</button>}
      </div>
    </form>
  );
}

function Sesion({ conexion: c }: { conexion: Conexion }) {
  const queryClient = useQueryClient();
  const [clave, setClave] = useState("");
  const [recordar, setRecordar] = useState(!!c.claveRecordada);
  const iniciar = useMutation({
    mutationFn: async (conClave: boolean) =>
      unwrap(await api.POST("/api/v1/rips/sispro/sesion", { body: conClave ? { clave, recordar } : {} })),
    onSuccess: (n) => { setClave(""); queryClient.setQueryData(CLAVE, n); },
    onError: () => { setClave(""); queryClient.invalidateQueries({ queryKey: CLAVE }); },
  });
  const cerrar = useMutation({
    mutationFn: async () => unwrap(await api.DELETE("/api/v1/rips/sispro/sesion")),
    onSuccess: (n) => { setRecordar(false); queryClient.setQueryData(CLAVE, n); },
  });
  const olvidar = useMutation({
    mutationFn: async () => unwrap(await api.DELETE("/api/v1/rips/sispro/clave")),
    onSuccess: (n) => { setRecordar(false); queryClient.setQueryData(CLAVE, n); },
  });
  return (
    <div className="card stack-sm">
      <div className="row between">
        <h3>Sesión en SISPRO {c.conSesion ? <span className="badge badge-ok">Conectado</span> : <span className="badge">Sin sesión</span>}</h3>
        {c.conSesion && (
          <button className="btn-link" disabled={cerrar.isPending} onClick={() => cerrar.mutate()}>
            {c.claveRecordada ? "Cerrar sesión y olvidar la clave" : "Cerrar sesión"}
          </button>
        )}
      </div>
      {c.conSesion && c.sesionVence && (
        <p className="small">
          La sesión sirve hasta el {fechaHora.format(new Date(c.sesionVence))}
          {c.verificadaPor && <span className="muted"> · la inició {c.verificadaPor}</span>}.
        </p>
      )}
      {!c.conSesion && c.verificadaEn && (
        <p className="muted small">Última sesión: {fechaHora.format(new Date(c.verificadaEn))}{c.verificadaPor && `, la inició ${c.verificadaPor}`}.</p>
      )}
      {c.ultimoError && !iniciar.error && <p className="alert alert-error">{c.ultimoError}</p>}
      {c.claveRecordada && (
        <div className="row between">
          <span className="small">
            <span className="badge badge-ok">Clave recordada</span> Galenum renueva la sesión solo
            {c.claveAutorizadaPor && <span className="muted"> · lo autorizó {c.claveAutorizadaPor}</span>}
            {c.claveAutorizadaEn && <span className="muted"> el {fechaHora.format(new Date(c.claveAutorizadaEn))}</span>}
          </span>
          <span className="row">
            <button className="btn btn-secondary" disabled={iniciar.isPending} onClick={() => iniciar.mutate(false)}>
              {iniciar.isPending ? "Conectando…" : "Probar conexión"}
            </button>
            <button className="btn-link danger" disabled={olvidar.isPending}
              onClick={() => confirm("¿Olvidar la clave de SISPRO? Galenum la borra y te la pedirá cuando la sesión venza.") && olvidar.mutate()}>
              Olvidar la clave
            </button>
          </span>
        </div>
      )}
      <form className="stack-sm" autoComplete="off" onSubmit={(e) => { e.preventDefault(); iniciar.mutate(true); }}>
        <div className="row">
          <label>{c.claveRecordada ? "Cambiar la clave de SISPRO" : "Clave de SISPRO"}
            <input className="campo-medio" type="password" required maxLength={200} value={clave} autoComplete="new-password"
              onChange={(e) => setClave(e.target.value)} />
          </label>
          <button className="btn" disabled={iniciar.isPending || !clave}>
            {iniciar.isPending ? "Conectando con el Ministerio…" : c.conSesion ? "Iniciar sesión de nuevo" : "Probar conexión"}
          </button>
        </div>
        <label className="check">
          <input type="checkbox" checked={recordar} onChange={(e) => setRecordar(e.target.checked)} />
          <span>
            <strong>Recordar la clave.</strong> Autorizo a Galenum a guardar esta clave de SISPRO, cifrada, para iniciar sesión
            ante el Ministerio cuando la sesión venza y enviar los RIPS sin pedirla otra vez. Puedo borrarla cuando quiera con
            «Olvidar la clave».
          </span>
        </label>
      </form>
      {iniciar.error && <p className="alert alert-error">{iniciar.error.message}</p>}
      <p className="muted small">
        {recordar ? "La clave se guarda cifrada y nadie en Galenum puede verla." : "Sin marcar la casilla, la clave solo viaja al Ministerio para iniciar sesión y Galenum no la guarda."}
      </p>
    </div>
  );
}
