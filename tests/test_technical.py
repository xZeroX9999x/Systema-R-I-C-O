import json

import numpy as np
import pandas as pd
import pytest

from modules import technical
from modules.config import ACCION_TRAILING_STOP_PCT


# ---------------------------------------------------------------------------
# RSI y momentum
# ---------------------------------------------------------------------------
def test_rsi_serie_solo_al_alza_es_100():
    precios = np.arange(1.0, 60.0)
    assert technical.calcular_rsi(precios, 14) == 100.0


def test_rsi_serie_alterna_cerca_de_50():
    precios = np.array([100.0, 101.0] * 40)
    assert technical.calcular_rsi(precios, 14) == pytest.approx(50.0, abs=5.0)


@pytest.mark.parametrize("semilla", [1, 7])
def test_rsi_wilder_serie_igual_a_calcular_rsi(semilla):
    rng = np.random.RandomState(semilla)
    precios = 100 + np.cumsum(rng.normal(0, 1.5, 120))
    serie = technical.rsi_wilder_serie(precios, 14)
    assert len(serie) == len(precios)
    assert np.isnan(serie[:14]).all()
    for i in (14, 15, 16, 30, 59, 100, 119):
        assert serie[i] == technical.calcular_rsi(precios[:i + 1], 14)


def test_rsi_wilder_serie_solo_creciente_es_100():
    precios = np.arange(1.0, 60.0)
    serie = technical.rsi_wilder_serie(precios, 14)
    assert np.isnan(serie[:14]).all()
    assert (serie[14:] == 100.0).all()
    assert serie[40] == technical.calcular_rsi(precios[:41], 14)


def test_rsi_wilder_serie_pocos_datos_todo_nan():
    assert np.isnan(technical.rsi_wilder_serie(np.array([1.0, 2.0, 3.0]), 14)).all()


def test_rsi_con_pocos_datos_es_neutro():
    assert technical.calcular_rsi(np.array([1.0, 2.0, 3.0]), 14) == 50.0


def test_momentum_retorno_total_en_n_meses():
    precios = np.linspace(100.0, 200.0, 300)
    esperado = round((precios[-1] - precios[-64]) / precios[-64] * 100, 2)
    assert technical.calcular_momentum(precios, 3) == esperado
    assert esperado > 0


def test_momentum_con_pocos_datos_es_cero():
    assert technical.calcular_momentum(np.linspace(1, 2, 30), 3) == 0.0


# ---------------------------------------------------------------------------
# RSI semanal con fechas reales
# ---------------------------------------------------------------------------
def _caminata(n, semilla=7):
    rng = np.random.default_rng(semilla)
    return 100 + np.cumsum(rng.normal(0, 1.5, n))


def test_rsi_semanal_con_fechas_semanales_equivale_al_rsi_directo():
    precios = _caminata(120)
    fechas = pd.date_range("2022-01-07", periods=120, freq="W-FRI")
    con_fechas = technical.calcular_rsi_semanal(precios, 14, fechas)
    sin_fechas = technical.calcular_rsi_semanal(precios, 14)
    assert con_fechas == technical.calcular_rsi(precios, 14)
    # sin fechas se asumen días hábiles consecutivos: otra agrupación semanal
    assert sin_fechas != con_fechas


def test_rsi_semanal_con_huecos_y_feriados_usa_las_fechas_reales():
    fechas = pd.bdate_range("2023-01-02", periods=320)
    fechas = fechas.delete([10, 11, 50, 51, 52, 120, 200, 201])  # feriados / huecos
    precios = _caminata(len(fechas), semilla=11)
    esperado_semanal = (pd.Series(precios, index=fechas)
                        .resample("W-FRI").last().dropna())
    esperado = technical.calcular_rsi(esperado_semanal.values, 14)
    assert technical.calcular_rsi_semanal(precios, 14, fechas) == esperado


def test_rsi_semanal_con_fechas_de_largo_distinto_cae_al_indice_sintetico():
    precios = _caminata(150)
    fechas_cortas = pd.bdate_range("2023-01-02", periods=10)
    valor = technical.calcular_rsi_semanal(precios, 14, fechas_cortas)
    assert 0.0 <= valor <= 100.0


# ---------------------------------------------------------------------------
# analizar_accion con yfinance falso
# ---------------------------------------------------------------------------
def _hist(cierres):
    idx = pd.bdate_range(end="2024-06-28", periods=len(cierres))
    return pd.DataFrame({"Close": np.asarray(cierres, dtype=float),
                         "Volume": np.full(len(cierres), 1_000_000.0)}, index=idx)


