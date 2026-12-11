# ============================================================================
#  MÓDULO 4 — BACKTESTING VECTORIZADO DE LAS REGLAS TÁCTICAS REALES
# ============================================================================

import vectorbt as vbt
import numpy as np
import pandas as pd
import logging
from typing import Dict, List, Any
from modules import config, simulador
from modules.technical import rsi_wilder_serie

logger = logging.getLogger(__name__)


# Tope del profit factor (sin pérdidas el valor real es infinito)
PROFIT_FACTOR_MAX = 10.0


def _finito(valor, tope: float = None) -> float:
    """Convierte a float finito: NaN -> 0.0; infinito -> tope (o 0.0 si no hay tope)."""
    try:
        v = float(valor)
    except (TypeError, ValueError):
        return 0.0
    if np.isnan(v):
        return 0.0
    if np.isinf(v):
        return tope if (tope is not None and v > 0) else 0.0
    if tope is not None:
        v = min(v, tope)
    return v


def _resultado_vacio() -> Dict[str, Any]:
    return {
        "sharpe": 0.0,
        "max_drawdown": 0.0,
        "win_rate": 0.0,
        "profit_factor": 0.0,
        "total_return": 0.0,
        "benchmark_return": 0.0,
        "reglas": "",
        "detailed": {},
        "comparacion": {},
    }


def _describir_reglas() -> str:
    rsi_venta = config.ACCION_VENTA_FASES["FASE_1"]["rsi"]
    return (
        f"Entrada: RSI14 (Wilder) ≤ {config.ACCION_RSI_MAX_COMPRA}, precio > MA200, "
        f"momentum 3m ≥ {config.ACCION_MOMENTUM_MIN_3M}%, "
        f"volumen ≥ {config.ACCION_VOLUMEN_MIN_RATIO}x media 20d. "
        f"Salida: RSI14 ≥ {rsi_venta} o trailing stop {config.ACCION_TRAILING_STOP_PCT}%. "
        f"Ejecución al día siguiente."
    )


