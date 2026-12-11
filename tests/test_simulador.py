import numpy as np
import pandas as pd
import pytest

from modules import config, simulador

COM = 0.0015
N = 60


def _base(n=N):
    """Serie plana alternante 100/101 (ATR de cierres = 1, RSI ~ 50)."""
    idx = pd.bdate_range("2023-01-02", periods=n)
    c = np.array([100.0 + (i % 2) for i in range(n)])
    return idx, c


def _serie(idx, valores):
    return pd.Series(valores, index=idx, dtype=float)


def _entrada_en(idx, dia):
    e = pd.Series(False, index=idx)
    e.iloc[dia] = True
    return e


def test_stop_atr_inicial_sale_al_nivel_del_stop():
    idx, c = _base()
    c[33] = 100.0
    low = c.copy()
    low[33] = 95.0
    res = simulador.simular(_serie(idx, c), "atr", entradas=_entrada_en(idx, 30),
                            high=_serie(idx, c), low=_serie(idx, low), comision=COM)
    ops = res["operaciones"]
    assert len(ops) == 1
    # entrada al cierre del día 31 (101), ATR14=1 -> stop = 101 - 2 = 99
    assert ops[0]["precio_entrada"] == pytest.approx(101.0)
    assert ops[0]["motivo"] == "stop_atr"
    assert ops[0]["precio_salida"] == pytest.approx(99.0)
    assert ops[0]["pnl"] < 0


def test_venta_parcial_a_2r_y_luego_break_even():
    idx, c = _base()
    c[32], c[33], c[34] = 104.0, 104.0, 101.5
    high, low = c.copy(), c.copy()
    high[32], low[32] = 106.0, 100.0   # toca el objetivo 101 + 2*2 = 105
    high[34], low[34] = 102.0, 100.0   # cae al break-even (101)
    res = simulador.simular(_serie(idx, c), "atr", entradas=_entrada_en(idx, 30),
                            high=_serie(idx, high), low=_serie(idx, low), comision=COM)
    ops = res["operaciones"]
    assert [o["motivo"] for o in ops] == ["parcial_2R", "stop_atr"]
    assert ops[0]["precio_salida"] == pytest.approx(105.0)
    assert ops[1]["precio_salida"] == pytest.approx(101.0)
    assert ops[0]["qty"] / (ops[0]["qty"] + ops[1]["qty"]) == pytest.approx(config.VENTA_PARCIAL_PCT / 100)
    assert sum(o["pnl"] for o in ops) >= 0


def test_estrategia_actual_sale_por_trailing_15():
    idx, c = _base()
    c[33] = 90.0
    high, low = c.copy(), c.copy()
    high[33], low[33] = 95.0, 85.0
    res = simulador.simular(_serie(idx, c), "actual", entradas=_entrada_en(idx, 30),
                            high=_serie(idx, high), low=_serie(idx, low), comision=COM)
    ops = res["operaciones"]
    assert len(ops) == 1
    assert ops[0]["motivo"] == "trailing"
    assert ops[0]["precio_salida"] == pytest.approx(101.0 * (1 - config.ACCION_TRAILING_STOP_PCT / 100))


def test_sin_sesgo_de_anticipacion_senal_ultimo_dia():
    idx, c = _base()
    for est in ("actual", "atr"):
        res = simulador.simular(_serie(idx, c), est, entradas=_entrada_en(idx, N - 1), comision=COM)
        assert res["operaciones"] == []
        assert not res["invertido"].any()
        assert (res["equity"] == res["equity"].iloc[0]).all()


def test_buy_hold_retorno_total_menos_comisiones():
    n = 260
    idx = pd.bdate_range("2022-01-03", periods=n)
    c = 100.0 + 0.5 * np.arange(n)
    serie = _serie(idx, c)
    res = simulador.simular(serie, "buy_hold", comision=COM)
    i0 = 199  # primer día con MA200 válida
    esperado = c[-1] * (1 - COM) / (c[i0] * (1 + COM)) - 1
    m = simulador.metricas(res)
    assert m["total_return"] == pytest.approx(esperado, rel=1e-9)
    assert m["operaciones"] == 1
    assert m["exposicion"] == pytest.approx((n - i0) / n)


def test_metricas_sin_nan_ni_inf():
    n = 400
    rng = np.random.default_rng(7)
    idx = pd.bdate_range("2022-01-03", periods=n)
    c = _serie(idx, 100 * np.exp(np.cumsum(rng.normal(0.0004, 0.015, n))))
    entradas = pd.Series(rng.random(n) < 0.1, index=idx)
    r = simulador.comparar_ticker(c, entradas, comision=COM)
    for bloque in (r["completo"], r["fuera_de_muestra"]):
        assert set(bloque) == {"actual", "atr", "buy_hold"}
        for est, m in bloque.items():
            assert set(m) == {"total_return", "sharpe", "max_drawdown", "win_rate",
                              "profit_factor", "operaciones", "exposicion"}
            for k, v in m.items():
                assert np.isfinite(v), f"{est}.{k} no finito"
            assert m["max_drawdown"] <= 0
            assert m["profit_factor"] <= simulador.PROFIT_FACTOR_MAX
            assert 0.0 <= m["exposicion"] <= 1.0
