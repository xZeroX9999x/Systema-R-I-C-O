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


def _fabricar_ticker(balance, cashflow=None, info=None):
    financials = pd.DataFrame(
        {"2023": [1000.0, UTILIDAD, 200.0, 500.0], "2022": [900.0, 90.0, 180.0, 450.0]},
        index=["Total Revenue", "Net Income", "Operating Income", "Gross Profit"])
    if cashflow is None:
        cashflow = pd.DataFrame({"2023": [FCF], "2022": [900.0]}, index=["Free Cash Flow"])
    info_ticker = {"sharesOutstanding": ACCIONES} if info is None else info
    historia = pd.DataFrame({"Close": [48.0, 50.0]},
                            index=pd.bdate_range("2024-06-27", periods=2))

    class FalsoTicker:
        def __init__(self, simbolo):
            self.financials = financials
            self.balance_sheet = balance
            self.cashflow = cashflow

        @property
        def info(self):
            if isinstance(info_ticker, Exception):
                raise info_ticker
            return info_ticker

        def history(self, *args, **kwargs):
            return historia

    return FalsoTicker


def _balance(filas):
    return pd.DataFrame({"2023": list(filas.values())}, index=list(filas.keys()))


FCF_MEDIO = (FCF + 900.0) / 2   # solo hay 2 años en el fixture por defecto


def _vp_diez_anios(base=FCF_MEDIO):
    vp, fcf = 0.0, base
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
    solo_10_anios = round(vp / ACCIONES, 2)
    con_terminal = round((vp + vp_terminal) / ACCIONES, 2)
    assert r["valor_intrinseco"] > solo_10_anios
    assert r["valor_intrinseco"] == pytest.approx(con_terminal, abs=0.02)


def test_valor_sin_ajuste_de_deuda_ni_caja(monkeypatch):
    """Mismo valor con deuda/caja muy distintas: el FCF ya es posterior a intereses."""
    valores = []
    for deuda, caja in [(200.0, 300.0), (5000.0, 0.0)]:
        balance = _balance({"Stockholders Equity": 500.0, "Total Debt": deuda,
                            "Cash And Cash Equivalents": caja})
        monkeypatch.setattr(buffett_engine.yf, "Ticker", _fabricar_ticker(balance))
        valores.append(buffett_engine.analizar_filosofia_buffett("XYZ")["valor_intrinseco"])
    assert valores[0] == valores[1]
    vp, vp_t = _vp_diez_anios()
    assert valores[0] == pytest.approx((vp + vp_t) / ACCIONES, abs=0.02)


def test_fcf_normalizado_media_de_3_anios_con_un_nan(monkeypatch):
    cashflow = pd.DataFrame({"2023": [1200.0], "2022": [float("nan")],
                             "2021": [900.0], "2020": [600.0], "2019": [10000.0]},
                            index=["Free Cash Flow"])
    balance = _balance({"Stockholders Equity": 500.0, "Total Debt": DEUDA})
    monkeypatch.setattr(buffett_engine.yf, "Ticker", _fabricar_ticker(balance, cashflow))
    r = buffett_engine.analizar_filosofia_buffett("XYZ")
    assert r["fcf_normalizado"] == 900.0          # (1200 + 900 + 600) / 3; 2019 no cuenta
    vp, vp_t = _vp_diez_anios(900.0)
    assert r["valor_intrinseco"] == pytest.approx((vp + vp_t) / ACCIONES, abs=0.02)


def test_fcf_por_anio_usa_ocf_menos_capex_si_falta_fcf(monkeypatch):
    cashflow = pd.DataFrame({"2023": [1000.0, -200.0], "2022": [700.0, -100.0]},
                            index=["Operating Cash Flow", "Capital Expenditure"])
    balance = _balance({"Stockholders Equity": 500.0, "Total Debt": DEUDA})
    monkeypatch.setattr(buffett_engine.yf, "Ticker", _fabricar_ticker(balance, cashflow))
    r = buffett_engine.analizar_filosofia_buffett("XYZ")
    assert r["fcf_normalizado"] == 700.0          # (800 + 600) / 2


