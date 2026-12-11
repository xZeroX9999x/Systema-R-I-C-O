# ============================================================================
#  MÓDULO 4 — BACKTESTING VECTORIZADO DE LAS REGLAS TÁCTICAS REALES
# ============================================================================

import vectorbt as vbt
import numpy as np
import logging
from typing import Dict, List, Any
from modules import config

logger = logging.getLogger(__name__)


def _resultado_vacio() -> Dict[str, Any]:
    return {
        "sharpe": 0.0,
        "max_drawdown": 0.0,
        "win_rate": 0.0,
        "profit_factor": 0.0,
        "total_return": 0.0,
        "benchmark_return": 0.0,
        "reglas": "",
        "detailed": {}
    }


def _describir_reglas() -> str:
    rsi_venta = config.ACCION_VENTA_FASES["FASE_1"]["rsi"]
    return (
        f"Entrada: RSI14 ≤ {config.ACCION_RSI_MAX_COMPRA}, precio > MA200, "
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
        except Exception as e:
            logger.warning(f"Error de red al descargar histórico de {ticker}: {e}")
            continue

        try:
            rsi = vbt.RSI.run(close, 14, ewm=True).rsi
            ma200 = close.rolling(200).mean()
            momentum = close.pct_change(63) * 100

            entradas = (rsi <= config.ACCION_RSI_MAX_COMPRA) & (close > ma200) \
                & (momentum >= config.ACCION_MOMENTUM_MIN_3M)
            if volumen is not None and not volumen.isna().all():
                vol_media_previa = volumen.rolling(20).mean().shift(1)
                ratio = volumen / vol_media_previa
                entradas = entradas & (ratio >= config.ACCION_VOLUMEN_MIN_RATIO)
            salidas = rsi >= rsi_venta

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

            results[ticker] = {
                "sharpe": float(np.nan_to_num(pf.sharpe_ratio())),
                "max_drawdown": float(np.nan_to_num(pf.max_drawdown())),
                "win_rate": float(np.nan_to_num(pf.win_rate())),
                "profit_factor": float(np.nan_to_num(pf.profit_factor())),
                "total_return": float(np.nan_to_num(pf.total_return()))
            }
            benchmarks.append(float(close.iloc[-1] / close.iloc[0] - 1))
        except Exception as e:
            logger.error(f"Error en backtest de {ticker}: {e}")
            continue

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
        "detailed": results
    }
