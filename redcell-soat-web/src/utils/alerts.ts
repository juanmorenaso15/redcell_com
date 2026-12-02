import Swal from 'sweetalert2';

const baseSwal = Swal.mixin({
  confirmButtonColor: '#0F172A',
  cancelButtonColor: '#64748B',
  customClass: {
    popup: 'rounded-2xl border border-[#E2E8F0] shadow-sm',
    title: 'text-lg font-bold text-[#0F172A]',
    htmlContainer: 'text-sm text-[#475569]',
    confirmButton: 'rounded-lg px-4 py-2 text-xs font-semibold',
    cancelButton: 'rounded-lg px-4 py-2 text-xs font-semibold',
  },
});

// Usar siempre `titleText` y `text`: SweetAlert2 interpreta `title` y `html` como HTML
// y los mensajes incluyen datos de la base (placa, usuario, correo).
export const alertasSwal = {
  exito: (titulo: string, texto?: string) =>
    baseSwal.fire({
      icon: 'success',
      titleText: titulo,
      text: texto,
      confirmButtonColor: '#16A34A',
      timer: 2600,
      timerProgressBar: true,
    }),

  error: (titulo: string, texto?: string) =>
    baseSwal.fire({
      icon: 'error',
      titleText: titulo,
      text: texto || 'Ocurrió un error inesperado.',
      confirmButtonColor: '#DC2626',
    }),

  advertencia: (titulo: string, texto?: string) =>
    baseSwal.fire({
      icon: 'warning',
      titleText: titulo,
      text: texto,
      confirmButtonColor: '#D97706',
    }),

  confirmar: async (
    titulo: string,
    texto: string,
    textoConfirmar = 'Sí, continuar',
    peligroso = false
  ): Promise<boolean> => {
    const res = await baseSwal.fire({
      icon: peligroso ? 'warning' : 'question',
      titleText: titulo,
      text: texto,
      showCancelButton: true,
      confirmButtonText: textoConfirmar,
      cancelButtonText: 'Cancelar',
      confirmButtonColor: peligroso ? '#DC2626' : '#0F172A',
      reverseButtons: true,
    });
    return res.isConfirmed;
  },

  toast: (icon: 'success' | 'error' | 'info' | 'warning', title: string) =>
    Swal.fire({
      toast: true,
      position: 'top-end',
      icon,
      titleText: title,
      showConfirmButton: false,
      timer: 2400,
      timerProgressBar: true,
    }),
};