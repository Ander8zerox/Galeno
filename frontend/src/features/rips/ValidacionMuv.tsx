import { useRef, useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { api, subirArchivo, unwrap, type Schemas } from "../../api/client";
import { BotonArchivo } from "../historia/Documentos";

type Lote = Schemas["LoteRipsVista"];
type Regla = Schemas["ReglaMuv"];

const fechaHora = (f?: string) =>
  f ? new Date(f).toLocaleString("es-CO", { dateStyle: "medium", timeStyle: "short" }) : "";

/**
 * Validación del lote en el validador del Ministerio (MUV), mientras Galenum no lo envía por su cuenta: el consultorio
 * descarga el JSON y el XML, los valida en el MUV y registra aquí el CUV o el resultado del validador.
 */
export function ValidacionMuv({ lote: l, onCambio }: { lote: Lote; onCambio: (l: Lote) => void }) {
  const muv = l.muv;
  const [registrando, setRegistrando] = useState(!muv);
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
            {muv.fechaRadicacion && `Validado por el Ministerio el ${fechaHora(muv.fechaRadicacion)} · `}
            Registrado {muv.registradoPor ? `por ${muv.registradoPor} ` : ""}el {fechaHora(muv.registradoEn)}.
            Con el CUV, la factura y su RIPS se radican al pagador; desde ahora se corrige con notas.
          </span>
        </div>
      )}
      {muv?.estado === "RECHAZADO" && (
        <p className="alert alert-error">
          El Ministerio no validó el RIPS. Corrija lo que dice en cada atención (y abajo, lo de la factura), anule este lote
          y genere otro. Si solo había que corregir el XML de la factura, vuelva a validar y registre el nuevo resultado.
        </p>
      )}
      {!!muv?.reglas?.length && <ReglasMuv reglas={muv.reglas} />}
      {muv && activo && (
        <div className="row">
          {!registrando && muv.estado === "RECHAZADO" && (
            <button className="btn btn-secondary" onClick={() => setRegistrando(true)}>Registrar otro resultado</button>
          )}
          <button className="btn-link danger" disabled={quitar.isPending}
            onClick={() => confirm("¿Quitar lo registrado del Ministerio? Úselo solo si fue un error (otro lote u otro CUV).") && quitar.mutate()}>
            Quitar lo registrado
          </button>
          {quitar.error && <span className="field-error">{quitar.error.message}</span>}
        </div>
      )}

      {activo && registrando && muv?.estado !== "VALIDADO" && (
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
            onCancelar={muv ? () => setRegistrando(false) : undefined} />
        </>
      )}
    </div>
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
