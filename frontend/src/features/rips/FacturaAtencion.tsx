import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link } from "react-router-dom";
import { api, unwrap, type Schemas } from "../../api/client";
import { useAuth } from "../../auth/AuthContext";
import { BotonArchivo } from "../historia/Documentos";
import { pesos } from "./modulos";
import { nombrePropio, useBusquedaReferencia } from "./referencias";

type Previa = Schemas["PreviaFactura"];
type Factura = Schemas["FacturaVista"];
type Cliente = Schemas["DatosCliente"];

/** Los tipos de documento que Siigo recibe (los de menores sin documento o sin identificación no). */
const TIPOS: [string, string][] = [["CC", "Cédula de ciudadanía"], ["TI", "Tarjeta de identidad"], ["RC", "Registro civil"],
  ["CE", "Cédula de extranjería"], ["PA", "Pasaporte"], ["PE", "Permiso especial de permanencia"],
  ["PT", "Permiso por protección temporal"], ["SC", "Salvoconducto"], ["DE", "Documento extranjero"]];
const ESTADO: Record<string, [string, string]> = {
  ENVIANDO: ["Enviando a Siigo…", "badge-info"], EN_DIAN: ["Esperando a la DIAN", "badge-info"],
  ACEPTADA: ["Aceptada por la DIAN", "badge-ok"], RECHAZADA: ["Rechazada por la DIAN", "badge-danger"], ERROR: ["No se emitió", "badge-warn"],
};
const enCurso = (f: Factura) => f.estado === "ENVIANDO" || f.estado === "EN_DIAN";

/**
 * Factura electrónica particular de la atención firmada, emitida en la cuenta de Siigo del consultorio. Se envía en
 * segundo plano: la tarjeta consulta el estado hasta que la DIAN responde.
 */
export function FacturaAtencion({ atencionId }: { atencionId: string }) {
  const [abierta, setAbierta] = useState(false);
  const previa = useQuery({
    queryKey: ["factura-atencion", atencionId],
    queryFn: async () => unwrap(await api.GET("/api/v1/rips/facturas/atenciones/{atencionId}", { params: { path: { atencionId } } })),
    // También con la pestaña en segundo plano (quien factura suele seguir en otra): solo mientras una está en curso
    refetchInterval: (q) => (q.state.data?.facturas?.some(enCurso) ? 3000 : false),
    refetchIntervalInBackground: true,
  });
  const p = previa.data;
  if (!p) return null;
  if (!p.conexionLista && !p.facturas?.length) {
    return <AvisoConexionSiigo que="esta atención" envoltura="card" />;
  }
  const facturas = p.facturas ?? [];
  return (
    <div className="card stack-sm">
      <div className="row between">
        <h3>Factura electrónica</h3>
        {p.puedeEmitir && !abierta && <button className="btn" onClick={() => setAbierta(true)}>Facturar</button>}
      </div>
      {facturas.map((f) => <EstadoFactura key={f.id} factura={f} clave={["factura-atencion", atencionId]} />)}
      {!facturas.length && !p.puedeEmitir && <p className="muted small">{p.motivo}</p>}
      {abierta && p.puedeEmitir && <FormularioFactura previa={p} atencionId={atencionId} onListo={() => setAbierta(false)} />}
    </div>
  );
}

/**
 * Sin la cuenta de Siigo lista: a quien la configura (RIPS_GESTIONAR) le dice dónde conectarla; a los demás no se les
 * muestra nada (un consultorio que no factura con Siigo no tiene por qué verlo).
 */
export function AvisoConexionSiigo({ que, envoltura }: { que: string; envoltura: "card" | "nota" }) {
  const { puede } = useAuth();
  if (!puede("RIPS_GESTIONAR")) return null;
  return (
    <div className={`${envoltura} stack-sm`}>
      {envoltura === "card" ? <h3>Factura electrónica</h3> : <strong>Factura electrónica en Siigo</strong>}
      <span className="muted small">
        Para facturar {que} desde Galenum, conecte la cuenta de Siigo del consultorio en{" "}
        <Link to="/rips?pestana=siigo">RIPS &gt; Factura electrónica</Link>.
      </span>
    </div>
  );
}

