import { useEffect, useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api, subirArchivo, unwrap, type Schemas } from "../../api/client";
import { BotonArchivo } from "../historia/Documentos";

type Lote = Schemas["LoteRipsVista"];
type Regla = Schemas["ReglaMuv"];
type Envio = Schemas["EnvioMuvVista"];

const fechaHora = (f?: string) =>
  f ? new Date(f).toLocaleString("es-CO", { dateStyle: "medium", timeStyle: "short" }) : "";

/**
 * Validación del lote en el Ministerio (MUV): «Enviar al Ministerio» lo entrega con la sesión de SISPRO del consultorio
 * y trae el CUV o los rechazos (en segundo plano: la pantalla consulta el lote mientras tanto). Si el consultorio lo
 * validó por fuera, puede registrar aquí el CUV o el archivo de resultado del validador.
 */
export function ValidacionMuv({ lote: l, onCambio }: { lote: Lote; onCambio: (l: Lote) => void }) {
  const muv = l.muv;
  const [registrando, setRegistrando] = useState(false);
  const enviando = l.envios?.[0]?.estado === "ENVIANDO";
  const quitar = useMutation({
    mutationFn: async () => unwrap(await api.DELETE("/api/v1/rips/lotes/{id}/muv", { params: { path: { id: l.id! } } })),
    onSuccess: (r) => { onCambio(r); setRegistrando(true); },
  });
  const activo = l.estado === "GENERADO";
  if (!muv && !activo) return null;
  const json = l.sinFactura ? `RIPS_sin_factura_${l.numeroEnvio}.json` : `RIPS_${l.numeroFactura}.json`;

  return (
    <div className="card stack-sm">
      <div className="row between">
        <h3>Validación del Ministerio (MUV)</h3>
        {muv?.estado === "VALIDADO" && <span className="badge badge-ok">Validado · con CUV</span>}
        {muv?.estado === "RECHAZADO" && <span className="badge badge-danger">Rechazado</span>}
      </div>

      {muv?.estado === "VALIDADO" && (
        <div className="stack-sm">
          <span className="small">CUV: <code className="cuv">{muv.cuv}</code></span>
          <span className="muted small">
            {muv.fechaRadicacion ? `Validado por el Ministerio el ${fechaHora(muv.fechaRadicacion)}` : `Registrado el ${fechaHora(muv.registradoEn)}`}
            {muv.registradoPor && ` · ${l.envios?.[0]?.estado === "VALIDADO" ? "lo envió" : "lo registró"} ${muv.registradoPor}`}.
            Con el CUV, la factura y su RIPS se radican al pagador; desde ahora se corrige con notas.
          </span>
        </div>
      )}
      {muv?.estado === "RECHAZADO" && (
        <p className="alert alert-error">
          El Ministerio no validó el RIPS. Corrija lo que dice en cada atención (y abajo, lo de la factura), anule este lote
          y genere otro (con el XML corregido, si el rechazo era de la factura); luego envíelo de nuevo.
        </p>
      )}
      {!!muv?.reglas?.length && <ReglasMuv reglas={muv.reglas} />}
      {activo && muv?.estado !== "VALIDADO" && <EnvioAlMinisterio lote={l} onCambio={onCambio} />}
      {!!l.envios?.length && <HistorialEnvios envios={l.envios} />}
      {activo && !enviando && muv?.estado !== "VALIDADO" && !registrando && (
        <button className="btn-link small inicio" onClick={() => setRegistrando(true)}>
          ¿Lo validaste por fuera de Galenum? Registra el resultado a mano
        </button>
      )}
      {muv && activo && !enviando && (
        <div className="row">
          <button className="btn-link danger" disabled={quitar.isPending}
            onClick={() => confirm("¿Quitar lo registrado del Ministerio? Úselo solo si fue un error (otro lote u otro CUV).") && quitar.mutate()}>
            Quitar lo registrado
          </button>
          {quitar.error && <span className="field-error">{quitar.error.message}</span>}
        </div>
      )}

      {activo && registrando && !enviando && muv?.estado !== "VALIDADO" && (
        <>
          <ol className="pasos-muv small">
            <li>Descargue los archivos del lote:{" "}
              <BotonArchivo ruta={`/api/v1/rips/lotes/${l.id}/json`} nombre={json}>JSON del RIPS</BotonArchivo>
              {l.xmlArchivo && <>{" · "}<BotonArchivo ruta={`/api/v1/rips/lotes/${l.id}/xml`} nombre={`Factura_${l.numeroFactura}.xml`}>XML de la factura</BotonArchivo></>}
              {!l.sinFactura && !l.xmlArchivo && <span className="muted"> (y el XML de la factura, desde su facturador)</span>}
            </li>
            <li>Valídelos en el validador del Ministerio (MUV) con el usuario de SISPRO del consultorio.</li>
            <li>Registre aquí lo que respondió: el CUV, el archivo de resultado que descarga del validador, o los dos.</li>
          </ol>
          <FormularioMuv lote={l} onCambio={(r) => { onCambio(r); setRegistrando(false); }}
            onCancelar={() => setRegistrando(false)} />
        </>
      )}
    </div>
  );
}

