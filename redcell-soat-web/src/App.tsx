import { useCallback, useEffect, useState } from 'react';
import { DashboardPage } from './pages/DashboardPage';
import { LoginPage } from './pages/LoginPage';
import { api } from './services/api';
import {
  EVENTO_SESION_EXPIRADA,
  leerTokenVigente,
  obtenerVencimientoLocal,
  TOKEN_KEY,
} from './utils/auth';

// setTimeout usa un entero de 32 bits: con esperas mayores dispara de inmediato.
const ESPERA_MAXIMA_MS = 2_147_483_647;

export function App() {
  const [token, setToken] = useState<string | null>(leerTokenVigente);

  const handleLogout = useCallback(() => {
    api.logout();
    setToken(null);
  }, []);

  useEffect(() => {
    // Cierre o cambio de sesión hecho desde otra pestaña.
    const sincronizar = (e: StorageEvent) => {
      if (e.key === null || e.key === TOKEN_KEY) setToken(leerTokenVigente());
    };
    window.addEventListener(EVENTO_SESION_EXPIRADA, handleLogout);
    window.addEventListener('storage', sincronizar);
    return () => {
      window.removeEventListener(EVENTO_SESION_EXPIRADA, handleLogout);
      window.removeEventListener('storage', sincronizar);
    };
  }, [handleLogout]);

  // Cierra la sesión en el momento en que vence.
  useEffect(() => {
    if (!token) return;
    let temporizador: number | undefined;
    const programar = () => {
      const vence = obtenerVencimientoLocal();
      if (vence === null) return;
      const restante = vence - Date.now();
      if (restante <= 0) {
        handleLogout();
        return;
      }
      temporizador = window.setTimeout(programar, Math.min(restante, ESPERA_MAXIMA_MS));
    };
    programar();
    return () => window.clearTimeout(temporizador);
  }, [token, handleLogout]);

  if (!token) {
    return <LoginPage onSuccess={(jwt) => setToken(jwt)} />;
  }

  // La clave reinicia el panel si otra pestaña inicia sesión con otro usuario.
  return <DashboardPage key={token} onUnauthorized={handleLogout} />;
}

export default App;
