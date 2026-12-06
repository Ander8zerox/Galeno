import { useQuery } from "@tanstack/react-query";
import { Navigate, Route, Routes, useLocation, useNavigate } from "react-router-dom";
import { Blocks, BookOpen, CalendarDays, ClipboardList, CreditCard, FileUp, ImageIcon, ReceiptText, Tags, ShieldCheck, Users, UsersRound } from "lucide-react";
import { Shell, type ItemMenu } from "./components/Shell";
import { VigiaCorreoProvider } from "./features/pacientes/VigiaCorreo";
import { Bienvenida } from "./components/Bienvenida";
import { SeguridadCuenta, VerificacionDosPasos } from "./components/DosPasos";
import { api, descargarArchivo, unwrap } from "./api/client";
import { useAuth } from "./auth/AuthContext";
import { LoginPage } from "./pages/LoginPage";
import { SeleccionConsultorioPage } from "./pages/SeleccionConsultorioPage";
import { InvitacionPage } from "./pages/InvitacionPage";
import { PlataformaApp } from "./pages/PlataformaApp";
import { PartnerApp } from "./pages/PartnerApp";
import { RecuperarPage, RestablecerPage } from "./pages/RecuperarPage";
import { AvisoSuscripcion, SuscripcionPage } from "./pages/SuscripcionPage";
import { BuzonDevPage, ConfirmarRegistroPage, PoliticaDatosPage, RegistroPage, TerminosPage } from "./pages/RegistroPage";
import { PacientesPage } from "./pages/PacientesPage";
import { PacientePage } from "./pages/PacientePage";
import { EquipoPage } from "./pages/EquipoPage";
import { AgendaPage } from "./pages/AgendaPage";
import { AtencionPage } from "./pages/AtencionPage";
import { ImportarPage, LoteImportacionPage } from "./pages/ImportarPage";
import { FormatosPage } from "./pages/FormatosPage";
import { LogoProfesionalPage } from "./features/historia/LogoProfesional";
import { ModulosPage } from "./pages/ModulosPage";
import { RipsPage } from "./pages/RipsPage";
import { PreciosPage } from "./pages/PreciosPage";
import { useModuloActivo } from "./features/rips/modulos";

