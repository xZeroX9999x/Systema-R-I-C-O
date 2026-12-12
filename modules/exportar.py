# ============================================================================
#  EXPORTACIÓN DE DATOS PÚBLICOS PARA LA APP ANDROID
#  Contrato: datos/ESQUEMA.md (version_esquema = 1)
# ============================================================================

import datetime as _dt
import json
import logging
import math
import os
from typing import Any, Dict, List, Optional

from . import config

logger = logging.getLogger(__name__)

VERSION_ESQUEMA = 1

_CLAVES_DECISION = (
    "etf", "acciones", "reserva_cash", "total_asignado", "mensaje",
    "compra_mes_registrada", "sugerencia_sin_presupuesto", "despliegue_reserva",
    "reserva", "excluidas_concentracion",
)
_CLAVES_BUFFETT = (
    "simbolo", "precio_actual", "valor_intrinseco", "margen_seguridad", "score_buffett",
    "margen_bruto", "margen_operativo", "roe", "anos_deuda", "senal", "razon",
    "precio_sobre_valor", "fcf_normalizado",
)
_CLAVES_POSICION = ("precio_compra", "fecha_compra", "unidades", "invertido_usd", "origen")


def _limpiar(obj: Any) -> Any:
    """Convierte recursivamente a tipos JSON puros: NaN/inf -> None, numpy/pandas -> Python, fechas -> ISO."""
    if obj is None or isinstance(obj, (bool, str)):
        return obj
    if isinstance(obj, dict):
        return {str(k): _limpiar(v) for k, v in obj.items()}
    if isinstance(obj, (list, tuple, set, frozenset)):
        return [_limpiar(v) for v in obj]
    if isinstance(obj, int):
        return int(obj)
    if isinstance(obj, float):
        return float(obj) if math.isfinite(obj) else None
    if isinstance(obj, (_dt.datetime, _dt.date)):
        try:
            if obj != obj:  # pandas NaT
                return None
            return obj.isoformat()
        except Exception:
            return None
    # numpy / pandas: arrays y escalares
    if hasattr(obj, "tolist"):
        try:
            return _limpiar(obj.tolist())
        except Exception:
            pass
    if hasattr(obj, "item"):
        try:
            return _limpiar(obj.item())
        except Exception:
            pass
    if hasattr(obj, "isoformat"):
        try:
            return obj.isoformat()
        except Exception:
            pass
    return str(obj)


