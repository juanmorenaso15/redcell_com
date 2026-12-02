/**
 * Frases frecuentes para las notas de una póliza. Para agregar una, basta con sumarla a la lista
 * de su grupo; para un grupo nuevo, agrega otro elemento con su título y su color.
 */
export type TonoSugerencia = 'error' | 'asesor';

export interface GrupoSugerencias {
  titulo: string;
  tono: TonoSugerencia;
  frases: string[];
}

export const SUGERENCIAS_NOTAS: GrupoSugerencias[] = [
  {
    titulo: 'Errores',
    tono: 'error',
    frases: [
      'Error de pasajeros',
      'Error de carga',
      'Error de RUNT Placa y Cédula no Coinciden',
    ],
  },
  {
    titulo: 'Asesor',
    tono: 'asesor',
    frases: ['Asesor 8A', 'Asesor Conautos', 'Asesor Arles'],
  },
];

const lineasDe = (texto: string) => texto.split(/\r?\n/);
const igual = (a: string, b: string) => a.trim().toLowerCase() === b.trim().toLowerCase();

/** ¿La nota ya tiene esta frase en una línea propia? */
export function frasePresente(texto: string, frase: string): boolean {
  return lineasDe(texto).some((linea) => igual(linea, frase));
}

/** Agrega la frase en una línea nueva al final, sin tocar lo que ya está escrito. */
export function agregarFrase(texto: string, frase: string): string {
  const base = texto.replace(/\s+$/, '');
  return base === '' ? frase : `${base}\n${frase}`;
}

/** Quita la frase (la línea completa) y deja el resto de la nota como estaba. */
export function quitarFrase(texto: string, frase: string): string {
  return lineasDe(texto)
    .filter((linea) => !igual(linea, frase))
    .join('\n')
    .replace(/^\s*\n/, '')
    .replace(/\s+$/, '');
}
