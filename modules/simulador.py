# ============================================================================
#  SIMULADOR DIARIO TRANSPARENTE (puro numpy/pandas, sin vectorbt)
#  Una sola posición larga por ticker. Estrategias: "actual", "atr", "buy_hold".
#
#  Convenciones de ejecución (sin sesgo de anticipación):
#   - Señales (entrada / salida por RSI) con datos del día t -> se ejecutan al cierre de t+1.
#   - Stops y objetivo se evalúan dentro del día con High/Low de ese día contra niveles
#     calculados con datos hasta el día anterior (el máximo de cierres y el ATR no incluyen hoy).
#   - Si dentro del mismo día se tocan stop y objetivo, se asume el stop primero (conservador).
#   - Tras la venta parcial el stop de break-even rige desde el día siguiente.
#   - Sin High/Low se usa el cierre como High y Low.
#   - Al final del periodo la posición abierta se liquida al último cierre (con comisión).
# ============================================================================

import logging
from typing import Any, Dict, List, Optional

import numpy as np
import pandas as pd

from modules import config
from modules.technical import rsi_wilder_serie

logger = logging.getLogger(__name__)

PROFIT_FACTOR_MAX = 10.0
DIAS_ANIO = 252
ESTRATEGIAS = ("actual", "atr", "buy_hold")
# Variantes de entrada/salida (backtest comparativo; no usadas en vivo)
VARIANTES = ("e1_retroceso", "e2_fuerza", "e3_retroceso_fuerza", "s1_tendencia")
SALIDAS = ("rsi", "tendencia")


def entradas_retroceso(close: pd.Series) -> pd.Series:
    """Variante e1: close>MA200, MA50>MA200, cierre entre 5% y 15% bajo el máximo de cierres
    de los últimos 63 días y RSI Wilder entre 35 y 55. Señal del día t usa solo datos hasta t."""
    close = close.dropna().astype(float)
    ma200 = close.rolling(200).mean()
    ma50 = close.rolling(int(config.E1_MA_RAPIDA)).mean()
    maximo = close.rolling(int(config.E1_VENTANA_MAXIMO)).max()
    caida = (maximo - close) / maximo * 100.0
    rsi = pd.Series(rsi_wilder_serie(close.values, 14), index=close.index)
    sen = ((close > ma200) & (ma50 > ma200)
           & (caida >= config.E1_RETROCESO_MIN_PCT) & (caida <= config.E1_RETROCESO_MAX_PCT)
           & (rsi >= config.E1_RSI_MIN) & (rsi <= config.E1_RSI_MAX))
    return sen.fillna(False).astype(bool)


def fuerza_relativa(close: pd.Series, vt_close: pd.Series) -> pd.Series:
    """True si el retorno a 126 días del ticker supera al de VT (alineado por fecha).
    Días sin dato de VT (o sin historia suficiente) -> False. Solo usa datos hasta t."""
    close = close.dropna().astype(float)
    vt = vt_close.dropna().astype(float)
    dias = int(config.FUERZA_REL_DIAS)
    ret = close.pct_change(dias)
    ret_vt = vt.pct_change(dias).reindex(close.index)
    return (ret > ret_vt).fillna(False).astype(bool)


def _finito(valor, tope: float = None) -> float:
    """float finito: NaN -> 0.0; +inf -> tope (o 0.0); -inf -> 0.0."""
    try:
        v = float(valor)
    except (TypeError, ValueError):
        return 0.0
    if np.isnan(v):
        return 0.0
    if np.isinf(v):
        return float(tope) if (tope is not None and v > 0) else 0.0
    if tope is not None:
        v = min(v, tope)
    return v


