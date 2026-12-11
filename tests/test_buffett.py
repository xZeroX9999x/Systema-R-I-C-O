import pandas as pd
import pytest

from modules import buffett_engine
from modules.config import (
    BUFFETT_ANOS_PROYECCION, BUFFETT_CRECIMIENTO, BUFFETT_CRECIMIENTO_TERMINAL,
    BUFFETT_TASA_DESCUENTO,
)

FCF = 1000.0
ACCIONES = 100
CAJA = 300.0
DEUDA = 200.0
UTILIDAD = 100.0


def _fabricar_ticker(balance):
    financials = pd.DataFrame(
        {"2023": [1000.0, UTILIDAD, 200.0, 500.0], "2022": [900.0, 90.0, 180.0, 450.0]},
        index=["Total Revenue", "Net Income", "Operating Income", "Gross Profit"])
    cashflow = pd.DataFrame({"2023": [FCF], "2022": [900.0]}, index=["Free Cash Flow"])
    historia = pd.DataFrame({"Close": [48.0, 50.0]},
                            index=pd.bdate_range("2024-06-27", periods=2))

    class FalsoTicker:
        def __init__(self, simbolo):
            self.financials = financials
            self.balance_sheet = balance
            self.cashflow = cashflow
            self.info = {"sharesOutstanding": ACCIONES}

        def history(self, *args, **kwargs):
            return historia

    return FalsoTicker


def _balance(filas):
    return pd.DataFrame({"2023": list(filas.values())}, index=list(filas.keys()))


def _vp_diez_anios():
    vp, fcf = 0.0, FCF
    for anio in range(1, BUFFETT_ANOS_PROYECCION + 1):
        fcf *= 1 + BUFFETT_CRECIMIENTO
        vp += fcf / (1 + BUFFETT_TASA_DESCUENTO) ** anio
    vp_terminal = (fcf * (1 + BUFFETT_CRECIMIENTO_TERMINAL)
                   / (BUFFETT_TASA_DESCUENTO - BUFFETT_CRECIMIENTO_TERMINAL)
                   / (1 + BUFFETT_TASA_DESCUENTO) ** BUFFETT_ANOS_PROYECCION)
    return vp, vp_terminal


def test_valor_terminal_esta_incluido(monkeypatch):
    balance = _balance({"Stockholders Equity": 500.0, "Total Debt": DEUDA,
                        "Cash And Cash Equivalents": CAJA})
    monkeypatch.setattr(buffett_engine.yf, "Ticker", _fabricar_ticker(balance))
    r = buffett_engine.analizar_filosofia_buffett("XYZ")
    assert r is not None
    vp, vp_terminal = _vp_diez_anios()
    solo_10_anios = round((vp - DEUDA + CAJA) / ACCIONES, 2)
    con_terminal = round((vp + vp_terminal - DEUDA + CAJA) / ACCIONES, 2)
    assert r["valor_intrinseco"] > solo_10_anios
    assert r["valor_intrinseco"] == pytest.approx(con_terminal, abs=0.02)


def test_deuda_no_se_duplica_con_total_debt_y_long_term_debt(monkeypatch):
    balance = _balance({"Stockholders Equity": 500.0, "Total Debt": DEUDA,
                        "Long Term Debt": DEUDA, "Current Debt": 50.0,
                        "Cash And Cash Equivalents": CAJA})
    monkeypatch.setattr(buffett_engine.yf, "Ticker", _fabricar_ticker(balance))
    r = buffett_engine.analizar_filosofia_buffett("XYZ")
    assert r is not None
    assert r["anos_deuda"] == round(DEUDA / UTILIDAD, 2)   # 2,0; con doble conteo sería 4,0 o más


def test_sin_total_debt_suma_los_componentes(monkeypatch):
    balance = _balance({"Stockholders Equity": 500.0, "Long Term Debt": 150.0,
                        "Current Debt": 50.0, "Cash And Cash Equivalents": CAJA})
    monkeypatch.setattr(buffett_engine.yf, "Ticker", _fabricar_ticker(balance))
    r = buffett_engine.analizar_filosofia_buffett("XYZ")
    assert r["anos_deuda"] == round(200.0 / UTILIDAD, 2)


