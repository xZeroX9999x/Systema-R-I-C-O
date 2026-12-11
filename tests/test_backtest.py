import numpy as np
import pandas as pd
import pytest

vbt = pytest.importorskip("vectorbt")

from modules import backtest  # noqa: E402


class _DatosSinteticos:
    """Imita el objeto que devuelve vbt.YFData.download: solo se usa .get('Close'/'Volume')."""

    def __init__(self):
        n = 1260
        t = np.arange(n)
        rng = np.random.default_rng(3)
        cierre = 100 + 0.08 * t + 15 * np.sin(t / 20) + rng.normal(0, 0.8, n)
        idx = pd.bdate_range(end="2024-06-28", periods=n)
        self._datos = {
            "Close": pd.Series(cierre, index=idx),
            "Volume": pd.Series(rng.uniform(0.8e6, 1.2e6, n), index=idx),
        }

    def get(self, nombre):
        return self._datos.get(nombre)


def test_validar_senales_con_datos_sinteticos(monkeypatch):
    monkeypatch.setattr(backtest.vbt.YFData, "download", lambda *a, **k: _DatosSinteticos())
    # Umbrales laxos para garantizar al menos una entrada con datos sintéticos
    monkeypatch.setattr(backtest.config, "ACCION_RSI_MAX_COMPRA", 100)
    monkeypatch.setattr(backtest.config, "ACCION_MOMENTUM_MIN_3M", -100)
    monkeypatch.setattr(backtest.config, "ACCION_VOLUMEN_MIN_RATIO", 0)
    res = backtest.validar_senales([], [], 0.0015)
    for clave in ("sharpe", "total_return", "benchmark_return", "reglas"):
        assert clave in res
    assert isinstance(res["reglas"], str)
    assert isinstance(res["sharpe"], float)
    # Si algún ticker cae en el except, detailed queda vacío o incompleto
    assert res["detailed"], "detailed vacío: el backtest falló en todos los tickers"
    assert set(res["detailed"]) == set(backtest.config.ACCIONES_TACTICAS)
    for ticker, m in res["detailed"].items():
        for clave in ("sharpe", "max_drawdown", "win_rate", "profit_factor",
                      "total_return", "operaciones"):
            assert clave in m, f"{ticker}: falta {clave}"
            assert np.isfinite(m[clave]), f"{ticker}: {clave} no finito"
        assert m["operaciones"] >= 1
        assert 0.0 <= m["win_rate"] <= 1.0
        assert m["profit_factor"] <= backtest.PROFIT_FACTOR_MAX


def test_validar_senales_incluye_comparacion(monkeypatch):
    monkeypatch.setattr(backtest.vbt.YFData, "download", lambda *a, **k: _DatosSinteticos())
    monkeypatch.setattr(backtest.config, "ACCION_RSI_MAX_COMPRA", 100)
    monkeypatch.setattr(backtest.config, "ACCION_MOMENTUM_MIN_3M", -100)
    monkeypatch.setattr(backtest.config, "ACCION_VOLUMEN_MIN_RATIO", 0)
    res = backtest.validar_senales([], [], 0.0015)
    comp = res["comparacion"]
    for est in ("actual", "atr", "buy_hold", "e1_retroceso", "e2_fuerza",
                "e3_retroceso_fuerza", "s1_tendencia"):
        assert est in comp and comp[est]
        assert est in comp["fuera_de_muestra"]
        assert "exposicion" in comp[est]
        for v in comp[est].values():
            assert np.isfinite(v)
    assert set(comp["detalle"]) == set(backtest.config.ACCIONES_TACTICAS)
    assert set(comp["detalle"][next(iter(comp["detalle"]))]) == {
        "actual", "atr", "buy_hold", "e1_retroceso", "e2_fuerza", "e3_retroceso_fuerza",
        "s1_tendencia"}


def test_resultado_vacio_incluye_comparacion():
    assert backtest._resultado_vacio()["comparacion"] == {}


def test_validar_senales_no_usa_vbt_rsi(monkeypatch):
    def prohibido(*a, **k):
        raise AssertionError("el backtest no debe usar vbt.RSI")

    monkeypatch.setattr(backtest.vbt.RSI, "run", prohibido)
    monkeypatch.setattr(backtest.vbt.YFData, "download", lambda *a, **k: _DatosSinteticos())
    monkeypatch.setattr(backtest.config, "ACCION_RSI_MAX_COMPRA", 100)
    monkeypatch.setattr(backtest.config, "ACCION_MOMENTUM_MIN_3M", -100)
    monkeypatch.setattr(backtest.config, "ACCION_VOLUMEN_MIN_RATIO", 0)
    res = backtest.validar_senales([], [], 0.0015)
    assert set(res["detailed"]) == set(backtest.config.ACCIONES_TACTICAS)


def test_validar_senales_sin_datos_devuelve_resultado_vacio(monkeypatch):
    def sin_red(*a, **k):
        raise RuntimeError("sin red")

    monkeypatch.setattr(backtest.vbt.YFData, "download", sin_red)
    res = backtest.validar_senales([], [], 0.0015)
    assert res["sharpe"] == 0.0
    assert res["total_return"] == 0.0
    assert res["benchmark_return"] == 0.0
    assert res["reglas"] == ""
