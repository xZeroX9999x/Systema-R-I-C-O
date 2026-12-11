import json

import requests

from modules import context

ACCIONES = [{"simbolo": "NVDA", "senal": "COMPRAR", "rsi": 40}]


class _Respuesta:
    def __init__(self, contenido):
        self._contenido = contenido

    def raise_for_status(self):
        return None

    def json(self):
        return {"choices": [{"message": {"content": self._contenido}}]}


def test_sin_base_url_devuelve_vacio(monkeypatch):
    monkeypatch.delenv("LLM_BASE_URL", raising=False)

    def no_debe_llamarse(*a, **k):
        raise AssertionError("no debe haber red sin LLM_BASE_URL")

    monkeypatch.setattr(context.requests, "post", no_debe_llamarse)
    assert context.obtener_contexto_llm(ACCIONES, "clave") == {}


def test_sin_api_key_devuelve_vacio(monkeypatch):
    monkeypatch.setenv("LLM_BASE_URL", "https://llm.invalido/v1")
    assert context.obtener_contexto_llm(ACCIONES, "") == {}


def test_usa_la_respuesta_del_llm(monkeypatch):
    monkeypatch.setenv("LLM_BASE_URL", "https://llm.invalido/v1/")
    monkeypatch.setattr(context, "obtener_noticias_reales", lambda t: ["Titular real"])
    llamadas = []

    def post_falso(url, **kwargs):
        llamadas.append(url)
        cuerpo = json.dumps({"contexto": "Resultados sólidos", "riesgo_clave": "Valoración",
                             "confianza": "alta"})
        return _Respuesta(cuerpo)

    monkeypatch.setattr(context.requests, "post", post_falso)
    res = context.obtener_contexto_llm(ACCIONES, "clave", "modelo-x")
    assert llamadas == ["https://llm.invalido/v1/chat/completions"]
    assert res["NVDA"] == {"contexto": "Resultados sólidos",
                           "riesgo_clave": "Valoración", "confianza": "ALTA"}


def test_error_de_red_devuelve_vacio_sin_inventar_texto(monkeypatch):
    monkeypatch.setenv("LLM_BASE_URL", "https://llm.invalido/v1")
    monkeypatch.setattr(context, "obtener_noticias_reales", lambda t: [])

    def post_con_error(*a, **k):
        raise requests.exceptions.ConnectionError("sin red")

    monkeypatch.setattr(context.requests, "post", post_con_error)
    assert context.obtener_contexto_llm(ACCIONES, "clave") == {}


def test_respuesta_vacia_no_genera_contexto(monkeypatch):
    monkeypatch.setenv("LLM_BASE_URL", "https://llm.invalido/v1")
    monkeypatch.setattr(context, "obtener_noticias_reales", lambda t: [])
    monkeypatch.setattr(context.requests, "post", lambda *a, **k: _Respuesta("   "))
    assert context.obtener_contexto_llm(ACCIONES, "clave") == {}
