"""Pruebas de la API sin red y sin Chrome: se llama a la app ASGI en proceso y el cliente de
WhatsApp se sustituye por uno falso (no se ejecutan los eventos de arranque)."""
import asyncio
import importlib
import json
import os
import sys
import tempfile
import threading
import time
import unittest

CLAVE = "clave-de-prueba-con-mas-de-24-caracteres"
TMP = tempfile.mkdtemp(prefix="wa-test-")
os.environ["CHROME_PROFILE_DIR"] = os.path.join(TMP, "perfil")
os.environ["QR_PATH"] = os.path.join(TMP, "data", "qr.png")
os.environ["WHATSAPP_API_KEY"] = CLAVE
os.environ.pop("ENABLE_DEBUG_ENDPOINTS", None)
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))


class ClienteFalso:
    def __init__(self):
        self.logged_in = True
        self.reiniciando = False
        self.driver = None
        self.enviados = []
        self.fallo = None
        self.reinicios = 0

    def estado(self):
        return {"logged_in": self.logged_in, "iniciado": True, "reiniciando": self.reiniciando, "qr_disponible": False}

    def enviar_mensaje(self, telefono, mensaje):
        if self.fallo:
            raise RuntimeError(self.fallo)
        self.enviados.append((telefono, mensaje))
        return {"success": True}

    def solicitar_codigo(self, telefono, pais="Colombia"):
        return "ABCD-1234"

    def reiniciar_sesion(self):
        self.reinicios += 1


def cargar_app(debug=False):
    if debug:
        os.environ["ENABLE_DEBUG_ENDPOINTS"] = "true"
    else:
        os.environ.pop("ENABLE_DEBUG_ENDPOINTS", None)
    for nombre in [n for n in sys.modules if n == "src" or n.startswith("src.")]:
        del sys.modules[nombre]
    principal = importlib.import_module("src.main")
    principal.client = ClienteFalso()
    return principal


async def _llamar(app, metodo, ruta, cabeceras=None, cuerpo=None):
    datos = b"" if cuerpo is None else json.dumps(cuerpo).encode()
    cab = {"content-type": "application/json", "content-length": str(len(datos)), **(cabeceras or {})}
    scope = {
        "type": "http", "asgi": {"version": "3.0"}, "http_version": "1.1", "method": metodo, "scheme": "http",
        "path": ruta, "raw_path": ruta.encode(), "query_string": b"", "root_path": "",
        "headers": [(k.lower().encode(), v.encode()) for k, v in cab.items()],
        "client": ("127.0.0.1", 1), "server": ("prueba", 80),
    }
    enviado = False
    estado, cabeceras_resp, partes = 0, {}, []

    async def receive():
        nonlocal enviado
        if not enviado:
            enviado = True
            return {"type": "http.request", "body": datos, "more_body": False}
        await asyncio.sleep(3600)

    async def send(mensaje):
        nonlocal estado
        if mensaje["type"] == "http.response.start":
            estado = mensaje["status"]
            cabeceras_resp.update({k.decode().lower(): v.decode() for k, v in mensaje["headers"]})
        elif mensaje["type"] == "http.response.body":
            partes.append(mensaje.get("body", b""))

    await app(scope, receive, send)
    return estado, cabeceras_resp, b"".join(partes)


def llamar(app, metodo, ruta, **kw):
    return asyncio.run(_llamar(app, metodo, ruta, **kw))


CON_CLAVE = {"X-API-Key": CLAVE}