/** Estado de una factura (de la atención o del lote); {@code clave}: la consulta que se recarga al reintentar. */
export function EstadoFactura({ factura: f, clave }: { factura: Factura; clave: string[] }) {
  const queryClient = useQueryClient();
  const reintentar = useMutation({
    mutationFn: async () => unwrap(await api.POST("/api/v1/rips/facturas/{id}/reintento", { params: { path: { id: f.id! } } })),
    onSettled: () => queryClient.invalidateQueries({ queryKey: clave }),
  });
  const [texto, clase] = ESTADO[f.estado!] ?? [f.estado!, ""];
  return (
    <div className="nota stack-sm">
      <div className="row between">
        <span>
          <strong>{f.numero ?? "Factura"}</strong> <span className={`badge ${clase}`}>{texto}</span>{" "}
          <span className="muted small">{pesos(f.total)} · {f.cliente?.nombres} {f.cliente?.apellidos} ({f.cliente?.tipoDocumento === "NI" ? "NIT" : f.cliente?.tipoDocumento} {f.cliente?.numeroDocumento})</span>
        </span>
        {f.estado === "ACEPTADA" && (
          <BotonArchivo ruta={`/api/v1/rips/facturas/${f.id}/pdf`} nombre={`factura-${f.numero ?? f.id!.slice(0, 8)}.pdf`}>PDF</BotonArchivo>
        )}
      </div>
      {f.estado === "ACEPTADA" && f.cufe && <span className="muted small">CUFE: <code>{f.cufe}</code></span>}
      {enCurso(f) && (
        <span className="muted small">
          {f.estado === "ENVIANDO" ? "Galenum la está enviando a Siigo; puede seguir trabajando." : "Siigo la creó; la DIAN suele responder en minutos."}
          {f.error && ` Último aviso: ${f.error}`}
        </span>
      )}
      {f.estado === "RECHAZADA" && <span className="alert alert-error">{f.error} Corríjala y reenvíela desde Siigo Nube.</span>}
      {f.estado === "ERROR" && (
        <div className="alert alert-warn stack-sm">
          <span>{f.error}</span>
          {reintentar.error && <span>{reintentar.error.message}</span>}
          <div><button className="btn btn-secondary" disabled={reintentar.isPending} onClick={() => reintentar.mutate()}>Reintentar</button></div>
        </div>
      )}
    </div>
  );
}

