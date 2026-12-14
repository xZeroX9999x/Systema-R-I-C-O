"""Pruebas de la revisión diaria de stops (revisar_stops.py), sin red ni correos reales."""

import json
import os

import pytest

import revisar_stops
from modules import config, exportar, html_generator, state, technical

RUTA_STOPS = os.path.join("datos", "stops.json")


def _analisis(**extra):
    r = {"precio": 100.0, "caida_desde_compra": 2.0, "senal": "MANTENER",
         "trailing_stop": False, "alerta_venta": None}
    r.update(extra)
    return r


def _leer_stops():
    with open(RUTA_STOPS, encoding="utf-8") as f:
        return json.load(f)


@pytest.fixture
def correos(monkeypatch):
    """Sustituye el envío de correo y guarda los que se habrían enviado."""
    enviados = []

    def _enviar(html, asunto, settings):
        enviados.append({"html": html, "asunto": asunto, "settings": settings})
        return True

    monkeypatch.setattr(html_generator, "enviar_correo", _enviar)
    monkeypatch.setattr(config, "load_settings", lambda: {"EMAIL_DESTINO": "prueba@example.com"})
    return enviados


@pytest.fixture
def preparar(monkeypatch, correos):
    """Define las posiciones y su análisis; devuelve la lista de tickers analizados.

    Cada valor es el resultado de analizar_accion, None o una excepción a lanzar.
    """
    def _preparar(analisis):
        analizados = []
        posiciones = {t: {"precio_compra": 90.0, "fecha_compra": "2026-05-02"} for t in analisis}

        def _analizar(ticker, _posiciones):
            analizados.append(ticker)
            resultado = analisis[ticker]
            if isinstance(resultado, Exception):
                raise resultado
            return resultado

        monkeypatch.setattr(state, "get_historico_compras", lambda *a, **k: posiciones)
        monkeypatch.setattr(technical, "analizar_accion", _analizar)
        return analizados
    return _preparar


# --- Sin alertas ---

def test_sin_posiciones_publica_listas_vacias(preparar, correos):
    preparar({})
    assert revisar_stops.main() == 0
    datos = _leer_stops()
    assert datos["posiciones_revisadas"] == [] and datos["alertas"] == []
    assert correos == []


def test_los_etf_no_se_revisan(preparar, correos):
    caida = _analisis(trailing_stop=True, caida_desde_compra=40.0)
    analizados = preparar({"VT": caida, "BND": caida, "ITOT": caida, "NVDA": _analisis()})
    assert revisar_stops.main() == 0
    assert analizados == ["NVDA"]
    assert correos == []


def test_sin_alertas_publica_y_no_envia_correo(preparar, correos):
    preparar({"NVDA": _analisis(), "CGW": _analisis(precio=60.5, caida_desde_compra=None)})
    assert revisar_stops.main() == 0
    datos = _leer_stops()
    assert datos["posiciones_revisadas"] == [
        {"simbolo": "CGW", "precio": 60.5, "caida_desde_compra": None, "senal": "MANTENER"},
        {"simbolo": "NVDA", "precio": 100.0, "caida_desde_compra": 2.0, "senal": "MANTENER"},
    ]
    assert datos["alertas"] == []
    assert correos == []


# --- Con alertas ---

def test_trailing_stop_publica_y_envia_correo(preparar, correos):
    preparar({
        "NVDA": _analisis(precio=1234.5, trailing_stop=True, caida_desde_compra=18.25,
                          senal="TRAILING STOP"),
        "TTWO": _analisis(),
    })
    assert revisar_stops.main() == 0
    datos = _leer_stops()
    assert [p["simbolo"] for p in datos["posiciones_revisadas"]] == ["NVDA", "TTWO"]
    assert [(a["simbolo"], a["tipo"]) for a in datos["alertas"]] == [("NVDA", "TRAILING STOP")]
    assert "18.25%" in datos["alertas"][0]["detalle"]

    assert len(correos) == 1
    assert correos[0]["asunto"].startswith("Alerta stops ")
    assert correos[0]["settings"] == {"EMAIL_DESTINO": "prueba@example.com"}
    html = correos[0]["html"]
    assert "<td>NVDA</td><td>$1,234.50</td><td>18.25%</td>" in html
    assert f"<td>{config.ACCION_TRAILING_STOP_PCT:.1f}%</td>" in html
    assert "Revisar/cerrar posición (trailing stop)" in html
    assert "TTWO" not in html


