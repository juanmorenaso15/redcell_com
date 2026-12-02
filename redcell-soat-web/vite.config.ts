import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  // Sin VITE_API_URL, el desarrollo local envía /api a la API en el puerto 8080.
  server: { proxy: { '/api': 'http://localhost:8080' } },
})