function FormularioFactura({ previa, atencionId, onListo }: { previa: Previa; atencionId: string; onListo: () => void }) {
  const queryClient = useQueryClient();
  const c = previa.cliente;
  const [form, setForm] = useState<Cliente>({
    tipoDocumento: TIPOS.some(([t]) => t === c?.tipoDocumento) ? c!.tipoDocumento! : "CC",
    numeroDocumento: c?.numeroDocumento ?? "", nombres: c?.nombres ?? "", apellidos: c?.apellidos ?? "",
    direccion: c?.direccion ?? "", municipio: c?.municipio ?? "", correo: c?.correo ?? "", telefono: c?.telefono ?? "",
  });
  const [enviarCorreo, setEnviarCorreo] = useState(!!c?.correo);
  const [buscar, setBuscar] = useState("");
  const municipios = useBusquedaReferencia("municipio", buscar);
  const actual = useBusquedaReferencia("municipio", buscar ? "" : form.municipio ?? "");
  const nombreMunicipio = actual.data?.find((m) => m.codigo === form.municipio);
  const otroDocumento = !!c?.tipoDocumento && !TIPOS.some(([t]) => t === c.tipoDocumento);
  const emitir = useMutation({
    mutationFn: async () => unwrap(await api.POST("/api/v1/rips/facturas/atenciones/{atencionId}", {
      params: { path: { atencionId } },
      body: { cliente: Object.fromEntries(Object.entries(form).map(([k, v]) => [k, v === "" ? undefined : v])) as Cliente, enviarCorreo },
    })),
    onSuccess: () => { queryClient.invalidateQueries({ queryKey: ["factura-atencion", atencionId] }); onListo(); },
  });
  const campo = (k: keyof Cliente) => (e: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setForm({ ...form, [k]: e.target.value });
  return (
    <form className="stack-sm" onSubmit={(e) => { e.preventDefault(); emitir.mutate(); }}>
      <table className="tabla">
        <thead><tr><th>CUPS</th><th>Procedimiento</th><th>Cant.</th><th>Valor</th></tr></thead>
        <tbody>
          {previa.items?.map((i, n) => (
            <tr key={n}><td>{i.codigoCups}</td><td>{i.descripcion}</td><td>{i.cantidad}</td><td>{pesos(i.total)}</td></tr>
          ))}
          <tr><td colSpan={3}><strong>Total</strong></td><td><strong>{pesos(previa.total)}</strong></td></tr>
        </tbody>
      </table>
      <p className="small muted">Factura electrónica de salud particular (SS-SinAporte), a nombre de:</p>
      {otroDocumento && (
        <p className="alert alert-warn">Siigo no recibe el documento del paciente ({c?.tipoDocumento}): facture a nombre del responsable.</p>
      )}
      <div className="row">
        <label>Tipo de documento
          <select value={form.tipoDocumento} onChange={campo("tipoDocumento")}>
            {TIPOS.map(([t, n]) => <option key={t} value={t}>{n}</option>)}
          </select>
        </label>
        <label>Número<input className="campo-medio" required maxLength={20} value={form.numeroDocumento} onChange={campo("numeroDocumento")} /></label>
      </div>
      <div className="row">
        <label>Nombres<input required maxLength={100} value={form.nombres} onChange={campo("nombres")} /></label>
        <label>Apellidos<input maxLength={100} value={form.apellidos ?? ""} onChange={campo("apellidos")} /></label>
      </div>
      <label>Dirección<input required maxLength={256} value={form.direccion} onChange={campo("direccion")} placeholder="Calle 10 # 20-30" /></label>
      <div className="stack-sm">
        <label>Municipio
          <input required value={buscar || (nombreMunicipio ? `${nombrePropio(nombreMunicipio.nombre)} (${nombrePropio(nombreMunicipio.detalle)})` : form.municipio)}
            placeholder="Escriba el municipio" onChange={(e) => { setBuscar(e.target.value); setForm({ ...form, municipio: "" }); }} />
        </label>
        {!!buscar && !!municipios.data?.length && (
          <div className="resultados">
            {municipios.data.map((m) => (
              <button type="button" key={m.codigo} className="opcion" onClick={() => { setForm({ ...form, municipio: m.codigo! }); setBuscar(""); }}>
                <span>{nombrePropio(m.nombre)} <span className="muted small">· {nombrePropio(m.detalle)} · {m.codigo}</span></span>
              </button>
            ))}
          </div>
        )}
      </div>
      <div className="row">
        <label>Correo<input type="email" maxLength={100} value={form.correo ?? ""} onChange={campo("correo")} /></label>
        <label>Teléfono<input maxLength={20} value={form.telefono ?? ""} onChange={campo("telefono")} /></label>
      </div>
      <label className="check">
        <input type="checkbox" checked={enviarCorreo} disabled={!form.correo} onChange={(e) => setEnviarCorreo(e.target.checked)} />
        Siigo envía la factura a este correo
      </label>
      {emitir.error && <p className="alert alert-error">{emitir.error.message}</p>}
      <div className="row">
        <button className="btn" disabled={emitir.isPending || !form.municipio}>Emitir factura electrónica</button>
        <button type="button" className="btn btn-secondary" onClick={onListo}>Cancelar</button>
      </div>
    </form>
  );
}
