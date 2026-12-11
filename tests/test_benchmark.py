import numpy as np
import pandas as pd
import pytest

from modules import benchmark, state


def _falso_vt(monkeypatch):
    idx = pd.bdate_range("2024-01-02", periods=80)
    df = pd.DataFrame({"Close": np.linspace(98.0, 112.0, 80)}, index=idx)

    class FalsoTicker:
        def __init__(self, simbolo):
            assert simbolo == "VT"

        def history(self, *args, **kwargs):
            return df

    monkeypatch.setattr(benchmark.yf, "Ticker", FalsoTicker)
    return df


def test_todo_en_vt_con_operaciones_da_diferencia_cero(tmp_path, monkeypatch):
    df = _falso_vt(monkeypatch)
    cierre = float(df.loc["2024-01-10", "Close"])
    ops = tmp_path / "operaciones.csv"
    state.registrar_operacion(str(ops), "2024-01-10", "VT", "COMPRA", 100000, cierre, 1000.0)
    posiciones = state.get_historico_compras({}, None, str(ops))

    res = benchmark.comparar_con_vt(posiciones, {"VT": 110.0}, str(tmp_path / "h.csv"), str(ops))
    assert res["origen"] == "operaciones"
    assert res["invertido_usd"] == pytest.approx(100.0)
    assert res["diferencia_pp"] == pytest.approx(0.0, abs=0.01)
    assert res["valor_estrategia_usd"] == pytest.approx(res["valor_solo_vt_usd"], abs=0.01)


def test_todo_en_vt_con_recomendaciones_da_diferencia_cero(tmp_path, monkeypatch, escribir_historico):
    df = _falso_vt(monkeypatch)
    cierre = float(df.loc["2024-01-10", "Close"])
    hist = escribir_historico(tmp_path / "historico_decisiones.csv", [
        {"fecha": "2024-01-10 14:00:00 UTC", "ticker": "VT", "precio_usd": cierre,
         "monto_clp": 100000, "usd_clp": 1000},
        {"fecha": "2024-01-10 14:00:00 UTC", "ticker": "RESERVA", "tipo": "CASH",
         "monto_clp": 2500, "usd_clp": 1000},
    ])
    posiciones = state.get_historico_compras({}, hist, str(tmp_path / "no_hay_ops.csv"))

    res = benchmark.comparar_con_vt(posiciones, {"VT": 110.0}, hist, str(tmp_path / "no_hay_ops.csv"))
    assert res["origen"] == "recomendaciones"
    assert res["invertido_usd"] == pytest.approx(100.0)   # RESERVA no cuenta como compra
    assert res["diferencia_pp"] == pytest.approx(0.0, abs=0.01)


def test_sin_flujos_devuelve_vacio(tmp_path, monkeypatch):
    _falso_vt(monkeypatch)
    assert benchmark.comparar_con_vt({}, {}, str(tmp_path / "h.csv"), str(tmp_path / "o.csv")) == {}


def test_error_de_yfinance_devuelve_vacio(tmp_path, monkeypatch):
    ops = tmp_path / "operaciones.csv"
    state.registrar_operacion(str(ops), "2024-01-10", "VT", "COMPRA", 100000, 100.0, 1000.0)

    class Roto:
        def __init__(self, simbolo):
            raise RuntimeError("sin red")

    monkeypatch.setattr(benchmark.yf, "Ticker", Roto)
    assert benchmark.comparar_con_vt({}, {}, str(tmp_path / "h.csv"), str(ops)) == {}
