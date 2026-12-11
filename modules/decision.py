# ============================================================================
#  MÓDULO 7 — MOTOR DE DECISIÓN (CORREGIDO)
# ============================================================================

import logging
from typing import Dict, List, Any
from modules import allocation, technical
from modules.config import (
    APORTE_ETF_MENSUAL,
    APORTE_ACCIONES_MENSUAL,
    APORTE_CASH_MENSUAL,
    ASIGNACION_ACCIONES,
    MONTO_MINIMO_ACCION,
    PRESUPUESTO_MENSUAL,
    MAX_PESO_ACCION,
    RESERVA_CAIDA_VT_PCT
)

logger = logging.getLogger(__name__)

def ejecutar_motor(input_data: Dict[str, Any]) -> Dict[str, Any]:
    """Ejecuta el motor de decisión con asignación por volatilidad y priorización"""
    resultados_etfs = input_data['resultados_etfs']
    resultados_acciones = input_data['resultados_acciones']
    historico_compras = input_data['historico_compras']
    usd_clp = input_data['usd_clp']
    settings = input_data['settings']
    precios = input_data.get('precios') or {}
    saldo_previo = float(input_data.get('saldo_reserva') or 0)

    # 1. Validar datos de entrada
    if not resultados_etfs and not resultados_acciones:
        logger.error("No hay resultados de análisis. Abortando.")
        return {
            "etf": {"simbolo": None, "monto": 0, "razon": "Error: Datos faltantes"},
            "acciones": [],
            "reserva_cash": APORTE_CASH_MENSUAL,
            "total_asignado": 0,
            "sobrante": 0,
            "alertas_venta": [],
            "trailing_stops": [],
            "regimen": {"estado": "ERROR", "pausar_acciones": True, "mensaje": "Sin datos de análisis"},
            "mensaje": "Error: No se pudieron analizar los activos",
            "resultados": []
        }
    
    # 2. Detectar régimen de mercado
    vt_resultado = next((r for r in resultados_etfs if r["simbolo"] == "VT"), None)
    regimen = technical.detectar_regimen_mercado(vt_resultado)
    
    # 3. Inicializar estructura de decisión
    decision = {
        "etf":            {"simbolo": None, "monto": 0, "razon": ""},
        "acciones":       [],
        "reserva_cash":   APORTE_CASH_MENSUAL,
        "total_asignado": 0,
        "sobrante":       0,
        "alertas_venta":  [],
        "trailing_stops": [],
        "regimen":        regimen,
        "mensaje":        "",
        "resultados":     resultados_etfs + resultados_acciones,
        "excluidas_concentracion": [],
        "backtest":       None,
        "contexto_llm":   None
    }

    for r in resultados_acciones:
        if r and r.get("alerta_venta"):
            decision["alertas_venta"].append(r)
        if r and r.get("trailing_stop"):
            decision["trailing_stops"].append(r)
    
    # --- ETF: DCA al mejor por momentum ---
    etfs_disponibles = [e for e in resultados_etfs if e and not e.get("circuit_breaker")]
    
    if etfs_disponibles:
        etfs_disponibles.sort(key=lambda x: x["score"], reverse=True)
        mejor_etf = etfs_disponibles[0]
        decision["etf"] = {
            "simbolo": mejor_etf["simbolo"],
            "monto":   APORTE_ETF_MENSUAL,
            "razon":   f"Mejor momentum (6m: {mejor_etf['momentum_6m']}%, 12m: {mejor_etf['momentum_12m']}%)",
        }
    else:
        decision["etf"] = {"simbolo": None, "monto": 0, "razon": "Todos los ETFs en circuit breaker"}
        decision["reserva_cash"] += APORTE_ETF_MENSUAL

    # --- Acciones: si modo cautela, todo a reserva ---
    if regimen["pausar_acciones"]:
        decision["reserva_cash"] += APORTE_ACCIONES_MENSUAL
        decision["mensaje"] = (
            f"Acciones en pausa por régimen de cautela. "
            f"{APORTE_ACCIONES_MENSUAL:,} CLP adicionales a reserva."
        )
    else:
        # 4. Filtrar y ORDENAR acciones comprables por score de forma descendente
        comprables = [a for a in resultados_acciones if a and a.get("senal") == "COMPRAR"]
        comprables.sort(key=lambda x: x.get("score", 0), reverse=True)
        
        monto_disponible = APORTE_ACCIONES_MENSUAL

        # Valor actual de la cartera (USD) para el tope de concentración
        valor_ticker_usd = {}
        for t, pos in historico_compras.items():
            precio_pos = precios.get(t) or pos.get('precio_compra') or 0
            valor_ticker_usd[t] = (pos.get('unidades') or 0) * precio_pos
        valor_total_usd = sum(valor_ticker_usd.values())

        # Ajustar montos según volatilidad targeting
        for accion in comprables:
            i = len(decision["acciones"])   # prioridad real: las excluidas no ocupan puesto
            if i >= len(ASIGNACION_ACCIONES):
                break
            if monto_disponible < MONTO_MINIMO_ACCION:
                break
            # Todas las posiciones se dimensionan sobre el mismo capital base, para que
            # la 2.ª no salga penalizada solo por ir después de la 1.ª
            monto = allocation.calcular_monto_vol_target(
                precio=accion["precio"],
                vol_anual_pct=accion["volatilidad"],
                riesgo_objetivo=settings['RISK_TARGET'],
                capital=APORTE_ACCIONES_MENSUAL
            )

            # Limitar: tope de la posición y lo que queda del presupuesto, con un mínimo operable
            tope = min(ASIGNACION_ACCIONES[i], monto_disponible)
            monto = round(max(MONTO_MINIMO_ACCION, min(monto, tope)))

            # Tope de concentración por acción (si la cartera aún está vacía no aplica)
            if valor_total_usd > 0 and usd_clp > 0:
                valor_actual = valor_ticker_usd.get(accion["simbolo"], 0.0)
                peso_actual = valor_actual / valor_total_usd
                peso_post = (valor_actual + monto / usd_clp) / (valor_total_usd + PRESUPUESTO_MENSUAL / usd_clp)
                if peso_post > MAX_PESO_ACCION:
                    decision["excluidas_concentracion"].append({
                        "simbolo": accion["simbolo"],
                        "peso_actual_pct": round(peso_actual * 100, 2),
                        "peso_post_pct": round(peso_post * 100, 2),
                        "tope_pct": round(MAX_PESO_ACCION * 100, 2),
                    })
                    continue

            # CORRECCIÓN: Se inyectan las llaves rsi y senal solicitadas por el módulo context.py
            decision["acciones"].append({
                "simbolo": accion["simbolo"],
                "monto":   monto,
                "rsi":     accion["rsi"],
                "senal":   accion["senal"],
                "razon":   f"Score {accion['score']} | RSI {accion['rsi']} | Vol {accion['volatilidad']}%",
            })
            monto_disponible -= monto
        
        # 5. Manejar remanente presupuestario
        if monto_disponible > 0:
            decision["reserva_cash"] += monto_disponible
            decision["mensaje"] += f" {monto_disponible:,.0f} CLP sin oportunidad táctica → reserva."

    # 5b. Reserva: se despliega en VT si cae >= umbral desde su máximo de 52 semanas
    compra_mes = input_data.get('compra_mes_registrada')
    caida_vt = float(vt_resultado.get("distancia_max", 0) or 0) if vt_resultado else 0.0
    despliegue_monto = 0
    if (not compra_mes and vt_resultado and saldo_previo > 0
            and caida_vt >= RESERVA_CAIDA_VT_PCT):
        despliegue_monto = round(saldo_previo)
        decision["despliegue_reserva"] = {
            "simbolo": "VT",
            "monto": despliegue_monto,
            "razon": f"VT {caida_vt}% bajo su máximo de 52 semanas (umbral {RESERVA_CAIDA_VT_PCT}%)",
        }
    decision["reserva"] = {
        "saldo_previo": saldo_previo,
        "aporte_mes": 0 if compra_mes else decision["reserva_cash"],
        "desplegado": despliegue_monto,
        "saldo_nuevo": saldo_previo + (0 if compra_mes else decision["reserva_cash"]) - despliegue_monto,
        "umbral_pct": RESERVA_CAIDA_VT_PCT,
        "caida_vt_pct": caida_vt,
    }

    # 6. Calcular métricas finales de control monetario
    #    (el despliegue es dinero de la reserva, no del presupuesto mensual)
    decision["total_asignado"] = (
        decision["etf"]["monto"] +
        sum(a["monto"] for a in decision["acciones"]) +
        decision["reserva_cash"] +
        despliegue_monto
    )
    decision["sobrante"] = (
        (APORTE_ETF_MENSUAL + APORTE_ACCIONES_MENSUAL + APORTE_CASH_MENSUAL)
        - (decision["total_asignado"] - despliegue_monto)
    )

    # 7. El presupuesto es mensual y el bot corre cada semana: si este mes ya se
    #    registró la compra, el reporte queda solo informativo (alertas incluidas).
    if compra_mes:
        decision["sugerencia_sin_presupuesto"] = {
            "etf": decision["etf"],
            "acciones": decision["acciones"],
        }
        decision["etf"] = {"simbolo": None, "monto": 0, "razon": "Compra del mes ya registrada"}
        decision["acciones"] = []
        decision["reserva_cash"] = 0
        decision["total_asignado"] = 0
        decision["sobrante"] = 0
        decision["mensaje"] = (
            f"La compra de este mes ya se registró el {compra_mes}. "
            f"Este reporte es solo de seguimiento: no hay nuevo aporte hasta el próximo mes."
        )

    return decision
