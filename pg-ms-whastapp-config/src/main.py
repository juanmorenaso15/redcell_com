import hmac
import logging
import os
import threading
from contextlib import asynccontextmanager

from fastapi import APIRouter, Depends, FastAPI, Header, HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import FileResponse, JSONResponse, PlainTextResponse
from pydantic import BaseModel, Field

from .whatsapp_client import WhatsAppWebClient, qr_es_reciente

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger("whatsapp-web-service")

PROFILE_DIR = os.path.abspath(os.getenv("CHROME_PROFILE_DIR", "./chrome-profile"))
QR_PATH = os.path.abspath(os.getenv("QR_PATH", "./data/qr.png"))
HEADLESS = os.getenv("HEADLESS", "true").lower() == "true"
MIN_LARGO_CLAVE = 24

os.makedirs(PROFILE_DIR, exist_ok=True)
os.makedirs(os.path.dirname(QR_PATH), exist_ok=True)

client = WhatsAppWebClient(profile_dir=PROFILE_DIR, qr_path=QR_PATH, headless=HEADLESS)


def _en_segundo_plano(tarea, mensaje_error: str):
    def _run():
        try:
            tarea()
        except Exception:
            logger.exception(mensaje_error)

    threading.Thread(target=_run, daemon=True).start()


@asynccontextmanager
async def lifespan(_app: FastAPI):
    _en_segundo_plano(client.iniciar, "Error iniciando el cliente de WhatsApp Web")
    yield
    if client.driver is not None:
        try:
            client.driver.quit()
        except Exception:
            logger.exception("Error cerrando el driver de Chrome")


# Sin documentacion interactiva: este servicio no es publico.
app = FastAPI(title="pg-ms-whatsapp-web", docs_url=None, redoc_url=None, openapi_url=None, lifespan=lifespan)


def exigir_clave(x_api_key: str | None = Header(default=None)):
    """Todas las rutas (salvo /health) exigen la clave compartida con el backend.
    Si el servicio no tiene clave configurada, rechaza todo: falla cerrada."""
    clave = os.getenv("WHATSAPP_API_KEY", "").strip()
    if len(clave) < MIN_LARGO_CLAVE:
        raise HTTPException(status_code=503, detail="Servicio sin clave configurada")
    if not x_api_key or not hmac.compare_digest(x_api_key.encode(), clave.encode()):
        raise HTTPException(status_code=401, detail="No autorizado")


protegido = APIRouter(dependencies=[Depends(exigir_clave)])


class EnvioRequest(BaseModel):
    telefono: str = Field(pattern=r"^\d{10,15}$")
    mensaje: str = Field(min_length=1, max_length=4096)


class CodigoRequest(BaseModel):
    telefono: str = Field(pattern=r"^\d{10,15}$")
    pais: str = Field(
        default=os.getenv("WHATSAPP_DEFAULT_COUNTRY_NAME", "Colombia"),
        min_length=2,
        max_length=60,
        pattern=r"^[A-Za-zÁÉÍÓÚÜÑáéíóúüñ .'\-]+$",
    )


@app.exception_handler(RequestValidationError)
async def solicitud_invalida(_request: Request, _exc: RequestValidationError):
    # No se devuelve el detalle: incluiria el texto recibido (telefonos, mensajes).
    return JSONResponse(status_code=400, content={"success": False, "error": "Solicitud invalida"})


@app.get("/health")
def health():
    return {"status": "UP"}


@protegido.get("/status")
def status():
    return client.estado()


@protegido.get("/qr")
def obtener_qr():
    if not qr_es_reciente(QR_PATH) or client.logged_in:
        raise HTTPException(status_code=404, detail="QR no disponible todavia (o ya hay sesion activa)")
    return FileResponse(QR_PATH, media_type="image/png", headers={"Cache-Control": "no-store"})


@protegido.post("/codigo")
def solicitar_codigo(request: CodigoRequest):
    """Pide un codigo de 8 caracteres para vincular el dispositivo con el numero dado, como
    alternativa a escanear el QR. Se ingresa en el telefono en WhatsApp > Dispositivos
    vinculados > Vincular un dispositivo > Vincular con numero de telefono."""
    try:
        codigo = client.solicitar_codigo(request.telefono, pais=request.pais)
        return {"codigo": codigo}
    except RuntimeError as e:  # mensajes propios del cliente, pensados para el usuario
        return JSONResponse(status_code=409, content={"error": str(e)})
    except Exception:
        logger.exception("Error solicitando codigo de vinculacion")
        return JSONResponse(status_code=500, content={"error": "No se pudo solicitar el codigo"})


@protegido.post("/reiniciar-sesion")
def reiniciar_sesion():
    """Cierra la sesion de WhatsApp Web actual y arranca una nueva desde cero, para poder vincular
    un numero distinto (con /qr o /codigo). No bloquea: consulta el progreso con /status."""
    if client.reiniciando:
        return JSONResponse(status_code=409, content={"error": "Ya hay un reinicio de sesion en curso"})
    _en_segundo_plano(client.reiniciar_sesion, "Error reiniciando la sesion de WhatsApp Web")
    return {"ok": True, "mensaje": "Reiniciando sesion. Consulta /status y luego pide el /qr o un /codigo."}


if os.getenv("ENABLE_DEBUG_ENDPOINTS", "").lower() == "true":

    @protegido.get("/debug/screenshot")
    def debug_screenshot():
        """Diagnostico: captura la pagina tal cual la ve Selenium (muestra chats: solo para depurar)."""
        if client.driver is None:
            raise HTTPException(status_code=409, detail="El driver no ha sido iniciado")
        path = os.path.join(os.path.dirname(QR_PATH), "debug.png")
        client.driver.save_screenshot(path)
        return FileResponse(path, media_type="image/png", headers={"Cache-Control": "no-store"})


    @protegido.get("/debug/html")
    def debug_html():
        """Diagnostico de la pagina de vinculacion (selectores del QR). Solo sin sesion vinculada:
        con sesion activa la pagina contiene chats y no se entrega."""
        if client.driver is None:
            raise HTTPException(status_code=409, detail="El driver no ha sido iniciado")
        if client.logged_in or client.estado().get("logged_in"):
            raise HTTPException(status_code=409, detail="Hay una sesion activa: no se entrega la pagina")
        return PlainTextResponse(client.driver.page_source, headers={"Cache-Control": "no-store"})


@protegido.post("/enviar")
def enviar(request: EnvioRequest):
    estado = client.estado()
    if not estado.get("logged_in"):
        return JSONResponse(
            status_code=409,
            content={"success": False, "error": "WhatsApp Web no tiene sesion activa. Vincula el numero."},
        )

    try:
        resultado = client.enviar_mensaje(request.telefono, request.mensaje)
    except Exception:
        logger.exception("Error enviando mensaje a ...%s", request.telefono[-4:])
        return JSONResponse(status_code=500, content={"success": False, "error": "Error enviando el mensaje"})

    status_code = 200 if resultado.get("success") else 422
    return JSONResponse(status_code=status_code, content=resultado)


app.include_router(protegido)