class PruebasApi(unittest.TestCase):
    def setUp(self):
        self.m = cargar_app()
        self.app = self.m.app

    def test_health_esta_abierto_y_no_toca_selenium(self):
        estado, _, cuerpo = llamar(self.app, "GET", "/health")
        self.assertEqual(estado, 200)
        self.assertEqual(json.loads(cuerpo), {"status": "UP"})

    def test_rutas_exigen_clave(self):
        for metodo, ruta in (("GET", "/status"), ("GET", "/qr"), ("POST", "/enviar"), ("POST", "/codigo"),
                             ("POST", "/reiniciar-sesion")):
            self.assertEqual(llamar(self.app, metodo, ruta)[0], 401, ruta)
            self.assertEqual(llamar(self.app, metodo, ruta, cabeceras={"X-API-Key": "mala"})[0], 401, ruta)
        self.assertEqual(llamar(self.app, "GET", "/status", cabeceras=CON_CLAVE)[0], 200)

    def test_falla_cerrada_sin_clave_configurada(self):
        anterior = os.environ["WHATSAPP_API_KEY"]
        try:
            for valor in ("", "corta"):
                os.environ["WHATSAPP_API_KEY"] = valor
                self.assertEqual(llamar(self.app, "GET", "/status", cabeceras={"X-API-Key": valor or "x"})[0], 503)
        finally:
            os.environ["WHATSAPP_API_KEY"] = anterior

    def test_documentacion_y_debug_ocultos(self):
        for ruta in ("/docs", "/redoc", "/openapi.json", "/debug/html", "/debug/screenshot"):  # sin ENABLE_DEBUG_ENDPOINTS
            self.assertEqual(llamar(self.app, "GET", ruta, cabeceras=CON_CLAVE)[0], 404, ruta)

    def test_debug_solo_si_se_habilita(self):
        m = cargar_app(debug=True)
        try:
            self.assertEqual(llamar(m.app, "GET", "/debug/screenshot")[0], 401)
            self.assertEqual(llamar(m.app, "GET", "/debug/screenshot", cabeceras=CON_CLAVE)[0], 409)
            self.assertEqual(llamar(m.app, "GET", "/debug/html")[0], 401)
            self.assertEqual(llamar(m.app, "GET", "/debug/html", cabeceras=CON_CLAVE)[0], 409)  # sin driver
            m.client.driver = object()
            m.client.logged_in = True   # con sesion activa la pagina (chats) no se entrega nunca
            self.assertEqual(llamar(m.app, "GET", "/debug/html", cabeceras=CON_CLAVE)[0], 409)
        finally:
            cargar_app()

    def test_enviar_valida_entrada(self):
        malos = [{"telefono": "123", "mensaje": "hola"}, {"telefono": "57300123456a", "mensaje": "hola"},
                 {"telefono": "573001234567&text=x", "mensaje": "hola"}, {"telefono": "573001234567", "mensaje": ""},
                 {"telefono": "573001234567", "mensaje": "x" * 4097}, {"mensaje": "hola"}]
        for cuerpo in malos:
            estado, _, resp = llamar(self.app, "POST", "/enviar", cabeceras=CON_CLAVE, cuerpo=cuerpo)
            self.assertEqual(estado, 400, cuerpo)
            self.assertNotIn(b"hola", resp)  # el error no repite lo recibido
        self.assertEqual(self.m.client.enviados, [])

    def test_enviar_ok_sin_sesion_y_con_error_generico(self):
        cuerpo = {"telefono": "573001234567", "mensaje": "hola"}
        estado, _, resp = llamar(self.app, "POST", "/enviar", cabeceras=CON_CLAVE, cuerpo=cuerpo)
        self.assertEqual((estado, json.loads(resp)), (200, {"success": True}))
        self.m.client.logged_in = False
        estado, _, resp = llamar(self.app, "POST", "/enviar", cabeceras=CON_CLAVE, cuerpo=cuerpo)
        self.assertEqual(estado, 409)
        self.assertFalse(json.loads(resp)["success"])
        self.m.client.logged_in = True
        self.m.client.fallo = "secreto interno: /app/data/chrome-profile"
        estado, _, resp = llamar(self.app, "POST", "/enviar", cabeceras=CON_CLAVE, cuerpo=cuerpo)
        self.assertEqual(estado, 500)
        self.assertNotIn(b"secreto", resp)
        self.assertNotIn(b"chrome-profile", resp)

    def test_codigo_valida_y_responde(self):
        self.assertEqual(llamar(self.app, "POST", "/codigo", cabeceras=CON_CLAVE, cuerpo={"telefono": "12"})[0], 400)
        malo = {"telefono": "573001234567", "pais": "Colombia<script>"}
        self.assertEqual(llamar(self.app, "POST", "/codigo", cabeceras=CON_CLAVE, cuerpo=malo)[0], 400)
        estado, _, resp = llamar(self.app, "POST", "/codigo", cabeceras=CON_CLAVE, cuerpo={"telefono": "573001234567"})
        self.assertEqual((estado, json.loads(resp)), (200, {"codigo": "ABCD-1234"}))

    def test_qr_no_se_guarda_en_cache(self):
        self.m.client.logged_in = False
        self.assertEqual(llamar(self.app, "GET", "/qr", cabeceras=CON_CLAVE)[0], 404)
        os.makedirs(os.path.dirname(self.m.QR_PATH), exist_ok=True)
        with open(self.m.QR_PATH, "wb") as f:
            f.write(b"\x89PNG\r\n\x1a\n")
        estado, cab, _ = llamar(self.app, "GET", "/qr", cabeceras=CON_CLAVE)
        self.assertEqual(estado, 200)
        self.assertEqual(cab["cache-control"], "no-store")
        self.m.client.logged_in = True  # con sesion activa ya no se entrega el QR
        self.assertEqual(llamar(self.app, "GET", "/qr", cabeceras=CON_CLAVE)[0], 404)

    def test_qr_viejo_no_se_entrega(self):
        self.m.client.logged_in = False
        os.makedirs(os.path.dirname(self.m.QR_PATH), exist_ok=True)
        with open(self.m.QR_PATH, "wb") as f:
            f.write(b"\x89PNG\r\n\x1a\n")
        hace_10_min = time.time() - 600
        os.utime(self.m.QR_PATH, (hace_10_min, hace_10_min))  # el QR de WhatsApp caduca en segundos
        self.assertEqual(llamar(self.app, "GET", "/qr", cabeceras=CON_CLAVE)[0], 404)

    def test_no_se_reinicia_dos_veces_a_la_vez(self):
        self.m.client.reiniciando = True
        self.assertEqual(llamar(self.app, "POST", "/reiniciar-sesion", cabeceras=CON_CLAVE)[0], 409)
        self.m.client.reiniciando = False
        self.assertEqual(llamar(self.app, "POST", "/reiniciar-sesion", cabeceras=CON_CLAVE)[0], 200)


