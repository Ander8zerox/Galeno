import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api, expectOk, unwrap, type Schemas } from "../../api/client";

type Conexion = Schemas["ConexionSiigo"];
const CLAVE = ["siigo-conexion"];
const fechaHora = new Intl.DateTimeFormat("es-CO", { dateStyle: "medium", timeStyle: "short" });

/**
 * La cuenta de Siigo Nube del consultorio, con la que Galenum emitirá la factura electrónica de salud: las credenciales
 * de la API (Siigo las verifica antes de guardarlas) y lo que lleva cada factura.
 */
export function ConexionSiigo() {
  const conexion = useQuery({ queryKey: CLAVE, queryFn: async () => unwrap(await api.GET("/api/v1/rips/siigo")) });
  if (conexion.isLoading) return <p className="muted">Cargando…</p>;
  if (conexion.error || !conexion.data) return <p className="alert alert-error">{conexion.error?.message}</p>;
  const c = conexion.data;
  return (
    <section className="stack">
      <p className="muted">
        Galenum emite la factura electrónica de salud en la cuenta de Siigo Nube del consultorio, con su resolución de
        facturación. La API de Siigo está en los planes Premium, Emprendedor e Independiente.
      </p>
      {!c.cifradoDisponible && (
        <p className="alert alert-warn">Galenum aún no puede guardar credenciales de Siigo. Escríbanos a soporte para activarlo.</p>
      )}
      {c.conectada ? <EstadoConexion conexion={c} /> : <Credenciales conexion={c} />}
      {c.conectada && c.verificadaEn && <Preferencias conexion={c} />}
    </section>
  );
}

function Credenciales({ conexion, onListo }: { conexion: Conexion; onListo?: () => void }) {
  const queryClient = useQueryClient();
  const [usuario, setUsuario] = useState(conexion.usuario ?? "");
  const [clave, setClave] = useState("");
  const conectar = useMutation({
    mutationFn: async () => unwrap(await api.PUT("/api/v1/rips/siigo/credenciales", { body: { usuario, clave } })),
    onSuccess: (c) => { setClave(""); queryClient.setQueryData(CLAVE, c); onListo?.(); },
  });
  return (
    <form className="card stack-sm" autoComplete="off" onSubmit={(e) => { e.preventDefault(); conectar.mutate(); }}>
      <h3>{conexion.conectada ? "Cambiar credenciales" : "Conectar con Siigo"}</h3>
      <p className="small muted">
        En Siigo Nube: menú Alianzas, botón «Mi credencial API». Copie el usuario y la clave de acceso. Galenum las verifica
        con Siigo antes de guardarlas y guarda la clave cifrada; nadie puede volver a verla.
      </p>
      <div className="row">
        <label>Usuario de la API
          <input className="campo-medio" required maxLength={120} value={usuario} autoComplete="off"
            onChange={(e) => setUsuario(e.target.value)} />
        </label>
        <label>Clave de acceso
          <input className="campo-medio" type="password" required maxLength={200} value={clave} autoComplete="new-password"
            onChange={(e) => setClave(e.target.value)} />
        </label>
      </div>
      {conectar.error && <p className="alert alert-error">{conectar.error.message}</p>}
      <div className="row">
        <button className="btn" disabled={conectar.isPending || !conexion.cifradoDisponible}>
          {conectar.isPending ? "Verificando con Siigo…" : "Verificar y guardar"}
        </button>
        {onListo && <button type="button" className="btn btn-secondary" onClick={onListo}>Cancelar</button>}
      </div>
    </form>
  );
}

function EstadoConexion({ conexion: c }: { conexion: Conexion }) {
  const queryClient = useQueryClient();
  const [cambiando, setCambiando] = useState(false);
  const [confirmarSalida, setConfirmarSalida] = useState(false);
  const probar = useMutation({
    mutationFn: async () => unwrap(await api.POST("/api/v1/rips/siigo/prueba")),
    onSuccess: (n) => queryClient.setQueryData(CLAVE, n),
    onError: () => queryClient.invalidateQueries({ queryKey: CLAVE }),
  });
  const desconectar = useMutation({
    mutationFn: async () => expectOk(await api.DELETE("/api/v1/rips/siigo")),
    onSuccess: () => { setConfirmarSalida(false); queryClient.invalidateQueries({ queryKey: CLAVE }); },
  });
  if (cambiando) return <Credenciales conexion={c} onListo={() => setCambiando(false)} />;
  return (
    <div className="card stack-sm">
      <div className="row between">
        <h3>Cuenta de Siigo {c.lista ? <span className="badge badge-ok">Lista para facturar</span>
          : <span className="badge">Falta elegir qué lleva cada factura</span>}</h3>
        <div className="row">
          <button className="btn-link" onClick={() => setCambiando(true)}>Cambiar credenciales</button>
          <button className="btn-link danger" onClick={() => setConfirmarSalida(true)}>Desconectar</button>
        </div>
      </div>
      <p className="small">
        Usuario de la API: <strong>{c.usuario}</strong>
        {c.verificadaEn && <span className="muted"> · verificada el {fechaHora.format(new Date(c.verificadaEn))}</span>}
      </p>
      {c.ultimoError && <p className="alert alert-error">Último error con Siigo: {c.ultimoError}</p>}
      {probar.error && !c.ultimoError && <p className="alert alert-error">{probar.error.message}</p>}
      {probar.isSuccess && !c.ultimoError && <p className="alert alert-ok">Siigo aceptó las credenciales.</p>}
      <div className="row">
        <button className="btn btn-secondary" disabled={probar.isPending} onClick={() => probar.mutate()}>
          {probar.isPending ? "Probando…" : "Probar conexión"}
        </button>
      </div>
      {confirmarSalida && (
        <div className="alert alert-warn stack-sm">
          <span>¿Desconectar la cuenta de Siigo? Se borran las credenciales guardadas y Galenum deja de poder facturar. Las
            facturas ya emitidas siguen en Siigo.</span>
          {desconectar.error && <span>{desconectar.error.message}</span>}
          <div className="row">
            <button className="btn" disabled={desconectar.isPending} onClick={() => desconectar.mutate()}>Sí, desconectar</button>
            <button className="btn btn-secondary" onClick={() => setConfirmarSalida(false)}>Cancelar</button>
          </div>
        </div>
      )}
    </div>
  );
}

