import { useState } from 'react';
import { Check, Plus, StickyNote } from 'lucide-react';
import { api } from '../../services/api';
import type { Poliza } from '../../types/soat';
import { alertasSwal } from '../../utils/alerts';
import { SUGERENCIAS_NOTAS, agregarFrase, frasePresente, quitarFrase } from '../../utils/notasSugeridas';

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
  const filas = Math.min(8, Math.max(3, texto.split('\n').length + 1));

  /** Un toque agrega la frase a la nota; otro toque sobre la misma la quita. */
  const alternarFrase = (frase: string) => {
    if (frasePresente(texto, frase)) {
      setTexto(quitarFrase(texto, frase));
      return;
    }
    const nuevo = agregarFrase(texto, frase);
    if (nuevo.length > MAX_NOTAS) {
      void alertasSwal.toast('warning', `La nota no puede pasar de ${MAX_NOTAS} caracteres`);
      return;
    }
    setTexto(nuevo);
  };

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
    <section aria-labelledby={`notas-titulo-${polizaId}`} className="notas-seccion">
      <header className="notas-encabezado">
        <div className="notas-encabezado-texto">
          <span className="notas-icono">
            <StickyNote size={15} />
          </span>
          <div className="min-w-0">
            <h3 id={`notas-titulo-${polizaId}`} className="notas-titulo">
              Notas
            </h3>
            <p className="notas-subtitulo">Solo las ve el equipo; no se envían al cliente.</p>
          </div>
        </div>
        <span className="notas-contador">
          {texto.length}/{MAX_NOTAS}
        </span>
      </header>

      <div className="notas-cuerpo">
        <div className="notas-grupos">
          {SUGERENCIAS_NOTAS.map((grupo) => (
            <div key={grupo.titulo} className={`notas-grupo notas-grupo--${grupo.tono}`}>
              <span className="notas-grupo-titulo">{grupo.titulo}</span>
              <div className="notas-frases">
                {grupo.frases.map((frase) => {
                  const elegida = frasePresente(texto, frase);
                  return (
                    <button
                      key={frase}
                      type="button"
                      aria-pressed={elegida}
                      title={elegida ? 'Quitar de la nota' : 'Agregar a la nota'}
                      onClick={() => alternarFrase(frase)}
                      className="notas-frase"
                    >
                      {elegida ? <Check size={12} /> : <Plus size={12} />}
                      {frase}
                    </button>
                  );
                })}
              </div>
            </div>
          ))}
        </div>

        <textarea
          id={`notas-poliza-${polizaId}`}
          aria-label="Notas de la póliza"
          value={texto}
          onChange={(e) => setTexto(e.target.value)}
          maxLength={MAX_NOTAS}
          rows={filas}
          placeholder="Toca una frase de arriba o escribe aquí cualquier dato extra de este SOAT: por ejemplo, que el propietario es otra persona."
          className="notas-texto"
        />

        <div className="notas-pie">
          <span className="notas-ayuda">
            {hayCambios ? 'Tienes cambios sin guardar.' : 'Toca una frase otra vez para quitarla.'}
          </span>
          <button type="button" disabled={!hayCambios || guardando} onClick={guardar} className="notas-guardar">
            {guardando ? 'Guardando…' : 'Guardar notas'}
          </button>
        </div>
      </div>
    </section>
  );
}
