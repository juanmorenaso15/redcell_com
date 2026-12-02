import { useState } from 'react';
import { StickyNote } from 'lucide-react';
import { api } from '../../services/api';
import type { Poliza } from '../../types/soat';
import { alertasSwal } from '../../utils/alerts';

export const MAX_NOTAS = 2000;

interface NotasSeccionProps {
  polizaId: number;
  /** Notas que ya tiene guardadas la póliza. */
  notasGuardadas: string | null;
  onGuardada: (poliza: Poliza) => void;
}

/** Notas internas de la póliza (por ejemplo, "el propietario real es otra persona"). No se envían al cliente. */
export function NotasSeccion({ polizaId, notasGuardadas, onGuardada }: NotasSeccionProps) {
  const [texto, setTexto] = useState(notasGuardadas ?? '');
  const [guardando, setGuardando] = useState(false);

  const hayCambios = texto.trim() !== (notasGuardadas ?? '').trim();

  const guardar = async () => {
    setGuardando(true);
    try {
      const actualizada = await api.guardarNotas(polizaId, texto);
      setTexto(actualizada.notas ?? '');
      onGuardada(actualizada);
      setGuardando(false);
      // Sin esperar: el aviso dura unos segundos y el botón no debe seguir en «Guardando…».
      void alertasSwal.toast('success', actualizada.notas ? 'Notas guardadas' : 'Notas borradas');
    } catch (err: unknown) {
      setGuardando(false);
      await alertasSwal.error(
        'No se pudieron guardar las notas',
        err instanceof Error ? err.message : 'Intenta de nuevo.'
      );
    }
  };

  return (
    <div className="border border-[#E2E8F0] rounded-xl px-4 py-2.5 bg-[#F8FAFC] mb-4">
      <label
        htmlFor={`notas-poliza-${polizaId}`}
        className="flex items-center gap-1.5 text-[11px] font-bold uppercase tracking-wide text-[#0F172A] mb-1.5"
      >
        <StickyNote size={13} className="text-[#D97706] shrink-0" />
        Notas
      </label>

      <textarea
        id={`notas-poliza-${polizaId}`}
        value={texto}
        onChange={(e) => setTexto(e.target.value)}
        maxLength={MAX_NOTAS}
        rows={3}
        placeholder="Escribe aquí cualquier dato extra de este SOAT: por ejemplo, que el propietario es otra persona."
        className="w-full rounded-lg border border-[#E2E8F0] bg-white px-3 py-2 text-xs sm:text-sm text-[#0F172A] placeholder:text-[#94A3B8] resize-y focus:outline-none focus:border-[#0E3B72]"
      />

      <div className="flex flex-wrap items-center justify-between gap-2 mt-1.5">
        <span className="text-[11px] text-[#64748B]">
          {texto.length}/{MAX_NOTAS} · Solo las ve el equipo; no se envían al cliente.
        </span>
        <button
          type="button"
          disabled={!hayCambios || guardando}
          onClick={guardar}
          className="inline-flex items-center justify-center px-3.5 py-1.5 rounded-lg bg-[#0F172A] hover:bg-[#1E293B] text-white text-xs font-semibold border-0 cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
        >
          {guardando ? 'Guardando…' : 'Guardar notas'}
        </button>
      </div>
    </div>
  );
}
