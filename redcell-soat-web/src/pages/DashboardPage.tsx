import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Bell,
  Calendar,
  CheckCircle2,
  Coins,
  ExternalLink,
  Eye,
  LogOut,
  Menu,
  Plus,
  ShieldCheck,
  UserPlus,
  X,
} from 'lucide-react';
import { ConfiguracionSection } from '../components/configuracion/ConfiguracionSection';
import { Sidebar, type SidebarSection } from '../components/layout/Sidebar';
import {
  construirEnlaceWhatsappDirecto,
  construirMensajeWhatsappConEmojis,
  copiarAlPortapapeles,
  DetallePolizaModal,
} from '../components/modals/DetallePolizaModal';
import { EditarPolizaModal } from '../components/modals/EditarPolizaModal';
import { SubirPdfModal } from '../components/modals/SubirPdfModal';
import { KpiCards } from '../components/polizas/KpiCards';
import { PolizasTable, type EstadoVigenciaFilter } from '../components/polizas/PolizasTable';
import { UsoPlataformaSection } from '../components/tarifas/UsoPlataformaSection';
import { UsuariosSection } from '../components/usuarios/UsuariosSection';
import { WhatsappSection } from '../components/whatsapp/WhatsappSection';
import { api } from '../services/api';
import type {
  ActualizarPerfilDTO,
  AlertaRecordatorio,
  ConfiguracionTarifa,
  PerfilUsuario,
  Poliza,
  PolizaUpdateDTO,
} from '../types/soat';
import { alertasSwal } from '../utils/alerts';
import { obtenerUsuarioSesion } from '../utils/auth';
import { formatCOP } from '../utils/format';

interface DashboardPageProps {
  onUnauthorized: () => void;
}

const PAGE_SIZE = 10;
const ZONA_COLOMBIA = 'America/Bogota';

function obtenerClaveMesActual(fecha = new Date()): string {
  const partes = new Intl.DateTimeFormat('en-CA', {
    timeZone: ZONA_COLOMBIA,
    year: 'numeric',
    month: '2-digit',
  }).formatToParts(fecha);

  const anio = partes.find((p) => p.type === 'year')?.value ?? String(fecha.getFullYear());
  const mes = partes.find((p) => p.type === 'month')?.value ?? String(fecha.getMonth() + 1).padStart(2, '0');
  return `${anio}-${mes}`;
}

function obtenerEtiquetaMesActual(fecha = new Date()): string {
  const texto = new Intl.DateTimeFormat('es-CO', {
    timeZone: ZONA_COLOMBIA,
    month: 'long',
    year: 'numeric',
  }).format(fecha);
  return texto.charAt(0).toUpperCase() + texto.slice(1);
}

function perteneceAlMesActual(poliza: Poliza, claveMesActual: string): boolean {
  const registro = poliza as unknown as Record<string, unknown>;
  const camposFecha = [
    registro.fechaRegistro,
    registro.fechaCreacion,
    registro.creadoEn,
    registro.createdAt,
    registro.fechaExpedicion,
    poliza.desde,
  ];

  for (const valor of camposFecha) {
    if (typeof valor === 'string' && valor.trim().length >= 7) {
      const clave = valor.trim().slice(0, 7);
      if (/^\d{4}-\d{2}$/.test(clave)) {
        return clave === claveMesActual;
      }
    }
  }

  return false;
}

function resolverPolizaParaAlerta(
  alerta: AlertaRecordatorio,
  catalogoPolizas: Poliza[]
): Poliza {
  const porId = catalogoPolizas.find((p) => p.id === alerta.polizaId);
  if (porId) return porId;

  const placaNormalizada = alerta.placa?.trim().toUpperCase();
  if (placaNormalizada) {
    const porPlaca = catalogoPolizas.find(
      (p) => p.placa?.trim().toUpperCase() === placaNormalizada
    );
    if (porPlaca) return porPlaca;
  }

  return {
    id: alerta.polizaId,
    tipoVehiculo: '',
    placa: alerta.placa,
    propietario: alerta.propietario ?? '',
    tipoDocumento: '',
    documento: 0,
    desde: '',
    hasta: alerta.fechaVencimiento,
    marcaLinea: '',
    cilindraje: 0,
    aseguradora: '',
    edadVehiculo: 0,
    capacidadToneladas: 0,
    precioSoat: 0,
    usoPlataforma: 0,
    totalPagar: 0,
    activo: true,
    telefono: alerta.telefono ?? null,
    email: alerta.email ?? null,
    notas: null,
  };
}