export function App() {
  const { me, seleccion, mfa, logout, puede, permisosCambiaron, cerrarAvisoPermisos } = useAuth();
  const location = useLocation();
  const rips = useModuloActivo("RIPS", !!me);

  // Entre la contraseña y la sesión, también al llegar desde una invitación o la confirmación del registro
  if (mfa && !location.pathname.startsWith("/plataforma") && !location.pathname.startsWith("/partner")) {
    return <VerificacionConsultorio />;
  }

  // Páginas públicas: quien las abre puede no tener cuenta todavía
  if (location.pathname === "/invitacion") return <InvitacionPage />;
  if (location.pathname.startsWith("/plataforma")) return <PlataformaApp />;
  if (location.pathname.startsWith("/partner")) return <PartnerApp />;
  if (location.pathname === "/registro") return <RegistroPage />;
  if (location.pathname === "/recuperar") return <RecuperarPage />;
  if (location.pathname === "/restablecer") return <RestablecerPage />;
  if (location.pathname === "/registro/confirmar") return <ConfirmarRegistroPage />;
  if (location.pathname === "/politica-datos") return <PoliticaDatosPage />;
  if (location.pathname === "/terminos") return <TerminosPage />;
  if (import.meta.env.DEV && location.pathname === "/dev/buzon") return <BuzonDevPage />;
  if (!me) return seleccion ? <SeleccionConsultorioPage opciones={seleccion} /> : <LoginPage />;

  const menu: ItemMenu[] = [
    ...(puede("AGENDA_GESTIONAR") ? [{ etiqueta: "Agenda", icono: CalendarDays, to: "/agenda" }] : []),
    { etiqueta: "Pacientes", icono: Users, to: "/pacientes" },
    ...(puede("EQUIPO_GESTIONAR") ? [{ etiqueta: "Equipo", icono: UsersRound, to: "/equipo" }] : []),
    ...(puede("IMPORTAR_HISTORIAS") ? [{ etiqueta: "Importar", icono: FileUp, to: "/importar" }] : []),
    ...(puede("FORMATOS_GESTIONAR") ? [{ etiqueta: "Formatos", icono: ClipboardList, to: "/formatos" }] : []),
    ...(rips && puede("RIPS_GESTIONAR") ? [{ etiqueta: "RIPS", icono: ReceiptText, to: "/rips" }] : []),
    // Sin el módulo de RIPS, la lista de precios (para el plan de tratamiento y los procedimientos) va sola
    ...(!rips && puede("RIPS_GESTIONAR") ? [{ etiqueta: "Precios", icono: Tags, to: "/precios" }] : []),
    ...(puede("MODULOS_GESTIONAR") ? [{ etiqueta: "Módulos", icono: Blocks, to: "/modulos" }] : []),
    ...(puede("SUSCRIPCION_GESTIONAR") ? [{ etiqueta: "Suscripción", icono: CreditCard, to: "/suscripcion" }] : []),
    ...(puede("HISTORIA_REGISTRAR") ? [{ etiqueta: "Mi logo", icono: ImageIcon, to: "/mi-logo" }] : []),
    { etiqueta: "Seguridad", icono: ShieldCheck, to: "/seguridad" },
    // Solo con sesión: la guía no está en la web pública
    {
      etiqueta: "Guía de uso", icono: BookOpen,
      onClick: () => descargarArchivo("/api/v1/ayuda/guia", "guia-de-uso-galenum.pdf")
        .catch((e: Error) => alert(`No se pudo descargar la guía: ${e.message}`)),
    },
  ];

  return (
    <Shell marca="Galenum" items={menu} arriba={<SelectorConsultorio />} usuario={me.nombre ?? ""} onSalir={logout}>
      <VigiaCorreoProvider>
        <AvisoSuscripcion />
        {permisosCambiaron && (
          <p className="alert alert-ok row" role="status">
            <span className="grow">Un administrador cambió sus roles en este consultorio. Ya puede usar lo que le habilitaron.</span>
            <button className="btn btn-secondary" onClick={cerrarAvisoPermisos}>Entendido</button>
          </p>
        )}
        <Bienvenida />
        <Routes>
          <Route path="/pacientes" element={<PacientesPage />} />
          <Route path="/pacientes/:id" element={<PacientePage />} />
          {puede("HISTORIA_VER") && <Route path="/pacientes/:pacienteId/atenciones/:atencionId" element={<AtencionPage />} />}
          {puede("EQUIPO_GESTIONAR") && <Route path="/equipo" element={<EquipoPage />} />}
          {puede("IMPORTAR_HISTORIAS") && <Route path="/importar" element={<ImportarPage />} />}
          {puede("IMPORTAR_HISTORIAS") && <Route path="/importar/:id" element={<LoteImportacionPage />} />}
          {puede("SUSCRIPCION_GESTIONAR") && <Route path="/suscripcion" element={<SuscripcionPage />} />}
          {puede("FORMATOS_GESTIONAR") && <Route path="/formatos" element={<FormatosPage />} />}
          {puede("MODULOS_GESTIONAR") && <Route path="/modulos" element={<ModulosPage />} />}
          {/* Sin esperar a los módulos: al recargar /rips todavía no se han cargado (el servidor exige el módulo activo) */}
          {puede("RIPS_GESTIONAR") && <Route path="/rips" element={<RipsPage />} />}
          {puede("RIPS_GESTIONAR") && <Route path="/precios" element={rips ? <Navigate to="/rips?pestana=precios" replace /> : <PreciosPage />} />}
          {puede("AGENDA_GESTIONAR") && <Route path="/agenda" element={<AgendaPage />} />}
          <Route path="/seguridad" element={<SeguridadPage />} />
          <Route path="/mi-logo" element={<LogoProfesionalPage />} />
          <Route path="*" element={<Navigate to={puede("AGENDA_GESTIONAR") ? "/agenda" : "/pacientes"} replace />} />
        </Routes>
      </VigiaCorreoProvider>
    </Shell>
  );
}

function VerificacionConsultorio() {
  const { mfa, completarMfa, terminarMfa, logout } = useAuth();
  const navigate = useNavigate();
  return (
    <VerificacionDosPasos api={api} requisito={mfa!} completar={completarMfa} onCancelar={logout}
      alTerminar={async (res) => { await terminarMfa(res); navigate("/", { replace: true }); }} />
  );
}

function SeguridadPage() {
  return (
    <>
      <div className="page-header"><h1>Seguridad</h1></div>
      <SeguridadCuenta api={api} />
    </>
  );
}

/** Muestra el consultorio actual y, si la persona tiene varios, permite cambiar. */
function SelectorConsultorio() {
  const { me, elegirConsultorio } = useAuth();
  const navigate = useNavigate();
  const varios = (me?.totalConsultorios ?? 0) > 1;
  const opciones = useQuery({
    queryKey: ["mis-consultorios"],
    enabled: varios,
    queryFn: async () => unwrap(await api.GET("/api/v1/auth/consultorios")),
  });

  if (!varios || !opciones.data) return <span className="consultorio-actual">{me?.consultorioNombre}</span>;
  return (
    <select
      className="consultorio-select"
      aria-label="Consultorio"
      value={me?.consultorioId}
      onChange={async (e) => {
        await elegirConsultorio(e.target.value);
        navigate("/pacientes");
      }}
    >
      {opciones.data.map((c) => <option key={c.consultorioId} value={c.consultorioId}>{c.nombre}</option>)}
    </select>
  );
}