/** El tipo de factura (el electrónico del sector salud), el vendedor y la forma de pago, traídos de la cuenta de Siigo. */
function Preferencias({ conexion: c }: { conexion: Conexion }) {
  const queryClient = useQueryClient();
  const catalogos = useQuery({
    queryKey: ["siigo-catalogos", c.usuario],
    retry: false,
    staleTime: 5 * 60_000,
    queryFn: async () => unwrap(await api.GET("/api/v1/rips/siigo/catalogos")),
  });
  const [form, setForm] = useState({
    comprobanteId: c.comprobante?.id?.toString() ?? "", vendedorId: c.vendedor?.id?.toString() ?? "",
    formaPagoId: c.formaPago?.id?.toString() ?? "", grupoInventarioId: c.grupoInventario?.id?.toString() ?? "",
  });
  const guardar = useMutation({
    mutationFn: async () => unwrap(await api.PUT("/api/v1/rips/siigo/preferencias", {
      body: { comprobanteId: Number(form.comprobanteId), vendedorId: Number(form.vendedorId), formaPagoId: Number(form.formaPagoId),
        grupoInventarioId: Number(form.grupoInventarioId) },
    })),
    onSuccess: (n) => queryClient.setQueryData(CLAVE, n),
  });
  const cambio = (campo: keyof typeof form) => (e: React.ChangeEvent<HTMLSelectElement>) => {
    guardar.reset();
    setForm({ ...form, [campo]: e.target.value });
  };
  return (
    <form className="card stack-sm" onSubmit={(e) => { e.preventDefault(); guardar.mutate(); }}>
      <h3>Qué lleva cada factura</h3>
      {catalogos.isLoading && <p className="muted">Consultando la cuenta de Siigo…</p>}
      {catalogos.error && (
        <p className="alert alert-error">{catalogos.error.message} <button type="button" className="btn-link" onClick={() => catalogos.refetch()}>Reintentar</button></p>
      )}
      {catalogos.data && (
        <>
          <label>Tipo de factura
            <select required value={form.comprobanteId} onChange={cambio("comprobanteId")}>
              <option value="">—</option>
              {catalogos.data.comprobantes?.map((x) => (
                <option key={x.id} value={x.id} disabled={!x.electronico}>
                  {x.nombre}{x.prefijo ? ` (${x.prefijo})` : ""}{x.electronico ? "" : " · no es electrónica"}
                </option>
              ))}
            </select>
            <span className="muted small">El de factura electrónica del sector salud, configurado en Siigo Nube con el código del prestador (REPS).</span>
          </label>
          <div className="row">
            <label>Vendedor
              <select required value={form.vendedorId} onChange={cambio("vendedorId")}>
                <option value="">—</option>
                {catalogos.data.vendedores?.map((x) => <option key={x.id} value={x.id}>{x.nombre}</option>)}
              </select>
            </label>
            <label>Forma de pago
              <select required value={form.formaPagoId} onChange={cambio("formaPagoId")}>
                <option value="">—</option>
                {catalogos.data.formasPago?.map((x) => <option key={x.id} value={x.id}>{x.nombre}</option>)}
              </select>
            </label>
          </div>
          <label>Grupo de inventario
            <select required value={form.grupoInventarioId} onChange={cambio("grupoInventarioId")}>
              <option value="">—</option>
              {catalogos.data.gruposInventario?.map((x) => <option key={x.id} value={x.id}>{x.nombre}</option>)}
            </select>
            <span className="muted small">Galenum crea en Siigo, en este grupo, los procedimientos (CUPS) que facture y que no existan, como servicios excluidos de IVA.</span>
          </label>
          {guardar.error && <p className="alert alert-error">{guardar.error.message}</p>}
          {guardar.isSuccess && <p className="alert alert-ok">Guardado. La cuenta de Siigo quedó lista para facturar.</p>}
          <div><button className="btn" disabled={guardar.isPending}>Guardar</button></div>
        </>
      )}
    </form>
  );
}