export function DashboardPage({ onUnauthorized }: DashboardPageProps) {
  const [polizas, setPolizas] = useState<Poliza[]>([]);
  const [todasPolizasActivas, setTodasPolizasActivas] = useState<Poliza[]>([]);
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [totalElements, setTotalElements] = useState(0);

  const [alertas, setAlertas] = useState<AlertaRecordatorio[]>([]);
  const [tarifas, setTarifas] = useState<ConfiguracionTarifa[]>([]);
  const [perfil, setPerfil] = useState<PerfilUsuario | null>(null);
  const [loading, setLoading] = useState(false);
  const [loadingPerfil, setLoadingPerfil] = useState(false);
  const [sesionTick, setSesionTick] = useState(0);
  const [search, setSearch] = useState('');
  const [aseguradoraFilter, setAseguradoraFilter] = useState('TODAS');
  const [tipoVehiculoFilter, setTipoVehiculoFilter] = useState('TODOS');
  const [vigenciaFilter, setVigenciaFilter] = useState<EstadoVigenciaFilter>('TODOS');
  const [soloPendientesWhatsapp] = useState(false);
  const [feedback, setFeedback] = useState<string | null>(null);
  const [activeSection, setActiveSection] = useState<SidebarSection>('polizas');
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);
  const [isDesktop, setIsDesktop] = useState<boolean>(() =>
    typeof window !== 'undefined' ? window.innerWidth >= 768 : true
  );

  const [uploadOpen, setUploadOpen] = useState(false);
  const [viewingPoliza, setViewingPoliza] = useState<Poliza | null>(null);
  const [editingPoliza, setEditingPoliza] = useState<Poliza | null>(null);
  const [markingKey, setMarkingKey] = useState<string | null>(null);

  const usuario = useMemo(() => obtenerUsuarioSesion(), [sesionTick]);
  const esAdmin = (perfil?.rol ?? usuario.rol).trim().toUpperCase().replace(/^ROLE_/, '') === 'ADMIN';

  useEffect(() => {
    const actualizarViewport = () => {
      setIsDesktop(window.innerWidth >= 768);
      if (window.innerWidth >= 768) {
        setMobileMenuOpen(false);
      }
    };
    window.addEventListener('resize', actualizarViewport);
    return () => window.removeEventListener('resize', actualizarViewport);
  }, []);

  const cargarPolizasPaginadas = useCallback(
    async (targetPage = page) => {
      setLoading(true);
      try {
        const pageData = await api.listarPolizasPaginadas({
          page: targetPage,
          size: PAGE_SIZE,
          q: search,
          aseguradora: aseguradoraFilter,
          tipoVehiculo: tipoVehiculoFilter,
          vigencia: vigenciaFilter,
          soloActivas: true,
          sortBy: 'hasta',
          sortDir: 'asc',
        });

        if (Array.isArray(pageData)) {
          const ordenadas = [...pageData].sort((a, b) =>
            String(a.hasta ?? '9999-12-31').localeCompare(String(b.hasta ?? '9999-12-31'))
          );
          setPolizas(ordenadas);
          setPage(0);
          setTotalPages(ordenadas.length > 0 ? 1 : 0);
          setTotalElements(ordenadas.length);
        } else {
          const content = Array.isArray(pageData?.content) ? pageData.content : [];
          const ordenadas = [...content].sort((a, b) =>
            String(a.hasta ?? '9999-12-31').localeCompare(String(b.hasta ?? '9999-12-31'))
          );
          setPolizas(ordenadas);
          setPage(typeof pageData?.number === 'number' ? pageData.number : 0);
          setTotalPages(typeof pageData?.totalPages === 'number' ? pageData.totalPages : 0);
          setTotalElements(
            typeof pageData?.totalElements === 'number' ? pageData.totalElements : ordenadas.length
          );
        }
      } catch (err: unknown) {
        // Una sesión vencida (401) la cierra el cliente de la API.
        setFeedback(err instanceof Error ? err.message : 'Error cargando pólizas');
      } finally {
        setLoading(false);
      }
    },
    [page, search, aseguradoraFilter, tipoVehiculoFilter, vigenciaFilter]
  );

  const cargarDatosComplementarios = useCallback(async () => {
    setLoadingPerfil(true);
    try {
      const [listaActivas, listaAlertas, listaTarifas, perfilUsuario] = await Promise.all([
        api.listarPolizas().catch(() => []),
        api.obtenerAlertas().catch(() => []),
        api.listarTarifas().catch(() => []),
        api.obtenerPerfil().catch(() => null),
      ]);
      setTodasPolizasActivas(Array.isArray(listaActivas) ? listaActivas : []);
      setAlertas(Array.isArray(listaAlertas) ? listaAlertas : []);
      setTarifas(Array.isArray(listaTarifas) ? listaTarifas : []);
      if (perfilUsuario) {
        setPerfil(perfilUsuario);
        setSesionTick((t) => t + 1);
      }
    } finally {
      setLoadingPerfil(false);
    }
  }, []);

  const cargarDatos = useCallback(async () => {
    await Promise.all([cargarPolizasPaginadas(page), cargarDatosComplementarios()]);
  }, [cargarPolizasPaginadas, cargarDatosComplementarios, page]);

  useEffect(() => {
    cargarPolizasPaginadas(page);
  }, [cargarPolizasPaginadas, page]);

  useEffect(() => {
    cargarDatosComplementarios();
  }, [cargarDatosComplementarios]);

  const tarifaActiva = useMemo(
    () => (Array.isArray(tarifas) ? tarifas.find((t) => Boolean(t.activo)) : undefined),
    [tarifas]
  );

  const alertasVisibles = useMemo(
    () =>
      soloPendientesWhatsapp
        ? (Array.isArray(alertas) ? alertas : []).filter((a) => !a.enviadoWhatsapp)
        : (Array.isArray(alertas) ? alertas : []),
    [alertas, soloPendientesWhatsapp]
  );

  const catalogoPolizas = useMemo(
    () => (todasPolizasActivas.length > 0 ? todasPolizasActivas : polizas),
    [todasPolizasActivas, polizas]
  );

  const handleUploadPdf = async (file: File) => {
    const res = await api.subirPdf(file);
    await alertasSwal.exito('PDF procesado', res.message || 'Póliza cargada correctamente.');
    setPage(0);
    await cargarDatos();
  };

  const handleGuardarEdicion = async (id: number, dto: PolizaUpdateDTO) => {
    const actualizada = await api.actualizarPoliza(id, dto);
    await alertasSwal.exito(
      `Póliza ${actualizada.placa} actualizada`,
      `Uso de plataforma: ${formatCOP(actualizada.usoPlataforma)} · Total: ${formatCOP(actualizada.totalPagar)}`
    );
    await cargarDatos();
  };

  /** Refleja las notas recién guardadas en el detalle abierto y en las listas, sin recargar todo. */
  const handleNotasGuardadas = (actualizada: Poliza) => {
    const conNotas = (p: Poliza) => (p.id === actualizada.id ? { ...p, notas: actualizada.notas } : p);
    setViewingPoliza((actual) => (actual ? conNotas(actual) : actual));
    setPolizas((lista) => lista.map(conNotas));
    setTodasPolizasActivas((lista) => lista.map(conNotas));
  };

  const handleEliminar = async (poliza: Poliza) => {
    const confirmado = await alertasSwal.confirmar(
      `¿Eliminar póliza ${poliza.placa}?`,
      `Se eliminará permanentemente el registro del SOAT de la placa ${poliza.placa}.`,
      'Sí, eliminar',
      true
    );
    if (!confirmado) return;

    try {
      await api.eliminarPoliza(poliza.id);
      await alertasSwal.exito('Póliza eliminada', `Se eliminó la póliza ${poliza.placa}.`);
      const nextPage = polizas.length === 1 && page > 0 ? page - 1 : page;
      setPage(nextPage);
      await cargarDatos();
    } catch (err: unknown) {
      await alertasSwal.error(
        'No se pudo eliminar',
        err instanceof Error ? err.message : 'Error al eliminar póliza'
      );
    }
  };

  const handleMarkWhatsappSent = async (polizaId: number, tipo: string) => {
    const key = `${polizaId}-${tipo}`;
    setMarkingKey(key);
    try {
      await api.marcarWhatsappEnviado(polizaId, tipo);
      await alertasSwal.toast('success', `Recordatorio (${tipo}) marcado como enviado`);
      await cargarDatos();
    } catch (err: unknown) {
      await alertasSwal.error(
        'Error al actualizar',
        err instanceof Error ? err.message : 'Error al marcar WhatsApp como enviado'
      );
    } finally {
      setMarkingKey(null);
    }
  };

  const handleEnviarEmailManual = async (poliza: Poliza) => {
    if (!poliza.email?.trim()) {
      await alertasSwal.advertencia(
        'Sin correo registrado',
        `La póliza ${poliza.placa} no tiene correo electrónico registrado.`
      );
      return;
    }
    try {
      await api.notificarPoliza(poliza.id, {
        email: poliza.email.trim(),
        gmail: true,
        whatsapp: false,
      });
      await alertasSwal.exito(
        'Correo encolado',
        `Recordatorio enviado a ${poliza.email.trim()} (Placa ${poliza.placa}).`
      );
    } catch (err: unknown) {
      await alertasSwal.error(
        'Error al enviar correo',
        err instanceof Error ? err.message : 'Error al encolar correo'
      );
    }
  };

  const handleSavePerfil = async (dto: ActualizarPerfilDTO) => {
    const actualizado = await api.actualizarPerfil(dto);
    setPerfil(actualizado);
    setSesionTick((t) => t + 1);
  };

  const mostrarErrorTarifa = (titulo: string, err: unknown) =>
    alertasSwal.error(titulo, err instanceof Error ? err.message : undefined);

  const handleCreateTarifa = async (nueva: Omit<ConfiguracionTarifa, 'id'>) => {
    try {
      await api.crearTarifa(nueva);
    } catch (err: unknown) {
      await mostrarErrorTarifa('No se pudo crear la tarifa', err);
      throw err;
    }
    await alertasSwal.exito(
      'Tarifa creada',
      `"${nueva.nombre}" guardada con valor de ${formatCOP(nueva.valor)}.`
    );
    await cargarDatos();
  };

  const handleUpdateTarifa = async (id: number, datos: Partial<ConfiguracionTarifa>) => {
    try {
      await api.actualizarTarifa(id, datos);
    } catch (err: unknown) {
      await mostrarErrorTarifa('No se pudo actualizar la tarifa', err);
      throw err;
    }
    await alertasSwal.exito('Tarifa actualizada', 'La configuración de uso de plataforma se guardó.');
    await cargarDatos();
  };

  const handleDeleteTarifa = async (id: number) => {
    const confirmado = await alertasSwal.confirmar(
      '¿Eliminar tarifa?',
      'Esta acción eliminará la tarifa seleccionada.',
      'Sí, eliminar',
      true
    );
    if (!confirmado) return;

    try {
      await api.eliminarTarifa(id);
    } catch (err: unknown) {
      await mostrarErrorTarifa('No se pudo eliminar la tarifa', err);
      return;
    }
    await alertasSwal.exito('Tarifa eliminada', 'La tarifa fue eliminada correctamente.');
    await cargarDatos();
  };

  const handleApplyTarifaToPolizas = async (valor: number, soloSinTarifa: boolean) => {
    // Se vuelve a pedir el catálogo completo: nunca se aplica sobre la página visible ni sobre datos viejos.
    let catalogo: Poliza[];
    try {
      catalogo = await api.listarPolizas();
    } catch (err: unknown) {
      await alertasSwal.error(
        'No se pudo cargar el listado de pólizas',
        err instanceof Error ? err.message : 'Intenta de nuevo en unos segundos.'
      );
      return;
    }
    const objetivos = soloSinTarifa
      ? catalogo.filter((p) => Number(p.usoPlataforma || 0) === 0)
      : catalogo;

    if (objetivos.length === 0) {
      await alertasSwal.advertencia(
        'Sin pólizas pendientes',
        'No hay pólizas con uso de plataforma en $0.'
      );
      return;
    }

    // Se envía solo el campo que cambia y en tandas pequeñas (el backend tiene pocas conexiones).
    let fallidas = 0;
    for (let i = 0; i < objetivos.length; i += 3) {
      const resultados = await Promise.allSettled(
        objetivos.slice(i, i + 3).map((p) => api.actualizarPoliza(p.id, { usoPlataforma: valor }))
      );
      fallidas += resultados.filter((r) => r.status === 'rejected').length;
    }

    if (fallidas > 0) {
      await alertasSwal.error(
        'Tarifa aplicada parcialmente',
        `No se pudieron actualizar ${fallidas} de ${objetivos.length} póliza(s).`
      );
    } else {
      await alertasSwal.exito(
        'Tarifa aplicada',
        `Uso de plataforma (${formatCOP(valor)}) aplicado a ${objetivos.length} póliza(s).`
      );
    }
    await cargarDatos();
  };

  const aseguradoras = useMemo(() => {
    const set = new Set<string>(['LA PREVISORA S.A.', 'AXA COLPATRIA', 'SEGUROS MUNDIAL']);
    catalogoPolizas.forEach((p) => {
      if (p.aseguradora?.trim()) set.add(p.aseguradora.trim());
    });
    return Array.from(set).sort();
  }, [catalogoPolizas]);

  const tiposVehiculo = useMemo(() => {
    const set = new Set<string>([
      'MOTO',
      'CICLOMOTOR',
      'MOTOCARRO',
      'AUTOS FAMILIARES',
      'CAMPEROS Y CAMIONETAS',
      'VEHICULO PARA 6 O MAS',
      'CARGA O MIXTO',
      'OFICIAL',
      'TAXI',
      'BUS',
      'BUSETA',
      'INTERMUNICIPAL',
    ]);
    catalogoPolizas.forEach((p) => {
      if (p.tipoVehiculo?.trim()) set.add(p.tipoVehiculo.trim());
    });
    return Array.from(set).sort();
  }, [catalogoPolizas]);

  const handleSearchChange = (value: string) => {
    setSearch(value);
    setPage(0);
  };

  const handleAseguradoraChange = (value: string) => {
    setAseguradoraFilter(value);
    setPage(0);
  };

  const handleTipoVehiculoChange = (value: string) => {
    setTipoVehiculoFilter(value);
    setPage(0);
  };

  const handleVigenciaChange = (value: EstadoVigenciaFilter) => {
    setVigenciaFilter(value);
    setPage(0);
  };

  const handleClearFilters = () => {
    setSearch('');
    setAseguradoraFilter('TODAS');
    setTipoVehiculoFilter('TODOS');
    setVigenciaFilter('TODOS');
    setPage(0);
  };

  const claveMesActual = obtenerClaveMesActual();
  const etiquetaMesActual = obtenerEtiquetaMesActual();

  const totalPlataformaMes = useMemo(() => {
    return catalogoPolizas
      .filter((p) => perteneceAlMesActual(p, claveMesActual))
      .reduce((acc, p) => acc + Number(p.usoPlataforma || 0), 0);
  }, [catalogoPolizas, claveMesActual]);

  const tituloHeader =
    activeSection === 'whatsapp'
      ? 'WhatsApp automático'
      : activeSection === 'configuracion'
      ? 'Configuración'
      : activeSection === 'usuarios'
        ? 'Usuarios y equipo'
        : activeSection === 'tarifas'
          ? 'Uso de plataforma'
          : activeSection === 'alertas'
            ? 'Alertas y recordatorios'
            : 'Base de datos SOAT';

  const subtituloHeader =
    activeSection === 'whatsapp'
      ? 'Vincula el número desde el que salen los recordatorios por WhatsApp.'
      : activeSection === 'configuracion'
      ? 'Gestiona tu perfil de usuario y contraseña.'
      : activeSection === 'usuarios'
        ? 'Registra nuevos administradores u operadores para acceder a RedCell SOAT.'
        : activeSection === 'tarifas'
          ? 'Administra las tarifas de uso de plataforma y aplícalas a las pólizas.'
          : activeSection === 'alertas'
            ? 'Revisa y gestiona las alertas de vencimiento programadas.'
            : 'Consulta, carga PDFs, edita pólizas y gestiona uso de plataforma y recordatorios.';

  const botonUsuarioConfig = (
    <button
      type="button"
      onClick={() => setActiveSection('configuracion')}
      title="Abrir configuración de perfil"
      className={
        activeSection === 'configuracion'
          ? 'flex items-center gap-2.5 px-3.5 py-2 rounded-xl bg-[#F1F5F9] border border-[#0F172A] shadow-sm shrink-0 cursor-pointer text-left w-full sm:w-auto'
          : 'flex items-center gap-2.5 px-3.5 py-2 rounded-xl bg-white border border-[#E2E8F0] hover:bg-[#F8FAFC] shadow-sm shrink-0 cursor-pointer text-left w-full sm:w-auto'
      }
    >
      <img
        src="/logo-redcell.png"
        alt={usuario.nombre}
        className="h-8 w-8 rounded-full object-contain bg-[#F8FAFC] p-1 border border-[#E2E8F0] shrink-0"
        onError={(e) => {
          (e.currentTarget as HTMLImageElement).style.display = 'none';
        }}
      />
      <div className="leading-tight whitespace-nowrap min-w-0">
        <div className="text-xs font-bold text-[#0F172A] truncate">{usuario.nombre}</div>
        <div className="text-[11px] text-[#64748B] truncate">
          {usuario.rol} ·{' '}
          <span className="font-medium text-[#0F172A]">{usuario.username}</span>
        </div>
      </div>
    </button>
  );

  return (
    <div className="min-h-screen flex flex-col md:flex-row bg-[#F8FAFC] text-[#0F172A] w-full">
      <div className="flex md:hidden items-center justify-between gap-2 px-4 py-3 bg-white border-b border-[#E2E8F0] w-full">
        <div className="flex items-center gap-2.5 min-w-0">
          <button
            type="button"
            onClick={() => setMobileMenuOpen(true)}
            aria-label="Abrir menú"
            className="p-2 rounded-lg border border-[#E2E8F0] bg-white text-[#0F172A] hover:bg-[#F8FAFC] cursor-pointer shrink-0"
          >
            <Menu size={18} />
          </button>
          <img
            src="/logo-redcell.png"
            alt="RedCell"
            className="h-8 w-auto object-contain shrink-0"
            onError={(e) => {
              (e.currentTarget as HTMLImageElement).style.display = 'none';
            }}
          />
          <span className="font-bold text-sm leading-tight font-headline truncate">
            RedCell SOAT
          </span>
        </div>

        <button
          type="button"
          onClick={onUnauthorized}
          className="inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg border border-[#E2E8F0] bg-white text-xs font-semibold text-[#64748B] hover:text-[#DC2626] cursor-pointer shrink-0"
        >
          <LogOut size={14} />
          Salir
        </button>
      </div>

      <Sidebar
        activeSection={activeSection}
        onSelectSection={setActiveSection}
        alertasCount={alertas.length}
        tarifaActivaValor={tarifaActiva?.valor}
        esAdmin={esAdmin}
        onLogout={onUnauthorized}
        mobileOpen={mobileMenuOpen}
        onCloseMobile={() => setMobileMenuOpen(false)}
      />

      <main
        style={{
          paddingLeft: isDesktop ? '19.5rem' : '1rem',
          paddingRight: isDesktop ? '2rem' : '1rem',
          paddingTop: isDesktop ? '2rem' : '1.25rem',
          paddingBottom: isDesktop ? '2.5rem' : '2rem',
        }}
        className="flex-1 min-w-0 max-w-none w-full"
      >
        <div className="w-full px-0 sm:px-2 lg:px-4 space-y-6">
          <header className="flex flex-col sm:flex-row sm:flex-wrap sm:items-center sm:justify-between gap-4 pt-1">
            <div className="min-w-0">
              <h1 className="text-xl sm:text-2xl font-bold text-[#0F172A] m-0 font-headline">
                {tituloHeader}
              </h1>
              <p className="text-xs sm:text-sm text-[#64748B] mt-1.5 mb-0">{subtituloHeader}</p>
            </div>

            <div className="block sm:hidden">{botonUsuarioConfig}</div>

            <div className="flex flex-wrap items-center gap-2.5">
              <div className="flex flex-wrap items-center gap-2 w-full sm:w-auto">
                <button
                  type="button"
                  onClick={() => setActiveSection('polizas')}
                  className={
                    activeSection === 'polizas'
                      ? 'inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-lg text-xs sm:text-sm font-semibold whitespace-nowrap cursor-pointer border border-[#0F172A] bg-[#0F172A] text-white flex-1 sm:flex-initial'
                      : 'inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-lg text-xs sm:text-sm font-semibold whitespace-nowrap cursor-pointer border border-[#E2E8F0] bg-white text-[#0F172A] hover:bg-[#F1F5F9] flex-1 sm:flex-initial'
                  }
                >
                  <ShieldCheck size={16} className="shrink-0" />
                  Pólizas ({totalElements})
                </button>

                <button
                  type="button"
                  onClick={() => setActiveSection('alertas')}
                  className={
                    activeSection === 'alertas'
                      ? 'inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-lg text-xs sm:text-sm font-semibold whitespace-nowrap cursor-pointer border border-[#D97706] bg-[#D97706] text-white flex-1 sm:flex-initial'
                      : 'inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-lg text-xs sm:text-sm font-semibold whitespace-nowrap cursor-pointer border border-[#E2E8F0] bg-white text-[#0F172A] hover:bg-[#F1F5F9] flex-1 sm:flex-initial'
                  }
                >
                  <Bell size={16} className="shrink-0" />
                  Alertas ({alertas.length})
                </button>

                <button
                  type="button"
                  onClick={() => setActiveSection('tarifas')}
                  className={
                    activeSection === 'tarifas'
                      ? 'inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-lg text-xs sm:text-sm font-semibold whitespace-nowrap cursor-pointer border border-[#16A34A] bg-[#16A34A] text-white flex-1 sm:flex-initial'
                      : 'inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-lg text-xs sm:text-sm font-semibold whitespace-nowrap cursor-pointer border border-[#E2E8F0] bg-white text-[#0F172A] hover:bg-[#F1F5F9] flex-1 sm:flex-initial'
                  }
                >
                  <Coins size={16} className="shrink-0" />
                  Uso de plataforma
                </button>

                <button
                  type="button"
                  onClick={() => setActiveSection('usuarios')}
                  className={
                    activeSection === 'usuarios'
                      ? 'inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-lg text-xs sm:text-sm font-semibold whitespace-nowrap cursor-pointer border border-[#0F172A] bg-[#0F172A] text-white flex-1 sm:flex-initial'
                      : 'inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-lg text-xs sm:text-sm font-semibold whitespace-nowrap cursor-pointer border border-[#E2E8F0] bg-white text-[#0F172A] hover:bg-[#F1F5F9] flex-1 sm:flex-initial'
                  }
                >
                  <UserPlus size={16} className="shrink-0" />
                  Usuarios
                </button>

                <button
                  type="button"
                  onClick={() => setUploadOpen(true)}
                  className="inline-flex items-center justify-center gap-1.5 px-3.5 py-2 rounded-lg bg-[#DC2626] hover:bg-[#B91C1C] text-white text-xs sm:text-sm font-semibold whitespace-nowrap cursor-pointer border-0 w-full sm:w-auto"
                >
                  <Plus size={16} className="shrink-0" />
                  Subir SOAT PDF
                </button>
              </div>

              <div className="hidden sm:block">{botonUsuarioConfig}</div>
            </div>
          </header>

          {feedback && (
            <div className="px-4 py-3 rounded-xl bg-white border border-[#E2E8F0] flex items-center justify-between gap-3 text-sm">
              <span>{feedback}</span>
              <button
                type="button"
                onClick={() => setFeedback(null)}
                className="text-[#64748B] hover:text-[#0F172A] bg-transparent border-0 cursor-pointer shrink-0"
              >
                <X size={16} />
              </button>
            </div>
          )}

          <KpiCards
            totalPolizas={totalElements}
            totalPlataformaMes={totalPlataformaMes}
            etiquetaMes={etiquetaMesActual}
          />

          {activeSection === 'polizas' ? (
            <PolizasTable
              polizas={polizas}
              totalCount={totalElements}
              page={page}
              pageSize={PAGE_SIZE}
              totalPages={totalPages}
              onPageChange={(newPage) => setPage(newPage)}
              loading={loading}
              search={search}
              onSearchChange={handleSearchChange}
              aseguradoraFilter={aseguradoraFilter}
              onAseguradoraChange={handleAseguradoraChange}
              aseguradoras={aseguradoras}
              tipoVehiculoFilter={tipoVehiculoFilter}
              onTipoVehiculoChange={handleTipoVehiculoChange}
              tiposVehiculo={tiposVehiculo}
              vigenciaFilter={vigenciaFilter}
              onVigenciaChange={handleVigenciaChange}
              onClearFilters={handleClearFilters}
              onView={(p) => setViewingPoliza(p)}
              onEdit={(p) => setEditingPoliza(p)}
              onDelete={handleEliminar}
            />
          ) : activeSection === 'tarifas' ? (
            <UsoPlataformaSection
              tarifas={tarifas}
              polizas={catalogoPolizas}
              loading={loading}
              onCreateTarifa={handleCreateTarifa}
              onUpdateTarifa={handleUpdateTarifa}
              onDeleteTarifa={handleDeleteTarifa}
              onApplyTarifaToPolizas={handleApplyTarifaToPolizas}
            />
          ) : activeSection === 'whatsapp' && esAdmin ? (
            <WhatsappSection />
          ) : activeSection === 'usuarios' ? (
            <UsuariosSection onIrAConfiguracion={() => setActiveSection('configuracion')} />
          ) : activeSection === 'configuracion' ? (
            <ConfiguracionSection
              perfil={perfil}
              loadingPerfil={loadingPerfil}
              tarifaActivaValor={tarifaActiva?.valor}
              onSavePerfil={handleSavePerfil}
              onCerrarSesion={onUnauthorized}
              onIrATarifas={() => setActiveSection('tarifas')}
            />
          ) : (
            <section className="bg-white border border-[#E2E8F0] rounded-xl p-4 sm:p-5 space-y-4">
              <div className="flex flex-wrap items-center justify-between gap-3 pb-3.5 border-b border-[#E2E8F0]">
                <div>
                  <h2 className="text-base font-bold m-0 font-headline">
                    Alertas y recordatorios de vencimiento
                  </h2>
                  <p className="text-xs text-[#64748B] mt-0.7 mb-4">
                    Ventanas: 1 mes, 5 días, 1 día y mismo día. Enviar WhatsApp copia el mensaje y abre el chat.
                  </p>
                </div>
              </div>

              {alertasVisibles.length === 0 ? (
                <p className="text-sm text-[#64748B] text-center py-6 m-0">
                  {soloPendientesWhatsapp
                    ? 'No hay alertas pendientes de WhatsApp con este filtro.'
                    : 'No hay alertas pendientes en este momento.'}
                </p>
              ) : (
                <div className="alertas-grid">
                  {alertasVisibles.map((alerta) => {
                    const key = `${alerta.polizaId}-${alerta.tipoRecordatorio}`;
                    const polizaResuelta = resolverPolizaParaAlerta(alerta, catalogoPolizas);
                    const tienePolizaEnCatalogo = catalogoPolizas.some(
                      (p) => p.id === polizaResuelta.id
                    );
                    const mensajeAlertaEmojis = construirMensajeWhatsappConEmojis(
                      polizaResuelta,
                      alerta.etiqueta
                    );
                    const telefonoWa = polizaResuelta.telefono || alerta.telefono;
                    const waLink = construirEnlaceWhatsappDirecto(telefonoWa, mensajeAlertaEmojis);

                    return (
                      <div
                        key={key}
                        className="rounded-xl border border-[#E2E8F0] bg-[#F8FAFC] p-4 flex flex-col justify-between gap-3.5 min-w-0"
                      >
                        <div className="space-y-2 min-w-0">
                          <div className="flex items-center justify-between gap-2">
                            <div className="flex items-center gap-2 min-w-0">
                              <span className="font-bold text-sm text-[#0F172A] font-headline">
                                {alerta.placa}
                              </span>
                              {tienePolizaEnCatalogo && (
                                <button
                                  type="button"
                                  onClick={() => setViewingPoliza(polizaResuelta)}
                                  title="Ver detalle del SOAT"
                                  aria-label={`Ver detalle del SOAT de la placa ${alerta.placa}`}
                                  className="inline-flex items-center justify-center text-[#64748B] hover:text-[#0F172A] bg-white border border-[#E2E8F0] rounded p-1 cursor-pointer"
                                >
                                  <Eye size={12} />
                                </button>
                              )}
                            </div>

                            <span className="px-2.5 py-0.5 rounded-full text-[11px] font-semibold bg-amber-100 text-[#92400E] truncate">
                              {alerta.etiqueta}
                            </span>
                          </div>

                          <div className="text-xs font-semibold text-[#0F172A] truncate">
                            {polizaResuelta.propietario || alerta.propietario || 'Cliente'}
                          </div>

                          <div className="text-[11px] text-[#64748B] flex items-center justify-between gap-2">
                            <span className="inline-flex items-center gap-1.5">
                              <Calendar size={11} className="shrink-0" />
                              <span>
                                Vence: <strong className="text-[#0F172A]">{alerta.fechaVencimiento}</strong>
                              </span>
                            </span>
                            <span>{alerta.diasTranscurridos}d</span>
                          </div>

                          <div className="text-[11px] text-[#64748B] flex items-center justify-between gap-2">
                            <span>Prog: {alerta.fechaProgramada}</span>
                            <span>
                              WA:{' '}
                              <strong
                                className={alerta.enviadoWhatsapp ? 'text-[#15803D]' : 'text-[#D97706]'}
                              >
                                {alerta.enviadoWhatsapp ? 'Enviado' : 'Pendiente'}
                              </strong>
                            </span>
                          </div>
                        </div>

                        <div className="flex items-center gap-2.5 pt-3 border-t border-[#E2E8F0]">
                          {waLink ? (
                            <a
                              href={waLink}
                              target="_blank"
                              rel="noreferrer"
                              onClick={async (e) => {
                                e.preventDefault();
                                let mensajeFinal = mensajeAlertaEmojis;
                                let linkFinal = waLink;

                                if (!tienePolizaEnCatalogo && alerta.placa) {
                                  const resBusqueda = await api
                                    .listarPolizasPaginadas({
                                      page: 0,
                                      size: 1,
                                      q: alerta.placa,
                                      soloActivas: true,
                                    })
                                    .catch(() => null);
                                  const polizaFresca = resBusqueda?.content?.find(
                                    (p) =>
                                      p.id === alerta.polizaId ||
                                      p.placa?.trim().toUpperCase() ===
                                        alerta.placa.trim().toUpperCase()
                                  );
                                  if (polizaFresca) {
                                    mensajeFinal = construirMensajeWhatsappConEmojis(
                                      polizaFresca,
                                      alerta.etiqueta
                                    );
                                    linkFinal =
                                      construirEnlaceWhatsappDirecto(
                                        polizaFresca.telefono || telefonoWa,
                                        mensajeFinal
                                      ) ?? waLink;
                                  }
                                }

                                await copiarAlPortapapeles(mensajeFinal);
                                window.open(linkFinal, '_blank', 'noopener,noreferrer');
                              }}
                              className="inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-lg bg-[#16A34A] hover:bg-[#15803D] text-white text-xs font-semibold flex-1 whitespace-nowrap"
                              style={{ textDecoration: 'none' }}
                            >
                              <ExternalLink size={12} className="shrink-0" />
                              WhatsApp
                            </a>
                          ) : (
                            <span className="text-[11px] text-[#64748B] flex-1 truncate">
                              Sin teléfono
                            </span>
                          )}

                          {!alerta.enviadoWhatsapp ? (
                            <button
                              type="button"
                              disabled={markingKey === key}
                              onClick={() =>
                                handleMarkWhatsappSent(alerta.polizaId, alerta.tipoRecordatorio)
                              }
                              className="inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-lg border border-[#E2E8F0] bg-white hover:bg-[#F1F5F9] text-xs font-semibold text-[#0F172A] cursor-pointer whitespace-nowrap"
                            >
                              <CheckCircle2 size={12} className="text-[#16A34A] shrink-0" />
                              {markingKey === key ? '...' : 'Marcar'}
                            </button>
                          ) : (
                            <span className="inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg bg-emerald-50 text-[#15803D] text-[11px] font-semibold whitespace-nowrap">
                              <CheckCircle2 size={12} className="shrink-0" /> Enviado
                            </span>
                          )}
                        </div>
                      </div>
                    );
                  })}
                </div>
              )}
            </section>
          )}
        </div>
      </main>

      <SubirPdfModal
        isOpen={uploadOpen}
        onClose={() => setUploadOpen(false)}
        onUpload={handleUploadPdf}
      />

      <DetallePolizaModal
        poliza={viewingPoliza}
        alertas={alertas}
        onClose={() => setViewingPoliza(null)}
        onEdit={(p) => setEditingPoliza(p)}
        onMarkWhatsappSent={handleMarkWhatsappSent}
        onSendEmail={handleEnviarEmailManual}
        onNotasGuardadas={handleNotasGuardadas}
      />

      <EditarPolizaModal
        poliza={editingPoliza}
        onClose={() => setEditingPoliza(null)}
        onSave={handleGuardarEdicion}
      />
    </div>
  );
}