def test_precio_sobre_valor_y_razon_legible(monkeypatch):
    balance = _balance({"Stockholders Equity": 500.0, "Total Debt": 0.0})
    # utilidad alta para puntuar 75+ y acciones pocas para que el precio quede por encima del valor
    cashflow = pd.DataFrame({"2023": [100.0]}, index=["Free Cash Flow"])
    monkeypatch.setattr(buffett_engine.yf, "Ticker", _fabricar_ticker(balance, cashflow))
    r = buffett_engine.analizar_filosofia_buffett("XYZ")
    assert r["precio_sobre_valor"] == round(50.0 / r["valor_intrinseco"], 2)
    assert r["precio_sobre_valor"] > 1
    assert r["margen_seguridad"] < 0
    assert r["senal"] == "VALOR EXCELENTE / PRECIO ALTO"
    assert f"Cotiza a {r['precio_sobre_valor']}× su valor intrínseco" in r["razon"]


def test_acciones_de_respaldo_desde_el_balance(monkeypatch):
    balance = _balance({"Stockholders Equity": 500.0, "Total Debt": DEUDA,
                        "Ordinary Shares Number": 50.0})
    monkeypatch.setattr(buffett_engine.yf, "Ticker", _fabricar_ticker(balance, info={}))
    r = buffett_engine.analizar_filosofia_buffett("XYZ")
    assert r is not None
    vp, vp_t = _vp_diez_anios()
    assert r["valor_intrinseco"] == pytest.approx((vp + vp_t) / 50.0, abs=0.02)


def test_acciones_de_respaldo_si_info_falla(monkeypatch):
    balance = _balance({"Stockholders Equity": 500.0, "Total Debt": DEUDA,
                        "Share Issued": 50.0})
    monkeypatch.setattr(buffett_engine.yf, "Ticker",
                        _fabricar_ticker(balance, info=RuntimeError("sin red")))
    assert buffett_engine.analizar_filosofia_buffett("XYZ") is not None


def test_sin_acciones_devuelve_none_con_warning(monkeypatch, caplog):
    balance = _balance({"Stockholders Equity": 500.0, "Total Debt": DEUDA})
    monkeypatch.setattr(buffett_engine.yf, "Ticker", _fabricar_ticker(balance, info={}))
    with caplog.at_level("WARNING"):
        assert buffett_engine.analizar_filosofia_buffett("XYZ") is None
    assert "XYZ" in caplog.text and "sharesOutstanding" in caplog.text


def test_fcf_normalizado_no_positivo_devuelve_none_con_warning(monkeypatch, caplog):
    cashflow = pd.DataFrame({"2023": [-500.0], "2022": [100.0]}, index=["Free Cash Flow"])
    balance = _balance({"Stockholders Equity": 500.0, "Total Debt": DEUDA})
    monkeypatch.setattr(buffett_engine.yf, "Ticker", _fabricar_ticker(balance, cashflow))
    with caplog.at_level("WARNING"):
        assert buffett_engine.analizar_filosofia_buffett("XYZ") is None
    assert "XYZ" in caplog.text and "FCF normalizado" in caplog.text and "-200.00" in caplog.text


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


def test_sin_estados_financieros_devuelve_none(monkeypatch, caplog):
    class Vacio:
        def __init__(self, simbolo):
            self.financials = pd.DataFrame()
            self.balance_sheet = pd.DataFrame()
            self.cashflow = pd.DataFrame()

    monkeypatch.setattr(buffett_engine.yf, "Ticker", Vacio)
    with caplog.at_level("WARNING"):
        assert buffett_engine.analizar_filosofia_buffett("XYZ") is None
    assert "XYZ" in caplog.text