class PruebasCliente(unittest.TestCase):
    def test_limpia_bloqueos_del_perfil_y_url_codificada(self):
        from src.whatsapp_client import WhatsAppWebClient
        perfil = os.path.join(TMP, "perfil-bloqueado")
        os.makedirs(perfil, exist_ok=True)
        os.symlink("host-1234", os.path.join(perfil, "SingletonLock"))  # enlace roto, como deja Chrome
        for nombre in ("SingletonCookie", "SingletonSocket"):
            open(os.path.join(perfil, nombre), "w").close()
        cliente = WhatsAppWebClient(profile_dir=perfil, qr_path=os.path.join(TMP, "q.png"))
        cliente._limpiar_bloqueos_del_perfil()
        self.assertEqual(os.listdir(perfil), [])

    def test_segundo_reinicio_simultaneo_se_rechaza(self):
        from src.whatsapp_client import WhatsAppWebClient
        cliente = WhatsAppWebClient(profile_dir=os.path.join(TMP, "p2"), qr_path=os.path.join(TMP, "q2.png"))
        cliente._reinicio_lock.acquire()
        with self.assertRaises(RuntimeError):
            cliente.reiniciar_sesion()

    def test_el_bucle_de_espera_se_detiene(self):
        import threading
        from src.whatsapp_client import WhatsAppWebClient
        cliente = WhatsAppWebClient(profile_dir=os.path.join(TMP, "p3"), qr_path=os.path.join(TMP, "q3.png"))
        evento = threading.Event()
        evento.set()
        cliente._esperar_sesion_o_qr(evento)  # regresa de inmediato en vez de quedarse esperando


