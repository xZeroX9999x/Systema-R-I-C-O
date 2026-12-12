#!/usr/bin/env python3
"""Genera el JSON de paridad Python <-> Kotlin (ver datos/ESQUEMA.md).

Uso: python tests/generar_paridad.py <ruta_salida>

Usa las funciones reales de modules.technical y modules.buscador con yfinance
reemplazado por un Ticker falso que devuelve series sintéticas deterministas.
El Ticker falso recorta el historial según `period` ("1y" / "2y") como Yahoo:
se conservan las filas con fecha > última fecha menos 1 (o 2) años.
"""

import json
import os
import sys

RAIZ = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if RAIZ not in sys.path:
    sys.path.insert(0, RAIZ)

import numpy as np
import pandas as pd

from modules import buscador, config, exportar, technical
from modules.exportar import _limpiar

FECHA_FIN = "2025-12-31"
# Feriados simulados: se quitan días hábiles en estas posiciones relativas (cada N-ésimo)
PASO_FERIADOS = 23


def _fechas(n):
    """n días hábiles terminando en FECHA_FIN, con huecos (feriados) deterministas."""
    base = pd.bdate_range(end=FECHA_FIN, periods=n + 2 * (n // PASO_FERIADOS) + 5)
    # nunca se quita el último día
    quitar = {i for i in range(5, len(base) - 1, PASO_FERIADOS)}
    fechas = [d for i, d in enumerate(base) if i not in quitar]
    return pd.DatetimeIndex(fechas[-n:])


def _serie(segmentos, inicio=100.0, semilla=1):
    """Camino geométrico por tramos: [(dias, deriva_diaria, vol_diaria), ...]."""
    rs = np.random.RandomState(semilla)
    precios = []
    p = inicio
    for dias, deriva, vol in segmentos:
        for _ in range(dias):
            p = p * float(np.exp(deriva + vol * rs.randn()))
            precios.append(p)
    return np.round(np.array(precios), 4)


def _volumen(n, semilla=7, base=1_000_000, ultimos_secos=0):
    rs = np.random.RandomState(semilla)
    v = base * (1 + 0.1 * rs.randn(n))
    v = np.abs(v)
    if ultimos_secos:
        v[-1] = base * 0.2
    return np.round(v).astype(int)


class _TickerFalso:
    datos = None  # DataFrame vigente (completo)

    def __init__(self, simbolo):
        self.simbolo = simbolo

    def history(self, period="1y", **kwargs):
        df = _TickerFalso.datos
        if df is None or df.empty:
            return pd.DataFrame(columns=["Close", "High", "Low", "Volume"])
        anos = {"1y": 1, "2y": 2}.get(period)
        if anos is None:
            return df.copy()
        corte = df.index[-1] - pd.DateOffset(years=anos)
        return df[df.index > corte].copy()


def _rangos(cierres):
    """High/Low deterministas (redondeados a 4 decimales, como se serializan)."""
    i = np.arange(len(cierres), dtype=float)
    c = np.asarray(cierres, dtype=float)
    maximos = np.round(c * (1 + 0.01 + 0.02 * np.abs(np.sin(i))), 4)
    minimos = np.round(c * (1 - 0.01 - 0.015 * np.abs(np.cos(i))), 4)
    return maximos, minimos


def _df(fechas, cierres, volumenes):
    maximos, minimos = _rangos(cierres)
    return pd.DataFrame({"Close": cierres, "High": maximos, "Low": minimos,
                         "Volume": volumenes}, index=fechas)


def _caso(nombre, tipo, fechas, cierres, volumenes, historico=None):
    """Ejecuta la función real con el Ticker falso y arma el caso del esquema."""
    _TickerFalso.datos = _df(fechas, cierres, volumenes)
    maximos, minimos = _rangos(cierres)
    if tipo == "ETF":
        esperado = technical.analizar_etf("TEST")
    else:
        esperado = technical.analizar_accion("TEST", historico)
    return {
        "nombre": nombre,
        "tipo": tipo,
        "simbolo": "TEST",
        "fechas": [d.strftime("%Y-%m-%d") for d in fechas],
        "cierres": [float(c) for c in cierres],
        "maximos": [float(v) for v in maximos],
        "minimos": [float(v) for v in minimos],
        "volumenes": [int(v) for v in volumenes],
        "historico_compras": historico,
        "esperado": esperado,
    }


def _casos_activo():
    casos = []
    # --- ETFs (2 años de datos o más) ---
    n = 560
    f = _fechas(n)
    vol = _volumen(n)
    casos.append(_caso("etf_alcista", "ETF", f,
                       _serie([(n, 0.0005, 0.006)], semilla=11), vol))
    casos.append(_caso("etf_burbuja_circuit_breaker", "ETF", f,
                       _serie([(300, 0.0002, 0.004), (260, 0.0035, 0.004)], semilla=12), vol))
    casos.append(_caso("etf_bajista", "ETF", f,
                       _serie([(n, -0.0006, 0.007)], semilla=13), vol))
    casos.append(_caso("etf_pocos_datos", "ETF", f[-200:],
                       _serie([(200, 0.0005, 0.006)], semilla=14), _volumen(200)))

    # --- Acciones (1 año ≈ 252 filas; se generan 300 para que la app deba recortar) ---
    n = 300
    f = _fechas(n)
    vol = _volumen(n, semilla=21)
    casos.append(_caso("accion_comprable", "ACCION", f,
                       _serie([(250, 0.0008, 0.010), (50, -0.0003, 0.010)], semilla=22), vol))
    casos.append(_caso("accion_rsi_alto_esperar", "ACCION", f,
                       _serie([(270, 0.0006, 0.008), (30, 0.007, 0.002)], semilla=23), vol))
    casos.append(_caso("accion_bajo_ma200", "ACCION", f,
                       _serie([(240, -0.0015, 0.008), (60, 0.0005, 0.008)], inicio=200.0, semilla=24), vol))
    casos.append(_caso("accion_surge_vender", "ACCION", f,
                       _serie([(295, 0.0004, 0.008), (5, 0.04, 0.002)], semilla=25), vol))

    cierres_ts = _serie([(150, 0.0010, 0.008), (60, 0.0030, 0.006), (90, -0.0045, 0.006)], semilla=26)
    fecha_compra = f[150].strftime("%Y-%m-%d")
    casos.append(_caso("accion_trailing_stop_con_posicion", "ACCION", f, cierres_ts, vol,
                       historico={"TEST": {"precio_compra": float(cierres_ts[150]), "fecha_compra": fecha_compra}}))
    casos.append(_caso("accion_caida_sin_posicion", "ACCION", f, cierres_ts, vol, historico=None))
    casos.append(_caso("accion_pocos_datos", "ACCION", f[-30:],
                       _serie([(30, 0.001, 0.01)], semilla=27), _volumen(30)))
    casos.append(_caso("accion_volumen_seco", "ACCION", f,
                       _serie([(300, 0.0006, 0.008)], semilla=28),
                       _volumen(n, semilla=29, ultimos_secos=1)))
    return casos


def _activo(casos, nombre):
    for c in casos:
        if c["nombre"] == nombre:
            return c["esperado"]
    raise KeyError(nombre)


def generar():
    """Devuelve el dict de paridad ya limpio (tipos JSON puros)."""
    import yfinance as yf

    original = yf.Ticker
    yf.Ticker = _TickerFalso
    try:
        casos = _casos_activo()
    finally:
        yf.Ticker = original
        _TickerFalso.datos = None

    # Régimen
    etf_alc = _activo(casos, "etf_alcista")
    etf_bur = _activo(casos, "etf_burbuja_circuit_breaker")
    etf_baj = _activo(casos, "etf_bajista")
    vt_cautela = dict(etf_alc, rsi_semanal=82.0, volatilidad=40.0, distancia_ma200=5.0)
    vt_una_senal = dict(etf_alc, rsi_semanal=80.0, volatilidad=10.0, distancia_ma200=5.0)
    vts = [None, etf_alc, etf_bur, etf_baj, vt_cautela, vt_una_senal]
    casos_regimen = [{"vt": vt, "esperado": technical.detectar_regimen_mercado(vt)} for vt in vts]

    # Criterios
    casos_criterios = []
    for c in casos:
        if c["esperado"] is None:
            continue
        posiciones = (False, True) if c["tipo"] == "ACCION" else (False,)
        for pos in posiciones:
            casos_criterios.append({
                "activo": c["esperado"],
                "tipo": c["tipo"],
                "tiene_posicion": pos,
                "esperado": buscador.evaluar_criterios(c["esperado"], tiene_posicion=pos),
            })

    # Montos
    normal = {"estado": "NORMAL", "pausar_acciones": False, "mensaje": ""}
    pausado = technical.detectar_regimen_mercado(vt_cautela)
    accion_comprar = dict(_activo(casos, "accion_comprable"), senal="COMPRAR", razon="")
    accion_no_comprar = _activo(casos, "accion_rsi_alto_esperar")
    entradas = [
        (etf_alc, "ETF", normal),
        (etf_bur, "ETF", normal),
        (accion_comprar, "ACCION", normal),
        (accion_no_comprar, "ACCION", normal),
        (accion_comprar, "ACCION", pausado),
    ]
    casos_monto = [
        {"activo": a, "tipo": t, "regimen": r, "esperado": list(buscador.monto_sugerido(a, t, r))}
        for a, t, r in entradas
    ]

    return _limpiar({
        "version_esquema": exportar.VERSION_ESQUEMA,
        "config": exportar.config_publica(),
        "casos_activo": casos,
        "casos_regimen": casos_regimen,
        "casos_criterios": casos_criterios,
        "casos_monto": casos_monto,
    })


def main(argv=None):
    argv = sys.argv[1:] if argv is None else argv
    if len(argv) != 1:
        print("Uso: python tests/generar_paridad.py <ruta_salida>", file=sys.stderr)
        return 2
    ruta = argv[0]
    datos = generar()
    carpeta = os.path.dirname(os.path.abspath(ruta))
    os.makedirs(carpeta, exist_ok=True)
    with open(ruta, "w", encoding="utf-8") as f:
        json.dump(datos, f, ensure_ascii=False, indent=1, allow_nan=False)
    print(f"Paridad escrita en {ruta}: {len(datos['casos_activo'])} casos de activo")
    return 0


if __name__ == "__main__":
    sys.exit(main())