def _falso_ticker(monkeypatch, df):
    class FalsoTicker:
        def __init__(self, simbolo):
            self.simbolo = simbolo

        def history(self, *args, **kwargs):
            return df.copy()

    monkeypatch.setattr(technical.yf, "Ticker", FalsoTicker)


def test_analizar_accion_devuelve_momentum_3m(monkeypatch):
    cierres = np.linspace(100.0, 200.0, 252)
    _falso_ticker(monkeypatch, _hist(cierres))
    r = technical.analizar_accion("XYZ")
    assert r is not None
    esperado = round((cierres[-1] - cierres[-64]) / cierres[-64] * 100, 2)
    assert r["momentum_3m"] == pytest.approx(esperado, abs=0.01)
    assert r["momentum_3m"] > 0


def test_trailing_stop_true_si_hay_posicion_y_cayo_desde_el_maximo(monkeypatch):
    cierres = np.r_[np.linspace(100, 200, 200), np.linspace(200, 160, 52)]
    df = _hist(cierres)
    _falso_ticker(monkeypatch, df)
    compras = {"XYZ": {"fecha_compra": df.index[50].strftime("%Y-%m-%d"), "precio_compra": 110.0}}
    r = technical.analizar_accion("XYZ", compras)
    assert r["trailing_stop"]
    assert r["caida_desde_compra"] >= ACCION_TRAILING_STOP_PCT
    assert r["senal"] == "TRAILING STOP"


def test_trailing_stop_false_si_no_esta_en_historico_aunque_haya_caido(monkeypatch):
    cierres = np.r_[np.linspace(100, 200, 200), np.linspace(200, 160, 52)]
    _falso_ticker(monkeypatch, _hist(cierres))
    r = technical.analizar_accion("XYZ", {})
    assert not r["trailing_stop"]
    assert r["caida_desde_compra"] == 0.0
    r2 = technical.analizar_accion("XYZ", {"OTRO": {"fecha_compra": "2024-01-02"}})
    assert not r2["trailing_stop"]


def test_trailing_stop_ignora_maximos_anteriores_a_la_fecha_de_compra(monkeypatch):
    # máximo antiguo (300) antes de comprar; después el precio se mantiene en 100
    cierres = np.r_[np.full(60, 300.0), np.full(192, 100.0)]
    df = _hist(cierres)
    _falso_ticker(monkeypatch, df)
    compras = {"XYZ": {"fecha_compra": df.index[100].strftime("%Y-%m-%d")}}
    r = technical.analizar_accion("XYZ", compras)
    assert not r["trailing_stop"]
    assert r["caida_desde_compra"] == pytest.approx(0.0, abs=0.01)


def test_trailing_stop_false_con_posicion_sin_caida(monkeypatch):
    df = _hist(np.linspace(100.0, 200.0, 252))
    _falso_ticker(monkeypatch, df)
    compras = {"XYZ": {"fecha_compra": df.index[50].strftime("%Y-%m-%d")}}
    r = technical.analizar_accion("XYZ", compras)
    assert not r["trailing_stop"]


# ---------------------------------------------------------------------------
# ATR y niveles_atr
# ---------------------------------------------------------------------------
def test_calcular_atr_con_high_low_a_mano():
    # TR1 = max(2, 2, 0) = 2 ; TR2 = max(2, 1, 1) = 2 ; semilla (periodo 2) = 2
    c = [10, 11, 12]
    h = [10, 12, 13]
    l = [10, 10, 11]
    assert technical.calcular_atr(h, l, c, 2) == 2.0
    # TR3 = max(1, 1, 0) = 1 con c=[..,12,12], h=13, l=12 -> (2*1 + 1)/2 = 1.5
    assert technical.calcular_atr(h + [13], l + [12], c + [12], 2) == 1.5


def test_calcular_atr_aproximacion_solo_cierres():
    # TR = |dC| = [1, 1, 1, 2] ; semilla 1 ; (1+1)/2 = 1 ; (1+2)/2 = 1.5
    assert technical.calcular_atr(None, None, [10, 11, 12, 11, 13], 2) == 1.5


def test_calcular_atr_pocos_datos_devuelve_none():
    assert technical.calcular_atr(None, None, [10, 11], 2) is None
    assert technical.calcular_atr(None, None, [10, 11, 12], 14) is None


