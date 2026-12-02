export interface Poliza {
  id: number;
  tipoVehiculo: string;
  placa: string;
  propietario: string;
  tipoDocumento: string;
  documento: number;
  desde: string;
  hasta: string;
  marcaLinea: string;
  cilindraje: number;
  aseguradora: string;
  edadVehiculo: number;
  capacidadToneladas: number;
  precioSoat: number;
  usoPlataforma: number;
  totalPagar: number;
  activo: boolean;
  telefono: string | null;
  email: string | null;
  notas: string | null;
}

export interface PolizaUpdateDTO {
  tipoVehiculo?: string;
  placa?: string;
  propietario?: string;
  tipoDocumento?: string;
  documento?: number;
  desde?: string;
  hasta?: string;
  marcaLinea?: string;
  cilindraje?: number;
  aseguradora?: string;
  edadVehiculo?: number;
  capacidadToneladas?: number;
  usoPlataforma?: number;
  telefono?: string;
  email?: string;
}

export interface AlertaRecordatorio {
  polizaId: number;
  placa: string;
  propietario: string;
  telefono: string | null;
  email: string | null;
  fechaVencimiento: string;
  tipoRecordatorio: 'MES_1' | 'DIAS_5' | 'DIA_1' | 'HOY';
  etiqueta: string;
  fechaProgramada: string;
  diasTranscurridos: number;
  enviadoEmail: boolean;
  enviadoWhatsapp: boolean;
  mensajeAlerta: string;
  whatsappUrl: string | null;
}

export interface ConfiguracionTarifa {
  id?: number;
  nombre: string;
  valor: number;
  activo: boolean;
}

export interface PerfilUsuario {
  id: number;
  email: string;
  username: string;
  rol: string;
}

export interface ActualizarPerfilDTO {
  username: string;
  email: string;
  /** Solo se envía al cambiar el correo. */
  currentPassword?: string;
}

export interface RegistroUsuarioDTO {
  email: string;
  username: string;
  password: string;
  rol: string;
}

export interface UsuarioSistema {
  id: number;
  email: string;
  username: string;
  rol: string;
  estado?: boolean;
}

export interface PolizaDocumento {
  id: number;
  polizaId: number;
  nombreOriginal: string;
  tamanoBytes: number;
  sha256: string;
  subidoPor: string;
  /** Fecha y hora del servidor (UTC), sin zona horaria. */
  subidoEn: string;
}

export interface EstadoWhatsapp {
  /** El servicio tiene su clave configurada. */
  configurado: boolean;
  /** El servicio de WhatsApp respondió. */
  disponible: boolean;
  /** Hay un número vinculado y listo para enviar. */
  conectado: boolean;
  reiniciando: boolean;
  qrDisponible: boolean;
  /** Los recordatorios programados también salen por WhatsApp. */
  automatico: boolean;
}