def test_alerta_de_venta_usa_su_etiqueta(preparar, correos):
    preparar({"TTWO": _analisis(alerta_venta={"fase": "FASE_1", "etiqueta": "Reducir 25%"})})
    assert revisar_stops.main() == 0
    assert _leer_stops()["alertas"] == [
        {"simbolo": "TTWO", "tipo": "VENTA", "detalle": "Reducir 25%"}]
    assert len(correos) == 1
    assert "<td>Reducir 25%</td>" in correos[0]["html"]


def test_stop_y_venta_a_la_vez_una_sola_fila_en_el_correo(preparar, correos):
    preparar({"NVDA": _analisis(trailing_stop=True, caida_desde_compra=20.0,
                                alerta_venta={"etiqueta": "Reducir 25%"})})
    assert revisar_stops.main() == 0
    assert [a["tipo"] for a in _leer_stops()["alertas"]] == ["TRAILING STOP", "VENTA"]
    html = correos[0]["html"]
    assert html.count("<td>NVDA</td>") == 1
    assert "<td>Reducir 25%</td>" in html


def test_modo_prueba_guarda_html_y_no_envia(preparar, correos, monkeypatch):
    monkeypatch.setenv("RICO_DRY_RUN", "1")
    preparar({"NVDA": _analisis(trailing_stop=True, caida_desde_compra=20.0)})
    assert revisar_stops.main() == 0
    assert correos == []
    with open(revisar_stops.ARCHIVO_PRUEBA, encoding="utf-8") as f:
        assert "<td>NVDA</td>" in f.read()


# --- Fallos ---

@pytest.mark.parametrize("fallo", [None, RuntimeError("Yahoo no responde")])
def test_un_ticker_sin_datos_no_oculta_la_alerta_de_otro(preparar, correos, fallo):
    preparar({"BBAI": fallo, "NVDA": _analisis(trailing_stop=True, caida_desde_compra=20.0)})
    assert revisar_stops.main() == 0
    datos = _leer_stops()
    assert [p["simbolo"] for p in datos["posiciones_revisadas"]] == ["NVDA"]
    assert [a["simbolo"] for a in datos["alertas"]] == ["NVDA"]
    assert len(correos) == 1


def test_sin_datos_de_ninguna_posicion_falla_y_no_publica(preparar, correos):
    preparar({"BBAI": None, "NVDA": RuntimeError("Yahoo no responde")})
    assert revisar_stops.main() == 1
    assert not os.path.exists(RUTA_STOPS)
    assert correos == []


def test_fallo_del_correo_devuelve_error(preparar, monkeypatch):
    preparar({"NVDA": _analisis(trailing_stop=True, caida_desde_compra=20.0)})
    monkeypatch.setattr(html_generator, "enviar_correo", lambda *a: False)
    assert revisar_stops.main() == 1
    assert len(_leer_stops()["alertas"]) == 1


def test_fallo_al_publicar_no_impide_el_correo(preparar, correos, monkeypatch):
    def _sin_disco(*_a):
        raise OSError("disco lleno")

    preparar({"NVDA": _analisis(trailing_stop=True, caida_desde_compra=20.0)})
    monkeypatch.setattr(exportar, "escribir_stops", _sin_disco)
    assert revisar_stops.main() == 0
    assert len(correos) == 1