const SEGUNDOS_CONSULTA = 4;

/** «Enviar al Ministerio»: pide la clave de SISPRO solo si no hay sesión ni clave recordada. */
function EnvioAlMinisterio({ lote: l, onCambio }: { lote: Lote; onCambio: (l: Lote) => void }) {
  const queryClient = useQueryClient();
  const ultimo = l.envios?.[0];
  const enviando = ultimo?.estado === "ENVIANDO";
  const conexion = useQuery({ queryKey: ["sispro-conexion"], queryFn: async () => unwrap(await api.GET("/api/v1/rips/sispro")) });
  const [clave, setClave] = useState("");
  const [recordar, setRecordar] = useState(false);

  // Mientras se envía, se consulta el lote hasta que el Ministerio responda
  const alCambiar = useRef(onCambio);
  alCambiar.current = onCambio;
  useEffect(() => {
    if (!enviando) return;
    const t = setInterval(async () => {
      const r = await api.GET("/api/v1/rips/lotes/{id}", { params: { path: { id: l.id! } } });
      if (r.data) alCambiar.current(r.data);
    }, SEGUNDOS_CONSULTA * 1000);
    return () => clearInterval(t);
  }, [enviando, l.id]);

  const enviar = useMutation({
    mutationFn: async () => {
      if (clave) {
        const c = unwrap(await api.POST("/api/v1/rips/sispro/sesion", { body: { clave, recordar } }));
        queryClient.setQueryData(["sispro-conexion"], c);
      }
      return unwrap(await api.POST("/api/v1/rips/lotes/{id}/envio-muv", { params: { path: { id: l.id! } } }));
    },
    onSuccess: (r) => { setClave(""); onCambio(r); },
    onError: () => { setClave(""); queryClient.invalidateQueries({ queryKey: ["sispro-conexion"] }); },
  });

  if (enviando) {
    return (
      <div className="alert stack-sm">
        <strong>Enviando al Ministerio…</strong>
        <span className="small">
          {ultimo.reintentoEn
            ? <>{ultimo.error} Próximo intento: {fechaHora(ultimo.reintentoEn)}.</>
            : <>El Ministerio puede tardar unos minutos. Puede seguir trabajando: el resultado queda en este lote.</>}
        </span>
      </div>
    );
  }
  const c = conexion.data;
  const sinConfigurar = !!c && (!c.numeroDocumento || !c.nit);
  const pideClave = !!c && !sinConfigurar && !c.conSesion && !c.claveRecordada;
  const sinXml = !l.sinFactura && !l.xmlArchivo;
  const reenvio = ultimo?.estado === "ERROR" || l.muv?.estado === "RECHAZADO";
  return (
    <form className="stack-sm" autoComplete="off" onSubmit={(e) => { e.preventDefault(); enviar.mutate(); }}>
      {ultimo?.estado === "ERROR" && <p className="alert alert-error">No se pudo enviar: {ultimo.error}</p>}
      {sinXml && <p className="alert alert-warn">Cargue el XML de la factura electrónica en el lote: el Ministerio lo valida junto con el RIPS.</p>}
      {sinConfigurar && (
        <p className="alert alert-warn">
          Para enviar, configure la conexión con el Ministerio en la pestaña «Ministerio (SISPRO)»: quién tiene el usuario de
          SISPRO y el NIT del consultorio.
        </p>
      )}
      {pideClave && (
        <div className="stack-sm">
          <label>Clave de SISPRO del consultorio
            <input className="campo-medio" type="password" required maxLength={200} value={clave} autoComplete="new-password"
              onChange={(e) => setClave(e.target.value)} />
          </label>
          <label className="check">
            <input type="checkbox" checked={recordar} onChange={(e) => setRecordar(e.target.checked)} />
            <span className="small">
              <strong>Recordar la clave.</strong> Autorizo a Galenum a guardarla cifrada para iniciar sesión ante el Ministerio
              cuando la sesión venza. Puedo borrarla en la pestaña «Ministerio (SISPRO)».
            </span>
          </label>
        </div>
      )}
      {enviar.error && <p className="alert alert-error">{enviar.error.message}</p>}
      <div className="row">
        <button className="btn" disabled={enviar.isPending || !c || sinConfigurar || sinXml || (pideClave && !clave)}>
          {enviar.isPending ? "Enviando…" : reenvio ? "Volver a enviar al Ministerio" : "Enviar al Ministerio"}
        </button>
        <span className="muted small">Galenum entrega el RIPS{l.sinFactura ? "" : " y el XML"} al validador del Ministerio (MUV) y trae el CUV o los rechazos.</span>
      </div>
    </form>
  );
}