def validar_senales(resultados_etfs: List[Dict],
                    resultados_acciones: List[Dict],
                    comision: float = 0.0015) -> Dict[str, Any]:
    """Backtestea las reglas reales de las acciones tácticas (5 años, ejecución a la barra siguiente)."""
    tickers = list(config.ACCIONES_TACTICAS)
    rsi_venta = config.ACCION_VENTA_FASES["FASE_1"]["rsi"]

    results = {}
    benchmarks = []
    detalle = {}

    # VT una sola vez (fuerza relativa de las variantes e2/e3); si falla se omiten
    vt_close = None
    try:
        vt_datos = vbt.YFData.download("VT", period='5y')
        vt_c = vt_datos.get('Close')
        if vt_c is not None and not vt_c.empty:
            vt_close = vt_c.dropna()
    except Exception as e:
        logger.warning(f"No se pudo descargar VT; se omiten variantes de fuerza relativa: {e}")

    for ticker in tickers:
        try:
            datos = vbt.YFData.download(ticker, period='5y')
            close = datos.get('Close')
            if close is None or close.empty:
                logger.warning(f"No se pudieron obtener datos históricos para {ticker}")
                continue
            close = close.dropna()
            try:
                volumen = datos.get('Volume')
                volumen = volumen.reindex(close.index) if volumen is not None else None
            except Exception:
                volumen = None
            maximos = minimos = None
            try:
                maximos = datos.get('High')
                minimos = datos.get('Low')
                if maximos is None or minimos is None:
                    maximos = minimos = None
                else:
                    maximos = maximos.reindex(close.index)
                    minimos = minimos.reindex(close.index)
            except Exception:
                maximos = minimos = None
        except Exception as e:
            logger.warning(f"Error de red al descargar histórico de {ticker}: {e}")
            continue

        try:
            # RSI Wilder idéntico al del bot en vivo (technical.calcular_rsi)
            rsi = pd.Series(rsi_wilder_serie(close.values, 14), index=close.index)
            # Misma definición que technical (calcular_ma / calcular_momentum 3m = 63 días),
            # incluido el redondeo a 2 decimales
            ma200 = close.rolling(200).mean().round(2)
            momentum = (close.pct_change(63) * 100).round(2)

            entradas = (rsi <= config.ACCION_RSI_MAX_COMPRA) & (close > ma200) \
                & (momentum >= config.ACCION_MOMENTUM_MIN_3M)
            if volumen is not None and not volumen.isna().all():
                vol_media_previa = volumen.rolling(20).mean().shift(1)
                # Igual que calcular_volumen_ratio: media de 20d que excluye el día actual
                ratio = (volumen / vol_media_previa).round(2)
                entradas = entradas & (ratio >= config.ACCION_VOLUMEN_MIN_RATIO)
            salidas = rsi >= rsi_venta

            senal_entrada = entradas.fillna(False).astype(bool)  # señal del día t (para el simulador)

            # Ejecutar al día siguiente para evitar look-ahead
            entradas = entradas.shift(1).fillna(False).astype(bool)
            salidas = salidas.shift(1).fillna(False).astype(bool)

            if not entradas.any():
                logger.info(f"{ticker}: sin entradas según las reglas en el periodo.")
                continue

            pf = vbt.Portfolio.from_signals(
                close,
                entradas,
                salidas,
                sl_stop=config.ACCION_TRAILING_STOP_PCT / 100,
                sl_trail=True,
                fees=comision,
                init_cash=config.APORTE_ACCIONES_MENSUAL,
                freq="1D"
            )

            # Las métricas de operaciones viven en pf.trades; las de cartera en pf
            results[ticker] = {
                "sharpe": _finito(pf.sharpe_ratio()),
                "max_drawdown": _finito(pf.max_drawdown()),
                "win_rate": _finito(pf.trades.win_rate()),
                "profit_factor": _finito(pf.trades.profit_factor(), tope=PROFIT_FACTOR_MAX),
                "total_return": _finito(pf.total_return()),
                "operaciones": int(pf.trades.count()),
            }
            benchmarks.append(float(close.iloc[-1] / close.iloc[0] - 1))
        except Exception as e:
            logger.error(f"Error en backtest de {ticker}: {e}")
            continue

        try:
            detalle[ticker] = simulador.comparar_ticker(
                close, senal_entrada, high=maximos, low=minimos, comision=comision,
                vt_close=vt_close)
        except Exception as e:
            logger.warning(f"Comparación de estrategias fallida para {ticker}: {e}")

    if not results:
        logger.warning("Sin resultados de backtest.")
        return _resultado_vacio()

    n = len(results)
    return {
        "sharpe": sum(r['sharpe'] for r in results.values()) / n,
        "max_drawdown": min(r['max_drawdown'] for r in results.values()),
        "win_rate": sum(r['win_rate'] for r in results.values()) / n,
        "profit_factor": sum(r['profit_factor'] for r in results.values()) / n,
        "total_return": sum(r['total_return'] for r in results.values()) / n,
        "benchmark_return": float(np.mean(benchmarks)) if benchmarks else 0.0,
        "reglas": _describir_reglas(),
        "detailed": results,
        "comparacion": _armar_comparacion(detalle),
    }


def _media_metricas(lista: List[Dict[str, float]]) -> Dict[str, float]:
    if not lista:
        return {}
    return {k: _finito(np.mean([m[k] for m in lista])) for k in lista[0]}


def _armar_comparacion(detalle: Dict[str, Dict[str, Any]]) -> Dict[str, Any]:
    """Media entre tickers de las métricas del simulador para cada estrategia."""
    if not detalle:
        return {}
    est = simulador.ESTRATEGIAS + simulador.VARIANTES
    # Cada estrategia se promedia solo con los tickers que la tienen (e2/e3 requieren VT)
    comp = {}
    for e in est:
        lista = [d["completo"][e] for d in detalle.values() if e in d["completo"]]
        if lista:
            comp[e] = _media_metricas(lista)
    comp["fuera_de_muestra"] = {}
    for e in est:
        lista = [d["fuera_de_muestra"][e] for d in detalle.values() if e in d["fuera_de_muestra"]]
        if lista:
            comp["fuera_de_muestra"][e] = _media_metricas(lista)
    comp["detalle"] = {
        t: {e: d["completo"][e] for e in est if e in d["completo"]} for t, d in detalle.items()}
    comp["detalle_ultimo_anio"] = {
        t: {e: d["fuera_de_muestra"][e] for e in est if e in d["fuera_de_muestra"]}
        for t, d in detalle.items()}
    return comp