class ElementoFalso:
    def __init__(self, texto="", valor="", atributos=None, al_click=None):
        self.text = texto
        self.valor = valor
        self.atributos = atributos or {}
        self.al_click = al_click

    def click(self):
        if self.al_click:
            self.al_click()

    def send_keys(self, texto):
        self.valor += texto

    def get_attribute(self, nombre):
        return self.valor if nombre == "value" else self.atributos.get(nombre)


class NavegadorFalso:
    """Imita la pantalla de 'vincular con numero' de WhatsApp Web: el campo ya trae el indicativo del
    pais elegido ("+57 ") y, al pulsar Siguiente, aparece el codigo, un aviso de error o nada."""

    def __init__(self, al_siguiente="codigo", con_sesion=False):
        from selenium.webdriver.common.by import By
        self.By = By
        self.al_siguiente = al_siguiente
        self.con_sesion = con_sesion
        self.lista_abierta = False
        self.codigo_visible = False
        self.aviso = ""
        self.recargas = 0
        self.campo = ElementoFalso(valor="+57 ")
        self.atajo = ElementoFalso()
        self.selector_pais = ElementoFalso(texto="Colombia", al_click=self._abrir_lista)
        self.busqueda = ElementoFalso()
        self.primer_resultado = ElementoFalso(texto="Colombia +57", al_click=self._cerrar_lista)
        self.siguiente = ElementoFalso(al_click=self._pulsar_siguiente)
        self.celdas = ElementoFalso(atributos={"data-link-code": "A,B,C,D,1,2,3,4"})

    def _abrir_lista(self):
        self.lista_abierta = True

    def _cerrar_lista(self):
        self.lista_abierta = False

    def _pulsar_siguiente(self):
        if self.al_siguiente == "codigo":
            self.codigo_visible = True
        elif self.al_siguiente == "rechazo":
            self.aviso = "A valid phone number is required."

    def find_element(self, por, selector):
        from selenium.common.exceptions import NoSuchElementException
        from src import whatsapp_client as wc
        mapa = {
            wc.CHAT_LIST_SELECTOR: self.con_sesion and ElementoFalso(),
            wc.PHONE_NUMBER_SHORTCUT_SELECTOR: self.atajo,
            wc.PHONE_NUMBER_INPUT_SELECTOR: self.campo,
            wc.COUNTRY_SELECTOR_BUTTON: self.selector_pais,
            wc.COUNTRY_SEARCH_INPUT: self.lista_abierta and self.busqueda,
            wc.COUNTRY_FIRST_RESULT: self.lista_abierta and self.primer_resultado,
            wc.LINK_CODE_CELLS_SELECTOR: self.codigo_visible and self.celdas,
        }
        if por == self.By.XPATH:
            return self.siguiente
        elemento = mapa.get(selector)
        if not elemento:
            raise NoSuchElementException(selector)
        return elemento

    def find_elements(self, por, selector):
        from selenium.common.exceptions import NoSuchElementException
        try:
            return [self.find_element(por, selector)]
        except NoSuchElementException:
            return []

    def execute_script(self, script, *args):
        return self.aviso

    def get(self, url):
        self.recargas += 1
        self.aviso = ""
        self.codigo_visible = False
        self.campo.valor = "+57 "


