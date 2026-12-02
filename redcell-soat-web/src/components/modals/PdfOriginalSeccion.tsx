import { useEffect, useState } from 'react';
import { Download, Eye, FileText } from 'lucide-react';
import { api } from '../../services/api';
import type { PolizaDocumento } from '../../types/soat';
import { alertasSwal } from '../../utils/alerts';

interface PdfOriginalSeccionProps {
  polizaId: number;
  placa: string;
}

function formatearTamano(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(0)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

/** El servidor entrega la fecha en UTC y sin zona; se muestra en la hora del equipo. */
function formatearFecha(iso: string): string {
  const fecha = new Date(iso.endsWith('Z') ? iso : `${iso}Z`);
  if (Number.isNaN(fecha.getTime())) return iso;
  return fecha.toLocaleString('es-CO', { dateStyle: 'medium', timeStyle: 'short' });
}

/** PDF original con el que se cargó la póliza, para poder verificarlo después. */
export function PdfOriginalSeccion({ polizaId, placa }: PdfOriginalSeccionProps) {
  const [documentos, setDocumentos] = useState<PolizaDocumento[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [trabajando, setTrabajando] = useState<string | null>(null);

  useEffect(() => {
    let vigente = true;
    api
      .listarDocumentos(polizaId)
      .then((lista) => {
        if (vigente) setDocumentos(lista);
      })
      .catch((err: unknown) => {
        if (vigente) setError(err instanceof Error ? err.message : 'No se pudo consultar el PDF');
      });
    return () => {
      vigente = false;
    };
  }, [polizaId]);

  const abrir = async (doc: PolizaDocumento, descargar: boolean) => {
    setTrabajando(`${doc.id}-${descargar}`);
    try {
      const blob = await api.obtenerArchivoDocumento(doc.id, descargar);
      const url = URL.createObjectURL(blob);
      if (descargar) {
        const ancla = document.createElement('a');
        ancla.href = url;
        ancla.download = `soat-${placa.replace(/[^A-Za-z0-9-]/g, '')}.pdf`;
        document.body.appendChild(ancla);
        ancla.click();
        ancla.remove();
      } else if (!window.open(url, '_blank', 'noopener,noreferrer')) {
        await alertasSwal.advertencia(
          'Ventana bloqueada',
          'El navegador bloqueó la ventana del PDF. Usa "Descargar" o permite las ventanas emergentes.'
        );
      }
      window.setTimeout(() => URL.revokeObjectURL(url), 60_000);
    } catch (err: unknown) {
      await alertasSwal.error(
        'No se pudo abrir el PDF',
        err instanceof Error ? err.message : 'Intenta de nuevo.'
      );
    } finally {
      setTrabajando(null);
    }
  };

  return (
    <div className="border border-[#E2E8F0] rounded-xl px-4 py-2.5 bg-[#F8FAFC] mb-4">
      <div className="flex items-center gap-1.5 text-[11px] font-bold uppercase tracking-wide text-[#0F172A] mb-1.5">
        <FileText size={13} className="text-[#DC2626] shrink-0" />
        PDF original
      </div>

      {error ? (
        <p className="text-xs text-[#DC2626] m-0">{error}</p>
      ) : documentos === null ? (
        <p className="text-xs text-[#64748B] m-0">Consultando…</p>
      ) : documentos.length === 0 ? (
        <p className="text-xs text-[#64748B] m-0">
          Esta póliza no tiene PDF guardado (se cargó antes de que existiera esta función).
        </p>
      ) : (
        <div className="space-y-1.5">
          {documentos.map((doc) => (
            <div
              key={doc.id}
              className="flex flex-wrap items-center justify-between gap-2 bg-white border border-[#E2E8F0] rounded-lg px-3 py-2"
            >
              <div className="min-w-0">
                <div className="text-xs font-semibold text-[#0F172A] truncate">{doc.nombreOriginal}</div>
                <div className="text-[11px] text-[#64748B]">
                  {formatearTamano(doc.tamanoBytes)} · subido {formatearFecha(doc.subidoEn)} por {doc.subidoPor}
                </div>
              </div>
              <div className="flex items-center gap-2 shrink-0">
                <button
                  type="button"
                  disabled={trabajando !== null}
                  onClick={() => abrir(doc, false)}
                  className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg border border-[#E2E8F0] bg-white hover:bg-[#F1F5F9] text-xs font-semibold text-[#0F172A] cursor-pointer disabled:opacity-60"
                >
                  <Eye size={13} />
                  {trabajando === `${doc.id}-false` ? 'Abriendo…' : 'Ver'}
                </button>
                <button
                  type="button"
                  disabled={trabajando !== null}
                  onClick={() => abrir(doc, true)}
                  className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg border border-[#E2E8F0] bg-white hover:bg-[#F1F5F9] text-xs font-semibold text-[#0F172A] cursor-pointer disabled:opacity-60"
                >
                  <Download size={13} />
                  {trabajando === `${doc.id}-true` ? 'Descargando…' : 'Descargar'}
                </button>
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
