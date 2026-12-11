import pytest

from modules import decision
from modules.config import (
    APORTE_ACCIONES_MENSUAL, APORTE_CASH_MENSUAL, APORTE_ETF_MENSUAL,
    MAX_PESO_ACCION, PRESUPUESTO_MENSUAL,
)

SETTINGS = {"RISK_TARGET": 0.02}


def _etf(simbolo, score, mom6=5.0, mom12=8.0, dist_max=0.0, rsi_semanal=50.0,
         volatilidad=15.0, dist_ma200=5.0):
    return {"simbolo": simbolo, "tipo": "ETF", "precio": 100.0, "score": score,
            "momentum_6m": mom6, "momentum_12m": mom12, "circuit_breaker": False,
            "rsi_semanal": rsi_semanal, "volatilidad": volatilidad,
            "distancia_ma200": dist_ma200, "distancia_max": dist_max,
            "alerta_venta": None, "trailing_stop": False}


def _accion(simbolo, score, precio=100.0, volatilidad=30.0):
    return {"simbolo": simbolo, "tipo": "ACCION", "precio": precio, "score": score,
            "rsi": 40.0, "volatilidad": volatilidad, "senal": "COMPRAR",
            "alerta_venta": None, "trailing_stop": False}


def _entrada(etfs=None, acciones=None, **extra):
    datos = {
        "resultados_etfs": etfs if etfs is not None else [_etf("VT", 20), _etf("BND", 5)],
        "resultados_acciones": acciones if acciones is not None else
        [_accion("NVDA", 90), _accion("TTWO", 80)],
        "historico_compras": {},
        "usd_clp": 1000.0,
        "settings": SETTINGS,
        "precios": {},
        "saldo_reserva": 0,
    }
    datos.update(extra)
    return datos


def test_mes_normal_asigna_todo_el_presupuesto():
    d = decision.ejecutar_motor(_entrada())
    assert d["etf"]["simbolo"] == "VT"
    assert d["etf"]["monto"] == APORTE_ETF_MENSUAL
    assert [a["simbolo"] for a in d["acciones"]] == ["NVDA", "TTWO"]
    assert sum(a["monto"] for a in d["acciones"]) == APORTE_ACCIONES_MENSUAL
    assert d["total_asignado"] == PRESUPUESTO_MENSUAL
    assert d["sobrante"] == 0
    assert d["regimen"]["estado"] == "NORMAL"


def test_bnd_gana_cuando_vt_esta_en_caida():
    etfs = [_etf("VT", -10, mom6=-12.0, mom12=-4.0, dist_max=18.0),
            _etf("BND", 6, mom6=2.0, mom12=3.0)]
    d = decision.ejecutar_motor(_entrada(etfs=etfs))
    assert d["etf"]["simbolo"] == "BND"
    assert d["etf"]["monto"] == APORTE_ETF_MENSUAL


def test_tope_de_concentracion_excluye_y_la_siguiente_ocupa_el_lugar():
    # NVDA ya pesa casi el 100 % de la cartera: comprar más supera el tope
    historico = {"NVDA": {"unidades": 100.0, "precio_compra": 100.0}}
    d = decision.ejecutar_motor(_entrada(
        historico_compras=historico, precios={"NVDA": 100.0}))
    assert [e["simbolo"] for e in d["excluidas_concentracion"]] == ["NVDA"]
    assert d["excluidas_concentracion"][0]["peso_post_pct"] > MAX_PESO_ACCION * 100
    assert [a["simbolo"] for a in d["acciones"]] == ["TTWO"]
    # TTWO ocupa el lugar de la 1.ª prioridad (tope 12.500)
    assert d["acciones"][0]["monto"] == 12500
    assert d["total_asignado"] + d["sobrante"] == PRESUPUESTO_MENSUAL


def test_despliegue_de_reserva_suma_al_total_sin_sobrante():
    etfs = [_etf("VT", 20, dist_max=20.0), _etf("BND", 5)]
    d = decision.ejecutar_motor(_entrada(etfs=etfs, saldo_reserva=20000))
    assert d["despliegue_reserva"]["simbolo"] == "VT"
    assert d["despliegue_reserva"]["monto"] == 20000
    assert d["total_asignado"] == PRESUPUESTO_MENSUAL + 20000
    assert d["sobrante"] == 0
    assert d["reserva"]["desplegado"] == 20000
    assert d["reserva"]["saldo_nuevo"] == 20000 + APORTE_CASH_MENSUAL - 20000


def test_sin_caida_suficiente_no_hay_despliegue():
    d = decision.ejecutar_motor(_entrada(saldo_reserva=20000))
    assert "despliegue_reserva" not in d
    assert d["reserva"]["saldo_nuevo"] == 20000 + APORTE_CASH_MENSUAL


def test_compra_del_mes_registrada_deja_montos_en_cero_y_sin_despliegue():
    etfs = [_etf("VT", 20, dist_max=20.0), _etf("BND", 5)]
    d = decision.ejecutar_motor(_entrada(
        etfs=etfs, saldo_reserva=20000, compra_mes_registrada="2024-06-03"))
    assert d["etf"]["monto"] == 0
    assert d["acciones"] == []
    assert d["reserva_cash"] == 0
    assert d["total_asignado"] == 0
    assert d["sobrante"] == 0
    assert "despliegue_reserva" not in d
    assert d["reserva"]["aporte_mes"] == 0
    assert "2024-06-03" in d["mensaje"]
    assert d["sugerencia_sin_presupuesto"]["etf"]["monto"] == APORTE_ETF_MENSUAL


def test_regimen_cautela_pausa_acciones_y_manda_su_aporte_a_reserva():
    etfs = [_etf("VT", 20, rsi_semanal=80.0, volatilidad=40.0), _etf("BND", 5)]
    d = decision.ejecutar_motor(_entrada(etfs=etfs))
    assert d["regimen"]["estado"] == "CAUTELA"
    assert d["acciones"] == []
    assert d["etf"]["monto"] == APORTE_ETF_MENSUAL
    assert d["reserva_cash"] == APORTE_CASH_MENSUAL + APORTE_ACCIONES_MENSUAL
    assert d["total_asignado"] == PRESUPUESTO_MENSUAL
    assert d["sobrante"] == 0


def test_sin_datos_devuelve_error():
    d = decision.ejecutar_motor(_entrada(etfs=[], acciones=[]))
    assert d["regimen"]["estado"] == "ERROR"
    assert d["acciones"] == []
