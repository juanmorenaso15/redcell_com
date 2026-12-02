import { useCallback, useEffect, useState, type FormEvent } from 'react';
import { CheckCircle2, KeyRound, MessageCircle, QrCode, RefreshCw, WifiOff } from 'lucide-react';
import { api } from '../../services/api';
import type { EstadoWhatsapp } from '../../types/soat';
import { alertasSwal } from '../../utils/alerts';

const CADA_CUANTO_SE_CONSULTA_MS = 4_000;
const CADA_CUANTO_SE_RENUEVA_EL_QR_MS = 12_000;

/** Vinculación del número que envía los recordatorios (solo ADMIN). */
export function WhatsappSection() {
  const [estado, setEstado] = useState<EstadoWhatsapp | null>(null);
  const [errorEstado, setErrorEstado] = useState<string | null>(null);
  const [qrUrl, setQrUrl] = useState<string | null>(null);
  const [telefono, setTelefono] = useState('');
  const [codigo, setCodigo] = useState<string | null>(null);
  const [trabajando, setTrabajando] = useState(false);
  const [tickQr, setTickQr] = useState(0);

  const consultarEstado = useCallback(async () => {
    try {
      setEstado(await api.whatsappEstado());
      setErrorEstado(null);
    } catch (err: unknown) {
      setErrorEstado(err instanceof Error ? err.message : 'No se pudo consultar WhatsApp');
    }
  }, []);

  useEffect(() => {
    consultarEstado();
    const intervalo = window.setInterval(consultarEstado, CADA_CUANTO_SE_CONSULTA_MS);
    const renovarQr = window.setInterval(() => setTickQr((t) => t + 1), CADA_CUANTO_SE_RENUEVA_EL_QR_MS);
    return () => {
      window.clearInterval(intervalo);
      window.clearInterval(renovarQr);
    };
  }, [consultarEstado]);

  const hayQr = Boolean(estado?.disponible && !estado.conectado && estado.qrDisponible);

  useEffect(() => {
    if (!hayQr) return;
    let vigente = true;
    let urlNueva: string | null = null;
    api
      .whatsappQr()
      .then((blob) => {
        if (!vigente) return;
        urlNueva = URL.createObjectURL(blob);
        setQrUrl((anterior) => {
          if (anterior) URL.revokeObjectURL(anterior);
          return urlNueva;
        });
      })
      .catch(() => {
        // El QR se renueva solo; si aún no está listo se reintenta en el siguiente ciclo.
      });
    return () => {
      vigente = false;
    };
  }, [hayQr, tickQr]);

  useEffect(() => {
    return () => {
      if (qrUrl) URL.revokeObjectURL(qrUrl);
    };
  }, [qrUrl]);

  const pedirCodigo = async (e: FormEvent) => {
    e.preventDefault();
    const limpio = telefono.replace(/\D/g, '');
    if (!/^\d{10,15}$/.test(limpio)) {
      await alertasSwal.advertencia(
        'Número no válido',
        'Escribe el número con indicativo y solo dígitos, por ejemplo 573001234567.'
      );
      return;
    }
    setTrabajando(true);
    try {
      const res = await api.whatsappCodigo(limpio);
      setCodigo(res.codigo);
    } catch (err: unknown) {
      await alertasSwal.error(
        'No se pudo pedir el código',
        err instanceof Error ? err.message : undefined
      );
    } finally {
      setTrabajando(false);
    }
  };

  const reiniciar = async () => {
    const confirmado = await alertasSwal.confirmar(
      '¿Cerrar la sesión de WhatsApp?',
      'Los recordatorios por WhatsApp se detienen hasta que vincules un número de nuevo (los de correo siguen saliendo).',
      'Sí, cerrar sesión',
      true
    );
    if (!confirmado) return;
    setTrabajando(true);
    try {
      await api.whatsappReiniciar();
      setCodigo(null);
      await consultarEstado();
    } catch (err: unknown) {
      await alertasSwal.error('No se pudo cerrar la sesión', err instanceof Error ? err.message : undefined);
    } finally {
      setTrabajando(false);
    }
  };

  const conectado = Boolean(estado?.conectado);

  return (
    <section className="space-y-6">
      <div className="bg-white border border-[#E2E8F0] rounded-xl p-6 flex flex-wrap items-center justify-between gap-4">
        <div>
          <div className="inline-flex items-center gap-2 text-xs font-bold uppercase text-[#16A34A]">
            <MessageCircle size={15} />
            Envío automático por WhatsApp
          </div>
          <h2 className="text-xl font-bold mt-1 mb-0 font-headline">
            {estado === null
              ? 'Consultando…'
              : conectado
                ? 'Número vinculado'
                : estado.disponible
                  ? 'Sin número vinculado'
                  : 'Servicio no disponible'}
          </h2>
          <p className="text-xs text-[#64748B] mt-1 mb-0">
            {conectado
              ? estado?.automatico
                ? 'Los recordatorios salen solos cada día desde las 8:00 a. m., con una pausa entre mensajes. El envío manual desde el detalle de la póliza sigue disponible.'
                : 'El envío automático está desactivado en el servidor; solo funciona el envío manual.'
              : 'Mientras no haya un número vinculado, los recordatorios de WhatsApp quedan en "Alertas pendientes" para enviarlos a mano.'}
          </p>
        </div>

        <span
          className={
            conectado
              ? 'inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-semibold bg-emerald-50 text-[#15803D]'
              : 'inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-semibold bg-amber-50 text-[#B45309]'
          }
        >
          {conectado ? <CheckCircle2 size={14} /> : <WifiOff size={14} />}
          {conectado ? 'Conectado' : 'Desconectado'}
        </span>
      </div>

      {errorEstado && (
        <div className="bg-red-50 border border-[#FECACA] rounded-xl p-4 text-xs text-[#B91C1C]">{errorEstado}</div>
      )}

      {estado && !estado.configurado && (
        <div className="bg-amber-50 border border-[#FDE68A] rounded-xl p-4 text-xs text-[#92400E]">
          Falta configurar la clave del servicio de WhatsApp (WHATSAPP_API_KEY) en el servidor.
        </div>
      )}

      {estado && estado.configurado && !estado.disponible && (
        <div className="bg-amber-50 border border-[#FDE68A] rounded-xl p-4 text-xs text-[#92400E]">
          El servicio de WhatsApp no responde. Puede estar iniciando (tarda cerca de un minuto después de un reinicio).
        </div>
      )}

      {estado?.disponible && !conectado && (
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
          <div className="bg-white border border-[#E2E8F0] rounded-xl p-6 space-y-3">
            <h3 className="text-base font-bold m-0 font-headline inline-flex items-center gap-2">
              <QrCode size={16} />
              Opción 1: escanear el QR
            </h3>
            <p className="text-xs text-[#64748B] m-0">
              En el teléfono: WhatsApp → Dispositivos vinculados → Vincular un dispositivo.
            </p>
            <div className="flex items-center justify-center rounded-xl border border-[#E2E8F0] bg-[#F8FAFC] min-h-[260px]">
              {qrUrl ? (
                <img src={qrUrl} alt="Código QR para vincular WhatsApp" className="w-60 h-60 object-contain" />
              ) : (
                <span className="text-xs text-[#64748B]">
                  {estado.reiniciando ? 'Reiniciando la sesión…' : 'Generando el código QR…'}
                </span>
              )}
            </div>
          </div>

          <form onSubmit={pedirCodigo} className="bg-white border border-[#E2E8F0] rounded-xl p-6 space-y-3">
            <h3 className="text-base font-bold m-0 font-headline inline-flex items-center gap-2">
              <KeyRound size={16} />
              Opción 2: código de 8 caracteres
            </h3>
            <p className="text-xs text-[#64748B] m-0">
              Escribe el número que vas a vincular. En el teléfono: Dispositivos vinculados → Vincular con el número de
              teléfono, y escribe el código que aparece aquí.
            </p>
            <input
              type="tel"
              inputMode="numeric"
              maxLength={15}
              value={telefono}
              onChange={(e) => setTelefono(e.target.value.replace(/\D/g, ''))}
              placeholder="573001234567"
              className="w-full px-3 py-2 rounded-lg border border-[#E2E8F0] text-sm font-semibold outline-none"
            />
            <button
              type="submit"
              disabled={trabajando}
              className="inline-flex items-center gap-1.5 px-4 py-2.5 rounded-lg bg-[#16A34A] hover:bg-[#15803D] text-white text-xs font-semibold border-0 cursor-pointer disabled:opacity-60"
            >
              {trabajando ? 'Solicitando…' : 'Pedir código'}
            </button>
            {codigo && (
              <div className="text-center rounded-xl border border-[#BBF7D0] bg-[#F0FDF4] py-4">
                <div className="text-[11px] font-semibold uppercase tracking-wider text-[#15803D]">Código</div>
                <div className="text-3xl font-bold tracking-[0.25em] text-[#0F172A] font-headline">{codigo}</div>
              </div>
            )}
          </form>
        </div>
      )}

      {conectado && (
        <div className="bg-white border border-[#E2E8F0] rounded-xl p-6 flex flex-wrap items-center justify-between gap-3">
          <p className="text-xs text-[#64748B] m-0">
            Para usar otro número, cierra la sesión actual y vincula el nuevo.
          </p>
          <button
            type="button"
            onClick={reiniciar}
            disabled={trabajando}
            className="inline-flex items-center gap-1.5 px-4 py-2 rounded-lg border border-[#FECACA] bg-[#FEF2F2] hover:bg-[#FEE2E2] text-xs font-semibold text-[#DC2626] cursor-pointer disabled:opacity-60"
          >
            <RefreshCw size={14} />
            Cerrar sesión y vincular otro número
          </button>
        </div>
      )}
    </section>
  );
}