def atr_serie(maximos: np.ndarray, minimos: np.ndarray, cierres: np.ndarray,
              periodo: int) -> np.ndarray:
    """ATR de Wilder en O(n); atr[i] usa solo datos hasta i (NaN si i < periodo).
    Equivale a technical.calcular_atr(...[:i+1]) salvo el redondeo a 4 decimales."""
    c = np.asarray(cierres, dtype=float)
    h = np.asarray(maximos, dtype=float)
    l = np.asarray(minimos, dtype=float)
    n = len(c)
    salida = np.full(n, np.nan)
    if periodo < 1 or n < periodo + 1:
        return salida
    tr = np.maximum.reduce([h[1:] - l[1:], np.abs(h[1:] - c[:-1]), np.abs(l[1:] - c[:-1])])
    atr = float(np.mean(tr[:periodo]))
    salida[periodo] = atr
    for i in range(periodo + 1, n):
        atr = (atr * (periodo - 1) + float(tr[i - 1])) / periodo
        salida[i] = atr
    return salida


def _serie_hl(close: pd.Series, serie: Optional[pd.Series]) -> np.ndarray:
    """High/Low alineado a close; huecos o ausencia -> cierre."""
    c = close.values.astype(float)
    if serie is None:
        return c.copy()
    try:
        s = serie.reindex(close.index).values.astype(float)
    except Exception:
        return c.copy()
    return np.where(np.isnan(s), c, s)


