# ============================================================================
#  MÓDULO — BENCHMARK: ¿LA ESTRATEGIA SUPERA A COMPRAR SOLO VT?
#  Contrafactual: cada flujo de dinero real (o recomendado) se habría invertido
#  en VT al cierre de esa fecha. Solo lectura: no escribe CSV ni BD.
# ============================================================================

import csv
import logging
import os
from bisect import bisect_right
from datetime import datetime, timedelta
from typing import Any, Dict, List

import yfinance as yf

from . import state

logger = logging.getLogger(__name__)


def _flujos_desde_recomendaciones(csv_historico: str) -> List[Dict[str, Any]]:
    """Compras recomendadas: filas con monto > 0 del histórico (excluye RESERVA)."""
    flujos: List[Dict[str, Any]] = []
    if not csv_historico or not os.path.exists(csv_historico):
        return flujos
    with open(csv_historico, newline='', encoding='utf-8') as f:
        for fila in csv.DictReader(f):
            if (fila.get('ticker') or '').strip() in ('', 'RESERVA'):
                continue
            try:
                monto = float(fila.get('monto_clp') or 0)
                usd_clp = float(fila.get('usd_clp') or 0)
            except ValueError:
                continue
            fecha = (fila.get('fecha') or '')[:10]
            if monto > 0 and usd_clp > 0 and len(fecha) == 10:
                flujos.append({'fecha': fecha, 'tipo': 'COMPRA', 'usd': monto / usd_clp})
    flujos.sort(key=lambda x: x['fecha'])
    return flujos


def comparar_con_vt(historico_compras_origen: Dict[str, Dict],
                    precios: Dict[str, float],
                    csv_historico: str,
                    csv_operaciones: str) -> Dict[str, Any]:
    """
    Compara el valor de la estrategia con haber puesto el mismo dinero en VT.
    Devuelve {} si no hay datos o si algo falla (con warning).
    """
    try:
        operaciones = state.cargar_operaciones(csv_operaciones)
        if operaciones:
            origen = 'operaciones'
            flujos = [{'fecha': o['fecha'], 'tipo': o['tipo'],
                       'usd': o['monto_clp'] / o['usd_clp']} for o in operaciones]
        else:
            origen = 'recomendaciones'
            flujos = _flujos_desde_recomendaciones(csv_historico)
        if not flujos:
            return {}
        flujos.sort(key=lambda x: x['fecha'])

        primera = flujos[0]['fecha']
        inicio = (datetime.strptime(primera, '%Y-%m-%d') - timedelta(days=5)).strftime('%Y-%m-%d')
        data = yf.Ticker("VT").history(start=inicio)
        if data is None or data.empty:
            logger.warning("Benchmark: sin historial de VT")
            return {}
        fechas = [d.strftime('%Y-%m-%d') for d in data.index]
        cierres = [float(c) for c in data["Close"]]

        def cierre_vt(fecha: str) -> float:
            idx = bisect_right(fechas, fecha) - 1   # último cierre en o antes de la fecha
            return cierres[idx] if idx >= 0 else 0.0

        invertido = 0.0
        efectivo = 0.0
        unidades_vt = 0.0
        for fl in flujos:
            precio_vt = cierre_vt(fl['fecha'])
            if precio_vt <= 0:
                logger.warning(f"Benchmark: sin cierre de VT para {fl['fecha']}")
                return {}
            if fl['tipo'] == 'COMPRA':
                invertido += fl['usd']
                unidades_vt += fl['usd'] / precio_vt
            else:
                efectivo += fl['usd']
                unidades_vt = max(0.0, unidades_vt - fl['usd'] / precio_vt)

        if invertido <= 0:
            return {}

        precio_vt_actual = precios.get("VT") or cierres[-1]
        valor_vt = unidades_vt * precio_vt_actual + efectivo

        valor_estrategia = efectivo
        for ticker, pos in historico_compras_origen.items():
            precio = precios.get(ticker) or pos.get('precio_compra') or 0
            valor_estrategia += (pos.get('unidades') or 0) * precio

        rend_estrategia = (valor_estrategia / invertido - 1) * 100
        rend_vt = (valor_vt / invertido - 1) * 100
        return {
            "origen": origen,
            "desde": primera,
            "invertido_usd": round(invertido, 2),
            "valor_estrategia_usd": round(valor_estrategia, 2),
            "valor_solo_vt_usd": round(valor_vt, 2),
            "rend_estrategia_pct": round(rend_estrategia, 2),
            "rend_solo_vt_pct": round(rend_vt, 2),
            "diferencia_pp": round(rend_estrategia - rend_vt, 2),
        }
    except Exception as e:
        logger.warning(f"No se pudo calcular el benchmark contra VT: {e}")
        return {}
