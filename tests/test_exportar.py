"""Pruebas de la exportación de datos públicos (modules/exportar.py) y de la paridad."""

import importlib.util
import json
import os

import pytest

from modules import exportar

CLAVES_ESTADO = {
    "version_esquema", "generado_en", "usd_clp", "config", "regimen", "decision",
    "activos", "buffett", "backtest", "comparacion_vt", "posiciones", "alertas",
}


def _estado_basico(**extra):
    activos = [
        {"simbolo": "NVDA", "tipo": "ACCION", "precio": float("nan"), "senal": "TRAILING STOP",
         "trailing_stop": True, "caida_desde_compra": 44.39, "alerta_venta": None},
        {"simbolo": "TTWO", "tipo": "ACCION", "precio": 100.0, "senal": "VENDER",
         "trailing_stop": False, "caida_desde_compra": 0.0,
         "alerta_venta": {"fase": "FASE_1", "pct_vender": 25, "etiqueta": "Reducir 25%", "rsi": 73.0}},
    ]
    decision = {
        "etf": {"simbolo": "VT", "monto": 30000, "razon": "x"},
        "acciones": [], "reserva_cash": 2500, "total_asignado": 32500, "mensaje": "",
        "regimen": {"estado": "NORMAL", "pausar_acciones": False, "mensaje": ""},
        "resultados": activos, "contexto_llm": {"a": 1},
    }
    kw = dict(usd_clp=950.0, decision=decision, resultados=activos,
              buffett=[{"simbolo": "KO", "precio_actual": 96.0, "extra": 1}],
              backtest={"sharpe": float("inf")}, comparacion_vt={},
              posiciones={"NVDA": {"precio_compra": 212.15, "fecha_compra": "2026-05-02", "otro": 1}})
    kw.update(extra)
    return kw


def test_limpiar_tipos():
    assert exportar._limpiar(float("nan")) is None
    assert exportar._limpiar({"a": [float("inf"), 1.5, (1, 2)]}) == {"a": [None, 1.5, [1, 2]]}
    import datetime
    assert exportar._limpiar(datetime.date(2026, 1, 2)) == "2026-01-02"
    np = pytest.importorskip("numpy")
    assert exportar._limpiar(np.float64("nan")) is None
    assert isinstance(exportar._limpiar(np.int64(3)), int)


def test_escribir_estado(tmp_path):
    ruta = str(tmp_path / "datos" / "estado.json")
    exportar.escribir_estado(ruta, **_estado_basico())
    with open(ruta, encoding="utf-8") as f:
        datos = json.load(f)
    assert CLAVES_ESTADO <= set(datos)
    assert datos["version_esquema"] == 1
    assert datos["activos"][0]["precio"] is None
    assert datos["backtest"]["sharpe"] is None
    assert "resultados" not in datos["decision"] and "contexto_llm" not in datos["decision"]
    assert datos["buffett"] == [{"simbolo": "KO", "precio_actual": 96.0}]
    assert datos["posiciones"]["NVDA"] == {"precio_compra": 212.15, "fecha_compra": "2026-05-02"}
    tipos = {(a["simbolo"], a["tipo"]) for a in datos["alertas"]}
    assert tipos == {("NVDA", "TRAILING STOP"), ("TTWO", "VENTA")}
    assert "datos/estado.json.tmp" not in os.listdir(tmp_path / "datos")
    assert os.listdir(tmp_path / "datos") == ["estado.json"]


def test_escribir_estado_relativo_y_sobrescribe(tmp_path):
    exportar.escribir_estado("datos/estado.json", **_estado_basico())
    exportar.escribir_estado("datos/estado.json", **_estado_basico(usd_clp=900.0))
    with open("datos/estado.json", encoding="utf-8") as f:
        assert json.load(f)["usd_clp"] == 900.0


def test_config_publica():
    cfg = exportar.config_publica()
    fases = cfg["accion_venta_fases"]
    assert [x["fase"] for x in fases] == ["FASE_1", "FASE_2", "FASE_3"]
    assert {"rsi", "vender_pct", "etiqueta"} <= set(fases[0])
    assert "risk_target" in cfg and cfg["etfs_core"]
    assert cfg["atr_periodo_stop"] == 14 and cfg["atr_periodo_trailing"] == 22
    assert cfg["atr_mult_stop_inicial"] == 2.0 and cfg["atr_mult_trailing"] == 3.0
    assert cfg["objetivo_r_parcial"] == 2.0 and cfg["venta_parcial_pct"] == 33


def test_buffett_claves_nuevas(tmp_path):
    ruta = str(tmp_path / "estado.json")
    exportar.escribir_estado(ruta, **_estado_basico(
        buffett=[{"simbolo": "KO", "precio_sobre_valor": 1.6, "fcf_normalizado": None, "extra": 1}]))
    with open(ruta, encoding="utf-8") as f:
        datos = json.load(f)
    assert datos["buffett"] == [{"simbolo": "KO", "precio_sobre_valor": 1.6, "fcf_normalizado": None}]


def test_escribir_stops(tmp_path):
    ruta = str(tmp_path / "datos" / "stops.json")
    revisadas = [{"simbolo": "NVDA", "precio": 132.82, "caida_desde_compra": float("nan"),
                  "senal": "TRAILING STOP", "otro": 1}]
    alertas = [{"simbolo": "NVDA", "tipo": "TRAILING STOP", "detalle": "x"}]
    exportar.escribir_stops(ruta, revisadas, alertas)
    with open(ruta, encoding="utf-8") as f:
        datos = json.load(f)
    assert set(datos) == {"version_esquema", "generado_en", "posiciones_revisadas", "alertas"}
    assert datos["posiciones_revisadas"] == [
        {"simbolo": "NVDA", "precio": 132.82, "caida_desde_compra": None, "senal": "TRAILING STOP"}]
    assert datos["alertas"] == alertas


def test_generar_paridad(tmp_path):
    pytest.importorskip("numpy")
    pytest.importorskip("pandas")
    pytest.importorskip("yfinance")
    ruta_mod = os.path.join(os.path.dirname(__file__), "generar_paridad.py")
    spec = importlib.util.spec_from_file_location("generar_paridad", ruta_mod)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)

    salida = tmp_path / "sub" / "paridad.json"
    assert mod.main([str(salida)]) == 0
    with open(salida, encoding="utf-8") as f:
        datos = json.load(f)
    assert datos["version_esquema"] == 1
    assert len(datos["casos_activo"]) >= 10
    assert len(datos["casos_regimen"]) >= 4
    assert datos["casos_criterios"] and datos["casos_monto"]
    assert "config" in datos
    assert any(c["esperado"] is None for c in datos["casos_activo"])
    for c in datos["casos_activo"]:
        assert len(c["maximos"]) == len(c["minimos"]) == len(c["cierres"])
    assert any(
        c["tipo"] == "ACCION" and c["historico_compras"]
        and (c["esperado"] or {}).get("niveles_atr")
        and c["esperado"]["niveles_atr"].get("accion_atr") is not None
        for c in datos["casos_activo"]
    )