CLAVES_ANTIGUAS = {
    "simbolo", "tipo", "precio", "rsi", "rsi_semanal", "rsi_mensual", "momentum_3m",
    "momentum_6m", "momentum_12m", "ma20", "ma50", "ma200", "volatilidad", "vol_ratio",
    "tendencia", "max_52", "distancia_max", "distancia_ma200", "surge_semanal", "score",
    "senal", "razon", "circuit_breaker", "alerta_venta", "trailing_stop", "caida_desde_compra",
}


def test_niveles_atr_sin_posicion(monkeypatch):
    _falso_ticker(monkeypatch, _hist(np.linspace(100.0, 200.0, 252)))
    r = technical.analizar_accion("XYZ")
    n = r["niveles_atr"]
    assert n is not None
    assert n["atr_stop"] > 0 and n["atr_trailing"] > 0 and n["atr_pct"] > 0
    assert n["stop_sugerido"] < r["precio"] < n["objetivo_sugerido"]
    assert n["accion_atr"] is None
    assert "precio_compra" not in n and "stop_vigente" not in n
    json.dumps(n)


def test_claves_antiguas_no_cambian_con_niveles_atr(monkeypatch):
    df = _hist(np.linspace(100.0, 200.0, 252))
    _falso_ticker(monkeypatch, df)
    sin = technical.analizar_accion("XYZ")
    con = technical.analizar_accion(
        "XYZ", {"XYZ": {"fecha_compra": df.index[50].strftime("%Y-%m-%d"), "precio_compra": 120.0}})
    assert set(sin) - {"niveles_atr"} == CLAVES_ANTIGUAS
    for k in CLAVES_ANTIGUAS:
        assert sin[k] == con[k]


def test_niveles_atr_con_posicion_salir(monkeypatch):
    cierres = np.r_[np.linspace(100, 200, 200), np.linspace(200, 160, 52)]
    df = _hist(cierres)
    _falso_ticker(monkeypatch, df)
    compras = {"XYZ": {"fecha_compra": df.index[50].strftime("%Y-%m-%d"), "precio_compra": 110.0}}
    n = technical.analizar_accion("XYZ", compras)["niveles_atr"]
    assert n["accion_atr"] == "SALIR (stop ATR)"
    assert n["stop_vigente"] == max(n["stop_inicial"], n["stop_chandelier"])
    assert n["atr_inicial_aproximado"] is False
    json.dumps(n)


def test_niveles_atr_con_posicion_vender_parcial(monkeypatch):
    df = _hist(np.linspace(100.0, 200.0, 252))
    _falso_ticker(monkeypatch, df)
    compras = {"XYZ": {"fecha_compra": df.index[50].strftime("%Y-%m-%d"), "precio_compra": 120.0}}
    n = technical.analizar_accion("XYZ", compras)["niveles_atr"]
    assert n["accion_atr"] == "VENDER 33% (objetivo +2.0R)"
    assert n["r_actual"] >= 2.0
    assert n["objetivo_parcial"] == pytest.approx(120.0 + 2.0 * n["riesgo_r"], abs=1e-3)


def test_niveles_atr_con_posicion_mantener(monkeypatch):
    df = _hist(np.linspace(100.0, 200.0, 252))
    _falso_ticker(monkeypatch, df)
    compras = {"XYZ": {"fecha_compra": df.index[-1].strftime("%Y-%m-%d"), "precio_compra": 200.0}}
    n = technical.analizar_accion("XYZ", compras)["niveles_atr"]
    assert n["accion_atr"] == "MANTENER"
    assert n["stop_vigente"] < 200.0 < n["objetivo_parcial"]


def test_niveles_atr_usa_high_low_si_existen(monkeypatch):
    cierres = np.linspace(100.0, 200.0, 252)
    df = _hist(cierres)
    df["High"] = cierres + 2
    df["Low"] = cierres - 2
    _falso_ticker(monkeypatch, df)
    n = technical.analizar_accion("XYZ")["niveles_atr"]
    assert n["atr_stop"] > 3.5  # rango diario ~4 frente a ~0.4 solo con cierres


def test_analizar_accion_con_pocos_datos_devuelve_none(monkeypatch):
    _falso_ticker(monkeypatch, _hist(np.linspace(1, 2, 20)))
    assert technical.analizar_accion("XYZ") is None