def _ticker_con(financials, balance, cashflow):
    historia = pd.DataFrame({"Close": [48.0, 50.0]},
                            index=pd.bdate_range("2024-06-27", periods=2))

    class Falso:
        def __init__(self, simbolo):
            self.financials = financials
            self.balance_sheet = balance
            self.cashflow = cashflow
            self.info = {"sharesOutstanding": ACCIONES}

        def history(self, *args, **kwargs):
            return historia

    return Falso


def _df(nombres, col_reciente=None):
    """nombres: lista de (nombre, valor_2023, valor_2022)."""
    return pd.DataFrame(
        {"2023": [n[1] for n in nombres] if col_reciente is None else col_reciente,
         "2022": [n[2] for n in nombres]},
        index=[n[0] for n in nombres])


ESTADOS = {
    "espacios": (["Total Revenue", "Net Income", "Operating Income", "Gross Profit"],
                 ["Stockholders Equity", "Total Debt", "Cash And Cash Equivalents"],
                 ["Free Cash Flow"]),
    "camel": (["TotalRevenue", "NetIncome", "OperatingIncome", "GrossProfit"],
              ["StockholdersEquity", "TotalDebt", "CashAndCashEquivalents"],
              ["FreeCashFlow"]),
    "alias": (["Operating Revenue", "Net Income Common Stockholders", "Operating Income",
               "Gross Profit"],
              ["Common Stock Equity", "Total Debt", "Cash And Cash Equivalents"],
              ["Free Cash Flow"]),
}


def _estados(clave, col_reciente_nan=False):
    f, b, c = ESTADOS[clave]
    fin = _df(list(zip(f, [1000.0, UTILIDAD, 200.0, 500.0], [900.0, 90.0, 180.0, 450.0])))
    bal = _df(list(zip(b, [500.0, DEUDA, CAJA], [400.0, 150.0, 200.0])))
    cf = _df(list(zip(c, [FCF], [900.0])))
    if col_reciente_nan:
        for d in (fin, bal, cf):
            d["2023"] = float("nan")
        # la columna más reciente vacía: se usa 2022 con sus valores
    return fin, bal, cf


@pytest.mark.parametrize("clave", ["espacios", "camel", "alias"])
def test_nombres_de_fila_equivalentes(monkeypatch, clave):
    fin, bal, cf = _estados("espacios")
    ref = _ticker_con(fin, bal, cf)
    monkeypatch.setattr(buffett_engine.yf, "Ticker", ref)
    esperado = buffett_engine.analizar_filosofia_buffett("XYZ")
    assert esperado is not None

    fin, bal, cf = _estados(clave)
    monkeypatch.setattr(buffett_engine.yf, "Ticker", _ticker_con(fin, bal, cf))
    assert buffett_engine.analizar_filosofia_buffett("XYZ") == esperado


def test_columna_reciente_nan_usa_la_siguiente(monkeypatch):
    fin, bal, cf = _estados("espacios", col_reciente_nan=True)
    monkeypatch.setattr(buffett_engine.yf, "Ticker", _ticker_con(fin, bal, cf))
    r = buffett_engine.analizar_filosofia_buffett("XYZ")
    assert r is not None
    assert r["margen_bruto"] == 50.0          # 450 / 900 de 2022
    assert r["anos_deuda"] == round(150.0 / 90.0, 2)


def test_metrica_esencial_ausente_devuelve_none_y_lista_filas(monkeypatch, caplog):
    fin, bal, cf = _estados("camel")
    fin = fin.drop(index="TotalRevenue")
    monkeypatch.setattr(buffett_engine.yf, "Ticker", _ticker_con(fin, bal, cf))
    with caplog.at_level("WARNING"):
        assert buffett_engine.analizar_filosofia_buffett("XYZ") is None
    assert "Total Revenue" in caplog.text
    assert "NetIncome" in caplog.text


def test_sin_estados_financieros_devuelve_none(monkeypatch):
    class Vacio:
        def __init__(self, simbolo):
            self.financials = pd.DataFrame()
            self.balance_sheet = pd.DataFrame()
            self.cashflow = pd.DataFrame()

    monkeypatch.setattr(buffett_engine.yf, "Ticker", Vacio)
    assert buffett_engine.analizar_filosofia_buffett("XYZ") is None
