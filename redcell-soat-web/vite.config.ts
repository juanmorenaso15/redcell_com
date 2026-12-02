import react from '@vitejs/plugin-react'
import { defineConfig, loadEnv, type Plugin } from 'vite'

// Mismo valor por defecto que usa src/services/api.ts
const API_POR_DEFECTO = 'https://redcell-soat-api.onrender.com'

/**
 * Genera `_headers` (Cloudflare) al compilar. La política CSP solo permite conectarse
 * a la API configurada en VITE_API_URL.
 */
function cabecerasDeSeguridad(apiUrl: string): Plugin {
  return {
    name: 'redcell-cabeceras-seguridad',
    apply: 'build',
    generateBundle() {
      const apiOrigen = apiUrl.startsWith('http') ? new URL(apiUrl).origin : ''
      const csp = [
        "default-src 'self'",
        "script-src 'self'",
        // sweetalert2 inserta una etiqueta <style> en tiempo de ejecución
        "style-src 'self' 'unsafe-inline' https://fonts.googleapis.com",
        "font-src 'self' https://fonts.gstatic.com",
        "img-src 'self' data:",
        `connect-src 'self' ${apiOrigen}`.trim(),
        "object-src 'none'",
        "base-uri 'self'",
        "form-action 'self'",
        "frame-ancestors 'none'",
      ].join('; ')

      this.emitFile({
        type: 'asset',
        fileName: '_headers',
        source: [
          '/*',
          `  Content-Security-Policy: ${csp}`,
          '  X-Frame-Options: DENY',
          '  X-Content-Type-Options: nosniff',
          '  Referrer-Policy: strict-origin-when-cross-origin',
          '  Permissions-Policy: camera=(), microphone=(), geolocation=()',
          '',
        ].join('\n'),
      })
    },
  }
}

// https://vite.dev/config/
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), 'VITE_')
  return {
    plugins: [react(), cabecerasDeSeguridad(env.VITE_API_URL || API_POR_DEFECTO)],
  }
})
