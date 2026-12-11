import csv
import sqlite3
from datetime import datetime

import pytest

from modules import state


def _op(ruta, fecha, ticker, tipo, monto, precio, usd_clp=1000.0, nota=""):
    state.registrar_operacion(str(ruta), fecha, ticker, tipo, monto, precio, usd_clp, nota)


# ---------------------------------------------------------------------------
# Registro de operaciones reales
# ---------------------------------------------------------------------------
def test_costo_medio_de_dos_compras(tmp_path):
    ruta = tmp_path / "operaciones.csv"
    _op(ruta, "2024-01-10", "VT", "COMPRA", 100000, 100.0)   # 1 unidad a 100
    _op(ruta, "2024-02-10", "VT", "COMPRA", 200000, 200.0)   # 1 unidad a 200
    pos = state.posiciones_desde_operaciones(state.cargar_operaciones(str(ruta)))
    assert pos["VT"]["unidades"] == pytest.approx(2.0)
    assert pos["VT"]["precio_compra"] == pytest.approx(150.0)
    assert pos["VT"]["invertido_usd"] == pytest.approx(300.0)
    assert pos["VT"]["fecha_compra"] == "2024-01-10"


def test_venta_parcial_reduce_unidades_sin_cambiar_el_costo_medio(tmp_path):
    ruta = tmp_path / "operaciones.csv"
    _op(ruta, "2024-01-10", "VT", "COMPRA", 100000, 100.0)
    _op(ruta, "2024-02-10", "VT", "COMPRA", 200000, 200.0)
    _op(ruta, "2024-03-10", "VT", "VENTA", 100000, 150.0)    # 0,6667 unidades
    pos = state.posiciones_desde_operaciones(state.cargar_operaciones(str(ruta)))
    assert pos["VT"]["unidades"] == pytest.approx(2.0 - 100000 / 1000 / 150.0)
    assert pos["VT"]["precio_compra"] == pytest.approx(150.0)


def test_cierre_y_reapertura_de_posicion(tmp_path):
    ruta = tmp_path / "operaciones.csv"
    _op(ruta, "2024-01-10", "NVDA", "COMPRA", 100000, 100.0)
    _op(ruta, "2024-02-10", "NVDA", "VENTA", 150000, 150.0)   # vende la 1 unidad completa
    pos = state.posiciones_desde_operaciones(state.cargar_operaciones(str(ruta)))
    assert "NVDA" not in pos

    _op(ruta, "2024-03-10", "NVDA", "COMPRA", 120000, 120.0)  # reabre
    pos = state.posiciones_desde_operaciones(state.cargar_operaciones(str(ruta)))
    assert pos["NVDA"]["fecha_compra"] == "2024-03-10"
    assert pos["NVDA"]["precio_compra"] == pytest.approx(120.0)
    assert pos["NVDA"]["unidades"] == pytest.approx(1.0)


def test_venta_sin_posicion_se_ignora(tmp_path):
    ruta = tmp_path / "operaciones.csv"
    _op(ruta, "2024-01-10", "KO", "VENTA", 100000, 100.0)
    assert state.posiciones_desde_operaciones(state.cargar_operaciones(str(ruta))) == {}


def test_registrar_operacion_valida_entradas(tmp_path):
    ruta = str(tmp_path / "operaciones.csv")
    with pytest.raises(ValueError):
        state.registrar_operacion(ruta, "2024-01-10", "VT", "REGALO", 1000, 10, 900)
    with pytest.raises(ValueError):
        state.registrar_operacion(ruta, "10/01/2024", "VT", "COMPRA", 1000, 10, 900)
    with pytest.raises(ValueError):
        state.registrar_operacion(ruta, "2024-01-10", "VT", "COMPRA", -5, 10, 900)


def test_cargar_operaciones_ignora_filas_invalidas(tmp_path):
    ruta = tmp_path / "operaciones.csv"
    ruta.write_text(
        "fecha,ticker,tipo,monto_clp,precio,usd_clp,nota\n"
        "2024-01-10,VT,COMPRA,100000,100,1000,ok\n"
        "no-es-fecha,VT,COMPRA,100000,100,1000,\n"
        "2024-01-11,,COMPRA,100000,100,1000,\n"
        "2024-01-12,VT,COMPRA,-1,100,1000,\n",
        encoding="utf-8")
    ops = state.cargar_operaciones(str(ruta))
    assert len(ops) == 1 and ops[0]["nota"] == "ok"


# ---------------------------------------------------------------------------
# Histórico de compras: operaciones vs recomendaciones
# ---------------------------------------------------------------------------
def test_fallback_a_recomendaciones_sin_operaciones(tmp_path, escribir_historico):
    hist = escribir_historico(tmp_path / "historico_decisiones.csv", [
        {"fecha": "2024-01-10 14:00:00 UTC", "ticker": "VT", "precio_usd": 100,
         "monto_clp": 100000, "usd_clp": 1000},
        {"fecha": "2024-02-10 14:00:00 UTC", "ticker": "VT", "precio_usd": 200,
         "monto_clp": 100000, "usd_clp": 1000},
    ])
    res = state.get_historico_compras({}, hist, str(tmp_path / "no_existe.csv"))
    assert res["VT"]["origen"] == "recomendaciones"
    assert res["VT"]["fecha_compra"] == "2024-01-10"
    assert res["VT"]["unidades"] == pytest.approx(1.0 + 0.5)


