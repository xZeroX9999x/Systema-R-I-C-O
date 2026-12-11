"""Configuración común de pytest: raíz del repo en sys.path y aislamiento del entorno."""

import csv
import os
import sys

import pytest

RAIZ = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if RAIZ not in sys.path:
    sys.path.insert(0, RAIZ)

CABECERA_HISTORICO = [
    "fecha", "ticker", "tipo", "precio_usd", "rsi_diario", "rsi_semanal", "rsi_mensual",
    "momentum_6m", "momentum_12m", "ma20", "ma200", "volatilidad", "vol_ratio",
    "tendencia", "score", "senal", "monto_clp", "usd_clp", "regimen",
]


@pytest.fixture(autouse=True)
def _aislar_entorno(tmp_path, monkeypatch):
    """Ningún test escribe fuera de tmp_path ni lee configuración real de LLM/BD."""
    monkeypatch.chdir(tmp_path)
    for var in ("LLM_BASE_URL", "LLM_API_KEY", "RICO_DRY_RUN"):
        monkeypatch.delenv(var, raising=False)


@pytest.fixture
def escribir_historico():
    """Devuelve una función que crea un historico_decisiones.csv con las filas dadas.

    Cada fila es un dict con claves de CABECERA_HISTORICO (las que falten quedan vacías).
    """
    def _escribir(ruta, filas):
        with open(ruta, "w", newline="", encoding="utf-8") as f:
            w = csv.DictWriter(f, fieldnames=CABECERA_HISTORICO)
            w.writeheader()
            for fila in filas:
                w.writerow({k: fila.get(k, "") for k in CABECERA_HISTORICO})
        return str(ruta)
    return _escribir