def simular(close: pd.Series,
            estrategia: str,
            entradas: Optional[pd.Series] = None,
            high: Optional[pd.Series] = None,
            low: Optional[pd.Series] = None,
            comision: float = 0.0015,
            capital: float = None,
            ma200: Optional[pd.Series] = None,
            salida: str = "rsi") -> Dict[str, Any]:
    """Simula una estrategia. `entradas` = señal booleana del día t (compra en t+1).
    Para "buy_hold" se ignora `entradas` y se compra al primer cierre con MA200 válida.
    `salida`: "rsi" (por defecto) o "tendencia" (solo en "actual": vende al cierre siguiente
    tras N cierres seguidos bajo MA200, sin salida por RSI; el trailing se mantiene).
    Devuelve {"equity": Series, "invertido": Series[bool], "operaciones": [dict, ...]}."""
    if estrategia not in ESTRATEGIAS:
        raise ValueError(f"Estrategia desconocida: {estrategia}")
    if salida not in SALIDAS:
        raise ValueError(f"Modo de salida desconocido: {salida}")
    close = close.dropna().astype(float)
    n = len(close)
    capital = float(config.APORTE_ACCIONES_MENSUAL if capital is None else capital)
    idx = close.index
    c = close.values
    h = _serie_hl(close, high)
    l = _serie_hl(close, low)

    equity = np.full(n, capital, dtype=float)
    invertido = np.zeros(n, dtype=bool)
    ops: List[Dict[str, Any]] = []
    if n == 0:
        return {"equity": pd.Series(equity, index=idx), "invertido": pd.Series(invertido, index=idx),
                "operaciones": ops}

    # ---- buy & hold ----
    if estrategia == "buy_hold":
        if ma200 is None:
            ma200 = close.rolling(200).mean()
        validos = np.where(~np.isnan(ma200.reindex(idx).values.astype(float)))[0]
        if len(validos) == 0:
            return {"equity": pd.Series(equity, index=idx), "invertido": pd.Series(invertido, index=idx),
                    "operaciones": ops}
        i0 = int(validos[0])
        qty = capital / (c[i0] * (1 + comision))
        equity[i0:] = qty * c[i0:]
        invertido[i0:] = True
        # liquidación final con comisión
        equity[-1] = qty * c[-1] * (1 - comision)
        ops.append({"entrada": idx[i0], "salida": idx[-1], "qty": qty, "precio_entrada": float(c[i0]),
                    "precio_salida": float(c[-1]), "motivo": "fin_periodo",
                    "pnl": float(equity[-1] - capital)})
        return {"equity": pd.Series(equity, index=idx), "invertido": pd.Series(invertido, index=idx),
                "operaciones": ops}

    # ---- actual / atr ----
    es_atr = estrategia == "atr"
    rsi = rsi_wilder_serie(c, 14)
    rsi_umbral = float(config.ATR_RSI_SALIDA if es_atr else config.ACCION_VENTA_FASES["FASE_1"]["rsi"])
    por_tendencia = salida == "tendencia"
    senal_salida = np.zeros(n, dtype=bool)
    if por_tendencia:
        ma = (close.rolling(200).mean() if ma200 is None else ma200.reindex(idx)).values.astype(float)
        bajo = np.where(np.isnan(ma), False, c < ma)
        k = int(config.S1_DIAS_BAJO_MA200)
        for j in range(k - 1, n):
            senal_salida[j] = bool(bajo[j - k + 1:j + 1].all())
    sen = np.zeros(n, dtype=bool)
    if entradas is not None:
        sen = entradas.reindex(idx).fillna(False).astype(bool).values
    atr_ini = atr_serie(h, l, c, int(config.ATR_PERIODO_STOP))
    atr_tr = atr_serie(h, l, c, int(config.ATR_PERIODO_TRAILING))
    trailing_pct = float(config.ACCION_TRAILING_STOP_PCT) / 100.0
    pct_parcial = float(config.VENTA_PARCIAL_PCT) / 100.0

    cash = capital
    qty = 0.0
    entrada_px = max_cierre = stop_ini = objetivo = 0.0
    entrada_fecha = None
    parcial = False
    pend_entrada = False
    pend_salida = False
    atr_senal = np.nan  # ATR14 del día de la señal pendiente

    def vender(i: int, cantidad: float, precio: float, motivo: str) -> None:
        nonlocal cash, qty
        ingreso = cantidad * precio * (1 - comision)
        costo = cantidad * entrada_px * (1 + comision)
        cash += ingreso
        qty -= cantidad
        ops.append({"entrada": entrada_fecha, "salida": idx[i], "qty": float(cantidad),
                    "precio_entrada": float(entrada_px), "precio_salida": float(precio),
                    "motivo": motivo, "pnl": float(ingreso - costo)})

    for i in range(n):
        # 1) stops / objetivo intradía con niveles de datos hasta i-1
        if qty > 0:
            if es_atr:
                stop = stop_ini
                if i >= 1 and not np.isnan(atr_tr[i - 1]):
                    stop = max(stop, max_cierre - float(config.ATR_MULT_TRAILING) * atr_tr[i - 1])
                if parcial:
                    stop = max(stop, entrada_px)
                motivo_stop = "stop_atr"
            else:
                stop = max_cierre * (1 - trailing_pct)
                motivo_stop = "trailing"
            if l[i] <= stop:
                vender(i, qty, min(stop, h[i]), motivo_stop)
                pend_salida = False
            elif es_atr and not parcial and h[i] >= objetivo:
                vender(i, qty * pct_parcial, objetivo, "parcial_2R")
                parcial = True

        # 2) ejecución al cierre de órdenes decididas ayer
        if qty > 0 and pend_salida:
            vender(i, qty, c[i], "tendencia" if por_tendencia else "rsi")
        elif qty == 0 and pend_entrada:
            if es_atr and not np.isnan(atr_senal) and atr_senal > 0:
                stop_ini = c[i] - float(config.ATR_MULT_STOP_INICIAL) * atr_senal
                r = c[i] - stop_ini
                objetivo = c[i] + float(config.OBJETIVO_R_PARCIAL) * r
                ok = True
            else:
                ok = not es_atr
            if ok:
                qty = cash / (c[i] * (1 + comision))
                cash = 0.0
                entrada_px = c[i]
                entrada_fecha = idx[i]
                max_cierre = c[i]
                parcial = False
        pend_entrada = False
        pend_salida = False

        # 3) fin de periodo: liquidar
        if i == n - 1 and qty > 0:
            vender(i, qty, c[i], "fin_periodo")

        # 4) mark-to-market y señales de hoy (para ejecutar mañana)
        equity[i] = cash + qty * c[i]
        invertido[i] = qty > 0
        if qty > 0:
            max_cierre = max(max_cierre, c[i])
            if por_tendencia:
                pend_salida = bool(senal_salida[i])
            else:
                pend_salida = bool(not np.isnan(rsi[i]) and rsi[i] >= rsi_umbral)
        elif sen[i]:
            pend_entrada = True
            atr_senal = atr_ini[i]

    return {"equity": pd.Series(equity, index=idx), "invertido": pd.Series(invertido, index=idx),
            "operaciones": ops}