def test_con_operaciones_se_usa_solo_ese_registro(tmp_path, escribir_historico):
    hist = escribir_historico(tmp_path / "historico_decisiones.csv", [
        {"fecha": "2024-01-10 14:00:00 UTC", "ticker": "NVDA", "precio_usd": 100,
         "monto_clp": 100000, "usd_clp": 1000},
    ])
    ops = tmp_path / "operaciones.csv"
    _op(ops, "2024-01-15", "VT", "COMPRA", 100000, 100.0)
    res = state.get_historico_compras({}, hist, str(ops))
    assert set(res) == {"VT"}
    assert res["VT"]["origen"] == "operaciones"


# ---------------------------------------------------------------------------
# Reserva y compra del mes
# ---------------------------------------------------------------------------
def test_saldo_reserva_suma_aportes_y_despliegues(tmp_path, escribir_historico):
    hist = escribir_historico(tmp_path / "historico_decisiones.csv", [
        {"fecha": "2024-01-10 14:00:00 UTC", "ticker": "RESERVA", "tipo": "CASH", "monto_clp": 2500},
        {"fecha": "2024-02-10 14:00:00 UTC", "ticker": "RESERVA", "tipo": "CASH", "monto_clp": 2500},
        {"fecha": "2024-03-10 14:00:00 UTC", "ticker": "RESERVA", "tipo": "CASH", "monto_clp": -3000},
        {"fecha": "2024-03-10 14:00:00 UTC", "ticker": "VT", "precio_usd": 100, "monto_clp": 99999},
    ])
    assert state.saldo_reserva(hist) == pytest.approx(2000.0)


def test_saldo_reserva_sin_archivo_es_cero(tmp_path):
    assert state.saldo_reserva(str(tmp_path / "nada.csv")) == 0.0


def test_fecha_compra_del_mes(tmp_path, escribir_historico):
    hist = escribir_historico(tmp_path / "historico_decisiones.csv", [
        {"fecha": "2024-05-20 14:00:00 UTC", "ticker": "VT", "precio_usd": 100,
         "monto_clp": 30000, "usd_clp": 1000},
        {"fecha": "2024-06-10 14:00:00 UTC", "ticker": "VT", "precio_usd": 100,
         "monto_clp": 30000, "usd_clp": 1000},
        {"fecha": "2024-06-03 14:00:00 UTC", "ticker": "NVDA", "precio_usd": 100,
         "monto_clp": 10000, "usd_clp": 1000},
        {"fecha": "2024-06-03 14:00:00 UTC", "ticker": "RESERVA", "tipo": "CASH", "monto_clp": 2500},
    ])
    assert state.fecha_compra_del_mes(hist, datetime(2024, 6, 15)) == "2024-06-03"
    assert state.fecha_compra_del_mes(hist, datetime(2024, 7, 1)) is None


# ---------------------------------------------------------------------------
# registrar_transacciones con despliegue (sqlite en memoria + CSV en tmp_path)
# ---------------------------------------------------------------------------
def test_registrar_transacciones_con_despliegue(tmp_path, escribir_historico):
    # el CSV se escribe en el cwd (aislado en tmp_path por el conftest)
    escribir_historico(tmp_path / "historico_decisiones.csv", [])
    conn = sqlite3.connect(":memory:")
    state.init_db(conn)

    def res(simbolo, tipo, precio):
        return {"simbolo": simbolo, "tipo": tipo, "precio": precio, "rsi": 50.0,
                "rsi_semanal": 50.0, "rsi_mensual": 0, "momentum_6m": 1.0,
                "momentum_12m": 2.0, "ma20": precio, "ma200": precio,
                "volatilidad": 20.0, "vol_ratio": 1.0, "tendencia": "NEUTRAL",
                "score": 10.0, "senal": "DCA MENSUAL"}

    decision = {
        "etf": {"simbolo": "VT", "monto": 30000, "razon": ""},
        "despliegue_reserva": {"simbolo": "VT", "monto": 20000, "razon": ""},
        "acciones": [{"simbolo": "NVDA", "monto": 10000}],
        "reserva_cash": 2500,
        "total_asignado": 62500,
        "regimen": {"estado": "NORMAL"},
    }
    resultados = [res("VT", "ETF", 100.0), res("NVDA", "ACCION", 200.0)]
    state.registrar_transacciones(conn, decision, resultados, 1000.0, "2024-06-03 14:00:00 UTC")

    filas = conn.execute("SELECT ticker, monto FROM transacciones ORDER BY id").fetchall()
    assert filas == [("VT", 30000.0), ("VT", 20000.0), ("NVDA", 10000.0)]
    cantidad_vt = conn.execute("SELECT cantidad FROM posiciones WHERE ticker='VT'").fetchone()[0]
    assert cantidad_vt == pytest.approx(50000 / (100.0 * 1000.0))
    conn.close()

    with open(tmp_path / "historico_decisiones.csv", newline="", encoding="utf-8") as f:
        por_ticker = {r["ticker"]: r for r in csv.DictReader(f)}
    assert float(por_ticker["VT"]["monto_clp"]) == 50000       # ETF + despliegue
    assert float(por_ticker["NVDA"]["monto_clp"]) == 10000
    assert float(por_ticker["RESERVA"]["monto_clp"]) == 2500 - 20000
    assert por_ticker["RESERVA"]["tipo"] == "CASH"