def _ahora_iso() -> str:
    return _dt.datetime.now(_dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def config_publica() -> Dict[str, Any]:
    """Espejo público de modules/config.py (clave 'config' del esquema)."""
    fases = [
        {"fase": clave, **config.ACCION_VENTA_FASES[clave]}
        for clave in sorted(config.ACCION_VENTA_FASES)
    ]
    return _limpiar({
        "presupuesto_mensual": config.PRESUPUESTO_MENSUAL,
        "aporte_etf_mensual": config.APORTE_ETF_MENSUAL,
        "aporte_acciones_mensual": config.APORTE_ACCIONES_MENSUAL,
        "aporte_cash_mensual": config.APORTE_CASH_MENSUAL,
        "asignacion_acciones": list(config.ASIGNACION_ACCIONES),
        "monto_minimo_accion": config.MONTO_MINIMO_ACCION,
        "etfs_core": list(config.ETFS_CORE),
        "acciones_tacticas": list(config.ACCIONES_TACTICAS),
        "vigilancia_buffett": list(config.ACCIONES_VIGILANCIA_BUFFETT),
        "etf_momentum_corto_meses": config.ETF_MOMENTUM_CORTO_MESES,
        "etf_momentum_largo_meses": config.ETF_MOMENTUM_LARGO_MESES,
        "etf_pausa_rsi_mensual": config.ETF_PAUSA_RSI_MENSUAL,
        "etf_pausa_dist_ma200_pct": config.ETF_PAUSA_DIST_MA200_PCT,
        "accion_rsi_max_compra": config.ACCION_RSI_MAX_COMPRA,
        "accion_momentum_min_3m": config.ACCION_MOMENTUM_MIN_3M,
        "accion_volumen_min_ratio": config.ACCION_VOLUMEN_MIN_RATIO,
        "accion_surge_pct_semanal": config.ACCION_SURGE_PCT_SEMANAL,
        "accion_surge_rsi_min": config.ACCION_SURGE_RSI_MIN,
        "accion_trailing_stop_pct": config.ACCION_TRAILING_STOP_PCT,
        "accion_venta_fases": fases,
        "atr_periodo_stop": config.ATR_PERIODO_STOP,
        "atr_periodo_trailing": config.ATR_PERIODO_TRAILING,
        "atr_mult_stop_inicial": config.ATR_MULT_STOP_INICIAL,
        "atr_mult_trailing": config.ATR_MULT_TRAILING,
        "objetivo_r_parcial": config.OBJETIVO_R_PARCIAL,
        "venta_parcial_pct": config.VENTA_PARCIAL_PCT,
        "mercado_alerta_vt_rsi_semanal": config.MERCADO_ALERTA_VT_RSI_SEMANAL,
        "mercado_alerta_volatilidad": config.MERCADO_ALERTA_VOLATILIDAD,
        "mercado_alerta_dist_ma200_pct": config.MERCADO_ALERTA_DIST_MA200_PCT,
        "max_peso_accion": config.MAX_PESO_ACCION,
        "reserva_caida_vt_pct": config.RESERVA_CAIDA_VT_PCT,
        "risk_target": config.load_settings()["RISK_TARGET"],
    })


def _alertas_desde_activos(activos: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """Alertas de trailing stop y de venta derivadas de los resultados de acciones."""
    alertas: List[Dict[str, Any]] = []
    for r in activos or []:
        if not r:
            continue
        if r.get("trailing_stop"):
            alertas.append({
                "simbolo": r.get("simbolo"),
                "tipo": "TRAILING STOP",
                "detalle": f"Caída {r.get('caida_desde_compra')}% desde el máximo posterior a la compra",
            })
        venta = r.get("alerta_venta")
        if venta:
            alertas.append({
                "simbolo": r.get("simbolo"),
                "tipo": "VENTA",
                "detalle": venta.get("etiqueta") or "",
            })
    return alertas


def _escritura_atomica(ruta: str, datos: Dict[str, Any]) -> None:
    """Serializa (sin NaN) a un temporal y lo mueve con os.replace."""
    texto = json.dumps(_limpiar(datos), ensure_ascii=False, indent=1, allow_nan=False)
    carpeta = os.path.dirname(os.path.abspath(ruta))
    os.makedirs(carpeta, exist_ok=True)
    tmp = f"{ruta}.tmp"
    try:
        with open(tmp, "w", encoding="utf-8") as f:
            f.write(texto)
            f.write("\n")
        os.replace(tmp, ruta)
    finally:
        if os.path.exists(tmp):
            try:
                os.remove(tmp)
            except OSError:
                pass


def escribir_estado(ruta: str, *, usd_clp, decision: Dict[str, Any], resultados: List[Dict[str, Any]],
                    buffett: List[Dict[str, Any]], backtest: Optional[Dict[str, Any]],
                    comparacion_vt: Optional[Dict[str, Any]], posiciones: Optional[Dict[str, Any]]) -> None:
    """Escribe datos/estado.json con todas las claves del esquema."""
    decision = decision or {}
    activos = [r for r in (resultados or []) if r]

    dec = {k: decision.get(k) for k in _CLAVES_DECISION}
    dec["etf"] = dec["etf"] or {"simbolo": None, "monto": 0, "razon": ""}
    dec["acciones"] = dec["acciones"] or []
    dec["excluidas_concentracion"] = dec["excluidas_concentracion"] or []
    dec["mensaje"] = dec["mensaje"] or ""

    buff = [
        {k: b[k] for k in _CLAVES_BUFFETT if k in b}
        for b in (buffett or []) if b
    ]
    pos = {
        t: {k: d[k] for k in _CLAVES_POSICION if k in d}
        for t, d in (posiciones or {}).items() if isinstance(d, dict)
    }

    estado = {
        "version_esquema": VERSION_ESQUEMA,
        "generado_en": _ahora_iso(),
        "usd_clp": usd_clp,
        "config": config_publica(),
        "regimen": decision.get("regimen") or {"estado": "ERROR", "pausar_acciones": False, "mensaje": ""},
        "decision": dec,
        "activos": activos,
        "buffett": buff,
        "backtest": backtest or {},
        "comparacion_vt": comparacion_vt or {},
        "posiciones": pos,
        "alertas": _alertas_desde_activos(activos),
    }
    _escritura_atomica(ruta, estado)
    logger.info(f"Estado publicado en {ruta}")


def escribir_stops(ruta: str, posiciones_revisadas: List[Dict[str, Any]], alertas: List[Dict[str, Any]]) -> None:
    """Escribe datos/stops.json según el esquema."""
    datos = {
        "version_esquema": VERSION_ESQUEMA,
        "generado_en": _ahora_iso(),
        "posiciones_revisadas": [
            {k: p.get(k) for k in ("simbolo", "precio", "caida_desde_compra", "senal")}
            for p in (posiciones_revisadas or [])
        ],
        "alertas": [
            {k: a.get(k) for k in ("simbolo", "tipo", "detalle")}
            for a in (alertas or [])
        ],
    }
    _escritura_atomica(ruta, datos)
    logger.info(f"Stops publicados en {ruta}")