const ESTADOS_ENVIO: Record<string, string> = { ENVIANDO: "Enviando", VALIDADO: "Validado", RECHAZADO: "Rechazado", ERROR: "No se envió" };

function HistorialEnvios({ envios }: { envios: Envio[] }) {
  return (
    <details className="small">
      <summary>Envíos al Ministerio ({envios.length})</summary>
      <ul className="pasos-muv envios-muv">
        {envios.map((e) => (
          <li key={e.intento}>
            Intento {e.intento} · {fechaHora(e.creadoEn)} · <strong>{ESTADOS_ENVIO[e.estado ?? ""] ?? e.estado}</strong>
            {e.enviadoPor && <span className="muted"> · lo envió {e.enviadoPor}</span>}
            {e.procesoId != null && <span className="muted"> · proceso {e.procesoId}</span>}
            {e.estado === "ERROR" && e.error && <span className="muted"> · {e.error}</span>}
          </li>
        ))}
      </ul>
    </details>
  );
}

function FormularioMuv({ lote: l, onCambio, onCancelar }: { lote: Lote; onCambio: (l: Lote) => void; onCancelar?: () => void }) {
  const [cuv, setCuv] = useState("");
  const [archivo, setArchivo] = useState<File | null>(null);
  const campo = useRef<HTMLInputElement>(null);
  const registrar = useMutation({
    mutationFn: async () => {
      const datos = new FormData();
      if (cuv.trim()) datos.append("cuv", cuv.trim());
      if (archivo) datos.append("resultado", archivo);
      return subirArchivo<Lote>(`/api/v1/rips/lotes/${l.id}/muv`, datos);
    },
    onSuccess: onCambio,
  });
  const limpio = cuv.trim();
  const cuvMalo = !!limpio && !/^[0-9a-fA-F]{96}$/.test(limpio);
  return (
    <form className="stack-sm" onSubmit={(e) => { e.preventDefault(); registrar.mutate(); }}>
      <label>CUV (código único de validación)
        <textarea rows={2} maxLength={120} value={cuv} spellCheck={false} placeholder="96 caracteres: números y letras de la a a la f"
          onChange={(e) => setCuv(e.target.value.replace(/\s/g, ""))} />
      </label>
      {cuvMalo && <span className="field-error">El CUV tiene 96 caracteres (lleva {limpio.length}): números y letras de la a a la f.</span>}
      <div className="row">
        <input ref={campo} type="file" accept=".json,application/json" hidden
          onChange={(e) => { setArchivo(e.target.files?.[0] ?? null); e.target.value = ""; }} />
        <button type="button" className="btn btn-secondary" onClick={() => campo.current?.click()}>
          {archivo ? "Cambiar archivo" : "Subir resultado del validador"}
        </button>
        {archivo ? (
          <span className="small">{archivo.name} · <button type="button" className="btn-link" onClick={() => setArchivo(null)}>Quitar</button></span>
        ) : (
          <span className="muted small">Opcional: con él, Galenum muestra en cada atención lo que el Ministerio rechazó o notificó.</span>
        )}
      </div>
      {registrar.error && <p className="alert alert-error">{registrar.error.message}</p>}
      <div className="row">
        <button className="btn" disabled={registrar.isPending || cuvMalo || (!limpio && !archivo)}>
          {registrar.isPending ? "Registrando…" : "Registrar"}
        </button>
        {onCancelar && <button type="button" className="btn-link" onClick={onCancelar}>Cancelar</button>}
      </div>
    </form>
  );
}

/** Las reglas del MUV: los rechazos impiden el CUV; las notificaciones solo avisan. */
export function ReglasMuv({ reglas }: { reglas: Regla[] }) {
  return (
    <ul className="hallazgos">
      {reglas.map((r, i) => (
        <li key={i} className={r.clase === "RECHAZADO" ? "rechazo" : "aviso"}>
          <span className={`badge ${r.clase === "RECHAZADO" ? "badge-danger" : "badge-warn"}`}>
            {r.clase === "RECHAZADO" ? "Rechazo del Ministerio" : "Notificación del Ministerio"}
          </span>{" "}
          {r.documento && <strong>{r.documento}: </strong>}
          {r.descripcion}
          {r.observaciones && <span className="muted"> {r.observaciones}</span>}
          {r.codigo && <span className="muted small"> ({r.codigo}{r.fuente ? ` · ${r.fuente}` : ""})</span>}
        </li>
      ))}
    </ul>
  );
}