def metricas(resultado: Dict[str, Any], ultimos: Optional[int] = None) -> Dict[str, float]:
    """Métricas de una simulación; con `ultimos` solo el tramo final (días) de la equity."""
    eq = resultado["equity"]
    inv = resultado["invertido"]
    ops = resultado["operaciones"]
    if ultimos is not None and len(eq) > ultimos:
        eq = eq.iloc[-(ultimos + 1):]  # +1 punto base => `ultimos` retornos
        inv = inv.iloc[-(ultimos + 1):]
        inicio = eq.index[0]
        ops = [o for o in ops if o["salida"] > inicio]
    vacio = {"total_return": 0.0, "sharpe": 0.0, "max_drawdown": 0.0, "win_rate": 0.0,
             "profit_factor": 0.0, "operaciones": 0, "exposicion": 0.0}
    if len(eq) < 2:
        return vacio
    v = eq.values.astype(float)
    total = v[-1] / v[0] - 1 if v[0] > 0 else 0.0
    rets = np.diff(v) / np.where(v[:-1] > 0, v[:-1], np.nan)
    rets = rets[~np.isnan(rets)]
    sd = float(np.std(rets, ddof=1)) if len(rets) > 1 else 0.0
    sharpe = float(np.mean(rets)) / sd * np.sqrt(DIAS_ANIO) if sd > 1e-12 else 0.0
    pico = np.maximum.accumulate(v)
    dd = float(np.min(v / pico - 1)) if len(v) else 0.0
    pnls = np.array([o["pnl"] for o in ops], dtype=float)
    ganancias = float(pnls[pnls > 0].sum()) if len(pnls) else 0.0
    perdidas = float(-pnls[pnls < 0].sum()) if len(pnls) else 0.0
    if perdidas > 0:
        pf = ganancias / perdidas
    else:
        pf = float("inf") if ganancias > 0 else 0.0
    return {
        "total_return": _finito(total),
        "sharpe": _finito(sharpe),
        "max_drawdown": _finito(min(dd, 0.0)),
        "win_rate": _finito(float((pnls > 0).sum()) / len(pnls)) if len(pnls) else 0.0,
        "profit_factor": _finito(pf, tope=PROFIT_FACTOR_MAX),
        "operaciones": int(len(ops)),
        "exposicion": _finito(float(inv.mean())),
    }


def comparar_ticker(close: pd.Series, entradas: pd.Series,
                    high: Optional[pd.Series] = None, low: Optional[pd.Series] = None,
                    comision: float = 0.0015, capital: float = None,
                    vt_close: Optional[pd.Series] = None) -> Dict[str, Any]:
    """Corre las 3 estrategias y las variantes para un ticker. Devuelve
    {"completo": {estrategia: métricas}, "fuera_de_muestra": {estrategia: métricas}}.
    Sin `vt_close` se omiten e2_fuerza y e3_retroceso_fuerza."""
    completo, oos = {}, {}

    def correr(nombre, estrategia, sen, salida="rsi"):
        res = simular(close, estrategia, entradas=sen, high=high, low=low,
                      comision=comision, capital=capital, salida=salida)
        completo[nombre] = metricas(res)
        oos[nombre] = metricas(res, ultimos=DIAS_ANIO)

    for est in ESTRATEGIAS:
        correr(est, est, entradas)

    e1 = entradas_retroceso(close)
    correr("e1_retroceso", "actual", e1)
    if vt_close is not None:
        fuerza = fuerza_relativa(close, vt_close)
        ent = entradas.reindex(fuerza.index).fillna(False).astype(bool)
        correr("e2_fuerza", "actual", ent & fuerza)
        correr("e3_retroceso_fuerza", "actual", e1.reindex(fuerza.index).fillna(False) & fuerza)
    correr("s1_tendencia", "actual", entradas, salida="tendencia")
    return {"completo": completo, "fuera_de_muestra": oos}