class PruebasVinculacion(unittest.TestCase):
    def _cliente(self, navegador):
        from src.whatsapp_client import WhatsAppWebClient
        cliente = WhatsAppWebClient(profile_dir=os.path.join(TMP, "pv"), qr_path=os.path.join(TMP, "qv.png"))
        cliente.driver = navegador
        return cliente

    def test_el_indicativo_no_se_repite_en_el_campo(self):
        from src.whatsapp_client import numero_para_el_campo
        self.assertEqual(numero_para_el_campo("573001234567", "57"), "3001234567")
        self.assertEqual(numero_para_el_campo("3001234567", "57"), "3001234567")  # ya venia sin indicativo
        self.assertEqual(numero_para_el_campo("573001234567", ""), "573001234567")  # el campo no trae indicativo
        self.assertEqual(numero_para_el_campo("5712345", "57"), "5712345")  # no se deja un numero demasiado corto

    def test_un_qr_solo_es_reciente_unos_minutos(self):
        from src.whatsapp_client import qr_es_reciente
        ruta = os.path.join(TMP, "qr-edad.png")
        self.assertFalse(qr_es_reciente(ruta))  # no existe
        open(ruta, "wb").close()
        self.assertTrue(qr_es_reciente(ruta))
        hace_10_min = time.time() - 600
        os.utime(ruta, (hace_10_min, hace_10_min))
        self.assertFalse(qr_es_reciente(ruta))

    def test_pedir_codigo_con_el_numero_completo(self):
        navegador = NavegadorFalso()
        codigo = self._cliente(navegador).solicitar_codigo("573001234567", timeout_segundos=2)
        self.assertEqual(codigo, "ABCD-1234")
        self.assertEqual(navegador.campo.valor, "+57 3001234567")  # sin el 57 repetido
        self.assertEqual(navegador.recargas, 0)

    def test_pedir_codigo_con_el_numero_sin_indicativo(self):
        navegador = NavegadorFalso()
        self._cliente(navegador).solicitar_codigo("3001234567", timeout_segundos=2)
        self.assertEqual(navegador.campo.valor, "+57 3001234567")

    def test_numero_rechazado_avisa_y_recarga_la_pagina(self):
        navegador = NavegadorFalso(al_siguiente="rechazo")
        with self.assertRaises(RuntimeError) as ctx:
            self._cliente(navegador).solicitar_codigo("573001234567", timeout_segundos=2)
        self.assertIn("no acepto ese numero", str(ctx.exception))
        self.assertEqual(navegador.recargas, 1)  # el siguiente intento parte de una pagina limpia

    def test_si_nunca_aparece_el_codigo_se_recarga_la_pagina(self):
        from selenium.common.exceptions import TimeoutException
        navegador = NavegadorFalso(al_siguiente="nada")
        with self.assertRaises(TimeoutException):
            self._cliente(navegador).solicitar_codigo("573001234567", timeout_segundos=1)
        self.assertEqual(navegador.recargas, 1)

    def test_con_sesion_activa_no_se_toca_la_pagina(self):
        navegador = NavegadorFalso(con_sesion=True)
        with self.assertRaises(RuntimeError):
            self._cliente(navegador).solicitar_codigo("573001234567", timeout_segundos=1)
        self.assertEqual(navegador.recargas, 0)

    def test_si_se_pierde_la_sesion_se_vuelve_a_pedir_el_qr(self):
        navegador = NavegadorFalso(con_sesion=False)
        cliente = self._cliente(navegador)
        arrancado = threading.Event()
        cliente._esperar_sesion_o_qr = lambda detener: arrancado.set()
        open(cliente.qr_path, "wb").close()  # el QR de antes de la sesion
        cliente.logged_in = True  # hasta hace un momento habia sesion
        self.assertFalse(cliente.estado()["logged_in"])
        self.assertTrue(arrancado.wait(2), "no se volvio a lanzar la espera del QR")
        self.assertFalse(os.path.exists(cliente.qr_path), "el QR viejo debio borrarse")
        arrancado.clear()
        cliente.estado()  # ya sin sesion: no se lanza otra espera encima
        self.assertFalse(arrancado.wait(0.3))

    def test_durante_un_reinicio_no_se_lanza_otra_espera(self):
        cliente = self._cliente(NavegadorFalso(con_sesion=False))
        arrancado = threading.Event()
        cliente._esperar_sesion_o_qr = lambda detener: arrancado.set()
        cliente.logged_in = True
        cliente.reiniciando = True
        cliente.estado()
        self.assertFalse(arrancado.wait(0.3))


if __name__ == "__main__":
    unittest.main()
